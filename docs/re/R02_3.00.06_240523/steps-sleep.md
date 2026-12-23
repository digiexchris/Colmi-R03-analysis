# Steps, distance, calories and sleep (stock R02 firmware 3.00.06_240523)

How the stock firmware counts steps, works out distance and calories, and detects and stages sleep. These are Colmi's own algorithms, not vendor libraries. All findings are **inferred** from static analysis.

The accelerometer setup and sample rate (probably about 25 Hz, to be measured) are in [stk8321.md](stk8321.md).

## User profile

Command 0x0A writes gender, age, height and weight. `0x817294(gender, height_cm, weight_kg)` derives the profile at `0x103D64`:

```text
h  = clamp(height, 80, 250)
h' = h < 160 ? h + (160 − h) / 2 : h          (short users get a longer effective height)
w  = clamp(weight, 20, 220)
W% = female (gender 1): w > 50 ? min(200, 101 + (w − 50) · 50 / 15) : 100
     male / other:      w > 65 ? min(200, 101 + (w − 65) · 50 / 20) : 100
```

Gadgetbridge sends gender 0 = male, 1 = female, 2 = other.

## Step detection (`0x816eb0` → `0x81704c`)

**Input:** every accelerometer sample `(ax, ay, az)`.

1. **Magnitude:**

   ```text
   m = sqrt((ax/8)² + (ay/8)² + (az/8)²) · 8
   ```

   The /8 avoids overflow; the code uses double-precision soft-float, with `0x81b5d4` as the square root and `ldexp(…, 3)` to scale back.
2. **Light smoothing:**

   ```text
   m_s = (3 · m_prev + 7 · m) / 10
   ```

3. **3-sample moving average** of `m_s`, kept in a 9-sample history.
4. **Baseline:** a 75-sample running mean of `m_s`.
5. **Profile thresholds:** after the first 125 samples, two values are set from the profile:
   - `stride = h' · 0.38` (byte at `0x109B22`)
   - `k_w = W% · 47 / 100` (byte at `0x109B21`)
6. **Peaks and valleys:** `0x8178ec` finds local maxima and minima of the smoothed signal in the 9-sample window. A step is a peak followed by a valley (state machine 0 → 2 → 1 → 2 …):
   - The peak-to-valley amplitude must exceed **700** counts. At **3000** or more, it also increments a "strong swing" counter, which the activity mode uses.
   - A peak must also rise more than **1800** counts above a stored reference (`+0x84`) before `0x816b00(amplitude, Δt)` / `0x816c64(amplitude, Δt)` check the timing between successive peaks or valleys (decoded in the 2026-12-22 audit):
     - A running amplitude `A = (7·A + 3·a) / 10`. Each swing goes into one of two 4-entry histories, "small" (`a < 0.75·A`) or "large"; the reference `R` is the mean of the two history means.
     - Δt (in samples) below 5 is rejected outright. Otherwise Δt must fall in a window set by `R`: **5–30** samples if `R ≥ 6000`, **6–32** if `R ≥ 4000`, otherwise **7–37**. At about 25 Hz that is roughly 0.2–1.5 s between steps.
     - The swing must also be within `clamp(0.4 × history mean, 2700, 7000)` of its history's mean.
     - Until the run reaches the confirmation threshold, swings below 2000 are rejected. A Δt above the window with no run in progress starts a new run.
     - `0x816c64` also rejects any swing below **400** outright (`0x816c6a`–`0x816c74`), before the timing check. (Found 2026-12-23 while comparing with RY03, whose limit is 880.)
   - With no step for **80 samples**, the detector clears its state (0x15C bytes).
7. **Confirmation** (`0x816a74`): new steps are buffered, and are only added to the total once a run of consecutive steps reaches a threshold (byte at `*0x816afc + 1`). This rejects isolated arm movements. After that, steps are added directly, and distance and calories are recalculated every 20 steps.

## Distance and calories (`0x80b17c`)

Run on each update. The activity mode (byte `0x103D64+5`, set by `0x817278` from the sport type or cadence) picks the formula. `a` = |peak − valley| amplitude of the last step (`0x816fec`).

| Mode | Intensity k (%) | Distance increment | Calorie increment |
| --- | --- | --- | --- |
| Walk (0, 1, 2) | `a > 3750 → 125`; `a < 2550 → 85`; otherwise `a · 100 / 3000` | `k · h' · 38 / 10000` | `k · W% · 47 / 10000` |
| Run (3, 4) | `a > 6750 → 135`; `a < 4000 → 80`; otherwise `a · 100 / 5000` | `k · h' · 40 / 10000` | `k · W% · 55 / 10000` |
| Other | As walk | As walk | 0 |

In plain terms:

- **Stride** = 38 % (walk) or 40 % (run) of the adjusted height, scaled 80–135 % by how hard the step was.
- **Calories per step** scale with weight above 50 kg (women) or 65 kg (men).

The hourly accumulator (`0x80b134`) adds `distance × 100` and `calories × 10` into today's totals:

- Distance is reported in **metres**: total / 100, BE24 in 0x48 and 0x73/0x12.
- The calorie unit isn't confirmed (it's kcal × 1000 if the goal default of 300000 means 300 kcal). **Check against the QRing app's numbers.**

The ring stores activity **hourly** ([log-formats.md](log-formats.md)); command 0x43 reports quarter-hour index = hour × 4.

## Sleep detection (per minute, `0x819d0c`)

**Inputs each minute:**

- `c`: motion count in that minute (accelerometer activity events).
- `t`: minute of day.
- `worn`: `0x81247c()` returns 1 when the no-contact byte `0x109371` is 0. That byte is set by the PPG sample handler (`0x81e634`) on each FIFO batch from the VC30F wear detector (`0x81e58e`), and also when the VC30F chip-ID check fails at measurement start (`0x8125ea`) or a measurement is requested while soft-off (`0x8123e2`). The sample handler clears it on every batch the wear detector reports as worn (`0x81e6ce`, `0x81e7ca`); `0x812500` also clears it at boot (`0x81c94a`) and before the 0x9C power-off. So contact is known only while the PPG runs; between measurements the byte holds the last result. That's why the sleep code requests a PPG check every 30 minutes of rest.
- Inputs arrive through `0x819cbc(event, value)`: event 0 adds `value` to `c` (from `0x817a60`, fed by the accelerometer each batch), 1 adds to a per-minute value at `+0x28` that blocks onset, 2 adds 60 to `c`, 3 adds to the 5-minute counter at `+0x1E`, 4 and 5 set and clear a flag that blocks onset, 6 adds 30 to `c`. Which code posts events 1, 2, 4, 5 and 6 isn't traced yet.
- HR, from on-demand measurements.

**States** (byte at `0x1098D4`):

| State | Handler | Meaning |
| --- | --- | --- |
| 0 | `0x819fb0` | Awake: look for sleep onset |
| 1 | inline | Not worn / paused |
| 2, 3, 4 | `0x819eb4` | Asleep |
| 5 | `0x819de4` | Possible wake-up: confirm |

A **rest counter** (`0x1098EA`) counts consecutive minutes with `c ≤ 1`, up to 1440, and resets on any minute with more motion. While worn, an HR measurement is requested every 30 minutes of rest (`rest % 30 == 29` → `0x81239c`), except in state 1. While there's no skin contact, a no-contact counter rises each minute (to 6) and an HR measurement is requested every minute to re-check contact.

**Onset** (state 0):

- **Candidate minutes:** `c < 32` while worn, with no onset-blocking flag or value set, no 16-minute cooldown after a session ended, and outside the daytime window that starts at 06:01 (`t − 361 <` a limit at `0x81a0e4`).
- **Rest counter ≥ 151:** the ring has been perfectly still for over 2.5 hours, which the firmware treats as **not worn** (state 1). This is a motion-only off-wrist rule alongside the PPG contact flag. The code doesn't say why both exist; the likely reasons are that the contact flag is stale between PPG runs, and that reflective wear detection can be fooled when the ring lies on a surface, while a sleeper moves every 10–30 minutes.
- **Window length** = **60 min** if `0x81a178(t)` says daytime, otherwise **40 min**.
- **Window broken** if, after 5 minutes, the motion sum exceeds `6 × minutes_so_far`. Every 5 minutes it's also reset if the event-3 counter (`+0x1E`) exceeds 6.
- **At the end of the window:** request an HR check (there's no HR threshold; an earlier version of these notes said "HR < 151", which was the rest counter). On the next minute, if the ring is worn and the rest counter is at most `window − 5` (so it hasn't been perfectly still the whole time), go to state 2. The sleep starts at `t − window + 1`, and the window itself (window − 1 minutes) is recorded as **light** sleep. Otherwise it waits once more; if the rest counter then reaches 86, it goes to state 1.

**Asleep** (`0x819eb4`):

- A minute with `c < 30` adds 1 minute of stage "to classify" (`0xFF`).
- A minute with `c ≥ 30` either moves to **state 5** (wake check), when the session has lasted at least 90 minutes with a flag set or `c < 90` without it, or ends the session.
- The wake-check limits depend on day or night (`0x81a178`): by day, wake after 4 active minutes and return to asleep after 10 quiet ones; by night, 10 active and 5 quiet.
- **The session also ends** when the rest counter reaches 151 (not worn), after 900 minutes asleep (with a 16-minute cooldown before a new onset), or after 5 minutes without skin contact; then the trailing still minutes are trimmed off.

**Wake check** (`0x819de4`):

- A minute with `c > 31` adds 1 to the wake count (2 if a flag is set). When the count reaches the limit, the sleep ends.
- Otherwise, quiet minutes record an **awake (5)** segment and return to asleep.

## Sleep staging (`0x81abc4(start, minutes, stage)`)

This builds the session record ([log-formats.md](log-formats.md)): it merges consecutive segments with the same stage, splits segments longer than 255 minutes, and stops at 40 segments.

**Unclassified minutes (`0xFF`)** are resolved every 16 minutes:

```text
score = A / 7 + T[B / 15]
stage = score ≤ 50 ? deep (3) : light (2)
```

- `A` is the motion summed over the 16-minute block. `B` is the minutes since the session started or since the last awake segment.
- `T` is a fixed table at `0x81f458`: **136 entries** (then 8 zero bytes up to the next table), so it covers 34 hours of sleep in 15-minute steps. It isn't indexed modulo 16, as an earlier version of these notes said. It starts `80, 51, 51, 51, 33, 80, 51, 48, 10, 48, 51, 80, 51, 51, 31, 80, …`; the full table is in the Ghidra project.
- Entries of 51 or more always give light sleep. Deep sleep is possible only in slots with entries of 50 or less, and only if the block was still enough. Later slots (from about 25 hours of `B`) are mostly 70 and 90. So the light/deep pattern is set by a **fixed table**, not by physiology.

**Made-up first block:** when a new session starts with a block longer than 55 minutes, it's split into:

1. Light: **45 + rand() % 10** minutes.
2. Deep: the rest.
3. If that rest is longer than 30 minutes, it's split again into deep **22 + rand() % 8** minutes, then light for the remainder.

**REM:** the merger accepts stage 4 (REM), but no code path that creates REM was found. A stock R02 never reports REM.

**Session acceptance:** a session is kept only if it reaches 90 minutes, and it's assigned to the next day if its first segment ends after 18:00 (minute 1080).

**Joining sessions:** when a new segment doesn't continue the current session, it joins that session only if the session is at least 90 minutes long and ended between 01:00 and 18:00 (minutes 60–1080). The gap is then stored as **stage 0** segments, split at 255 minutes. Otherwise a new session starts.

**Gadgetbridge caveat** (checked in Gadgetbridge commit 78df276, `YawellRingPacketHandler.historicalSleep()`): it reads segment minutes, the day length and the day count as Java signed bytes. A 128–255-minute segment reads as negative and is skipped by its `sleepMinutes > 0` test, and because the stage start time isn't advanced for it, **every later stage that night is shifted earlier**. A day record longer than 127 bytes misparses the packet. The stock firmware splits at 255 minutes, so it can produce these. The rewrite should split segments at 127 minutes, which is still valid stock format (owner to decide), and Gadgetbridge should be fixed upstream (a task has been created).

**Rewrite:**

- Keep the onset and wake logic as a starting point. It's reasonable actigraphy.
- Replace the staging with HR- and HRV-based staging validated against the Polar H10, or report light/deep only where the data supports it, as CLAUDE.md says.
- Never use the random split or the fixed table.
- **Tell still-but-awake from asleep.** Stock decides sleep from motion alone (plus a stale contact flag), so lying still while awake is scored as sleep, the most common complaint about these rings. The rewrite should decide onset, wake and stages from measurements: HR falling below the wearer's resting baseline, HRV rising, and breathing-rate regularity from the PPG, with motion as a gate. That needs denser PPG sampling overnight (CLAUDE.md's overnight HRV mode), so its battery cost goes in the battery model. See [firmware-synopsis.md](firmware-synopsis.md), "Possible improvements".

## Audit (2026-12-22)

Static only, so every finding stays **inferred**; "checked" means re-read against the code after the notes were written.

Checked against the code: the profile `0x817294`, distance and calories `0x80b17c` and `0x80a9f4`, the step detector `0x81704c` (700, 1800, 3000, 75, 125, 0.38, 47, 80, 20), the sleep handlers `0x819d0c`, `0x819fb0`, `0x819eb4`, `0x819de4`, the input function `0x819cbc` and staging `0x81abc4`.

Corrected: the sign of the worn check; "HR < 151" at sleep onset (it's the rest counter); the staging table's length and index; the 5-minute reset counter. Added: the step timing limits, the session end conditions, and how sessions join.

Re-review (2026-12-23), confirmed against the code: the `worn` input's no-contact byte is cleared by the sample handler on every batch read as worn (`0x81e6ce`), not only at PPG init, and is stale between measurements.
