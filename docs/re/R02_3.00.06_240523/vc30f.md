# VC30F PPG sensor: driver and vendor algorithms (stock R02 firmware 3.00.06_240523)

How the stock firmware drives the Vcare VC30F and uses Vcare's HR and SpO₂ libraries. The public datasheet (`references/datasheets/Vcare_VC30F_Datasheet-V1.0.3_zh.pdf`) gives the I²C address and electrical limits, but no register map. The register meanings below come from how the firmware uses them.

All findings are **inferred** from static analysis. Confirm the register sequence with an I²C trace or SWD breakpoints on `0x81c548` on the bench ring.

**Specify, don't translate:** the vendor driver and libraries are described here, never copied.

## Bus

- **I²C:** IIC0 (`0x20145000`), 7-bit address **`0x33`** (8-bit `0x66`/`0x67`).
- **Read:** `0x81c50c(reg, buf, len)`, through the SDK memory-read `0x80e600`, with a 500 ms timeout and 3 retries.
- **Write:** `0x81c548(reg, buf, len)`, through the SDK memory-write `0x80ea60`. Multi-byte writes are bursts to consecutive registers.
- **Interrupt:** the VC30F INT line raises GPIO interrupt status **bit 17** (GPIO base `0x20148000`). `0x812490` checks it and calls the sample handler `0x81e634`.

## Registers used

| Reg | Access | Use (inferred) |
| --- | --- | --- |
| `0x03` | R | FIFO write index, 7 bits. The driver keeps its own read index and computes how many samples are new (`0x81cc94`); the LED control reads it to find the newest sample (`0x81cab0`) |
| `0x07`–`0x0A` | R | Two 16-bit big-endian counters that tick with the VC30F's internal oscillator; used to calibrate it against the MCU RTC (`0x81cdb4`, `0x81cff8`) |
| `0x10` | W | Slot/channel enables: bit n = slot n (0 = green/HR, 1–2 = red/IR for SpO₂, inferred). `0x81cf90` clears one bit to drop a slot |
| `0x11` | R/W | Control. The driver ORs `0xE0`; bit 4 is set when a slot is dropped and cleared in HR/SpO₂ modes. Bit 4 is read back as a status bit (`0x81d134`) |
| `0x12` | W | `0x8A` |
| `0x13`, `0x16` | W | FIFO interrupt threshold = `period_ms / (1000 / Fs) − 1` samples. HR/SpO₂ modes zero `0x16` only; `0x13` keeps the threshold (corrected in the 2026-12-22 audit) |
| `0x14`–`0x15` | W | **Sample-period divider**, big-endian u16 = `20000 / Fs − 1` (20 kHz internal clock), later trimmed by oscillator calibration |
| `0x17`, `0x18` | W | LED drive/current for the slots (defaults `0x00`, `0x80`; `0xEF` in high-current modes) |
| `0x19`–`0x20` | W | Per-slot gain/timing; defaults below |
| `0x22` | W | `0x08` |
| `0x23`–`0x24` | W | `0x00 0xA2`. Bit 7 of `0x24` is mirrored into the config byte +3 |
| `0x25` | W | `0x00`, or `0xD3` in modes 7 and 8 |
| `0x80`–`0xFF` | R | FIFO: 16-bit big-endian samples. The driver reads `2 × n` bytes starting at `0x80 + 2 × read_index` (the `0x80` bit is the FIFO window) |

## Configuration sequence (`0x81d89c`)

Input: `{u16 period_ms, u8 work_mode}`. Default sample rate **Fs = 25 Hz**; mode 3 uses **Fs = 100 Hz** with a 200 ms period.

1. Burst-write 17 bytes to registers `0x10`–`0x20`. Defaults, from `0x81da44`:

   ```text
   reg: 10 11 12 13 14 15 16 17 18 19 1A 1B 1C 1D 1E 1F 20
   val: 00 FD 8A th dh dl th 00 80 23 57 57 27 16 56 16 00
   ```

   - `th` = FIFO threshold.
   - `dh:dl` = `20000/Fs − 1`, i.e. `0x031F` at 25 Hz.
   - `0x11` = `0x1D | 0xE0`.
   - `0x19` and `0x1C` are overridden to `0x23` and `0x27`.
2. Apply the mode's changes to that block before writing:

   | Mode | Changes | Likely use |
   | --- | --- | --- |
   | 0 | none | Idle/default |
   | 1, 3, 4 | `0x10=05`, clear `0x11` bit 4, `0x16=00`, `0x1A=57`, `0x1D=16`, `0x20=00` | HR (2 slots: green + ambient). Mode 3 = 100 Hz, and it also writes `0x24 = 00` instead of `A2` (`0x81d986`) |
   | 2 | `0x10=07`, clear `0x11` bit 4, `0x16=00`, `0x17=80`, `0x1D=B6`, `0x1E=76`, `0x20=03` | SpO₂ (3 slots) |
   | 5, 7 | `0x10=04`, `0x11=F0`; mode 7 also `0x25=D3` | Wear detect / proximity |
   | 6, 8 | `0x10=07`, `0x17=EF`, `0x18=EF`, `0x1A=77`, `0x1B=77`; mode 8 also `0x25=D3` and `0x81e4a8` | Factory test (high LED current) |

3. Write `0x22 = 08`, `0x23–0x24 = 00 A2`, and `0x25`.
4. Start: `0x81dd94(threshold, reg10)`, then `0x81dca2()`.

The measurement mask passed to `0x812560`/`0x812610` picks the work mode:

| Mask | Measurement |
| --- | --- |
| 0x001 | Manual HR |
| 0x002 | Periodic/sleep HR |
| 0x020 | SpO₂ |
| 0x040 | Factory raw test |
| 0x100 | Real-time HR |

## Oscillator calibration (`0x81cdb4`)

The VC30F runs from its own oscillator, so its sample rate drifts. The stock firmware **does** correct this from firmware, by trimming the sample-period divider.

1. Read the VC30F counters (`0x07`–`0x0A`) together with the MCU RTC (`0x81c500`, 32.768 kHz), three times.
2. If the readings are consistent (differences within ±2), compute for each counter:

   ```text
   div = (ΔVC × 32768 / Fs) / ΔRTC − 1
   ```

   and check it lies within the float bounds (≈ ×0.75 of nominal).
3. Write the mean of the two estimates to `0x14:0x15`, big-endian. The code means to check that they agree within 21 counts, but the test is written as `(a − b < 21) || (b − a < 21)`, which is always true, so it **never rejects**. The rewrite should compare `|a − b|`.

This contradicts CLAUDE.md's "the PPG chip's oscillator cannot be retuned from firmware": the oscillator itself can't be retuned, but the sample period can be trimmed against the RTC. The rewrite should do the same instead of only correcting timestamps in software.

## Sample handling (`0x81e634`)

Each FIFO interrupt, for the active work mode:

1. Read the new PPG samples (`0x81d15c`), at most 40 per call.
2. Read the matching accelerometer samples (`0x817c78`: 3 axes, up to 40).
3. Run wear detection: `0x81e58e` = `0x81d1ac() != 2`. If not worn, set "no contact" (result +0x61 = 1, state +0x62 = 3) and stop the measurement; if worn, clear it. This is the byte `0x109371` that `0x81247c()` reads, so wear is only re-evaluated while the PPG runs.
4. Run the algorithm:
   - **HR:** `HR = 0x80b444(prev_HR, ppg, n, accel)`. For each sample it feeds `{ax>>5, ay>>5, az>>5, ppg (u32)}` to **Vcare's HR library**, entry `0x809064` (internals `0x809118`, `0x8142a8`–`0x8158a0`), then reads the result from `0x809b30`. A result of −1 sets the "failed" flag (`0x8126c0(1)`); a positive result replaces the previous HR.
   - **SpO₂:** `0x80b4d8(prev, samples, n/2)`. For each (red, IR) pair it converts both to float and calls **Vcare's SpO₂ library** `0x807294(ir, red, 1)` (version string `"spo2_vc30f_int_FV003"`, float code `0x807294`–`0x807d98`). The result is −1.0 when invalid; otherwise it's rounded to an integer.
5. Publish: result +0x62 = 2 (done), with HR at +0x5E or SpO₂ at +0x5F/+0x60. The measurement code ([hr-hrv.md](hr-hrv.md)) reads these through `0x81241c`, `0x812454` and `0x812410`.

**Raw stream:** when the app state byte at `0x1041E0+3` is 1 or 2 (set by command 0xC5), every batch is also sent on the V1 notify characteristic as `[C5, …11 bytes]`, carrying PPG and accelerometer samples (`0x81c95c`, `0x81c9f0`). This is what atc1441's "FasterRawValues" mod builds on; it changes one byte at `0x80CA0A` from `0x7D` to `0x20`.

## Automatic LED control (`0x81cab0`, `0x81cb7c`)

The driver adjusts each slot's LED current and photodiode gain itself while the PPG runs. The code is identical in 3.00.17 (`0x81d07c`, `0x81d148`). Inferred from static analysis.

- **Input:** the newest raw 16-bit sample of the slot, read straight from the FIFO. It runs only when bit 0 of the driver's status flags is set.
- **Decision:** at 3770 (`0xEBA`) or above, step up towards the slot's current and gain limits; below 320 (`0x140`), step down towards 0; in between, change nothing.
- **Current first:** the current moves until it reaches its target, and only then does the gain move, by 1 at a time.
- **Step size:** 1 to 32. It grows by 22/16 (from 1 to 2 to 3 at the start) while the direction stays the same, and shrinks to 11/16 when the direction reverses.
- **Marking:** the FIFO entry taken at the change is flagged (`0x81cc94`), so samples before and after it can be told apart.

Until 2026-12-24 `0x81cab0` was noted as a "new-sample count", which was wrong: it returns no count.

## Calibration learner (`0x810ad4`, `0x81e2e4`)

The device-state block holds per-ring VC30F calibration values (+0x7C to +0x85, RAM `0x104288`–`0x104291`). The stock firmware learns them from PPG data, but only during the factory raw-PPG run (corrected in the 2026-12-23 re-review):

- The sample handler calls `0x810ad4` (at `0x81e8d6`) only in VC30F work mode 6 (its switch at `0x81e674`). Mode 6 is used only for measurement mask 0x40 (`0x8125da`), the factory raw-PPG run started by `[A1, 01]` or `[A1, 04]` (and so by 0x69's wipe). For each value still zero (the byte at `0x10428E`, the u16 at `0x10428A`) it runs `0x81e2e4` with a threshold of 50 or 150. Normal HR and SpO₂ measurements never relearn the calibration.
- `0x81e2e4` collects 10 consecutive samples that stay within ±3 of each other and averages them, and keeps two such averages. Once two stable levels differ by more than the threshold, it writes midpoint − 5 to `0x103D54` and then, if the second level is above 255, stores the higher level at `0x104288` (+0x7C), the lower at `0x10428A` (+0x7E) and their difference at `0x10428C` (+0x80); otherwise the lower level at `0x10428E` (+0x82), the higher at `0x10428F` (+0x83) and midpoint − 5 at `0x104291` (+0x85). Then it saves the device-state block. The dump's values fit: 0x3148 − 0x3026 = 0x0122, and (0x68 + 0xAC) / 2 − 5 = 0x85.
- `[A1, 01]` zeroes the values (`0x80ca5c`–`0x80ca6a`), and both `[A1, 01]` and `[A1, 04]` reset the learner's accumulators (`0x81e3b8`, 2 × 26 bytes at `0x109338`) and start a raw PPG run (mask 0x40), so the values are relearned during that run. The `[A1, 01]` run stops by itself once calibrated (after more than 3 ticks) or after about 120 s (`0x80cbb8`–`0x80cbe6`); `[A1, 04]` runs until stopped.
- What the two levels represent isn't known; two stable readings far apart suggest a factory step with and without a target over the sensor. Apart from the 0x69 check ([protocol.md](protocol.md)) and the 0xA0 report, what reads them isn't traced. **Inferred; confirm on the bench ring.**

## LED as an indicator (`0x81d304`)

With no vibration motor or status LED, the stock firmware flashes the VC30F's LED through the same I²C interface:

- `0x81d304(0, 1)` for find-device (10 s, `0x809f4c`) and charge-complete.
- `0x81d304(1)` while charging.
- `0x81d304(2, 0)` before starting a measurement.

## Vendor code boundaries

| Range | Vendor | What | Status |
| --- | --- | --- | --- |
| `0x81c50c`–`0x81e574` | Vcare | VC30F driver: I²C, FIFO, calibration, wear detection | Described above |
| `0x809064`–`0x809b30`, `0x8142a8`–`0x8158a0` | Vcare | HR algorithm library: fixed-point, about 4 KB of code | Black box: inputs and outputs only |
| `0x807294`–`0x807d98` | Vcare | SpO₂ library `spo2_vc30f_int_FV003`: float | Black box |
| `0x808086`–`0x808b10` | Arm/Keil | Soft-float and C runtime helpers (37 leaf functions, tagged `KEIL_RUNTIME` in Ghidra) | Linked into the app. Integer division (`0x1a00`, `0x1a2c`), `rand` (`0x1ab4`), `memcpy`/`memclr` and the `switch8` helper are in the BLE ROM instead. Colmi code starts at `0x808b34` |

The rewrite needs its own HR and SpO₂ algorithms. The vendor libraries are closed and mustn't be copied, and the HR library's internals weren't analysed.

## VC31B compatibility

The VC30F behaves as a Vcare VC31B, so Espruino's open VC31B driver is the reference for the rewrite's driver (owner's decision, 2026-12-23; `references/Espruino/libs/misc/hrm_vc31.c` at `e16f563`, MPL-2.0, read for behaviour only, no code copied).

- **Chip ID:** stock reads register `0x00` (`0x81e3d4` → `0x81e574`) and treats anything other than `0x21` as a failed sensor (`0x8125ca` → `0x8125ea`). Espruino identifies a VC31B by ID 33 (`0x21`) and the original VC31/VC31A by 17 (`0x11`), which has a different register map from `0x20` up (`hrm_sensor_on`).
- **Registers:** every register stock uses has the same role in Espruino's VC31B map: `0x03` FIFO write index, `0x07` two 16-bit counters from the internal oscillator (used by the oscillator calibration), `0x10` control and slot enables, `0x11` interrupt enables, `0x13` FIFO interrupt threshold, `0x14`–`0x15` sample-period divider (default `0x031F`), `0x16` ENV sample rate, `0x17`/`0x18` slot LED current (`0xEF` maximum), `0x1A`/`0x1B` slot ENV sensitivity (`0x77` maximum), `0x80` FIFO window. Espruino also documents a soft reset (`0x3B = 0x5A`), which stock doesn't use.
- **Default block** for registers `0x10`–`0x20`, before mode-specific changes:

  ```text
  reg:              10 11 12 13 14 15 16 17 18 19 1A 1B 1C 1D 1E 1F 20
  stock (0x81da44): 00 1D 8A 00 03 1F 00 00 80 00 57 57 57 16 56 16 00
  Espruino VC31B:   01 3E 8A 40 03 1F 00 00 80 00 57 37 07 16 56 16 00
  ```

  Stock then sets the FIFO threshold, `0x11 |= 0xE0`, `0x19 = 0x23` and `0x1C = 0x27` (see "Configuration sequence").
- **Not the same part:** the two datasheets (`references/datasheets/`) agree on the I²C address (`0x33`), but the packages differ. The VC30F is a 12-pin, 2.3 × 2.5 mm OLGA front end that drives external green, red and infrared LEDs and has a live-detection input (EDP) and an NTC temperature output (TEMPO); its I²C runs up to 1 MHz. The VC31B (datasheet V1.54) has 22 pins plus a thermal pad, with green and infrared LED pins only, no red, and I²C up to 400 kHz. So the VC30F is a register-compatible relative of the VC31B, not a repackaged VC31B: its red-LED (SpO₂) slot and the EDP and TEMPO functions aren't covered by the VC31B datasheet or Espruino's driver, and come from the stock firmware alone.
- **Not covered by Espruino:** the vendor HR and SpO₂ algorithms (separate closed libraries), and finger-specific tuning; the stock values are the better starting point for LED current, gain and wear thresholds.
- **To confirm on the R03:** read register `0x00` and expect `0x21`.

## Audit (2026-12-22)

Static only, so every finding stays **inferred**; "checked" means re-read against the code after the notes were written.

Checked against the code (disassembly where the decompiler failed): the configuration sequence `0x81d89c` (default table `0x81da44`, every work-mode patch, the sample-rate, threshold and divider formulas, the write order), the oscillator calibration `0x81cdb4` and the sample handler `0x81e634`.

Corrected: mode 3 also writes `0x24 = 00`; HR/SpO₂ modes zero `0x16` only, not `0x13`; the calibration's "agree within 21" check never rejects; the runtime helpers are in the app at `0x808086`–`0x808b10`.

Re-review (2026-12-23), confirmed against the code: the calibration learner runs only in work mode 6 (mask 0x40, `0x81e8d6`, `0x8125da`), and its two storage layouts are as given in "Calibration learner"; the factory run stops once both values are non-zero or after 120 ticks (`0x80cbb8`–`0x80cbe0`).
