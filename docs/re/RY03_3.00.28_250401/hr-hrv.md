# Heart rate, HRV, stress, SpO₂ and blood pressure (RY03 3.00.28)

All findings are **inferred** (static analysis). Addresses are in the RY03 image. The R02 rules quoted for comparison are from [../R02_3.00.06_240523/hr-hrv.md](../R02_3.00.06_240523/hr-hrv.md) and [../R02_3.00.17_240903/hr-hrv.md](../R02_3.00.17_240903/hr-hrv.md).

**In one line:** RY03 has a different, block-based HR library that also returns HRV and stress, so its HRV and stress *can* be real (corrected 2026-12-23: which routine is which follows the protocol, see Schedule), but every measurement still has `rand()` fallbacks that store made-up values when the library gives no result or a result outside a "plausible" band.

## The HR library

`PPG_ProcessBlock` (`0x830ebc`) runs on each FIFO block:

1. `PPG_ReadBlock` (`0x832852`) reads the FIFO and applies the in-measurement wear check ([sensors.md](sensors.md)).
2. The accelerometer samples are halved (`>> 1`) and fed with the PPG block to `HRLIB_FeedBlock` (`0x83d184`), then `HRLIB_GetResult` (`0x83cf10`) fills a 0x28-byte result: state at `+0` (2 = valid), **HR at `+8`**, and two further values at `+0x20` and `+0x24`. `+0x20` feeds the routine the protocol serves as **HRV** and `+0x24` the routine it serves as **stress** (below); which field the library itself means as HRV wasn't analysed.
3. If the state is 2 and HR is 40–220: the measurement state becomes "done"; if bit `0x100` is in the request mask, `HRV_SetResult` (`0x830618`) gets `+0x20`; if bit `0x200` is set, `STRESS_SetResult` (`0x830464`) gets `+0x24`.
4. If the debug stream is on, every sample is also sent as an 11-byte packet `0xC5` (raw PPG, accelerometer, HR).

The R02's Vcare library is fed one sample at a time with the accelerometer shifted `>> 5` and returns HR only; its HRV (3.00.17) is Colmi's own beat detector. **So RY03's HR, HRV and stress come from a different vendor algorithm**, probably TYHX's own library for the HX3918 PPG chip, which TYHX ships for HR, HRV, SpO₂ and blood pressure ([sensors.md](sensors.md)). SpO₂ comes from a second library with its own state (`0x83d948`–`0x83ead8`, found 2026-12-24). The internals of neither were analysed.

## Schedule

`SCHED_MinuteTick` (`0x825134`) runs once a minute. When the time has been set and the device state is 3 (normal):

| Measurement | When | Starter |
| --- | --- | --- |
| Periodic HR | Every interval × 60 s (interval from settings) | `0x830088` |
| SpO₂ | Minute 32 of each hour | `0x82fdf0` |
| HRV | Minute 0 of every hour, asleep or awake | `0x8306ba` |
| Stress | **Every 30 minutes, asleep or awake** | `0x830514` |

**Which routine is which** (corrected 2026-12-23; an earlier version had the two the other way round). The labels follow the protocol, which is what Gadgetbridge shows:

| | HRV | Stress |
| --- | --- | --- |
| Setting | Bit 3 of settings byte `0x208701` (getter `0x8256b4`), written only by the **0x38** handler (`0x828b72`, Gadgetbridge's HRV setting) | Bit 2 (getter `0x8255d0`), written only by the **0x36** handler (`0x828388`, Gadgetbridge's stress setting) |
| History | **0x39** (`0x828af8` → `0x8305d2`) reads region `0x87C000` | **0x37** (`0x828bc4` → `0x83041e`) reads region `0x87B000` |
| Store | `HRV_Store` (`0x830598`), notification `0x2B` | `STRESS_Store` (`0x8303e8`), notification `0x2C` |
| Request bit, library field | `0x100`, `+0x20` | `0x200`, `+0x24` |
| Manual 0x69 type | 10 (as on the R02, where type 10 is HRV) | 8 (as on the R02, where type 8 is stress) |

Everything in the firmware is consistent with this. Note that the request bits are crossed against the R02 (3.00.17 measures HRV with bit `0x200`), and the stored bands (HRV 30–50, stress 20–65) look the wrong way round for those names; whether Colmi crossed the library's two output fields can't be told without analysing the library.

Every starter needs its setting on, the ring not "not worn" (`0x82d660` ≠ 1, the sleep code's not-worn state after 151 still minutes, [steps-sleep.md](steps-sleep.md)) and not charging (`0x8267de` bit 0). The HR (`0x830088`) and SpO₂ (`0x82fdf0`) starters also check RAM `0x208862` and device state 3; only the HRV (`0x8306ba`) and stress (`0x830514`) starters also require the time to be set (day ≠ 0, `0x82613a`). None of them checks for sleep, so HRV and stress are measured overnight too. R02 3.00.17 measures HRV hourly at minute 0 and **never while asleep**.

## Periodic HR (`HR_PeriodicTick` `0x82ffec`, 1 s ticks)

1. Ticks 0–3: settle.
2. **Ticks 4–14:** stop if the no-contact byte is set (R02: ticks 4–35).
3. From tick 15: wait until the library reports done (state 2) or tick 50.
4. Read HR (`0x8312ee`: the result if done, otherwise the last value), then:
   1. HR < 40 → **`40 + rand() % 10`**.
   2. Awake (`0x82d660` = 0), HR > 120, fewer than 30 recent steps (`0x82d47e`) and activity state ≠ 2 → **`95 + rand() % 10`**.
   3. Asleep and HR > 99 → **`90 + rand() % 10`**.
5. Store with `HR_StorePeriodic` (`0x82ff4c`) in the day's HR record ([memory-map.md](memory-map.md)), if storing is enabled.

Compared with the R02, RY03 drops three rules: the one-time **re-measure** when HR is outside 60–120, the **`65 + rand() % 10`** substitute when HR < 60 after a stored value > 70, and the **sensor reset** after three identical readings. The other three substitutes are the same.

## Stress (`STRESS_Tick` `0x830490`, request bit `0x200`, served on 0x37)

- Ticks 4–14: stop on no contact.
- No library result by tick 50 → **`20 + rand() % 30`**.
- A stored value below 20 or above 65 → **`30 + rand() % 20`**. The test is on the stored value, which already carries the noise below, so a library value of 15–19 can pass.
- `STRESS_SetResult` (`0x830464`) **adds `rand() % 6`** to any non-zero value, so a real result also carries 0–5 of noise, and the fallbacks end up at 20–54 and 30–54.
- `STRESS_Store` (`0x8303e8`) writes it in the half-hour slot (`4 + minutes / 30`, through `0x827382`) of the day's record in region `0x87B000`.

On the R02 (3.00.06 and 3.00.17) stress is always `30 + rand() % 20`, and the PPG result is never read. RY03's stress can be a real library value, with noise added.

## HRV (`HRV_Tick` `0x83063a`, request bit `0x100`, served on 0x39)

- No library result by tick 50 → **`27 + rand() % 10`**.
- A result below 30 or above 50 → **`30 + rand() % 20`**.
- `HRV_SetResult` (`0x830618`) clamps the library value to 20–180 first; `HRV_Store` (`0x830598`) stores it in the day's record in region `0x87C000` ([memory-map.md](memory-map.md)).

So an RY03 HRV value **can be real when the library's value is 30–50**; anything else is replaced. R02 3.00.17: SDNN-like value from Colmi's beat detector; **`40 + rand() % 20`** with no result (very probably every hourly run) and **`100 + 6 × (ppg % 10)`** with fewer than 16 beats.

## SpO₂ (`SPO2_Tick` `0x82fd8c`, request bit `0x80`)

- Ticks 3–14: stop on no contact.
- No result after tick 64 → **`93 + rand() % 7`**.
- `SPO2_SetResult` (`0x82fd1c`): a result below 91 → **`93 + rand() % 4`**; above 100 → 100.
- `SPO2_StoreMinMax` (`0x82fd4e`) keeps the hour's maximum and minimum ([memory-map.md](memory-map.md)).

The R02 (3.00.06 and 3.00.17) makes SpO₂ up from HR when the library gives nothing (94–99 %: a base by HR bracket plus `rand() % 2`) and raises readings below 90 to 90. RY03 never reports below 91: it replaces any reading under 91 with 93–96.

## Manual measurements (0x69, `MEAS_ManualResult` `0x8278ca`)

| Type | Reported value | Stops with mask |
| --- | --- | --- |
| 3 (SpO₂) | The value as stored (the R02 reports below 90 as 90) | `0x20` |
| 8 (stress) | The stress routine's stored value (with its noise) if 20–65, else **`30 + rand() % 20`** (R02: always random) | `0x200` |
| 9 (BP) | `BP_Estimate` (`0x830750`), below | `0x400` |
| 10 (HRV) | The HRV routine's value (`0x830632`) if 30–50, else **`30 + rand() % 20`**; also `30 + rand() % 20` when there is still no value after tick 100 | `0x100` |
| Others (HR) | HR if 40–220, else **`95 + rand() % 4`** | `0x01` |

For every type except 10, a value that is still 0 after the per-type step becomes **`95 + rand() % 4`**, so a failed SpO₂ (type 3) reports 95–98 and a stress or BP path that gives 0 does too.

`MEAS_ManualHrTick` (`0x827b0a`) is the 0x69 HR timer. If there is no skin contact after tick 6 (within the first 20 ticks) it sends a reply with status 2 carrying the last HR, jittered, and stops. Otherwise it replies after tick 20, and stops after 60 replies. Every reply carries **HR + `rand() % 3` − 1**, the same ±1 jitter as the R02's 0x69 path. Real-time HR (0x1E) isn't implemented ([protocol.md](protocol.md)).

## Blood pressure

`BP_Estimate` (`0x830750`, manual type 9) computes **(settings value at `0x208794 + 0x1E` − 20) + 40 if SpO₂ ≤ 93 + `rand() % 10`**, with SpO₂ clamped to at least 93 first. The SpO₂ term is computed on the first call and latched (state byte `0x20bd0c`), so later calls reuse the first SpO₂ until `0x8307b6` clears it. The settings field at `+0x1E` isn't identified (`0x208794` is a settings block; command 0x3B writes `+8`). `0x83033a` and `0x830216` hold the same constants as the R02's blood-pressure code (the step table at `0x83f6f8`: 20, 30, 40, 50, 60, −10, 5, 15, 20, 25, 30). **No blood-pressure value is measured.** Commands 0x0C and 0x0D have handlers, as on the R02 where 0x0C–0x0E drive a scheduled hourly measurement; 0x0E is queued for the deferred runner but the runner has no branch for it, so it is dropped ([protocol.md](protocol.md)).

## Rewrite implications

Nothing here changes the plan in CLAUDE.md: real HR, HRV and stress from beat intervals, and "no result" instead of made-up values (I-01, I-26). If the owner's rings are RY03, the PPG chip and library are different, so none of the R02's VC30F work applies to them.
