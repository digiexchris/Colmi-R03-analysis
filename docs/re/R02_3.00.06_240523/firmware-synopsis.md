# Stock firmware synopsis (Colmi R02 3.00.06_240523)

A one-document overview of how the stock ring firmware works: what it does, how it's built, what's wrong with it, and what the rewrite could do better. The detail, with addresses, is in the area notes this file links to. Read this first; go to the area notes for anything you'll build from.

- **Image:** `references/ATC_RF03_Ring/OTA_firmwares/R02_3.00.06_240523.bin` (application), plus atc1441's full flash and ROM dumps for the bootloader and the data area.
- **Confidence:** everything here is **inferred** from static analysis (Ghidra, disassembly, the dumps, Gadgetbridge's source). Nothing has been seen on a live ring or in a trace yet. "Checked" in the area notes means re-read against the code in the 2026-12-22 and 2026-12-23 audits.
- **Keep this file current.** Whenever a finding about the stock firmware is added or corrected in an area note, update the matching part of this synopsis in the same change (CLAUDE.md, "Reverse engineering the stock firmware", Rules).

## What the ring does

From the user's side, the stock firmware is a health logger driven entirely by a phone app (Colmi's QRing, or Gadgetbridge):

- **Steps, distance, calories and active minutes**, counted from the accelerometer and logged per hour.
- **Heart rate**, measured every 30 minutes by default (configurable), on demand, or streamed in real time.
- **SpO₂**, measured once an hour when enabled, or on demand; logged as an hourly max and min.
- **Stress**, logged per half-hour when enabled. The value is a random number (see "Made-up values").
- **Sleep**, detected from motion and staged into light, deep and awake segments.
- **Find device** (flashes the PPG LED for 10 s), battery level and charging state, time sync, user profile, goals and unit preferences.
- **Shake gesture:** more than 10 strong steps in a row sends a button event to the phone.
- **OTA updates** over BLE, and a set of factory-test and debug commands.

It has no display, no vibration motor and no status LED: the only visible feedback is the PPG LED, flashed over I²C.

## Hardware it drives

| Part | Bus / address | Role | Notes |
| --- | --- | --- | --- |
| BlueX RF03 (BX2400 "apollo00") | — | Cortex-M0, 512 KB QSPI flash at `0x800000`, SRAM `0x100000`–`0x12FFFF`, 128 KB mask ROM with the BLE stack, kernel and C library | [memory-map.md](memory-map.md) |
| Vcare VC30F PPG | I²C `0x33`, INT on GPIO 17 | HR, SpO₂ and wear detection; its LED doubles as the indicator. Reports chip ID `0x21` and uses the VC31B register map, so it behaves as a VC31B for driving; it isn't the same part (red LED, live-detection and temperature pins the VC31B lacks) | [vc30f.md](vc30f.md) |
| Accelerometer | I²C, one of `0x27` (DA2xx), `0x19` (SC7A20), `0x1F` (STK8321); INT on GPIO 23 | Steps, motion counts, sleep input | Probed at boot in that order ([stk8321.md](stk8321.md)) |
| Charger IC (registers match the MPS MP2662) | I²C `0x07`, INT probably on GPIO 22 | Charge state (register `0x08`); ID check register `0x0A` bits 7:4 = `0xE` | [stk8321.md](stk8321.md), [power.md](power.md) |
| Battery | ADC | Level 0–100 % | An 11-point voltage table with heavy smoothing; while charging, a time ramp ([power.md](power.md)) |
| I²C bus | IIC0, SCL GPIO 2, SDA GPIO 15, 400 kHz, 7-bit | Carries every device above | 9-clock bus recovery at boot; pin map in [memory-map.md](memory-map.md), "Board wiring" |

## Architecture

### Layers

**V1 and V2** are the ring's two QRing BLE command channels, named as Gadgetbridge names them (`CHARACTERISTIC_SERVICE_V1` and `_V2` in its `YawellRingConstants`). **V1** is the main command service (`6e40fff0-…`): every request and reply is a fixed 16-byte packet (command byte, 14 argument bytes, additive checksum), and it carries most commands, such as time, battery, settings and the HR, activity and stress history. **V2** is the "big data" service (`de5bf728-…`): variable-length frames `BC type len crc16 payload` (CRC-16/MODBUS) for replies too large for 16 bytes, which Gadgetbridge uses for sleep (type 0x27) and SpO₂ (type 0x2A). Details: [protocol.md](protocol.md).

```text
+----------------------------------------------------------------------------+
| Colmi application                                                           |
|   command dispatchers (V1, V2)   measurement scheduler   minute tick        |
|   step detector   sleep detector & stager   distance/calorie formulas       |
|   log store (flash ring buffers)   settings & device state   power states   |
+--------------------------+----------------------------+--------------------+
| Vcare libraries (closed) | BlueX SDK (compiled in)    | Keil runtime        |
|   VC30F driver           |   GATT profiles, bxotas,   |   soft-float, C     |
|   HR library (fixed pt)  |   drivers (I²C, ADC, GPIO, |   helpers           |
|   SpO₂ "FV003" (float)   |   flash), app framework    |                     |
+--------------------------+----------------------------+--------------------+
| Mask ROM: BLE controller and host, kernel (ke_msg, timers), memcpy, rand,  |
| integer division, switch helpers                                            |
+----------------------------------------------------------------------------+
| Bootloader in flash 0x0000–0x2FFF ("BX24"): installs staged OTA images      |
+----------------------------------------------------------------------------+
```

The vendor boundaries are in [vc30f.md](vc30f.md) ("Vendor code boundaries") and tagged in the Ghidra project. Only the Colmi layer and the VC30F register setup need to be specified for the rewrite; the vendor HR and SpO₂ libraries are black boxes the rewrite replaces.

### Boot

1. The **bootloader** (flash `0x0000`, loaded to `0x128000`) checks the OTA staging area at flash `0x4C000`. If it holds a staged image with a valid header and CRC-32, it copies it to `0x3000`, then erases the stage. It never verifies the copy, and it has no radio: it never starts BLE, so a recovery OTA is only possible if the installed application starts BLE itself. ([boot-ota.md](boot-ota.md))
2. It starts the **application** at `0x3000` with `r3 = 0x3399` and a pointer to `{ota_base 0x4C000, data_base 0x6C000}`. A pre-init hook (`0x81e94c`) stores those; the scatter loader (`0x8071e0`) copies the vector table, RAM code and `.data` to SRAM and clears three zero-init regions; then the SDK starts.
3. At start-up the app also probes for the accelerometer, sets up the VC30F, loads the settings block (`0x7A000`) and device-state block (`0x7B000`), and rebuilds today's activity totals from the log (`0x81ab00`).

The OTA file contains only the application. The bootloader exists only in the full flash dump, and no OTA path can replace it.

### BLE services

| Service | UUID | Used by | Format |
| --- | --- | --- | --- |
| V1 command service (Nordic-UART style) | `6e40fff0-…` | Gadgetbridge and QRing | Fixed 16-byte packets: command, 14 argument bytes, additive checksum |
| V2 "big data" service | `de5bf728-…` | Gadgetbridge (sleep, SpO₂) and QRing | Frames `BC type len crc16 payload`, CRC-16/MODBUS |
| `bxotas` (BlueX SDK OTA) | `0x2600` | OTA flashers (atc1441's, QRing) | SDK protocol |

Full command tables are in [protocol.md](protocol.md).

The ring chooses the link speed (traced 2026-12-24, inferred): 25–50 ms for about 10 s after connecting, then 100–125 ms with latency 4, and 12.5–15 ms after some V2 commands that Gadgetbridge doesn't send. The phone-name command (0x04) picks special settings for five Huawei and Samsung models. Details are in [../R02_3.00.17_240903/power.md](../R02_3.00.17_240903/power.md), "BLE connection settings".

### Control flow

The firmware is event-driven on the BlueX SDK kernel (messages and timers in ROM). The main pieces:

- **GATT write callbacks** parse V1 packets and V2 frames.
  - V1 goes to the dispatcher `0x8184f4`. Commands that touch flash or reboot (0x01, 0x08, 0x1E, 0x44, 0x68, 0xC6, 0xFF and a few others) are copied to a 10-slot **deferred queue** and run from the main loop.
  - V2 frames are reassembled, CRC-checked, then routed: history requests go to a 1 KB **request queue** served from the main loop; everything else (including the second OTA path) goes to a **slot dispatcher**.
- **Replies** go through a 128-slot **transmit queue** (16 bytes each) drained by the BLE task, one notification per slot. V2 replies are chunked to the MTU (at most 182 bytes).
- **The per-minute function** (`0x819340`) drives the logging: it updates active minutes, closes the activity hour and writes the SpO₂ hour at `hh:00`, and starts periodic SpO₂ at minute 32. The sleep detector (`0x819d0c`) also runs once a minute, and periodic HR starts when its interval slot is due (`0x812320`).
- **Software timers** (1 s, or 500 ms for manual measurements) run each PPG measurement.
- **Sensor interrupts:** the VC30F INT line triggers the PPG sample handler (FIFO read, wear detection, vendor library). The accelerometer FIFO is drained into a ring buffer that feeds the step detector and the per-minute motion count.

### Measurements

Every PPG use goes through one scheduler (`0x812560` start / `0x812610` stop, by bit mask), and none start while charging:

| Measurement | Trigger | Duration | Result |
| --- | --- | --- | --- |
| Periodic HR | Every auto-HR interval (default 30 min) | 4–50 s | Vcare HR, then range substitutions; stored in a 5-minute slot |
| Periodic SpO₂ | Minute 32 of each hour, if enabled | ≤ 35 s | Vcare SpO₂, floored at 90 %; hourly max/min |
| Periodic stress | When enabled; one value per half-hour slot | ≈ 20 s | `rand()`; the PPG result is never read |
| Sleep HR check | Every 30 min of rest during sleep detection | Like periodic HR | Re-checks skin contact |
| Manual (0x69) | Phone request | ≤ 30 s | HR, SpO₂ and other types |
| Real-time (0x1E) | Phone request | Until stopped or 60 s without keep-alive | HR, unmodified |
| Scheduled hourly (0x0C–0x0E) | Off by default; every interval inside a set window (probably QRing's blood-pressure schedule; Gadgetbridge doesn't use it) | ≤ 21 s | HR, or `70 + rand() % 5` if none by tick 20; one entry per hour in its own log |

Skin contact is known only while the PPG runs: the VC30F's wear detector sets a "no contact" byte on each sample batch, and it keeps its last value between measurements ([hr-hrv.md](hr-hrv.md)).

While the PPG runs, the driver adjusts each slot's LED current, then its photodiode gain, to keep the raw signal between 320 and 3770 counts ([vc30f.md](vc30f.md), "Automatic LED control"; the same in 3.00.17). PPG samples therefore contain steps that the algorithms have to cope with.

### Health algorithms

| Metric | How stock computes it | Notes |
| --- | --- | --- |
| Steps | Magnitude of acceleration, smoothed; a step is a peak-to-valley swing over 700 counts with a peak 1800 counts above a reference, 0.2–1.5 s after the previous one; isolated swings are buffered until a run is confirmed | Colmi's own code, fully described in [steps-sleep.md](steps-sleep.md) |
| Distance | Per step: 38 % (walk) or 40 % (run) of an adjusted height, scaled 80–135 % by swing amplitude | Profile from command 0x0A |
| Calories | Per step: a weight factor (above 50 kg for women, 65 kg for men), scaled by swing amplitude | Unit unconfirmed |
| HR | Vcare's closed fixed-point library on PPG plus accelerometer samples | Black box |
| SpO₂ | Vcare's closed float library on red/IR pairs | Black box; HR-derived fallback when it has no result |
| Stress | Random | See "Made-up values" |
| HRV | Not implemented; only the enable setting exists | 0x39 gets no reply |
| Sleep onset and wake | Motion-only actigraphy: a 40-minute (night) or 60-minute (day) still window, a wake check on active minutes, "not worn" after 151 still minutes | [steps-sleep.md](steps-sleep.md) |
| Sleep stages | A fixed 136-entry table indexed by time since onset, plus motion; random light/deep splits for the first block; no REM | Not physiological |

### Storage

- **Flash layout:** bootloader `0x0000` (code ends at `0x141F`), the factory BLE MAC at `0x2000`, application `0x3000`, OTA staging `0x4C000`–`0x6BFFF` (128 KB), data area `0x6C000`–`0x7BFFF`. The flash-write wrapper refuses any address outside the data area.
- **Logs** are ring buffers of fixed-size day records in the data area: activity and HR (512 B per day, 16 slots), sleep, SpO₂, stress and a record list (128 B, 32 slots each). Usable depth is 8–15 days for activity and HR, because the next erase unit is kept blank. Formats are in [log-formats.md](log-formats.md).
- **Settings block** (`0x7A000`, 200 bytes, valid when byte 0 is `0x02`): enables, intervals, goals, units, profile.
- **BLE MAC:** read from flash `0x2000` into the device state; if that is blank, stock programs a random MAC there ([memory-map.md](memory-map.md), "BLE MAC"). The rewrite must keep it so Gadgetbridge recognises the ring.
- **Device-state block** (`0x7B000`, 0x88 bytes): counters, the BLE name and a copy of the MAC, the first time-set, and the **VC30F calibration values** (+0x7C to +0x85). Stock relearns them only during a factory raw-PPG run (`[A1, 01]`/`[A1, 04]`, VC30F mode 6, up to 120 s for `[A1, 01]`), and probably needs a factory fixture to learn them correctly, so treat the stored values as irreplaceable.
- **Time base:** seconds since 2000-01-01, local time; the phone sets it in BCD (command 0x01), with rules for jumps across 15-minute slots.

### Power states

The system-state byte (`0x1041E0`) is 1 for soft-off (`[08, 01]`, factory 0x9C, or the automatic low-battery power-off), 3 for ready, and 5 just before a reset. Measurements are refused while charging or soft-off. The battery level comes from an 11-point voltage table (100 % at 4050 mV, 0 % at 3250 mV) with heavy smoothing; it only falls while discharging and rises by a fixed 1 % per 40 s while charging. The automatic power-off triggers when the level is under 2 % or the curve reads 0 % on 3 of 4 readings, then confirms within about 0.3 s (B-30). The BLE connection parameters are not traced yet ([power.md](power.md)).

### OTA

Two paths, both staging the image at `0x4C000` for the bootloader to install:

1. **`bxotas`**, the BlueX SDK service. The phone supplies the CRC, which the app writes into the header without checking. It doesn't check the image size either.
2. **A Colmi path over V2 frames** (types 1–5 and 7): it checks sequence numbers and the size (at most 128 KB), but not the CRC.

The bootloader's CRC-32 check is the only integrity check ([boot-ota.md](boot-ota.md)).

## Bugs and quirks

Severity is from the rewrite's point of view: how much it matters to the user or to compatibility. Each has addresses in the linked note.

### Data integrity and safety

| ID | Issue | Effect | Where |
| --- | --- | --- | --- |
| B-01 | Destructive commands need no authentication, and `[A1, 01]` and `[68]` have no magic bytes either: `[A1, 01]` wipes settings and logs, `[68]` factory-resets, `[C6, 'l']` also erases the device-state sector (losing the VC30F calibration), `[FF, 66, 66]` factory-resets | Any connected client can wipe the ring | [protocol.md](protocol.md) |
| B-02 | Debug commands 0xBF and 0xC0 read and write any memory address | Any connected client can read or change all RAM and read flash | [protocol.md](protocol.md) |
| B-03 | Command 0x69 (manual measurement, any type except 6) runs the `[A1, 01]` wipe when the VC30F calibration values are zero | A ring whose device state was erased loses its settings and logs on the first manual HR or SpO₂ request. The relearn runs only during the following ≤ 120 s factory raw-PPG run; if it doesn't find two well-separated levels, the values stay zero and every later 0x69 wipes again (inferred) | [protocol.md](protocol.md), [vc30f.md](vc30f.md) |
| B-04 | `bxotas` doesn't check the image size against the 128 KB staging area | An oversized image overwrites the data area (logs, settings, calibration) | [boot-ota.md](boot-ota.md) |
| B-05 | The application never checks the image CRC on either OTA path; the bootloader checks it but never verifies the copy or bounds-checks the length | A corrupted copy isn't detected | [boot-ota.md](boot-ota.md) |
| B-06 | The stress writer stores at `+4 + 4 × slot` for 48 slots, reaching `+192` in a 128-byte record | Writes past the end of the record into the next day's record; on the region's last record into the never-erased sector at `0x78000`, and the second time round there, a `memset` length underflow in `LOG_BlankRecordTail` (`0x80b22c`) probably overwrites RAM and crashes the ring (inferred) | [log-formats.md](log-formats.md) |
| B-07 | The activity shutdown flush lacks the midnight case: at `00:00` with seconds ≠ 0 it computes offset −8 | Overwrites today's record's day key (orphaning today's record) and writes 8 bytes into the previous slot | [log-formats.md](log-formats.md) |
| B-08 | Received V1 checksums are never verified | Corrupt packets are acted on | [protocol.md](protocol.md) |

### Made-up values

| ID | Metric | What stock does |
| --- | --- | --- |
| B-09 | Stress | Entirely `30 + rand() % 20`; the sender replaces anything outside 30–50 with another random value. Only *whether* a half-hour has a value is real |
| B-10 | Periodic HR | Low, high and "implausible" readings are replaced by random values in plausible ranges (for example `40 + rand() % 10`, `95 + rand() % 10`) |
| B-11 | Manual and real-time HR | A failed manual reading becomes 95–98 bpm; 0x69 type 6 adds ±1 bpm of random jitter. Real-time HR (0x1E) is sent unmodified |
| B-12 | SpO₂ | Floored at 90 %; when the library has no result, made up from HR (94–99 %) |
| B-13 | Command 0x14 | Returns random "blood pressure" pairs (`110 + rand() % 20` / `70 + rand() % 20`) |
| B-14 | Manual "type 8" and "type 9" | Random numbers, or a base by HR bracket plus `rand() % 10` |
| B-15 | Sleep stages | A fixed table, random split lengths for the first block, never REM |
| B-28 | Scheduled hourly measurement (0x0C–0x0E) | `70 + rand() % 5` when no HR is found by tick 20 (`0x80daf8`); not used by Gadgetbridge |
| B-29 | Blood-pressure estimate (manual types 2 and 5) | Derived from HR alone, with random noise added (`0x817f3c`) |

### Protocol and compatibility

| ID | Issue | Effect |
| --- | --- | --- |
| B-16 | HRV history (0x39) gets no reply at all (nor do V2 0x25 and 0x2C, which Gadgetbridge doesn't send to the R02/R03) | Gadgetbridge waits for its timeout on every sync |
| B-17 | 0x3A (temperature preference) gets an error reply; Gadgetbridge sends it to every ring | An error packet on every settings sync |
| B-18 | 0x15 with timestamp 0xFFFFFFFF reads an arbitrary day's HR record (an uninitialised stack value picks the day) | Possibly another day's data (Gadgetbridge never sends it) |
| B-19 | 0x93 sends an empty packet before the version string | Clients must skip it |
| B-20 | An unknown V2 queued type (for example 0xAB) zeroes the V2 queue | Requests queued after it are dropped |
| B-21 | Command 0x31's reset marker can never be set (its setter sits behind the unreachable 0x2D table entry) | Dead code; 0x31 only replies |
| B-22 | Sleep segments of 128–255 minutes are valid stock output, but **Gadgetbridge** reads them as negative signed bytes, skips them and shifts every later stage that night earlier | Wrong sleep timelines in Gadgetbridge. A Gadgetbridge bug, exposed by stock; an upstream fix is being prepared |

### Behaviour that limits accuracy

| ID | Issue | Effect |
| --- | --- | --- |
| B-23 | Skin contact is only re-checked while the PPG runs; the flag is stale in between | Off-wrist time is detected late; sleep relies on a 151-minute stillness rule instead |
| B-24 | Sleep is decided by motion alone | Lying still while awake is scored as sleep, the most common complaint about these rings |
| B-25 | HR is sampled once per interval (default 30 min, 5-minute slots) | Sparse data for resting HR and none for HRV |
| B-26 | Stress measurements run the PPG for 20 s and discard the result | Battery spent for nothing |
| B-27 | Log depth is 8–15 days | Data is lost if the phone doesn't sync for about a week |
| B-30 | Battery level: while charging it rises by time (1 % per 40 s), not by charge; while discharging it only ever falls; the low-battery check also compares against 4300 mV, which is always true; and once the battery reads critical the power-off is confirmed within about 0.3 s (`0x81c608`) | The level shown while charging is a guess, and a brief load sag near empty can shut the ring down. 3.00.17 behaves the same with a retuned table ([../R02_3.00.17_240903/power.md](../R02_3.00.17_240903/power.md)) |
| B-43 | If the charger IC fails its ID check at boot (5 reads of register `0x0A`), the battery monitor isn't started and the charger interrupt stays off (`0x80f578`); found 2026-12-23 | The battery level isn't updated until a charging transition starts the monitor. Fixed in 3.00.17 ([stk8321.md](stk8321.md)) |

## Possible improvements

Ideas for the rewrite, gathered while reverse engineering. **None is decided.** Each is to be reviewed with the owner while the new firmware is planned (CLAUDE.md, open question "Firmware improvements"). Several interact with CLAUDE.md's design principles; the most relevant principle is noted.

### Health accuracy

| ID | Idea | Why | Trade-off |
| --- | --- | --- | --- |
| I-01 | Never report a made-up value: store and send 0 ("no reading") whenever a measurement fails | Fixes B-09 to B-15, B-28 and B-29; Gadgetbridge already treats 0 as no sample | Fewer data points shown. (Principle: health data you can trust) |
| I-02 | Sleep staging from measurements, not time: onset and wake from HR falling below the wearer's resting baseline and HRV rising, with motion as a gate; stages from HR, HRV and breathing-rate regularity | Tells still-but-awake from asleep (B-24); real stages instead of a table | Needs denser overnight PPG (battery) and validation against the Polar H10 |
| I-03 | Implement HRV: RMSSD over clean beat intervals, longer windows overnight, served on 0x39 | Already planned in CLAUDE.md; stock has none (B-16) | Needs a beat detector of our own |
| I-04 | Stress from HRV (baseline-normalised RMSSD), or report it as unsupported | Stock stress is random | CLAUDE.md lists stress as "Later" |
| I-05 | Own SpO₂ from the red/IR ratio, no 90 % floor, real hourly min and max | Stock floors and fabricates | Needs calibration data (CLAUDE.md: SpO₂ is "Later") |
| I-06 | Wear detection between measurements: a cheap periodic proximity/ambient check on the VC30F, or accelerometer micro-motion | Off-wrist time detected promptly (B-23); avoids wasted measurements | Small extra current |
| I-07 | Adaptive HR sampling: sample more often during sleep or after detected activity, less when off-wrist | Better resting HR and sleep data for the same average power | Battery model must cover it |
| I-08 | Trim the VC30F sample clock against the RTC in hardware as stock does, plus software correction | Accurate beat timing for HRV | Settles a CLAUDE.md open question |
| I-09 | Re-derive the step detector's constants from recordings, and add cadence for the gesture walking guard | Steps feed both health and gestures | Must not regress against stock steps (within 10 %) |
| I-10 | Calibrate calories and distance against known walks; confirm the calorie unit | Stock units are unconfirmed | Needs reference data |
| I-26 | Decide one "no result" convention for every history type, building on I-01. Options: (a) **0 in the slot**: Gadgetbridge already skips 0 in HR (`YawellRingDeviceSupport`, 0x15), stress, HRV and SpO₂ (both min and max must be above 0), and the slot arrays fix each value's time by its position, so a slot can't simply be left out; (b) **a sentinel** such as 0xFF: today Gadgetbridge would store it as 255 bpm or 255 ms, so only with a Gadgetbridge change; (c) **send nothing for the period**: only possible for a whole day, with the existing "no data" packet number 0xFF; (d) **tell "not measured" from "measured but failed"**: keep 0 on the QRing wire and report the reason on our own Gesture service, for the app's logs | Stock 3.00.17 stores a random 40–59 ms when its HRV algorithm has no result (`0x812eb8`), and 3.00.06 fabricates in many places (B-09 to B-15, B-28, B-29); the rewrite needs one rule for all of them | (a) loses why there is no value; (b) needs an upstream Gadgetbridge change first; (d) adds a small message to our own service. My pick: (a) on the wire plus (d) |
| I-27 | Blood pressure as a calibrated estimate from PPG pulse shape. The hardware can't do the usual cuffless method (pulse transit time) because it has one PPG site and no ECG. It can do pulse-wave analysis: shape features of each beat (upstroke time, dicrotic notch, second-derivative ratios) from the green channel at 100 Hz or more (stock mode 3 already runs at 100 Hz; the VC30F's divider allows higher rates), with the accelerometer to reject motion, and calibrated per user against a cuff. The 0x0A profile has reference systolic and diastolic bytes that could carry the cuff calibration (Gadgetbridge sends 0, and stock ignores them, `0x80c6fc`) | Replaces stock's HR-derived numbers with noise (B-13, B-14, B-29) with a real estimate, or with nothing | An estimate, not a medical measurement: it drifts and needs periodic cuff recalibration, and published PPG-only methods are validated mainly on changes, not absolute values (cuffless standards: IEEE 1708, ISO 81060-3). Gadgetbridge doesn't sync blood pressure from these rings, and writing Health Connect from our app is a CLAUDE.md non-goal, so the value would only show in our app unless that changes. Needs 100 Hz windows (battery) and validation against a cuff. Alternative: drop blood pressure and answer 0x14 with "not supported" |

### Data and protocol

| ID | Idea | Why | Trade-off |
| --- | --- | --- | --- |
| I-11 | Split sleep segments at 127 minutes | Avoids the Gadgetbridge signed-byte bug (B-22) until it's fixed upstream | Still valid stock format; the owner asked for an upstream fix too |
| I-12 | Answer 0x3A properly (or with a well-formed "not supported" reply), and give V2 0x25 and 0x2C defined replies in case a future Gadgetbridge sends them | Removes the 0x3A error (B-17); 0x39 is covered by I-03 | Must not confuse Gadgetbridge; test with its driver |
| I-13 | Longer log depth: smaller records (for example compress empty hours), or use the unused flash `0x20000`–`0x4BFFF` | More than a week without syncing (B-27) | Format must stay QRing-compatible on the wire |
| I-14 | Verify the V1 checksum and reject bad packets | B-08 | Gadgetbridge always sends correct checksums |
| I-15 | Fix the stock edge cases rather than copy them: the 0x15 timestamp, the 0x93 empty packet, V2 queue flushing | B-18 to B-20 | Check Gadgetbridge doesn't depend on any of them |

### Safety and security

| ID | Idea | Why | Trade-off |
| --- | --- | --- | --- |
| I-16 | Drop 0xBF and 0xC0 memory access; use SWD on the bench ring instead | B-02 | QRing factory tools lose them (not needed) |
| I-17 | Require a confirmation step or magic for destructive commands, keeping `[FF, 66, 66]` as Gadgetbridge sends it | B-01 | Gadgetbridge's factory reset must still work |
| I-18 | Never erase or reuse flash `0x7B000`; read the calibration values only, and find out what they mean before relying on them | Protects the per-ring VC30F calibration (B-03) | — |
| I-19 | OTA: check the image size and CRC in the app before staging, reject an oversized image, and read back after writing | B-04, B-05. (Principle 7: every release is safe to flash) | No OTA path replaces the bootloader, so its own gaps remain |
| I-20 | Keep exactly one OTA path, chosen deliberately, and remove the other | Smaller attack surface, one path to test | The app's flasher must target the kept path |

### Power

| ID | Idea | Why | Trade-off |
| --- | --- | --- | --- |
| I-21 | Don't run the PPG for features that don't use the result (stock stress) | B-26 | — |
| I-22 | Measure and expose the battery curve and a proper low-battery shutdown | Both versions use a fixed 11-point table, a time-based charging ramp and a power-off confirmed in about 0.3 s (B-30, [power.md](power.md), [../R02_3.00.17_240903/power.md](../R02_3.00.17_240903/power.md)) | Needs bench measurements |
| I-28 | Learn each ring's battery curve in the firmware. Start from a curve measured once on the bench ring with the PPK2 (charge delivered against resting voltage). Then per ring: "full" is the voltage when the charger reports done, "empty" the cut-off voltage, and the shape in between is refined from logged discharges, with the voltage sampled only at rest (PPG off, no radio event) and the charge used estimated from the power model (time with the PPG on, accelerometer rate, BLE activity), which is software coulomb counting. The curve keeps adjusting: every run from a charger-reported full charge down to the cut-off is a complete calibration run and updates the whole curve, and partial runs (unplugged before empty, or charged before empty) update the part of the curve they covered, so the curve follows the cell as it ages. Each run is weighted against the stored curve rather than replacing it, so one unusual run (cold weather, a long real-time HR session) can't swing the reading; runs that look wrong (a reset mid-run, a missing charger-done event, an implausible total charge) are discarded. The total charge of each full run also gives the cell's remaining capacity, which the app can show as battery health. The ring logs the run (resting voltage and estimated charge used, at intervals); the app does the fitting and writes the curve to the config store | The RF03 only measures voltage (ADC at `0x20136000`); there is no fuel gauge, and the charger IC reports only not charging, charging or done. A fixed curve (3.00.17's table) ignores cell-to-cell variation, ageing and temperature | Load-dependent voltage sag and the power model's error limit the accuracy; needs the bench curve first. A first learning run means one full discharge |
| I-23 | Batch flash writes (activity, SpO₂ and HR hours) to reduce erase cycles | Flash wear and power | Data at risk until flushed; flush on shutdown as stock does |

### Development

| ID | Idea | Why | Trade-off |
| --- | --- | --- | --- |
| I-24 | A ring test tool that runs in the dev container and talks to the ring through a USB BLE dongle, for example with Google's Bumble (Python, USB HCI over the existing `/dev/bus/usb` passthrough, no host BlueZ) | Write and test firmware and protocol fixtures without the phone | Changes CLAUDE.md's "the container doesn't need Bluetooth"; needs the owner's approval |
| I-25 | A protocol replay fixture built from the Gadgetbridge snoop log, run against the portable protocol code on the host | Catches compatibility regressions on every build | Needs the snoop log first |
| I-29 | Use the stock firmware's debug read (0xC0, B-02) before replacing it: dump RAM from a running stock ring to confirm the inferred state (settings, device state, battery and measurement state), and read the whole flash, including the bootloader and the device-state sector, as a backup that needs no SWD | Turns many "inferred" findings into "confirmed", and backs up the sealed ring that has no SWD | Needs a BLE client (I-24 or a phone script); read-only, never 0xBF |
| I-30 | A small, rarely changed recovery stage at `0x3000`, where the bootloader always jumps: it checks the main application's CRC and a "booted OK" flag the main application sets once it is running, and starts it only if both pass; otherwise (or after repeated failed boots) it starts BLE with OTA only, so a broken main image can be re-flashed from the phone | The stock bootloader has no radio and can't be replaced over OTA, so today an image that passes the CRC but crashes before BLE starts needs SWD (principle 7) | Costs flash space and changes the boot and OTA layout, which CLAUDE.md says needs the owner's approval; the recovery stage itself must be flashed very rarely and tested hard, since a bad one has the same problem |

## Later stock firmware

Colmi's R02 3.00.17 (September 2024) is analysed in [../R02_3.00.17_240903/](../R02_3.00.17_240903/README.md), and [../firmware-versions.md](../firmware-versions.md) compares all versions, including the Realtek RY03 firmware that current R03s may ship with. In short, 3.00.17 adds an hourly HRV measurement (not while asleep) that stores the algorithm's result or `40 + rand() % 20` when it has none, answers 0x39, removes the 0x69 wipe (B-03), adds rule-based REM sleep, and retunes the battery curve table and the charger's current settings. Stress is still random.

## Open unknowns

These are still unanswered after static analysis; the area notes have the details:

- What the battery ADC measures while a charger is attached (3.00.17 assumes 4.5 V there), and the BLE advertising settings ([power.md](power.md)).
- The stress record's header as Gadgetbridge sees it, the remaining settings fields, the 0x0E reply layout, and commands 0x07, 0x44, 0x77 and 0x81 ([protocol.md](protocol.md), [log-formats.md](log-formats.md)).
- Which code posts sleep-detector events 1, 2, 4, 5 and 6 ([steps-sleep.md](steps-sleep.md)).
- The accelerometer's effective sample rate: about 25 Hz by the datasheet (10 ms low-power sleep, every 4th sample kept), still to be measured ([stk8321.md](stk8321.md)).
- Whether the bootloader's install survives a pulled-power test ([boot-ota.md](boot-ota.md)).
- Whether the R03 matches the R02 in parts and firmware (CLAUDE.md open questions), and how far 3.00.17's changes go beyond HRV.
