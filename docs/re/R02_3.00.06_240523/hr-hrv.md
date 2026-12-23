# Heart rate, SpO₂, stress and HRV (stock R02 firmware 3.00.06_240523)

How the stock firmware schedules PPG measurements, turns sensor output into the numbers Gadgetbridge shows, and stores them. The PPG pipeline and Vcare's libraries are in [vc30f.md](vc30f.md).

All findings are **inferred** from static analysis. The `rand()` findings are plain in the code, but confirm them on a live ring: repeated readings at rest should show the jitter.

## Summary

The stock firmware's health numbers are partly **made up**:

| Metric | What the stock firmware reports |
| --- | --- |
| Periodic HR | The Vcare HR library's result, with implausible values **replaced by random numbers** (see below) |
| Manual HR (0x69) | Library result; a failed reading becomes **95–98 bpm** |
| Real-time HR (0x1E) | Library result, unmodified; 0 until the algorithm reports done |
| SpO₂ | Vcare SpO₂ library result, **raised to 90 %** if lower; if the library has no result, **made up from HR (94–99 %)** |
| Stress (periodic) | **`30 + rand() % 20`.** The PPG runs for 20 s, but the value comes from no measurement at all |
| Stress / "type 9" (manual) | **base (30/40/50 by HR bracket) + `rand() % 10`** |
| HRV | Only a setting (0x38). There's no HRV history (0x39 gets no reply) and no HRV calculation was found |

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
| 0x04 | Scheduled hourly measurement for commands 0x0C–0x0E, `0x80da7c` (see below) | `0x80daf8` | ≤21 s |
| 0x80 | Periodic SpO₂, `0x81a6f8`, when enabled (`0x81b8d4`) | `0x81bf28` | ≤35 s |
| 0x02 | Sleep HR check, `0x81239c`, every 30 min of rest during sleep detection | `0x8123f8` | — |
| 0x01 / 0x20 | Manual HR / SpO₂ (command 0x69) | `0x808b74` (500 ms) | ≤30 s |
| 0x100 | Real-time HR (command 0x1E) | `*0x80be5c` (1 s) | Until stop or 60 s without a keep-alive |
| 0x01 | Workout/sport mode, `0x812828(sport)` | `*0x8128f4` (1 s) | Until stopped |

Periodic measurements are skipped while the sleep detector is in an asleep state (`0x81a974() == 1`). The sleep detector runs its own HR checks instead.

The **auto-HR interval** is set by command 0x16 (minutes, default 30). The HR log has 5-minute slots, so the interval has to be a multiple of 5.

## Periodic HR (`0x81bf60`, 1 s ticks)

1. **Ticks 0–3:** settle.
2. **Ticks 4–35:** abort if not worn (`0x81247c()` returns 0). `0x81247c()` returns 1 when the no-contact byte `0x109371` is 0. That byte is set by the PPG sample handler (`0x81e634`) on each FIFO batch from the VC30F wear detector (`0x81e58e`), and also when the VC30F chip-ID check fails at measurement start (`0x8125ea`) or a measurement is requested while soft-off (`0x8123e2`). The sample handler clears it on every batch the wear detector reports as worn (`0x81e6ce`, `0x81e7ca`); `0x812500` also clears it at boot (`0x81c94a`) and before the 0x9C power-off. So contact is known only while the PPG runs; between measurements the byte holds the last result.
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
- **Real-time** (0x1E, timer `0x812518`) sends `0x81241c()` as is. The ±1 bpm jitter (`0x808d24`, `HR + rand() % 3 − 1`) is used only for 0x69 type 6 (corrected in the 2026-12-23 re-review).
- **Failure:** after more than 6 ticks with no contact, the ring sends an error.

## SpO₂

**Algorithm:** Vcare's `spo2_vc30f_int_FV003`. It's given (IR, red) sample pairs from the 3-slot PPG mode at 25 Hz and returns a float percentage, or −1.0 when there's no result ([vc30f.md](vc30f.md)).

**Reading the value** (`0x812454`):

- If there's no library result, `0x8117f8` sets SpO₂ from the current HR: **98 % if HR ≤ 69, 97 % below 90, 96 % below 120, 95 % below 150, otherwise 94 %, plus `rand() % 2`**.
- It also calls the hook `0x81a898(minute, value)`, which is empty in this build.
- **Storage** (corrected 2026-12-23; an earlier version said no code stores SpO₂): when a periodic or manual SpO₂ measurement (mask 0x80 or 0x20) ends with a result, `0x81a79c` raises it to 90 if lower and keeps the current hour's maximum (+4) and minimum (+5) in RAM at `0x109398` (+0 day, +2 hour), then sends `[73, 03]`. At `hh:00` the minute tick (`0x8193d8`) calls `0x81a7e0`, which writes that (max, min) pair at offset `4 + 2 × hour` of the day's record in the SpO₂ region (`0x81c1dc`, descriptor `0x81f408`) and clears the RAM entry (`0x81219c` also calls it). The reader `0x81a814` overlays the pending hour. Periodic SpO₂ starts at minute 32 of each hour (`0x8193cc` → `0x81a6f8`) when enabled.

**Manual SpO₂ (0x69 type 3):** values below 90 are reported as 90.

## Stress

- **Periodic** (`0x81821c`):
  - The PPG is switched on for about 20 s, and after tick 14 a measurement without contact is aborted.
  - The stored value is **`30 + rand() % 20`**, set at tick 20. Ticks 4–14 stop the run if there's no contact. The PPG runs in mode 4 for 20 s, but no result is ever read from it. `0x81821c` is the only writer of the stress region (descriptor `0x81f44c`; its other users are clear `0x818084`, send `0x818094` and lookup `0x818160`/`0x81819c`).
  - **So stock stress is entirely synthetic.** The only real information is which half-hours have a value at all: one is stored only while the ring was worn.
  - **When sent** (0x37, `0x818094`): the payload starts `{0, 5, 30}` (30 = slot minutes), then one byte per slot. 0 or 0xFF become 0; any stored value outside 30–50 is **replaced again with a random value from 30 up**. So even a real stress value wouldn't survive to Gadgetbridge.
  - It goes into today's stress record at slot `minute / 30` (offset `4 + 4 × slot`).
- **Manual "type 9"** (`0x8117d0(HR)`): base 30 if HR < 70, 50 if 90 ≤ HR < 120, otherwise 40, plus `rand() % 10`.
- **Gadgetbridge's ranges** (from its coordinator): 1–29 relaxed, 30–59 normal, 60–79 medium, 80–99 high. The stock values always land in "normal".

**Rewrite:** derive stress from HRV (for example a baseline-normalised RMSSD score), or report it as unsupported. CLAUDE.md already lists stress as "Later".

## HRV

- Command 0x38 only stores an enable bit.
- Command 0x39 (history) gets no reply at all (corrected in the 2026-12-22 audit).
- No RR-interval extraction, RMSSD or SDNN code was found outside the closed Vcare HR library. If the library computes HRV internally, nothing outside it reads the result.

**Rewrite:** CLAUDE.md's plan stands: RMSSD over clean beat intervals, longer windows overnight, served on 0x39 in Gadgetbridge's format (`YawellRingPacketHandler.historicalHRV`). The sample rate and the oscillator trim ([vc30f.md](vc30f.md)) set the timing accuracy:

- At 25 Hz, beat times are quantised to 40 ms. RMSSD needs a higher PPG rate (100 Hz or more) with interpolation.
- The VC30F's 100 Hz mode (mode 3) exists.

## Scheduled measurement for commands 0x0C–0x0E (not used by Gadgetbridge)

Found 2026-12-23 while checking every `rand()` call. Probably the QRing app's scheduled blood-pressure feature (inferred from its window-and-interval settings and the separate log; nothing names it).

- **Settings** at settings block +0xC0 (`0x104354`): +0 enabled, +1 interval (min), +2 start and +4 end as u16 minutes of the day (the window may wrap past midnight). Defaults, set when the bytes are 0xFF (`0x80d9e4`, at boot from `0x80c55c`): off, 60 min, 00:00–23:00; atc1441's dump holds exactly these. Command `[0C, 02, en, start h, start m, end h, end m, interval]` sets them (`0x80da20`); the interval must be a non-zero multiple of 30, otherwise the reply status is 1.
- **Start** (`0x80da7c`, from the per-minute function at `0x8193c0`): when enabled, the system-state byte `0x1041E0`+2 is non-zero, the sleep detector isn't in an asleep state, the ring isn't charging, the time is set, the minute of the day is a multiple of the interval and inside the window. It starts the PPG with mask 0x04, the same mask stress uses.
- **Timer** (`0x80daf8`, 1 s): ticks 4–14 stop the measurement if there's no skin contact; ticks 15–20 store the HR (`0x81241c()`) as soon as it is non-zero; after tick 20 without one it stores **`70 + rand() % 5`**, a made-up 70–74.
- **Storage** (`0x80d7dc`): a 4-byte entry (value, then three zero bytes) at offset 4 + 4 × hour in the day's record of the region at `0x76000` (descriptor `0x81f414`), then a `0x0C` event to the app layer (`0x809be2(2)`). Commands 0x0D (`0x80d998`, lists the days of the last 7 that have a record) and `[0E, 00]` (`0x80da64`) read it back ([protocol.md](protocol.md)).

**Rewrite:** Gadgetbridge doesn't use it. If it's kept for the QRing app, store real values only.

## Blood pressure (not used by Gadgetbridge)

Manual types 2 and 5 also fill two extra bytes through `0x8188c0(HR, &sys, &dia)` / `0x818074`. That's a blood-pressure estimate from HR only, with random noise added (`0x817f3c` uses `rand() % 3`, `% 5` and `% 21`), not analysed further. **Don't carry it over.**

## Later stock firmware (R02 3.00.17)

Colmi's R02 3.00.17_240903 is now analysed in its own folder: [../R02_3.00.17_240903/hr-hrv.md](../R02_3.00.17_240903/hr-hrv.md). In short (addresses in 3.00.17, inferred):

- **HRV is added**: an hourly measurement at `hh:00` (not while asleep, `0x812e14`), an SDNN-like value from Colmi's own beat detector inside the HR sample path (`0x80a50c`), stored per half-hour slot and served on 0x39. When the algorithm has no result, it stores **`40 + rand() % 20`** (`0x812eb8`); with too few beats the algorithm itself returns a made-up 100–154. (Corrected 2026-12-23: an earlier version of this section said "half-hourly"; only the `hh:00` slots are measured.)
- **Stress is still random** (`0x81875c`), now after 40 s of PPG instead of 20 s.
- 3.00.17 has the same 38 `rand()` calls as 3.00.06 plus the HRV fallback.

## Audit (2026-12-22)

Static only, so every finding stays **inferred**; "checked" means re-read against the code after the notes were written.

Checked against the code: periodic HR `0x81bf60` (every constant and branch, including the retry flag at `0x109470` and the previous HR at `0x109471`), manual measurement `0x808b74`, the SpO₂ estimate `0x8117f8`, stress `0x8117d0` and `0x81821c`. All agree with these notes.

Clarified: `0x81247c` returns 1 when the ring has skin contact (Ghidra name changed from `MEAS_CheckMeasurementFailed` to `MEAS_HasSkinContact`).

Re-review (2026-12-23), each finding confirmed against the code: real-time HR (0x1E, `0x812518`) is sent unmodified, the ±1 jitter is 0x69 type 6 only (`0x808f5a`); SpO₂ from HR is 94–99 % (`0x811802`–`0x811834`, base plus `rand() % 2`); SpO₂ is stored (`0x81a79c`, `0x81a7e0`); the no-contact byte is cleared on every batch read as worn (`0x81e6ce`, `0x81e7ca`).
