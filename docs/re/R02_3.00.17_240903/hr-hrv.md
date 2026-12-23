# Heart rate, HRV and stress (stock R02 firmware 3.00.17_240903)

All findings are **inferred** (static analysis only). Addresses are in 3.00.17; the 3.00.06 equivalents are in [address-map.md](address-map.md). This note covers what changed from 3.00.06. Everything else, including the periodic and manual HR paths, the Vcare HR and SpO₂ libraries and every made-up-value substitution (B-10 to B-14), is the same code and is described in [../R02_3.00.06_240523/hr-hrv.md](../R02_3.00.06_240523/hr-hrv.md).

## HRV (new in 3.00.17)

3.00.06 has no HRV at all: command 0x38 only stored an enable byte (read back only by the 0x38 read reply) and 0x39 got no reply. 3.00.17 measures HRV hourly and serves it on 0x39 ([protocol.md](protocol.md)). HRV is **off by default**: the settings defaults are 0xFF, which `0x812de8` turns into 0 at boot, so only a 0x38 write turns it on.

### When it runs

`0x812e14` is called from the per-minute tick (`0x819898`) at **minute 0 of every hour** (SpO₂ stays at minute 32). It starts a measurement only if all of these hold:

- HRV is enabled (command 0x38 → settings `+0x62`, RAM `0x104366`, read by `0x81bfc8`);
- the time has been set since boot (`0x104252`);
- the ring is **not asleep** (`SLEEP_IsAsleep` ≠ 1), so there is **no HRV during sleep**, when HRV is most useful;
- not charging;
- the day number isn't 0.

It starts the PPG with mask `0x200` and sets the window to 50 s (state `+3`). The 1 s measurement timer `0x812e70` then:

1. From tick 4 on, stops the measurement if there's no skin contact.
2. Stores a value once the tick count reaches 50 (`0x812e90`) **or** the algorithm has a result (state `+2` ≠ 0, read by `0x812a50`).
3. If the result is still 0 at that point, stores **`40 + rand() % 20`**, a made-up value of 40–59.
4. Writes it to the day's HRV record in slot `4 + 4 × (minute / 30)` (`LOG_WriteDayRecord`, flash region at `0x79000`, [log-formats.md](log-formats.md)).

Because it only runs at minute 0, only every other half-hour slot is ever filled; the minute-30 slots stay 0.

### The algorithm

`0x80a50c` runs on **every PPG sample** inside `HR_RunVcareAlgorithm` (`0x80b8f8`), alongside the Vcare HR library, in VC30F work mode 1 (the HR case of the sample handler's switch at `0x81eb74`; the `2` passed at `0x80b9b0` is the algorithm's own mode argument). Window: `clamp(seconds × 25 − 40, 700, 2000)` samples. The hourly run sets 50 s, so 1210 samples; at any other time (periodic, manual and real-time HR) `0x811f6c` returns 0 and the window defaults to 30 s, so 710 samples. Before it counts the window it waits 40 samples (`0x80a582`) and resets its buffers, so a result needs **1250 samples, exactly 50.0 s at 25 Hz**.

**The hourly HRV is very probably always made up.** The hourly timer gives up at tick 50, 50 s after it starts the PPG, and the algorithm needs a full 50.0 s of samples after the PPG starts (it is reset at each fresh PPG start, `0x81eb08` → `0x80a6c8`). With sensor start-up time and FIFO batching, the result can't be ready in time, so the stored value is in practice the `40 + rand() % 20` fallback (inferred; confirm on the bench ring).

**It also runs inside every HR measurement**, with the 710-sample window. Any result goes to state `+2` (`0x80b9c4`, RAM `0x109388+2`), which `0x812a50` reads; that is what **0x69 type 10** reports (`MEAS_TickManualMeasurement` `0x808b5c`, probably the QRing app's manual HRV). In 3.00.06 that byte was only ever cleared, so type 10 always returned 0.

1. **Filter** (`0x80a230`): the raw PPG × 16 (saturating values above `0xFFF0` are masked and flagged), then **3 high-pass stages** in all, each `out = (in − lowpass(in)) × 282/256` with a coefficient of `0x11EB`/32768, the first acting as the DC removal, then 3 low-pass stages with coefficient `0x43C7`/32768.
2. **Beat detection** (`0x80a490`): a zero-crossing detector that takes a peak above 80 between an upward and a downward crossing, and measures the interval in samples.
3. **Interval gate** (`0x80a3e8`): with rate `r`, it drops intervals where `r × iv < 1500 − 8r` or `r × iv > 1500 + 15r`, then also requires 5–37 samples. The caller passes the previous HR as `r`, but `0x80a50c` overwrites it with **80** (`0x80a540`), so the gate never adapts and the effective range is **11–33 samples: 0.44–1.32 s, about 45–136 bpm**. Beats outside that range are dropped, so HRV can't be measured at all above about 136 bpm. The 5–37 test never decides anything.
4. **RR interval** = interval × 40 ms (25 Hz), **plus `raw_ppg % 40`**: 0–39 ms of pseudo-random "dither" taken from the raw sample value. At 25 Hz a beat interval can only be measured to 40 ms, so this fills in sub-sample timing with noise instead of measuring it (for example by interpolating the peak).
5. RR intervals are collected over the window into 100-entry buffers (`0x10ace0`, `0x10ae8c`), but the store (`0x80a636`–`0x80a64c`) has **no bounds check**. With the 11-sample minimum a 1210-sample window allows about 110, so a sustained HR of about 125–136 bpm overruns into the words after the buffer (motion input and status, rewritten on every call, so the damage is small; still a bounds bug).
6. **Too few beats** (fewer than 16 RR intervals): the result is **`100 + 6 × (raw_ppg % 10)`**, i.e. 100–154. It is made up from the raw sample value, and the status is 5.
7. **Otherwise** (`0x80a2e8`, statistics cleared first by `0x80a3c4`), with the first RR dropped:
   - **Pass 1:** mean, then SD with divisor n − 2.
   - **Pass 2:** keep the RRs within mean ± 3 SD, then their mean and SD with divisor (kept − 1). Integer square root `0x80a6a0`.
   - **Halve the SD while it is above 150.**
   - The result, as a byte, goes to state `+2`, with status 2.

**What it measures:** the standard deviation of beat intervals, an **SDNN-like** figure, not RMSSD (which Gadgetbridge and most apps call "HRV"). Over 50 s it mixes short-term variability with slow HR drift. The 40 ms resolution, the dither and the halving loop make the absolute value questionable. A 3-SD filter is a weak artifact filter for PPG intervals with motion. After the halving loop the stored value is never above 150.

**A 0–100 score** is derived from the result by `0x818590`:
- result `x` ≤ 100: score = 100 − x;
- above 40, it also subtracts `x % 8` and 5;
- above 100: score = `x % 10 + x % 8`;
- finally the absolute value is taken (it matters above about 90, where the first formula goes negative).

It is stored in the algorithm's output at `+0x18`, and **nothing reads it**. It looks like an unused stress score.

### What reaches Gadgetbridge

Command 0x39 returns 48 half-hour values per day, with 0 and 0xFF both sent as 0. Gadgetbridge skips 0, so it shows one value per hour. Any value it shows may be made up:

| Case | Value stored |
| --- | --- |
| Algorithm completes with ≥ 16 beats | SDNN-like value |
| Fewer than 16 beats within the window | `100 + 6 × (ppg % 10)`, 100–154 |
| No result by tick 50 (in practice, probably every hourly run) | `40 + rand() % 20`, 40–59 |
| Not worn at tick 4 or later | Nothing (measurement stops) |
| Asleep, charging, time unset | Nothing (not started) |

So a ring that can't find enough clean beats reports a plausible-looking HRV either way. This is improvement I-26's "no result" problem: the rewrite should store an explicit "no result" (0) instead.

## Stress

Still random. `0x81875c` stops from tick 4 without skin contact, and at **tick 40** (was 20) stores `30 + rand() % 20`. The PPG now runs 40 s for a value it never reads, so B-26 costs twice the energy. The sender still replaces stored values outside 30–50 with new random ones.

## Unchanged

- **Periodic HR:** the auto-HR interval, the Vcare HR library, and the range substitutions with random values (B-10).
- **Manual HR** (0x69) uses the same measurement code, but the handler was rewritten without the calibration wipe (B-03, [protocol.md](protocol.md)). Type 10 now reports the HRV algorithm's result (above).
- **The Vcare HR library** is the same code. (An earlier version of this note called `0x814420` a new envelope tracker; 3.00.06 calls the same code at `0x80926c` → `0x813f28`, which Ghidra had left inside `0x813efc`.)
- **SpO₂:** floored at 90 %, and made up from HR when the library has no result (B-12).
- **Command 0x14:** random blood-pressure pairs (B-13). Blood-pressure estimates add random noise (B-29).
- **`rand()` calls:** the image has the same 38 as 3.00.06, plus the HRV fallback.
