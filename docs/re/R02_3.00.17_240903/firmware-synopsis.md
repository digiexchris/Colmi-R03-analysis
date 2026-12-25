# Stock firmware synopsis (R02 3.00.17_240903)

A summary of how Colmi's R02 firmware 3.00.17 (3 September 2024) differs from 3.00.06, which bugs it fixed and which it kept, and what that means for the rewrite. It is written for the project owner and future maintainers. **3.00.17 is the same firmware as 3.00.06 with a handful of changes**, so read this alongside [../R02_3.00.06_240523/firmware-synopsis.md](../R02_3.00.06_240523/firmware-synopsis.md), which describes the architecture. All findings are **inferred** (static analysis only). [../firmware-versions.md](../firmware-versions.md) compares every analysed version, including the Realtek RY03 line.

## What it is

- **Hardware and build:** the same RF03 hardware and the same toolchain.
  - The OTA file is 118,688 bytes, 1,172 more than 3.00.06's, with hardware string `R02_V3.0`.
  - 1253 of 3.00.06's 1272 functions were matched in 3.00.17. 1174 pairs have identical masked fingerprints (914 of them matched on a unique fingerprint), and 57 have real code changes. 36 functions are listed as new, but several of those are artefacts of how Ghidra split functions in the two projects ([address-map.md](address-map.md)).
- **How much is vendor code** (counted 2026-12-25): of 1241 functions, 593 are identified as vendor code: 478 from the BlueX SDK, 59 from Vcare's library, 48 from the Arm runtime and 8 from miniLZO. The other 648 are Colmi's or adapted by Colmi. The method is in [../../bluex-sdk.md](../../bluex-sdk.md), "SDK code in the stock firmware".
- **It contains miniLZO** (decompressor `0x813548`), which is GPL-2.0. A leftover file-transfer handler of the V2 service (`0x8113fc`) unpacks each chunk with it and discards the result; the firmware update path doesn't use it. V2 type 0x32 reaches it (0x31 to 0x34 are the whole transfer; traced 2026-12-25).
- **It is probably what new RF03-based R02 and R03 rings ship with or update to.** Colmi's update server offers it for hardware `R02_V3.0`. Current R03s may be the Realtek RY03 instead ([../firmware-versions.md](../firmware-versions.md)).

## What changed

| Area | Change | Note |
| --- | --- | --- |
| HRV | **New, off by default:** turned on by 0x38, then measured hourly at minute 0 for about 50 s (not while asleep or charging), stored in a new log at flash `0x79000`, served on 0x39. The algorithm needs exactly 50.0 s of samples and the timer gives up at 50 s, so the hourly value is **very probably always the random fallback**. The algorithm also runs inside every HR measurement, and 0x69 type 10 now reports its result | [hr-hrv.md](hr-hrv.md) |
| HRV algorithm | SDNN-like: 25 Hz beat intervals plus `ppg % 40` ms dither, only beats of about 45–136 bpm accepted (the rate it adapts to is forced to 80), 3-SD outlier filter, halved while above 150. Made-up 100–154 with fewer than 16 beats, and made-up 40–59 when there's no result | [hr-hrv.md](hr-hrv.md) |
| Stress | Still `30 + rand() % 20`; the PPG now runs 40 s instead of 20 s | [hr-hrv.md](hr-hrv.md) |
| Sleep staging | Motion weighs more (`A / 4`, was `A / 7`); a 144-entry table (new first 17 h, then 3.00.06's tail shifted 2 h later); **REM by a fixed sequence rule** (deep → light → REM, at most 3 periods of about 30 min, only in place of light) | [steps-sleep.md](steps-sleep.md) |
| Battery | Retuned 11-point curve: 100 % at 4080 mV, 0 % at 3150 mV (was 4050 and 3250). A learned ADC offset (expects 4.5 V on the charger). "Done" no longer jumps to 100 % | [power.md](power.md) |
| Charger IC | Charge current 24 → 16 mA, termination 10 → 3 mA; no longer sets register 10 bit 3 when input power is absent; `[9C, 9C]` now sets charger register 6 bit 5 (shipping mode on the MP2662, whose registers match); a failed ID check at boot still enables the charger interrupt and starts the battery monitor, which 3.00.06 skipped | [power.md](power.md), [stk8321.md](stk8321.md) |
| Soft-off | The battery is checked every 10 min instead of every hour; accelerometer interrupts are only cleared | [power.md](power.md), [stk8321.md](stk8321.md) |
| Command 0x69 | Rewritten without the calibration-triggered wipe (B-03 fixed) | [protocol.md](protocol.md) |
| Factory 0xA1 | `[A1, 01]` backs up the VC30F calibration to RAM, new `[A1, 02]` restores it, and new `[A1, 06]` relearns it without the settings-and-log wipe | [vc30f.md](vc30f.md) |
| VC30F | Wear detection always subtracts the calibration values; a faster, more tolerant calibration learner; work mode 7 removed from all three mode switches, along with the routine modes 7 and 8 used to compute an unknown value (06 `0x81d7ec`) | [vc30f.md](vc30f.md) |
| Protocol | New 0x3C (constant reply `[3C, 00, 04]`); 0x01 capability byte 0x10 → 0x30; 0x16 reply byte 4 = 5; 0xA0 adds the ADC offset | [protocol.md](protocol.md) |
| BLE MAC | No longer replaces the SDK default MAC (3.00.06 saved the device state only on that path) | [memory-map.md](memory-map.md) |
| Hardware | **None.** A hardware audit found the same pins, I²C bus and speed, device addresses, register maps and VC30F set-up as 3.00.06; the differences above are tuning and features | [README.md](README.md), "Hardware audit" |

**Unchanged:** the BLE connection settings, now traced ([power.md](power.md)), the boot and OTA code ([boot-ota.md](boot-ota.md)), the V1 and V2 transports, all log formats except the new HRV log ([log-formats.md](log-formats.md)), steps and activity, periodic and manual HR, SpO₂, the Vcare libraries, and every `rand()` call except the new HRV fallback.

## Bug status

The IDs are from the 3.00.06 synopsis.

| ID | Status in 3.00.17 | Detail |
| --- | --- | --- |
| B-01 | Present | Destructive commands still need no authentication |
| B-02 | Present | 0xBF and 0xC0 still read and write any address. Useful for reading the stock ring's RAM and flash, never to be carried over |
| B-03 | **Fixed** | 0x69 no longer wipes anything |
| B-04, B-05 | Present | OTA code unchanged; B-04 can't be reached, because the `bxotas` service is never started |
| B-06 | Present, **and copied into the HRV log**, where it is worse | The HRV writer stores at `+4 + 4 × slot`; slot 32 (16:00) is the first written beyond the 128-byte record, and the reader goes to `+192`. On the region's last record the overflow lands in the live settings sector at `0x7A000`, and a `memset` length underflow then very probably overwrites RAM and crashes the ring, about every 32 days with HRV on (inferred). The stress log hits the same underflow one cycle later ([log-formats.md](log-formats.md)) |
| B-07, B-08 | Present | Same code |
| B-09 | Present, worse | Stress runs the PPG for 40 s, and the value is still random |
| B-10 to B-14, B-28, B-29 | Present | The same `rand()` substitutions |
| B-15 | Changed | REM is now reported, but by rule; the first block is still made up |
| B-16 | Partly fixed | 0x39 is answered. V2 0x25 and 0x2C still get no reply |
| B-17 to B-25 | Present | Same code |
| B-26 | Worse | 40 s of PPG for a random stress value |
| B-27 | Present | Log depth unchanged; the HRV log uses the same 32 × 128 B scheme |
| B-30 | Present | Same battery logic with a retuned table |
| B-43 | **Fixed** | A failed charger ID check now still starts the battery monitor and the charger interrupt ([stk8321.md](stk8321.md)) |

### New in 3.00.17

| ID | Area | Issue | Effect |
| --- | --- | --- | --- |
| B-31 | HRV | Made-up values. No result by tick 50 gives `40 + rand() % 20`, which is very probably every hourly run; fewer than 16 beats gives `100 + 6 × (ppg % 10)`. The RR intervals include `ppg % 40` ms of pseudo-random dither | Any HRV value may be invented, and the real ones carry up to 40 ms of noise per beat |
| B-32 | HRV | Measured only at minute 0, only while awake, not charging | Odd half-hour slots stay empty, and there is no overnight HRV, the most useful kind |
| B-33 | Charger | `[9C, 9C]`, an unauthenticated command, sets charger register 6 bit 5, which is shipping mode on the MP2662, whose registers match this charger | Any BLE client can turn the ring off until it is put on a charger |
| B-40 | HRV | The beat-interval gate's rate is forced to 80, so only beats of about 45–136 bpm are used; the 100-entry RR buffers have no bounds check | No HRV above about 136 bpm; a small RAM overrun at sustained HR of about 125–136 bpm |

## Improvements for the rewrite

The full list (I-01 to I-33) is in the 3.00.06 synopsis and applies unchanged. What 3.00.17 adds to it:

- **I-26 ("no result" convention)** now covers HRV too. Both of 3.00.17's fallbacks should become "no value" (0), which Gadgetbridge already skips.
- **I-03 (real HRV):** 3.00.17 shows the cost of doing it at 25 Hz without interpolation. Our design should:
  - sample faster or interpolate peaks;
  - compute RMSSD on clean beats;
  - measure overnight.
- **I-22 and I-28 (battery):**
  - 3.00.17's table is a better starting curve than 3.00.06's.
  - Its 4.5 V offset learning fits the charger's programmed 4500 mV system output. Confirm it on the bench ring before it is copied.
- **Charger settings:** the 16 mA charge and 3 mA termination currents are Colmi's latest choice for this cell. Start from them, after confirming the charger IC: its registers match the MPS MP2662 ([power.md](power.md)). Stock turns the charger's temperature protections off, most likely because no thermistor is fitted: both need one on the charger's NTC pin, and board protection also costs about 8 µA. Check that pin on the bench ring; without a thermistor, keep both off.
- **REM:** 3.00.17's rule-based REM shows why Gadgetbridge users now see REM. Measurement-based staging (I-02) should replace it rather than copy it.

## Open unknowns

- Whether the battery ADC really measures the charger's 4.5 V system output while a charger is attached, and the marking on the charger IC (its registers match the MPS MP2662).
- What command 0x3C is for, and what the new 0x01 capability bit means.
- Whether anything reads the HRV score that `0x818590` computes.
- Whether the hourly HRV ever completes in time on a real ring (confirm on the bench ring), and whether the record-31 overflow really crashes it.
