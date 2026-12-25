# Stock firmware synopsis (RY03 3.00.28_250401)

A summary of Colmi's firmware for the **Realtek-based R03** ("RY03"), version 3.00.28 (1 April 2025), how its health code compares with the RF03-based R02 firmware, its bugs, and what it means for this project. It is written for the project owner and future maintainers. All findings are **inferred** (static analysis only). [../firmware-versions.md](../firmware-versions.md) compares every analysed version side by side.

## What it is

- **Different hardware.** Hardware string `RY03_V3.0`. A **Realtek RTL8762E** (Cortex-M0+, identified 2026-12-24 from its ROM symbol table, which names every ROM call the application makes; [memory-map.md](memory-map.md)), not the BlueX RF03. A different PPG sensor: the **Tianyihexin (TYHX) HX3918** at I²C `0x44`, ID `0x27`, identified from TYHX's own driver (no public datasheet), not the Vcare VC30F ([sensors.md](sensors.md)). The accelerometer driver sets up the R02's SC7A20 and STK8321, an ST LIS2DW12 (ID `0x44`) and an unidentified part (ID `0x28`, read from a chip at I²C `0x20`); it also names IDs `0x33`, `0x15` and `0x48`, and contains an SPI LIS3DH driver. The HR library is probably TYHX's.
- **Same application, ported.** The Colmi application code is the R02's, recompiled for the new chip: the protocol dispatcher, the step detector, the sleep state machine, the battery table, the `rand()` substitutions and most constants match the R02's, function by function. What differs is the BLE stack and SDK (Realtek's), the PPG driver and HR library, sleep staging, and a few health rules.
- **This project's firmware can't run on it.** The rewrite targets the BlueX RF03 and its SDK. A RY03 ring would need a port to the RTL8762E, whose SDK Realtek distributes only to registered developers, so owners should check the version string first ([../firmware-versions.md](../firmware-versions.md)).

## How the health code compares with the R02

| Area | RY03 3.00.28 | R02 3.00.17 |
| --- | --- | --- |
| HR algorithm | A block-based vendor library (PPG plus accelerometer `>> 1`) that also returns HRV and stress | Vcare per-sample library (accelerometer `>> 5`), HR only |
| Periodic HR substitutes | `40 + r % 10` (< 40), `95 + r % 10` (high, awake, still), `90 + r % 10` (> 99 asleep) | The same three plus `65 + r % 10`, a re-measure outside 60–120, and a sensor reset after 3 equal readings |
| HRV | Library value, **hourly at minute 0, including sleep**; clamped to 20–180, then `27 + r % 10` with no result and `30 + r % 20` outside 30–50, so only 30–50 can be real | Colmi's own beat detector, hourly while awake; `40 + r % 20` with no result, `100 + 6 × (ppg % 10)` with < 16 beats |
| Stress | Library value **every 30 minutes, including sleep**, with `+ r % 6` noise on every value; `20 + r % 30` with no result, `30 + r % 20` outside 20–65 | Always `30 + r % 20` |
| SpO₂ | Library value; < 91 → `93 + r % 4`, no result → `93 + r % 7` | Library value; no result → from HR (94–99 %); < 90 → 90 |
| Steps | Same algorithm; minimum swings 2200 and 880 | 2000 and 400 |
| Sleep detection | Same motion-based state machine and constants | — |
| Sleep staging | **Random** (targets of < 40 % deep and < 20 % REM, random durations); no table | Fixed table plus motion; REM by a sequence rule |
| Wear detection | PPG chip, between and during measurements, with hysteresis | VC30F, only while the PPG runs |
| Battery | R02 3.00.06's table; 1 %/min smoothing; ~97 %/h charging ramp | Retuned table; learned ADC offset; 1 % per 40 s ramp |
| Charger | The same charger and settings as 3.00.17; every power-off puts it in shipping mode | Shipping mode only on command `[9C, 9C]` |

Which routine is HRV and which is stress follows the protocol (0x39 and 0x37), as Gadgetbridge shows them; an earlier version of these notes had the two the other way round (corrected 2026-12-23, [hr-hrv.md](hr-hrv.md), "Schedule").

Details: [hr-hrv.md](hr-hrv.md), [steps-sleep.md](steps-sleep.md), [sensors.md](sensors.md), [power.md](power.md).

## Architecture

- **Boot:** Realtek boot code (not in the OTA file) starts the image at `0x824400`; the SDK's `SystemInit` (`0x824664`) sets some peripheral registers, sets up RW data (`ram_init`), then calls a function pointer. `main` (`0x824988`) sets up Bluetooth and the services and starts the tasks, as in the SDK's `ble_peripheral` sample ([memory-map.md](memory-map.md)).
- **Vendor code:** Realtek SDK 1.4.1 (Bluetooth library, drivers, start-up), miniLZO 2.09, which is GPL-2.0, and two separate PPG libraries, one for heart rate, HRV and stress and one for SpO₂ ([memory-map.md](memory-map.md), "Code from other vendors").
- **Services:** besides the two QRing services and the battery service there is a **WeChat sport service**, UUID `0xFEE7` ([protocol.md](protocol.md)).
- **Protocol:** the R02's V1 16-byte commands and V2 `0xBC` frames ([protocol.md](protocol.md)). Real-time HR (0x1E) is missing; there are new commands 0xCD and 0xCE (debug memory and I²C access) and 0xFE (writes a made-up night), and V2 IDs for workouts, sleep summaries and hourly activity.
- **Scheduler:** a one-minute tick runs the battery monitor, the measurement starters and the sleep step ([power.md](power.md)).
- **Storage:** separate flash regions per data type, with 128–512-byte daily records, plus workout records ([memory-map.md](memory-map.md)).
- **BLE link:** the R02's scheme, with fast settings for transfers and 100–125 ms with latency 4 when idle; advertises every 1000 ms ([power.md](power.md)).
- **OTA:** Colmi's own V2 OTA into a staging area at `0x84D000`; the application doesn't verify the image ([memory-map.md](memory-map.md)). The image's Realtek header has no public key and isn't marked encrypted, so stock updates are very probably unsigned (found 2026-12-25).

## Bug status

The IDs are from the 3.00.06 and 3.00.17 synopses. "Not checked" means the RY03 code for it wasn't read.

| ID | Status in RY03 3.00.28 | Detail |
| --- | --- | --- |
| B-01 | Not checked | Destructive commands (FF, A1) are present |
| B-02 | **Present, wider** | There's no 0xBF write, but three unauthenticated debug commands remain: 0xC0 and 0xCD read memory, and 0xCE reads or writes any I²C device |
| B-03 | Not seen | The 0x69 path that was read has no wipe |
| B-04 | **Mostly fixed** | The declared OTA length is limited so the image (at most `0x25000` bytes after the wrapper) ends where the staging area `0x84D000`–`0x871FFF` does, but the last chunk's length isn't checked against that limit. The rewrite must bound every write, not just the declared length |
| B-05 | Present | The application never checks the wrapper's byte sum |
| B-06 | **Fixed for HRV and stress** | Their records are 256 bytes, so all 48 half-hour slots (`+4` to `+195`) fit |
| B-07, B-08 | Not checked | — |
| B-09, B-26 | **Partly fixed** | The PPG result is used: stress can be a real library value (20–65, with 0–5 of noise added); with no result it is `20 + rand() % 30` |
| B-10, B-11, B-12 | Present | Fewer periodic-HR substitutes; the SpO₂ substitutes differ |
| B-13 | **Fixed** | 0x14 gets no reply; nothing returns its random blood-pressure pairs |
| B-14 | Partly | Manual type 8 (stress) uses the stress value when 20–65 and type 10 (HRV) the HRV value when 30–50, else random; BP (type 9) is still invented, and any type still 0 becomes `95 + rand() % 4` |
| B-15 | **Worse** | Sleep stages are random draws |
| B-16 | **Fixed** | 0x39 answered; V2 0x25 and 0x2C get a status reply |
| B-17 | Changed | 0x3A gets no reply at all: it is queued, and the deferred runner builds a reply but never sends it |
| B-22 | Present | Gaps are filled with 255-minute stage-0 segments, which Gadgetbridge misreads |
| B-23 | **Fixed** | Wear is tracked between measurements |
| B-24 | Present | Sleep is decided by motion alone |
| B-28 | Not present | No `70 + rand() % 5` substitute exists among RY03's `rand()` callers |
| B-29 | Present | BP from a settings value, SpO₂ and `rand()` |
| B-30 | Present | Time-based charging level, different rate |
| B-31 | Present, changed | Different HRV fallbacks: `27 + rand() % 10` with no result, `30 + rand() % 20` outside 30–50 |
| B-32 | **Partly fixed** | HRV is measured while asleep too, but still only at minute 0, so the odd half-hour slots stay empty |
| Others | Not checked | — |

### New in RY03

| ID | Area | Issue | Effect |
| --- | --- | --- | --- |
| B-34 | Protocol | 0x1E (real-time HR) gets the error reply | Gadgetbridge's real-time HR doesn't work on a RY03 ring |
| B-35 | Stress | `STRESS_SetResult` adds `rand() % 6` to every non-zero stress value, including real ones | Even real stress readings carry 0–5 of noise |
| B-36 | Sleep | Stages are random draws against fixed targets (< 40 % deep, < 20 % REM) | The stage split means nothing; any sleep score built on it is invented |
| B-37 | Sleep | Command `[FE, lo, hi]` writes a made-up night through the normal writer | Any BLE client can replace real sleep data with invented data |
| B-38 | SpO₂ | Readings below 91 % become 93–96 %, and a failed measurement becomes 93–99 % | Low readings, the ones that matter, are never reported |
| B-39 | OTA | Type 4 skips the hardware-string check; the byte sum is never checked by the application | A wrong or corrupted image is accepted for staging |
| B-41 | Protocol | 0xCE's length byte isn't checked against its 10-byte copy or the 12-byte buffer it reads into | A malformed command can overrun the stack and crash the ring |
| B-42 | Protocol | 0x0E, 0x72, 0x7A and 0xC7 are queued for the deferred runner, which has no branch for them | They get no reply and do nothing |

## Improvements for the rewrite

RY03 adds no new ideas to the list in [../R02_3.00.06_240523/firmware-synopsis.md](../R02_3.00.06_240523/firmware-synopsis.md) (I-01 to I-33), but it supports some of them:

- **I-06 (wear detection between measurements):** RY03 does it with the PPG chip's own wear-detect mode, thresholds 800/1000 and a 5-step hysteresis. That's evidence the approach works in a ring; the VC30F/VC31B equivalent needs checking.
- **I-03 and I-04 (real HRV and stress):** RY03 shows a vendor library returning both from one PPG block. Our own RMSSD-based approach stays the plan; nothing here is copied.
- **I-01 and I-26 ("no result"):** RY03 invents values in even more places (stress noise, SpO₂ floor), which strengthens the case for one "no result" convention.
- **I-29 (back up the stock ring over BLE):** RY03 keeps 0xC0, so a stock RY03 can be read out over BLE too.

## Open unknowns

- The HX3918's datasheet (not public); the vendor HR library's internals.
- The RTL8762E package, its boot code and what it checks before installing an update. Realtek's SDK guide says the boot code checks images with SHA-256 and stops with an error if the only copy fails; which bytes the hash covers is unknown ([memory-map.md](memory-map.md)). Whether SWD (P1_0 and P1_1) is disabled by fuse on the ring is also unknown.
- Reply layouts of the V1 commands (only the dispatcher and the health paths were read).
- Record layouts in flash beyond what the V2 senders show; where the settings block lives.
- Low-power modes, and the marking on the charger IC (its registers match the MPS MP2662).
- What V2 0x43 does, and what reads the sleep code's HR values at `+0x42` and `0x2084BD`.
- Which of the HR library's two extra output fields it means as HRV (the protocol's labels are used here).
