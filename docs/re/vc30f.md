# VC30F PPG sensor: driver and vendor algorithms (stock R02 firmware 3.00.06_240523)

How the stock firmware drives the Vcare VC30F and uses Vcare's HR and SpO₂ libraries. The public datasheet (`docs/datasheets/Vcare_VC30F_Datasheet-V1.0.3_zh.pdf`) gives the I²C address and electrical limits, but no register map. The register meanings below come from how the firmware uses them.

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
| `0x03` | R | FIFO write index, 7 bits. The driver keeps its own read index and computes how many samples are new (`0x81cab0`, `0x81cc94`) |
| `0x07`–`0x0A` | R | Two 16-bit big-endian counters that tick with the VC30F's internal oscillator; used to calibrate it against the MCU RTC (`0x81cdb4`, `0x81cff8`) |
| `0x10` | W | Slot/channel enables: bit n = slot n (0 = green/HR, 1–2 = red/IR for SpO₂, inferred). `0x81cf90` clears one bit to drop a slot |
| `0x11` | R/W | Control. The driver ORs `0xE0`; bit 4 is set when a slot is dropped and cleared in HR/SpO₂ modes. Bit 4 is read back as a status bit (`0x81d134`) |
| `0x12` | W | `0x8A` |
| `0x13`, `0x16` | W | FIFO interrupt threshold = `period_ms / (1000 / Fs) − 1` samples. Zeroed in HR/SpO₂ modes |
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
   | 1, 3, 4 | `0x10=05`, clear `0x11` bit 4, `0x16=00`, `0x1A=57`, `0x1D=16`, `0x20=00` | HR (2 slots: green + ambient). Mode 3 = 100 Hz |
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
3. If the two estimates agree within 21 counts, write their mean to `0x14:0x15`.

This contradicts CLAUDE.md's "the PPG chip's oscillator cannot be retuned from firmware": the oscillator itself can't be retuned, but the sample period can be trimmed against the RTC. The rewrite should do the same instead of only correcting timestamps in software.

## Sample handling (`0x81e634`)

Each FIFO interrupt, for the active work mode:

1. Read the new PPG samples (`0x81d15c`), at most 40 per call.
2. Read the matching accelerometer samples (`0x817c78`: 3 axes, up to 40).
3. Run wear detection: `0x81e58e` = `0x81d1ac() != 2`. If not worn, set "no contact" (result +0x61 = 1, state +0x62 = 3) and stop the measurement.
4. Run the algorithm:
   - **HR:** `HR = 0x80b444(prev_HR, ppg, n, accel)`. For each sample it feeds `{ax>>5, ay>>5, az>>5, ppg (u32)}` to **Vcare's HR library**, entry `0x809064` (internals `0x809118`, `0x8142a8`–`0x8158a0`), then reads the result from `0x809b30`. A result of −1 sets the "failed" flag (`0x8126c0(1)`); a positive result replaces the previous HR.
   - **SpO₂:** `0x80b4d8(prev, samples, n/2)`. For each (red, IR) pair it converts both to float and calls **Vcare's SpO₂ library** `0x807294(ir, red, 1)` (version string `"spo2_vc30f_int_FV003"`, float code `0x807294`–`0x807d98`). The result is −1.0 when invalid; otherwise it's rounded to an integer.
5. Publish: result +0x62 = 2 (done), with HR at +0x5E or SpO₂ at +0x5F/+0x60. The measurement code ([hr-hrv.md](hr-hrv.md)) reads these through `0x81241c`, `0x812454` and `0x812410`.

**Raw stream:** when the app state byte at `0x1041E0+3` is 1 or 2 (set by command 0xC5), every batch is also sent on the V1 notify characteristic as `[C5, …11 bytes]`, carrying PPG and accelerometer samples (`0x81c95c`, `0x81c9f0`). This is what atc1441's "FasterRawValues" mod builds on; it changes one byte at `0x80CA0A` from `0x7D` to `0x20`.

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
| `0x808000`–`0x808fff` | Arm/Keil | Soft-float runtime (`__aeabi_*`) | — |

The rewrite needs its own HR and SpO₂ algorithms. The vendor libraries are closed and mustn't be copied, and the HR library's internals weren't analysed.
