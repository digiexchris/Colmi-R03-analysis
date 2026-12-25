# QRing protocol (stock R02 firmware 3.00.06_240523)

Behaviour of the stock firmware's BLE protocol, recovered from the stock image
`references/ATC_RF03_Ring/OTA_firmwares/R02_3.00.06_240523.bin` (application at
`0x803000`; see [memory-map.md](memory-map.md)). Every address is in that image.
Gadgetbridge's Yawell/Colmi driver (`devices/yawell/ring/`,
`service/devices/yawell/ring/`) is the reference for what the phone sends and
expects.

**Confidence:** everything here is **inferred** (static analysis only) unless
marked **confirmed**. Nothing has been checked on a live ring or in a snoop log
yet. The Gadgetbridge cross-checks raise confidence but don't make a finding
confirmed.

## GATT layout

| Service | UUID | Characteristic | UUID | Use |
| --- | --- | --- | --- | --- |
| V1 (Nordic-UART style) | `6e40fff0-b5a3-f393-e0a9-e50e24dcca9e` | write | `6e400002-…` | 16-byte commands |
| | | notify | `6e400003-…` | 16-byte replies and events |
| V2 ("big data") | `de5bf728-d711-4e47-af26-65e3012a5dc7` | write | `de5bf72a-…` | variable-length requests |
| | | notify | `de5bf729-…` | variable-length replies |

- V1 attribute table around `0x81ee5c`. UUID constants are at `0x81c458` (fff0), `0x81ee90` (0002) and `0x81eebc` (0003). Profile callbacks are at `0x81eee8` (init `0x81c3e4`).
- V1 message handlers, table `0x81eef8`:
  - `GATTC_WRITE_REQ_IND` → `0x81c4c4`
  - `GATTC_READ_REQ_IND` → `0x81c47c`
  - `GATTC_CMP_EVT` → `0x81c3ce`
- V2 UUIDs are at `0x81c324`, `0x81ef44` and `0x81ef70`. Handler table `0x81efac`: write → `0x81c390`.

## V1 packet format

Every V1 packet, in either direction, is exactly 16 bytes:

```text
byte 0      command
bytes 1-14  arguments, zero-padded
byte 15     checksum = (sum of bytes 0..14) mod 256      (0x80f310)
```

- The write handler (`0x81c4c4` → `0x80a56c`) drops any write whose length isn't 16. The stock firmware does **not** verify the checksum on received packets.
- **Error reply** (`0x80bd90`): `[cmd | 0x80, 0xEE, 0…, checksum]`. It's sent for unknown commands and for the explicitly unsupported ones listed below.
- **Short ack** (`0x80bf44(cmd, err)`): `[cmd (| 0x80 if err), 0…]`.
- **Multi-packet reply** (`0x80bf66(cmd, data, len)`): `len` bytes split into 14-byte chunks, each sent as `[cmd, chunk…, checksum]`.
- **Transmit queue** (`0x80d700`): 128 slots of 16 bytes at `*0x80d728`. The BLE task drains it, sending one notification per slot.
- **Deferred commands** (`0x80d1f0`): commands 0x01, 0x08, 0x1E, 0x1F, 0x44, 0x68, 0x77, 0x80, 0x81, 0xC6, 0xC7 and 0xFF aren't run in the GATT callback. They're copied into a 10-slot queue at `0x10615c` and run later from the main loop by `0x80d100`. 0x1F, 0x80 and 0xC7 are queued but do nothing when drained.

Multi-byte fields are **little-endian unless marked BE**. Several stock replies use big-endian 24-bit counters.

### Dispatcher

`0x8184f4` switches on byte 0:

- Commands `0x00`–`0x2C` go through a function-pointer table at `0x81f058`. Its empty slots point to `0x80d1e4`, which sends the error reply.
- Commands `0x2E`–`0x38`, `0x95`–`0x9A` and `0xC0`–`0xC6` use Keil `__ARM_common_switch8` tables.

## Commands Gadgetbridge uses

Gadgetbridge's sync order: phone name, time, user preferences, battery, then settings reads → activity (0x43, days_ago 0–7, so 8 days) → HR log (0x15, 8 days) → stress (0x37) → SpO₂ (V2 0x2A) → sleep (V2 0x27) → HRV (0x39) → temperature (V2 0x25, only on rings that support it).

| Cmd | Name (GB) | Handler | Request | Reply |
| --- | --- | --- | --- | --- |
| 0x01 | SET_DATE_TIME | `0x809d98` (deferred) | `[01, yy, mm, dd, hh, mi, ss, x]`, all **BCD**. Byte 7 isn't a language byte: any value other than 0xFF stores the current time at settings +0x30 (`0x81bd44`) (corrected in the 2026-12-22 audit). The first time set is also stored at device state +0x44 (`0x81c26c`). Time-jump rule (`0x809e02`–`0x809e70`), comparing the RTC with the request: equal → nothing; first set since boot (`0x1041e0`+2 = 0) → set, mark set, rebuild today's totals (`0x81be1c`); same 15-minute slot → set only; forward across slots → advance the RTC to the next 15-minute boundary and run one minute tick there (`0x81aa30`; it writes the activity hour only if that boundary is `hh:00`), then set and rebuild; backward by ≤ 2 s → ignored; otherwise set and rebuild | First an unsolicited `[2F, n]` (PACKET_SIZE, n = `0x80d5c4()` if ≥ 51, else 20), then `[01, 00 01 00 22 00 00 00 00 01 00 30 01 00 10]`, a fixed capability block that Gadgetbridge ignores |
| 0x02 | BUTTON | `0x808b38` | `[02, x]`: only when not charging and the system state at `0x1041e0` is 3 (ready); x = 4 or 5 sets a flag, 6 clears it | `[02]`. The ring also sends `[02, x]` by itself (`0x809bba`) |
| 0x03 | BATTERY | `0x809f10` | `[03]` | `[03, level 0–100, charging 0/1]` |
| 0x04 | PHONE_NAME | `0x809ec8` | `[04, a, b, …]`. Gadgetbridge sends `[04, 02, 0A, 'G', 'B']` | `[04]`. Stores a; if a = 1, keeps byte 3 |
| 0x05 | DISPLAY_PREF | `0x80a43c` | read `[05, 01]`; write `[05, 02, x, y]` | read `[05, 01, 00, 00]`; write echoes `[05, 02, x, y]` and stores nothing. No display on the R02 |
| 0x07 | — | `0x809c62` | `[07, day]` | Two packets of daily summary: BCD date, steps, kcal, distance. Not used by Gadgetbridge |
| 0x08 | POWER_OFF | `0x80a224` / `0x81be60` (deferred) | `[08, 00]` saves and reboots after 2 s; `[08, 01]` saves and powers off | none |
| 0x0A | PREFERENCES | `0x80c6fc` | read `[0A, 01]`; write `[0A, 02, 12h, imperial, gender, age, height_cm, weight_kg, sys, dia, hr_warn]` | read `[0A, 01, 00, units]`; any `b1 ≠ 1` is a write, answered `[0A, 02, 12h, imperial]`. Only the units (b3, `0x81bd20` → `0x81af4c`) and the profile are stored; the 12h flag is only echoed and bytes 8–10 are ignored. The user profile (`0x81bd98(gender, age, height, weight)`) is stored only when **height** (byte 6) ≠ 0 (corrected in the 2026-12-22 audit) |
| 0x15 | SYNC_HEART_RATE | `0x80be64` | `[15, ts u32]`: local-time Unix seconds of the requested day. The reply echoes this ts. A ts of 0 is looked up as day 0 (`0x80be8e`; normally `[15, FF]`). A ts of 0xFFFFFFFF leaves the converted value unset (`0x81c24c` stores nothing), so a stale stack word picks which day's record is read. A ts ≤ 946684800 maps to day 0 | No data: `[15, FF]` (checksum 0x14). Otherwise a header `[15, 00, 18, 05]` (24 packets in all, 5-minute interval), then packets n = 1…23 of `[15, n, 13 bytes]` carrying 292 bytes: `ts u32` then 288 one-byte BPM values, one per 5 minutes from 00:00, 0 = no sample |
| 0x16 | AUTO_HR_PREF | `0x80ba7c` | read `[16, 01]`; write `[16, 02, enable (1 = on), interval_min]` | read `[16, 01, 1 on / 2 off, interval]`; write `[16, 02, enable]`. An interval of 0 or 0xFF is stored as 30 |
| 0x1E | REALTIME_HEART_RATE | `0x80be08` (deferred) | `[1E, 1]` start, `[1E, 2]` stop, `[1E, 3]` keep-alive | Streams HR. It stops after 60 s without a keep-alive; Gadgetbridge sends `[1E, 03]` every 30 packets |
| 0x21 | GOALS | `0x80c186` | read `[21, 01]`; write `[21, 02, steps u24, kcal u24, dist_m u24, sport_min u16, sleep_min u16]` | read `[21, 01, steps, kcal, dist]`; write echoes the request |
| 0x2C | AUTO_SPO2_PREF | `0x80bfd4` | read `[2C, 01]`; write `[2C, 02, en]` | `[2C, 01 or 02, en]` |
| 0x36 | AUTO_STRESS_PREF | `0x80bdb4` | same shape as 0x2C | `[36, op, en]` |
| 0x37 | SYNC_STRESS | `0x80bf36` | `[37, days_ago ≤ 6]` | No record: `[37, FF]`. Otherwise a header `[37, 00, 05, 1E]`, then 53 bytes in 4 packets with sequence 1–4 (`0x818094`). **Every value is made up:** the writer `0x81821c` stores `30 + rand() % 20`, and the reply again replaces anything outside 30–50 with `30 + rand() % 20`. Only which half-hours have a value is real (a value is stored only while worn). See [hr-hrv.md](hr-hrv.md) |
| 0x38 | AUTO_HRV_PREF | `0x80bc50` | same shape as 0x2C | `[38, op, en]` |
| 0x39 | SYNC_HRV | — | — | **No reply at all** in 3.00.06 (3.00.17 answers it; see [../R02_3.00.17_240903/protocol.md](../R02_3.00.17_240903/protocol.md)). The dispatcher returns early on 0x39 (`0x818526`), so Gadgetbridge times out; its own comment expects silence from older firmware (corrected in the 2026-12-22 audit) |
| 0x43 | SYNC_ACTIVITY | `0x81a37c` | `[43, days_ago, ?, first, last, raw]`. Gadgetbridge sends `[43, d, 0F, 00, 5F, 01]` | No data: `[43, FF]`. Otherwise a header `[43, F0, n_records, raw]`, then one packet per hour that has data: `[43, yy, mm, dd (BCD), hour×4, i, n, kcal u16, steps u16, dist_m u16]`. With `raw = 0`, kcal is multiplied by 10. The ring stores **hourly** buckets: index = hour × 4. For today, `last` is capped at the current hour; for past days it's 23 |
| 0x48 | — | `0x81a2d8` | `[48]` | Today's totals: `[48, steps BE24, 0, 0, 0, kcal BE24, dist BE24, u16 BE]`: one u16 at bytes 13–14 (`0x81a9b8`), then the checksum (corrected in the 2026-12-22 audit) |
| 0x50 | FIND_DEVICE | `0x809f4c` | `[50, 55, AA]` | `[50]`, then the LED is blinked for 10 s by a timer (`0x81d40d`). Wrong magic or not connected: `[D0]` |
| 0x69 | MANUAL_HEART_RATE | `0x80a2c8` | `[69, type, action]`. Types: 1 HR, 3 SpO₂, others below; type 6 takes action 1 start, 2 stop, 3 restart, 4 stop | Immediate `[69, type, 0]` = started. Charging: `[69, type, 1]` (2 for type 6). For types other than 6 (type 6 branches away at `0x80a30e` before this check), if the u16 at `0x10428C` or the byte at `0x104291` is 0, it builds `[A1, 01, 01, 00]` and calls the factory routine `0x80c9f8`, which **erases the settings sector and clears the health logs**, then replies `[69, type, 1]`. Those fields are VC30F calibration values in the device-state block (+0x80, +0x85), learned during the factory raw-PPG run that `[A1, 01]`/`[A1, 04]` start, whenever they are zero ([vc30f.md](vc30f.md), "Calibration learner"). They are zero on a ring never calibrated, after `[A1, 01]` or `[C6, 'l']`, or when the device-state block's byte 0 ≠ 2 (the reader `0x810a58` zeroes the RAM copy and the next save persists it). Confirm on the bench ring. Results: see "Manual measurement" |
| 0x6A | — (stop) | `0x80a240` | `[6A, type, u16]` | Below tick 50 it only stops the measurement. From tick 50 it stores the type at state +7 and the u16 at `0x105fac`+18, stops the measurement and replies `[6A, type]`. Gadgetbridge doesn't send 0x6A |
| 0x73 | NOTIFICATION | ring → phone | — | `[73, sub, …]`. Sub 0x01: new HR data; 0x03: new SpO₂; 0x04: new steps; 0x0C: battery `[73, 0C, level, charging]`; 0x12: live activity `[73, 12, steps BE24, kcal BE24, dist BE24]` (`0x809be2`) |
| 0xFF | FACTORY_RESET | `0x80bc28` (deferred) | `[FF, 66, 66]` (Gadgetbridge) or `[FF, 66, 66, 66]` | `0x81be28()`, which resets settings; with the third 0x66 it also clears 0xA8 bytes of state at `*0x80bc4c` |

### Manual measurement results (0x69)

A 500 ms timer (`0x808f51` → `0x808b74`) counts ticks at offset +9 of the measurement state block `0x105fac`.

- **Failure:** after more than 6 ticks, if `0x81247c()` returns 0, the ring sends `[69, type, 1]` and stops. `0x81247c()` returns 1 when the no-contact byte `0x109371` is 0. The PPG sample handler (`0x81e634`) sets that byte on each FIFO batch from the VC30F wear detector (`0x81e58e`); it is also set when the chip ID check fails (`0x8125ea`) or the ring is soft-off (`0x8123e2`). The handler clears it on every batch read as worn (`0x81e6ce`, `0x81e7ca`); `0x812500` also clears it at boot and before the 0x9C power-off. Between measurements it holds the last result.
- **Result:** from tick 51 (≈25 s), once the algorithm state (`0x812410()`) is 2 (done), the ring sends `[69, type, 0, value]`:

| Type | Value sent |
| --- | --- |
| 3 (SpO₂) | `0x812454()`, **raised to 90 if below 90** |
| 8 | **`30 + rand() % 20`**, a random number; the type is unknown |
| 9 | `0x8117d0()`, derived from the HR result (`0x81241c()`) |
| 10 | `0x812434()` |
| 1 and others (HR) | `0x81241c()`. If it is outside 40–220 bpm, the ring sends **`95 + rand() % 4`** instead |
| 2, 5 | Also fills bytes 4–5 through `0x8188c0` / `0x818074`, probably a blood-pressure estimate from HR |

- **Timeout:** the measurement ends at tick 60 (30 s).
- **Type 6** (`0x808d24`) reports `HR + rand() % 3 − 1`, which adds ±1 bpm of random jitter, in 20-tick windows for up to 60 cycles. The value is converted to float by `0x808660`, a Keil runtime helper, and kept at state +0x14.

**Rewrite note:** the stock firmware makes up values (the `rand()` paths above and the SpO₂ floor). The rewrite must report "no reading" instead. Gadgetbridge treats value 0 as no sample.

## Commands Gadgetbridge doesn't use

The rewrite doesn't need these. If it leaves them out, it should give each a "not supported" reply (CLAUDE.md, "QRing-compatible service").

| Cmd | Handler | Behaviour |
| --- | --- | --- |
| 0x06, 0x09, 0x19, 0x1A | — | No-ops, no reply |
| 0x0C | `0x80bb22` | Settings of the scheduled hourly measurement ([hr-hrv.md](hr-hrv.md)). `[0C, 01]` → `[0C, 01, en, start h, start m, end h, end m, interval]` (`0x80d820`); `[0C, 02, en, start h, start m, end h, end m, interval]` → `[0C, status]`, status 1 if the interval isn't a non-zero multiple of 30 (`0x80da20`) |
| 0x0D | `0x80bb16` | `0x80d998()` lists which of the last 7 days have a record of the scheduled hourly measurement, then `0x80a986()` |
| 0x0E | `0x80bb56` | `[0E, 00]` → `0x80da64()` reads the scheduled hourly measurement's records back, then `0x80a986()`; the reply layout isn't decoded |
| 0x10 | `0x80bafc` | If `0x81e2d0()` is set, `0x818b10(0)`; reply `[10]` |
| 0x12 | `0x80c120` | `[12, 1]` → `[12, 1, 2]`; `[12, 2]` → `[12, 2, …]` |
| 0x14 | `0x80bca4` | `[14, ts u32, flag, n]`: a list of timestamped two-value records, ending with `[14, FF FF FF FF FF]`. The values aren't read from any log: they're generated as blood-pressure-like pairs (`rand() % 20 + 110` and `rand() % 20 + 70`, or a fixed 120/70; `0x8121f4`, `0x81223e`) (corrected in the 2026-12-22 audit) |
| 0x18 | `0x80c020` | Read (`p1 = 1`) or write (`p1 = 2, 0x12, 0x22, 0x32`) a stored string, up to 3 × 12 bytes, at `*0x80c11c` |
| 0x2E, 0x32, 0x60, 0x61, 0x75, 0x76, 0x78, 0xC3, 0xC4, 0xC9, 0xF0, 0xF1 | — | Ignored, no reply (dispatcher `0x818518`, `0x818586`). 0xC2 gets the error reply; 0xC1 isn't analysed |
| 0x2D, 0x2F, 0x30, 0x33–0x35, 0x3A | `0x80bd90` | Error reply (0x39 gets no reply; see above). Table `0x81f058` has a 0x2D entry (`0x80c148`, which sets the 0x31 marker), but the table is indexed only up to 0x2C, so it is dead code |
| 0x31 | `0x80bb68` | `[31, 01]`: if device state +0x19 = 0xAC (`0x811b7c`), clears it (`0x819bc0(0)`), saves and runs the factory reset `0x81be28`. Otherwise just replies `[31, 00]`. The only setter of 0xAC is the dead 0x2D entry, and the dump has +0x19 = 0, so on 3.00.06 it only replies |
| 0x44, 0x77 | `0x81a352`, `0x81a194` (deferred) | Not yet analysed |
| 0x46 | `0x81a514` | `[46, u32 BE]` from `0x81aae0()` |
| 0x68 | deferred | No magic bytes. Full factory reset `0x81be28` plus `0x810ac0()` (clears device state +0x44/+0x48) and `0x81c284()` (first-set time), then reboot |
| 0x72 | — | Ignored, no reply (Gadgetbridge's PUSH_MESSAGE) |
| 0x81 | `0x80dbf8` (deferred) | Not yet analysed |
| 0x90–0x9F | `0x80cc04` … | **Factory test.** 0x93 sends two packets, an empty `[93, 0…]` (`0x80c8ac`) then `[93, "3.00.06_240523"]` (string inline at `0x80c8d4`), 0x9E returns `"R02_V3.0"`, 0x98 and 0x9A store a mode (1 or 2) in the device state and 0x99 returns it, 0x9B returns one status byte, 0x97 does nothing and sends no reply (0x97–0x9A read in 3.00.17, 2026-12-24: `0x80cd30`, `0x80cdf6`, `0x80cdc6`, `0x80cdbc`), 0x9C saves and powers off |
| 0xA0 | `0x80c96c` | Factory status: battery %, battery voltage, sensor IDs |
| 0xA1 | `0x80c9f8` | Factory raw-sensor test, with no magic or state check. `[A1, 04]` starts a raw PPG run (mask 0x40) and resets the calibration learner (`0x80ca7c` → `0x81e3b8`). `[A1, 01]` (`0x80ca48`) immediately **erases the settings sector at `0x7A000` and clears the health logs**, zeroes the VC30F calibration values, resets the learner and streams PPG (measurement mask 0x40) every 1 s, so the calibration is relearned during that run |
| 0xB0 | `0x80c25c` | Neither Gadgetbridge nor the QRing app (whose factory commands are 0xC9/0xCA) has a constant for it, so it is likely a factory or test-tool command. `[B0, AA, sub, value]`: **adds** `value` to today's steps, distance, calories or motion count (sub 1–4 → `0x81af30`, `0x81af20`, `0x81af10`, `0x817a60`). These are the same functions the accelerometer path calls, so this is a test injector, not calibration (corrected in the 2026-12-22 audit) |
| 0xBF | `0x80bbf2` | **Debug write to any memory address:** `[BF, addr BE32, len ≤ 8, data…]` |
| 0xC0 | `0x80bbae` | **Debug read from any memory address:** `[C0, addr BE32, len BE32 (0 → 16, at most 512)]`, sent back in 0xC0 chunks |
| 0xC5, 0xC8 | dispatcher | Set flag bytes 3 and 4 of the state at `0x1041e0` |
| 0xC6 | deferred | `[C6, 'l']` → `0x81be28()`, `0x810a4c()` (erases the device-state sector), reboot |

**Security note:** 0xBF and 0xC0 let any connected client read and write all of RAM and read the flash with no authentication. The rewrite must not carry them over. Use SWD on the bench ring instead.

## V2 "big data" channel

**Frame**, in both directions (`0x813324` reassembles requests split across writes):

```text
byte 0      0xBC
byte 1      type
bytes 2-3   payload length (u16)
bytes 4-5   CRC-16/MODBUS of the payload (u16)   (0x8132c0: reflected 0xA001, init 0xFFFF; table at 0x81f184)
bytes 6..   payload
```

- **Bad CRC** → `0x80d6ac(type, 2)` (an error frame).
- **Request queue:** valid requests for types 0x25–0x2B (except 0x29), 0x2F and 0xAB go into a 1 KB queue (`0x8134c0`, routing `0x8133c4`). The main loop serves it from `0x81343c`. In the queue handler, 0xAB and any unlisted type take the default `0x813484`, which zeroes the queue head and tail and so drops everything queued after it.
- **Slot dispatcher** (`0x813754`): every other type, 0x29 included, goes here. Types 1–7 are the firmware update (see [boot-ota.md](boot-ota.md)); 0x31–0x34 are a leftover file transfer that stores nothing: 0x31 starts, 0x32 sends a chunk, which is unpacked with miniLZO and thrown away, 0x33 finishes and 0x34 starts over (`0x810cd8`, `0x810d98`, `0x810c54`, `0x810c9c`; traced 2026-12-25); 0x29 and 0x2B–0x2F take the default (`0x813866`): the slot is cleared with no reply.
- **Replies** are built by `0x80d494(type, payload, len)`.

| Type | Gadgetbridge name | Request payload | Reply payload |
| --- | --- | --- | --- |
| 0x27 | SLEEP | `[days]`. Gadgetbridge sends `FF`; capped at 6 | `[n_days]`, then for each day: `[days_ago, len = 2k + 4, start_min u16, end_min u16, k × (stage, minutes)]`. Stages: 2 light, 3 deep, 4 REM, 5 awake (`0x811ab4`) |
| 0x2A | SPO2 | `[days]`, capped at 2 | For each day that has data: `[days_ago, 48 bytes]`, i.e. 24 hours × (**max, min**) (`0x81a74c`; writer `0x81a79c` raises values below 90 to 90); see [log-formats.md](log-formats.md) |
| 0x28, 0x49 | — | `[days]` | The same as 0x2A |
| 0x25 | TEMPERATURE | — | **No reply.** The R02 has no temperature support |
| 0x26, 0x2B | — | — | Ignored |
| 0x29 | — | — | Routed to the slot dispatcher; no reply. (The queue handler has a flush case for it, but it is unreachable.) |
| 0xEF, 0xF0 and other types ≥ 0x63 | — | — | **No effect from the phone:** the router never queues them and the slot dispatcher's default ignores them (`0x8137d8`). The queue handler's 0xEF case (power off, `0x81be60`) is reached only by the internal low-battery power-off (`0x81c77e` → `0x81bf18`); its 0xF0 (`0x81beec`), 0x47, 0x49 and 0xF1 cases are dead code |
| 0x2C | ALARM | — | No reply: slot-dispatcher default (`0x813866`) |

## Rewrite checklist

The minimum for Gadgetbridge (CLAUDE.md "Minimum set for v1"):

- **Commands Gadgetbridge sends:** 0x01, 0x03, 0x04, 0x05, 0x08, 0x0A, 0x15, 0x16, 0x1E, 0x21, 0x2C, 0x36, 0x37, 0x38, 0x39, 0x3A, 0x43, 0x50, 0x69, 0x72 and 0xFF, plus V2 0x27 and 0x2A. Gadgetbridge sends V2 0x25 only to rings it marks as temperature-capable (R05, R09, R10) and V2 0x2C only to rings with alarm slots (H59), so neither reaches an R02 or R03 (`YawellRingDeviceSupport`, `ColmiR03Coordinator`). 0x05 is sent only when the user changes the wear location or display settings (`onSendConfiguration`). The ring sends 0x02 (button), 0x2F (packet size) and 0x73 by itself. Gadgetbridge doesn't send 0x6A. Stock answers 0x3A with `[BA, EE]` (Gadgetbridge sends it to every ring), ignores 0x72, and doesn't answer 0x39, V2 0x25 or V2 0x2C.
- **V2 types:** 0x27 and 0x2A.
- **Notifications:** `0x73` battery and live activity.
- **Error replies:** for everything else.

Two improvements over stock:

- Implement 0x39 HRV history.
- Never send made-up readings.

## Audit (2026-12-22)

Static only, so every finding stays **inferred**; "checked" means re-read against the code after the notes were written.

Checked against the code and Gadgetbridge (commit 78df276): the V1 packet and checksum, 0x15, 0x43, V2 0x27 framing and the V2 reply chunking (`0x80d494`, at most `min(MTU payload, 0xB6)` per chunk). An independent reviewer audited this file blind, from the plain decompile, the image and Gadgetbridge, then compared its findings with these notes. I re-checked its main disagreements against the code.

Corrected: 0x39 gets no reply (not an error); the 0x0A profile condition is height, not age; 0x48 ends with one u16; 0x01 byte 7 isn't a language byte; the deferred list includes 0xC6; 0x6A replies only after 50 ticks; 0x14 generates its values; V2 0x2A pairs are (max, min); 0xB0 adds to today's totals rather than writing calibration; `0x808660` is a runtime float conversion; the Gadgetbridge command list and sync order.

Second pass (2026-12-23): every row of the reviewer's report was re-checked against the code, not just its main disagreements. That added the 0x01 time-jump rule, the 0x05/0x0A storage details, the 0x31 marker and dead 0x2D setter, 0x68 and 0xA1 having no magic bytes, the 0x93 double packet, the 0x15 timestamp edge cases, the full ignored list, the V2 routing and queue flush, and V2 0x2C/0x3A behaviour.

Added: command 0x69 can run the factory wipe when the device-state calibration bytes are zero. **Confirm on the bench ring before relying on manual measurements with a stock ring that has had its device state reset.**

Re-review (2026-12-23): an independent reviewer re-checked this second pass; each of its disagreements was confirmed against the code (or Gadgetbridge at `78df276`) before the note was changed. Corrected: the 0x01 forward jump runs one minute tick at the next 15-minute boundary (`0x809e46` → `0x81aa30`), not the shutdown flush; 0x6A below tick 50 only stops, and stores type and value only on the tick ≥ 50 path (`0x80a288`–`0x80a294`); 0x15 with ts 0 reads day 0 (`0x80be8e`); 0xC9 and 0xF1 are ignored, 0xC2 gets the error reply (switch `0x8185f0`); V2 0xEF/0xF0 do nothing from the phone (`0x8137b4` → `0x8137d8`); V2 0x25 and 0x2C never reach an R02/R03 from Gadgetbridge; V2 OTA uses types 1–5 and 7 (type 6 dropped at `0x80ba32`). Found while confirming: 0x69 type 6 skips the calibration check, so it never wipes (`0x80a30e`); Gadgetbridge sends 0x05 only on wear-location or display changes.
