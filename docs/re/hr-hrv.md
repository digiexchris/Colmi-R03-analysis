# Heart rate, SpO₂, stress and HRV (stock R02 firmware 3.00.06_240523)

How the stock firmware schedules PPG measurements, turns sensor output into the numbers Gadgetbridge shows, and stores them. The PPG pipeline and Vcare's libraries are in [vc30f.md](vc30f.md).

All findings are **inferred** from static analysis. The `rand()` findings are plain in the code, but confirm them on a live ring: repeated readings at rest should show the jitter.

## Summary

The stock firmware's health numbers are partly **made up**:

| Metric | What the stock firmware reports |
| --- | --- |
| Periodic HR | The Vcare HR library's result, with implausible values **replaced by random numbers** (see below) |
| Manual HR (0x69) | Library result; a failed reading becomes **95–98 bpm** |
| Real-time HR (0x1E) | Library result **±1 bpm random jitter** |
| SpO₂ | Vcare SpO₂ library result, **raised to 90 %** if lower; if the library has no result, **made up from HR (94–98 %)** |
| Stress (periodic) | **`30 + rand() % 20`.** The PPG runs for 20 s, but the value comes from no measurement at all |
| Stress / "type 9" (manual) | **base (30/40/50 by HR bracket) + `rand() % 10`** |
| HRV | Only a setting (0x38). There's no HRV history (0x39 isn't supported) and no HRV calculation was found |

**For the rewrite:**

- The "match or beat the stock firmware" target in CLAUDE.md is easy for stress and HRV, and partly meaningless for HR. Compare against the Polar H10, not the stock ring.
- When a measurement fails, store and report **0, meaning no value**, never a substitute.
- **Health-accuracy test plan:** a stock ring's HR log will show these artefacts, such as clusters of 95–104 at night. Count them as stock-firmware errors, not reference data.

## Measurement scheduler

Each measurement type starts the PPG through `0x812560(mask)`, stops it through `0x812610(mask)`, and runs a 1 s software timer (`0x818a94`). Nothing starts while charging (`0x80d044`).

| Mask | Started by | Timer callback | Duration |
| --- | --- | --- | --- |
| 0x10 | Periodic HR, `0x812320`, when auto-HR is enabled (`0x81ba14`) and the interval slot is due | `0x81bf60` | 4–50 s |
| 0x04 | Periodic stress, `0x8181c8`, when enabled (`0x81ba34`) | `0x81821c` | ≈20 s |
| 0x80 | Periodic SpO₂, `0x81a6f8`, when enabled (`0x81b8d4`) | `0x81bf28` | ≤35 s |
| 0x02 | Sleep HR check, `0x81239c`, every 30 min of rest during sleep detection | `0x8123f8` | — |
| 0x01 / 0x20 | Manual HR / SpO₂ (command 0x69) | `0x808b74` (500 ms) | ≤30 s |
| 0x100 | Real-time HR (command 0x1E) | `*0x80be5c` (1 s) | Until stop or 60 s without a keep-alive |
| 0x01 | Workout/sport mode, `0x812828(sport)` | `*0x8128f4` (1 s) | Until stopped |

Periodic measurements are skipped while the sleep detector is in an asleep state (`0x81a974() == 1`). The sleep detector runs its own HR checks instead.

The **auto-HR interval** is set by command 0x16 (minutes, default 30). The HR log has 5-minute slots, so the interval has to be a multiple of 5.

## Periodic HR (`0x81bf60`, 1 s ticks)

1. **Ticks 0–3:** settle.
2. **Ticks 4–35:** abort if not worn (`0x81247c()`).
3. **From tick 36:** wait until the algorithm reports done (`0x812410() == 2`), up to tick 50.
4. Read HR from `0x81241c()`, then apply, in order:
   1. If HR is outside 60–120 and this is the first attempt: **restart the measurement once** (retry flag).
   2. If HR < 60 and the previous stored HR was > 70: **HR = 65 + rand() % 10**.
   3. If HR < 40: **HR = 40 + rand() % 10**.
   4. Otherwise, if awake: HR > 120 with fewer than 30 recent steps (`0x81a8b8()`) and activity state ≠ 2: **HR = 95 + rand() % 10**.
   5. Otherwise, if asleep: HR > 99: **HR = 90 + rand() % 10**.
   6. If the same value comes three times in a row, call `0x81e8ec()` (sensor reset).
5. Store `0x812138(timestamp, HR)` in today's HR record, slot = minute of day / 5 ([log-formats.md](log-formats.md)).

**Rewrite:**

- Use the measurement window and retry logic.
- Drop steps 4.2 to 4.5.
- Store 0 when there's no valid reading.
- Use plausibility limits for rejection only (for example 30–220 bpm).

## Manual HR (0x69) and real-time HR (0x1E)

See "Manual measurement results" in [protocol.md](protocol.md):

- **Done:** at tick 51 (≈25 s), once the algorithm reports done.
- **Valid range:** 40–220 bpm. Anything else is replaced with `95 + rand() % 4`.
- **Real-time:** `0x808d24` sends `HR + rand() % 3 − 1`.
- **Failure:** after more than 6 ticks with no contact, the ring sends an error.

## SpO₂

**Algorithm:** Vcare's `spo2_vc30f_int_FV003`. It's given (IR, red) sample pairs from the 3-slot PPG mode at 25 Hz and returns a float percentage, or −1.0 when there's no result ([vc30f.md](vc30f.md)).

**Reading the value** (`0x812454`):

- If there's no library result, `0x8117f8` sets SpO₂ from the current HR: **98 % if HR ≤ 69, 97 % below 90, 96 % below 120, 95 % below 150, otherwise 94 %, plus `rand() % 2`**.
- It also calls the hourly store hook `0x81a898(minute, value)`, which is **empty in this build**. No code path was found that writes SpO₂ records into `0x75000`, so V2 type 0x2A probably returns only empty or old data on 3.00.06. **Confirm with a Gadgetbridge sync.**

**Manual SpO₂ (0x69 type 3):** values below 90 are reported as 90.

## Stress

- **Periodic** (`0x81821c`):
  - The PPG is switched on for about 20 s, and after tick 14 a measurement without contact is aborted.
  - The stored value is **`30 + rand() % 20`**.
  - It goes into today's stress record at slot `minute / 30` (offset `4 + 4 × slot`).
- **Manual "type 9"** (`0x8117d0(HR)`): base 30 if HR < 70, 50 if 90 ≤ HR < 120, otherwise 40, plus `rand() % 10`.
- **Gadgetbridge's ranges** (from its coordinator): 1–29 relaxed, 30–59 normal, 60–79 medium, 80–99 high. The stock values always land in "normal".

**Rewrite:** derive stress from HRV (for example a baseline-normalised RMSSD score), or report it as unsupported. CLAUDE.md already lists stress as "Later".

## HRV

- Command 0x38 only stores an enable bit.
- Command 0x39 (history) is answered with the error reply.
- No RR-interval extraction, RMSSD or SDNN code was found outside the closed Vcare HR library. If the library computes HRV internally, nothing outside it reads the result.

**Rewrite:** CLAUDE.md's plan stands: RMSSD over clean beat intervals, longer windows overnight, served on 0x39 in Gadgetbridge's format (`YawellRingPacketHandler.historicalHRV`). The sample rate and the oscillator trim ([vc30f.md](vc30f.md)) set the timing accuracy:

- At 25 Hz, beat times are quantised to 40 ms. RMSSD needs a higher PPG rate (100 Hz or more) with interpolation.
- The VC30F's 100 Hz mode (mode 3) exists.

## Blood pressure (not used by Gadgetbridge)

Manual types 2 and 5 also fill two extra bytes through `0x8188c0(HR, &sys, &dia)` / `0x818074`. That's a blood-pressure estimate from HR only, not analysed further. **Don't carry it over.**
