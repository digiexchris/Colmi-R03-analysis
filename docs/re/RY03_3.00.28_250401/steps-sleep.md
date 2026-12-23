# Steps and sleep (RY03 3.00.28)

All findings are **inferred** (static analysis). Addresses are in the RY03 image. The R02 descriptions these are compared with are in [../R02_3.00.06_240523/steps-sleep.md](../R02_3.00.06_240523/steps-sleep.md) and [../R02_3.00.17_240903/steps-sleep.md](../R02_3.00.17_240903/steps-sleep.md).

## Steps

The step detector is **the R02's algorithm**, matched function by function on its integer constants: the same smoothing, the same peak/valley state machine, the timing windows (**5–30**, **6–32** and **7–37** samples), the 2700–7000 clamp on the swing tolerance and the `6000`/`4000` reference thresholds. Three parameters differ (corrected 2026-12-23; an earlier version listed two):

| Check | RY03 | R02 (3.00.06 and 3.00.17) |
| --- | --- | --- |
| Swing tolerance (`0x838e40`–`0x838e56`) | **0.5 × mean** (a shift right by 1), clamped 2700–7000 | 0.4 × mean (× 4 / 10; `0x816bd0` in 3.00.06, `0x8170ca` in 3.00.17), same clamp |
| Minimum swing before a run is confirmed (`0x838d74`, literal `0x838ec8`) | **2200** | 2000 |
| Minimum swing in the valley check (`0x838ecc`, `cmp #0x370`) | **880** | 400 (`0x816c64`) |

RY03 also makes one extra call in the step path when a flag at `+7` of the detector state is set (not analysed). Distance and calories weren't compared.

The **shake gesture** (`GESTURE_DetectWristMotion`, `0x8395c0`) matches the R02's by its constants (not read in full).

Hourly activity is saved by `ACT_SaveHour` (`0x82d2ba`) at the top of each hour, as 12-byte entries in a per-day record ([memory-map.md](memory-map.md)).

## Sleep detection

`SLEEP_MinuteStep` (`0x82d3ee`) runs every minute and drives `SLEEP_StateMachine` (`0x839f4c`):

| State | Meaning | Handler |
| --- | --- | --- |
| 0 | Awake | `0x83a2b0` |
| 1 | Not worn (after **151** still minutes, as on the R02) | inline |
| 2–4 | Asleep | `0x83a138` |
| 5 | Wake check | `0x83a024` |

The night is saved when `0x839edc()` returns 2. The state machine's constants match the R02's (**151, 599, 899, 1440, 52, 90, 86**), so onset and wake are decided **from motion, as on the R02** (bug B-24: lying still while awake counts as sleep).

One addition (`0x83a1fe`–`0x83a230`): after **180 minutes** asleep it collects 4 HR values (from `0x8312ee`) that are at most 40 or at least 80, sums them, and stores **their average** (the sum shifted right by 2) at `+0x42` of the sleep state and **the average + 10** at RAM `0x2084BD`. What reads them wasn't found.

## Sleep staging: random

The R02 stages light and deep from a fixed 136-entry table plus the block's motion (3.00.06), and adds REM by a fixed sequence rule (3.00.17). **RY03 has no table. It stages by random draws:**

- `SLEEP_PickNextStage` (`0x83a6e4`, with `0x83a56c`) picks each new stage from the previous one and two targets, **deep under 40 %** and **REM under 20 %** of the night so far, and flips the choice when `rand() & 3 == 0`.
- `SLEEP_RandomDuration` (`0x838c08(lo, hi)`) gives each segment a bell-shaped random length: lo 9, hi 59 minutes (39 if the night is shorter than 180 minutes), with 20 added beyond the 30th and 35th segments. REM segments are halved.
- `SLEEP_AppendSegment` (`0x83a790`) merges and appends segments, and fills gaps with **255-minute pieces of stage 0**. So Gadgetbridge's signed-byte bug (B-22) applies here too.
- `SLEEP_SaveSummary` (`0x82d314`) writes a 100-byte summary for the night ([memory-map.md](memory-map.md)); V2 0x27 sends the segments in the R02 format ([protocol.md](protocol.md)).

**So RY03's light/deep/REM split carries no information about the night** beyond its start, end and length. Only the onset and wake times come from motion.

## Command 0xFE: a made-up night

`SLEEP_GenerateFakeNight` (`0x839d5c`, command `[FE, lo, hi]`) writes a whole night that never happened:

- Length up to 900 minutes; start `(1200 + rand() % 360) % 1440` (20:00 to 01:59).
- For each segment, `r = rand() % 100`: under 60 light `30 + rand() % 90` minutes; under 80 deep `15 + rand() % 30`; under 92 REM `10 + rand() % 20`; under 98 awake `5 + rand() % 20`; otherwise stage 0 `30 + rand() % 30`.
- At most 40 segments, saved with `SLEEP_SaveSummary`.

It's probably a factory or demo command. The R02 has no 0xFE. Any BLE client can call it, and it saves through the same writer as a real night, so it can replace real sleep data (which day's slot it takes wasn't traced). The rewrite must not have it.
