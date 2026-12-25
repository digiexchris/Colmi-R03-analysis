# Stock firmware versions

How the analysed Colmi firmware versions differ, with the focus on the health algorithms and the rest of the code that isn't tied to the chip. Each version's own notes are in its folder; this page compares them. All findings are **inferred** (static analysis only).

## Two hardware lines

Colmi ships two unrelated boards under the same ring names:

| Line | Hardware string | SoC | PPG sensor | Images |
| --- | --- | --- | --- | --- |
| **RF03** (the project's target) | `R02_V3.0` | BlueX RF03, Cortex-M0, BLE stack in ROM | Vcare VC30F (VC31B register map), I²C `0x33` | R02 3.00.06, R02 3.00.17 (newest known) |
| **Realtek** | `RY03_V3.0` (R03), `RY02_V3.0` (R02) | Realtek RTL8762E (Cortex-M0+; identified from its ROM symbol table) | TYHX HX3918 (I²C `0x44`, ID `0x27`; from TYHX's driver, no public datasheet) | RY03 3.00.28 (newest known for R03s), RY02 3.00.33 (not analysed) |

**The two RF03 images drive identical hardware.** A hardware audit of R02 3.00.06 against 3.00.17 (2026-12-23) found the same GPIO pins (I²C SCL 2 and SDA 15, VC30F INT 17, charger INT 22, accelerometer INT 23), the same IIC0 bus at 400 kHz, the same device addresses and register maps, and the same VC30F set-up; only tuning and features differ ([R02_3.00.17_240903/README.md](R02_3.00.17_240903/README.md), "Hardware audit"; pin map in [R02_3.00.06_240523/memory-map.md](R02_3.00.06_240523/memory-map.md), "Board wiring").

**Vendor code in each line** (2026-12-24): the RF03 image contains BlueX SDK3 code, Vcare's PPG library and miniLZO's decompressor; the Realtek image contains Realtek SDK 1.4.1, two PPG libraries (heart rate and SpO₂) and miniLZO 2.09. Both were compiled with Keil. The decompiled code keeps vendor and application code apart ([ghidra/decompiled/](ghidra/decompiled/README.md)).

**How to tell a ring apart:** its firmware version string, shown by QRing or Gadgetbridge. `R02_3.00.x` or `R03_…` means RF03; `RY03_…` or `RY02_…` means Realtek. Current R03s may be either. The BLE name doesn't help: RY03 rings advertise with the same `R03_` prefix (string at `0x82a0a8` in RY03 3.00.28), so Gadgetbridge treats both as a Colmi R03. The project's firmware runs only on the RF03 line.

The OTA files differ too:

- **RF03:** a 0x100-byte header `{0x12345678, CRC-32, length}`, then the application linked at `0x803000`.
- **Realtek:** a 0x50-byte Colmi wrapper `{0x81BDC3E5, length, length, byte sum, version string, hardware string at +0x30}`, then a Realtek image linked at `0x824000`.

## Analysed versions

| Version | Date | Folder | Depth |
| --- | --- | --- | --- |
| R02 3.00.06_240523 | 23 May 2024 | [R02_3.00.06_240523/](R02_3.00.06_240523/README.md) | Full analysis, audited twice |
| R02 3.00.17_240903 | 3 Sep 2024 | [R02_3.00.17_240903/](R02_3.00.17_240903/README.md) | Differences from 3.00.06, function by function |
| RY03 3.00.28_250401 | 1 Apr 2025 | [RY03_3.00.28_250401/](RY03_3.00.28_250401/README.md) | Health, sensor, protocol, storage, battery and OTA paths; compared with R02 3.00.17 |

Also known, not analysed: R02 1.00.05 (2021, hardware `R02_V1.0`), R01 1.00.01, and RY02 3.00.33 (January 2025), all in atc1441's `OTA_firmwares`.

## The application is shared

RY03 runs **the same Colmi application as the R02**, recompiled for the Realtek chip. These match, constant for constant except where noted, in all three versions:

- the V1 command dispatcher's structure and the V2 `0xBC` framing (RY03 adds 0xCD, 0xCE and 0xFE, gives 0x1E the error reply, sends nothing for 0x3A and drops 0x0E, 0x72, 0x7A and 0xC7);
- the step detector (apart from three parameters, below);
- the sleep state machine (151, 599, 899, 1440, 52, 90, 86);
- the shake gesture;
- the blood-pressure helpers;
- most `rand()` substitutions;
- the battery table (RY03 uses 3.00.06's).

What differs is the chip layer (BLE stack, SDK, flash, ADC), the PPG driver and its HR library, sleep staging, and a few health rules.

## Health algorithms

`r` is `rand()`. "Made up" means a value stored or sent with no measurement behind it.

### Heart rate

| | R02 3.00.06 | R02 3.00.17 | RY03 3.00.28 |
| --- | --- | --- | --- |
| Library | Vcare, per sample, accelerometer `>> 5` | Same | Different vendor library, per FIFO block, accelerometer `>> 1`; also returns HRV and stress |
| Contact window | Ticks 4–35 | 4–35 | 4–14 |
| Re-measure when outside 60–120 | Once | Once | No |
| `65 + r % 10` when < 60 after > 70 | Yes | Yes | No |
| `40 + r % 10` when < 40 | Yes | Yes | Yes |
| `95 + r % 10` when > 120, awake, still | Yes | Yes | Yes |
| `90 + r % 10` when > 99 asleep | Yes | Yes | Yes |
| Sensor reset after 3 equal readings | Yes | Yes | No |
| Manual (0x69) outside 40–220 | `95 + r % 4` | Same | Same |
| 0x69 HR jitter | `HR + r % 3 − 1` | Same | Same |
| Real-time (0x1E) | Supported | Supported | **Error reply** (Gadgetbridge's real-time HR fails) |

### HRV

| | R02 3.00.06 | R02 3.00.17 | RY03 3.00.28 |
| --- | --- | --- | --- |
| Measured | No (0x39 gets no reply) | Off by default; when on, hourly at minute 0, **awake only**, about 50 s, which is very probably too short for a result, so the stored value is in practice the fallback | **Hourly at minute 0, asleep too** |
| Algorithm | — | Colmi's beat detector at 25 Hz, SDNN-like, `ppg % 40` ms dither | Vendor library value, clamped to 20–180 |
| No result | — | `40 + r % 20` | `27 + r % 10` |
| Too few beats / out of range | — | `100 + 6 × (ppg % 10)` with < 16 beats | `30 + r % 20` outside 30–50 |
| Noise on real values | — | Up to 40 ms per beat (dither) | None |

Which RY03 routine is HRV and which is stress follows the protocol (0x39 and 0x37); an earlier version of this table had the two the other way round (corrected 2026-12-23, [RY03_3.00.28_250401/hr-hrv.md](RY03_3.00.28_250401/hr-hrv.md)).

### Stress

| | R02 3.00.06 | R02 3.00.17 | RY03 3.00.28 |
| --- | --- | --- | --- |
| PPG run | 20 s, result discarded | 40 s, result discarded | **Every 30 min, asleep too**, until the library reports, up to tick 50 |
| Stored value | **Always `30 + r % 20`** | **Always `30 + r % 20`** | **Library value `+ r % 6` if 20–65** (tested after the noise); `20 + r % 30` with no result; `30 + r % 20` otherwise |

### SpO₂

| | R02 3.00.06 | R02 3.00.17 | RY03 3.00.28 |
| --- | --- | --- | --- |
| No result | From HR: 94–99 % (base by HR bracket `+ r % 2`) | Same | `93 + r % 7` |
| Low readings | Below 90 → 90 | Same | **Below 91 → `93 + r % 4`** |
| Hourly store | Max and min | Same | Same |

### Blood pressure

None of them measures blood pressure. The R02's estimate is a fixed base by HR bracket plus random noise. RY03's is a settings value, plus 40 if SpO₂ ≤ 93, plus `r % 10`. The R02's command 0x14 returns random pairs; RY03 doesn't answer 0x14. Whether the hardware could support a real estimate is discussed in improvement I-27 ([R02_3.00.06_240523/firmware-synopsis.md](R02_3.00.06_240523/firmware-synopsis.md)).

### Steps

| | R02 3.00.06 | R02 3.00.17 | RY03 3.00.28 |
| --- | --- | --- | --- |
| Algorithm | Peak/valley with timing windows 5–30 / 6–32 / 7–37 samples | Same | Same |
| Swing tolerance (clamped 2700–7000) | 0.4 × mean | 0.4 × mean | **0.5 × mean** |
| Minimum swing before a run is confirmed | 2000 | 2000 | **2200** |
| Minimum swing in the valley check | 400 | 400 | **880** |

RY03 needs larger movements to count a step.

### Sleep

| | R02 3.00.06 | R02 3.00.17 | RY03 3.00.28 |
| --- | --- | --- | --- |
| Onset and wake | Motion only (same state machine and constants in all three) | Same | Same |
| Light/deep | Fixed 136-entry table plus 16-minute motion (`A / 7`) | New 144-entry table, motion weighs more (`A / 4`) | **Random:** stage from targets (< 40 % deep) and `rand() & 3` |
| REM | Never | By a fixed sequence rule (deep → light → REM) | **Random:** target < 20 %, halved durations |
| Made-up first block | Light `45 + r % 10`, deep `22 + r % 8` | Same | Every segment's length is random: 9–59 min at first, longer later in the night, REM halved |
| Segments ≥ 128 min (Gadgetbridge bug B-22) | Possible | Possible | Gaps filled with 255-minute stage-0 pieces |
| Fake-night command | — | — | **0xFE** writes a random night |

### Wear detection

- **R02:** the VC30F wear detector reports contact only while the PPG runs, so the flag is stale between measurements (B-23).
- **RY03:** the PPG chip runs a wear-detect mode between measurements, worn above 1000 and off below 800 with a 5-step counter, and checks the signal level (100,000–400,000) during measurements.

### Battery

| | R02 3.00.06 | R02 3.00.17 | RY03 3.00.28 |
| --- | --- | --- | --- |
| Curve (100 % … 0 %) | 4050 … 3250 mV | **4080 … 3150 mV**, retuned | 4050 … 3250 mV (3.00.06's) |
| ADC correction | — | Learned offset (expects 4.5 V on the charger) | Fixed conversion, or the SDK's calibrated one |
| Charging level | +1 % per 40 s | Same; "done" no longer jumps to 100 % | +~1.6 % per minute (~97 %/h) |
| Charger | Registers match the MPS MP2662; 24 mA charge, 10 mA termination | Same chip; 16 mA, 3 mA; `[9C, 9C]` = shipping mode | Same chip and settings as 3.00.17; every power-off uses shipping mode |
| Discharging level | Only falls | Same | 1 %/min toward the curve; rises only from ≤ 29 % to a curve ≥ 61 % |

At start-up RY03 keeps the stored level if the measured one is within ±20 of it, and otherwise takes the measured one; the R02's start-up rule wasn't compared. The full curves are in [R02_3.00.17_240903/power.md](R02_3.00.17_240903/power.md) and [RY03_3.00.28_250401/power.md](RY03_3.00.28_250401/power.md).

### BLE connection settings

All three ask the phone for the same kinds of setting ([R02](R02_3.00.17_240903/power.md), [RY03](RY03_3.00.28_250401/power.md)):

| | R02 (both versions) | RY03 3.00.28 |
| --- | --- | --- |
| At the start | 25–50 ms, latency 0, for 10 s, about 5 s after connecting | The same setting, for 10 s after bonding |
| Idle | 100–125 ms, latency 4 | Same |
| Transfers | Usually 12.5–15 ms | Same, with three fallbacks if the phone refuses |
| Slowest | — | 250–312.5 ms, latency 5 |
| Supervision timeout | 6 s | 5 s |
| Advertising interval | Not traced | 1000 ms |

## Protocol differences that matter to Gadgetbridge

| Command | R02 3.00.06 | R02 3.00.17 | RY03 3.00.28 |
| --- | --- | --- | --- |
| 0x1E real-time HR | Yes | Yes | **Error reply** |
| 0x39 HRV history | No reply | Answered | Answered |
| 0x3A temperature preference | Error reply | Error reply | **No reply** (a reply is built but never sent) |
| V2 0x25, 0x2C | No reply | No reply | Empty status (Gadgetbridge doesn't send them to R02/R03 models) |
| Debug commands | 0xBF write, 0xC0 read | Same | No 0xBF; 0xC0 and 0xCD read memory, 0xCE reaches any I²C device |
| 0xFE fake night | — | — | Present |

## OTA

| | RF03 (3.00.06, 3.00.17) | RY03 3.00.28 |
| --- | --- | --- |
| Path | QRing V2 (types 1–5 and 7); the BlueX `bxotas` service is compiled in but never started | QRing V2 (IDs 1–7) |
| Staging | Flash `0x4C000`, 128 KB; the declared size is checked | Flash `0x84D000`; the declared length is limited to the area, but the last chunk isn't checked against it |
| Image check in the app | None (bootloader checks CRC-32) | Magic, hardware string for type 1; byte sum never checked |
| Installer | Bootloader at flash `0x0000`, CRC-32 check before copying | Realtek boot code, not in the OTA file. Its checks on the ring are unknown; the image header carries a SHA-256 but no signing key |

## What this means for the project

- **Target:** the rewrite is for the RF03 line. A RY03 ring can't run it, and nothing in its OTA path accepts an RF03 image.
- **Health parity:** "as good as stock" means little for HRV, stress, SpO₂ lows and sleep stages, because all three versions invent those values in some cases. The parity tests should use HR and steps (against a Polar H10 and step counts), as the open question in CLAUDE.md suggests.
- **Gadgetbridge:** the rewrite should implement 0x1E, 0x39 and a proper reply to 0x3A (3.00.17 and RY03 answer 0x39; neither answers 0x3A properly, and RY03 errors on 0x1E), and keep the R02's V1/V2 formats, which all three versions share.
