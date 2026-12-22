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
   - A peak must also rise more than **1800** counts above a stored reference (`+0x84`) before `0x816b00(amplitude, Δt)` / `0x816c64(amplitude, Δt)` check the timing between successive peaks or valleys. The exact timing limits weren't decoded.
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
- `worn`: from the PPG proximity check (`!0x81247c()`).
- HR, from on-demand measurements.

**States** (byte at `0x1098D4`):

| State | Handler | Meaning |
| --- | --- | --- |
| 0 | `0x819fb0` | Awake: look for sleep onset |
| 1 | inline | Not worn / paused |
| 2, 3, 4 | `0x819eb4` | Asleep |
| 5 | `0x819de4` | Possible wake-up: confirm |

A **rest counter** counts minutes with `c < 2`, up to 1440. While a sleep is being tracked, an HR measurement is requested every 30 minutes of rest (`rest % 30 == 29` → `0x81239c`).

**Onset** (state 0):

- **Candidate minutes:** `c < 32` while worn, and outside the daytime window that starts at 06:01 (`t − 361 <` a limit at `0x81a0e4`).
- **Window length** = **60 min** if `0x81a178(t)` says daytime, otherwise **40 min**.
- **Window broken** if the motion sum exceeds `6 × minutes_so_far`. Every 5 minutes it's also reset if more than 6 of those minutes had motion.
- **At the end of the window:** request an HR check. If HR < 151 (and the check passes), go to state 2. The sleep starts at `t − window + 1`, and the window itself (window − 1 minutes) is recorded as **light** sleep.

**Asleep** (`0x819eb4`):

- A minute with `c < 30` adds 1 minute of stage "to classify" (`0xFF`).
- A minute with `c ≥ 30` either moves to **state 5** (wake check), when the session has lasted at least 90 minutes with a flag set or `c < 90` without it, or ends the session.
- The wake-check limits depend on day or night (`0x81a178`): 10/4 or 5/10 minutes.

**Wake check** (`0x819de4`):

- A minute with `c > 31` adds 1 to the wake count (2 if a flag is set). When the count reaches the limit, the sleep ends.
- Otherwise, quiet minutes record an **awake (5)** segment and return to asleep.

## Sleep staging (`0x81abc4(start, minutes, stage)`)

This builds the session record ([log-formats.md](log-formats.md)): it merges consecutive segments with the same stage, splits segments longer than 255 minutes, and stops at 40 segments.

**Unclassified minutes (`0xFF`)** are resolved every 16 minutes:

```text
score = A / 7 + T[(B / 15) mod 16]
stage = score < 51 ? deep (3) : light (2)
```

- `A` and `B` are running accumulators.
- `T` is a fixed table at `0x81f458`: `80, 51, 51, 51, 33, 80, 51, 48, 10, 48, 51, 80, 51, 51, 31, 80`.
- So the light/deep pattern is mostly set by a **fixed pseudo-random table**, not by physiology.

**Made-up first block:** when a new session starts with a block longer than 55 minutes, it's split into:

1. Light: **45 + rand() % 10** minutes.
2. Deep: the rest.
3. If that rest is longer than 30 minutes, it's split again into deep **22 + rand() % 8** minutes, then light for the remainder.

**REM:** the merger accepts stage 4 (REM), but no code path that creates REM was found. A stock R02 never reports REM.

**Session acceptance:** a session is kept only if it reaches 90 minutes, and it's assigned to the next day if it started after 18:00 (minute 1080).

**Rewrite:**

- Keep the onset and wake logic as a starting point. It's reasonable actigraphy.
- Replace the staging with HR- and HRV-based staging validated against the Polar H10, or report light/deep only where the data supports it, as CLAUDE.md says.
- Never use the random split or the fixed table.
