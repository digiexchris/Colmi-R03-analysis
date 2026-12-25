# VC30F PPG sensor (stock R02 firmware 3.00.17_240903)

All findings are **inferred** (static analysis only). Addresses are in 3.00.17; the 3.00.06 equivalents are in [address-map.md](address-map.md). The driver is largely the same as in 3.00.06. The register map, start-up, the nine work modes, FIFO handling, the oscillator trim and the VC31B comparison are in [../R02_3.00.06_240523/vc30f.md](../R02_3.00.06_240523/vc30f.md). The differences:

## Unchanged

- **Default register block** (`0x81DF24`, 17 bytes written to `0x10`–`0x20`): byte-identical to 3.00.06's `0x81DA44`.
- **Timing:** sample rate 25 Hz, and HR mode 3 at 100 Hz with a 200 ms window. The FIFO threshold and the sample-period divider formulas are the same.
- **Chip ID check:** register `0x00` must read `0x21`, the VC31B's ID.
- **Work modes** 1 and 4 (one shared case), 2 (SpO₂), 3 (HR at 100 Hz), 5 (wear), 6 (factory raw PPG) and 8 (factory, `0x25 = 0xD3`).

## Changed

- **Work mode 7 is gone.** In 3.00.06 it was wear detection with `0x25 = 0xD3`. In 3.00.17 all three mode switches send 7 to the default case, which does nothing: `VC30F_ConfigureWorkMode` (`0x81dda8`), the sample handler (`0x81eb34`), and the per-mode FIFO step `VC30F_ParseFifoForWorkMode` (`0x81d824`, 06 `0x81d258`, called from `VC30F_ReadPpgSamples`; found in the hardware audit, 2026-12-23, because the function matcher masks switch tables).
  - In 3.00.06 that FIFO step ran, for mode 7, `0x81dcc8` and then `0x81d7ec` (`VC30F_ComputeMode7ScaledValue`, 156 bytes). That routine reads two VC30F registers, picks a float factor from a 4-entry table by a 2-bit field, and stores a 16-bit result at +0x222 of the sample batch. 3.00.06's mode-8 routine (`0x81e3f0`) called it too. What it measures is unknown; temperature from the VC30F's NTC pin is only a guess, since both modes write `0x25 = 0xD3`. What reads +0x222 wasn't traced.
  - 3.00.17 removes `0x81d7ec` entirely: its mode-8 routine (`VC30F_ReadMode8Samples`, `0x81e8f4`) no longer calls it.
  - The other cases of the FIFO step are unchanged in behaviour. Modes 1–4 still run `0x81e1a8` (`VC30F_AdjustSlots`: LED current and gain), the oscillator calibration and `0x81db90`; the compiler now shares one case body for modes 2–4 instead of 1, 3 and 4.
- **Wear detector** (core `0x81e2e8`, 3.00.06 `0x81de08`, called from `VC30F_GetWearState`). The structure is the same: two 8-sample ring buffers, floating-point trend tests, and debug output 0xC5 in the raw-stream states.
  - **Changed:** how the two channel levels are normalised. 3.00.06 (`0x81e0f0`) subtracted the per-ring calibration values when the **stored** calibration difference (device state `+0x80`) was ≥ 150 and the stored higher level (`+0x7C`) below 10000, and divided by them otherwise; the condition tests the calibration values, not the measured level. 3.00.17 (`0x81e5c4`) **always subtracts**.
- **Calibration learner** (`VC30F_LearnCalibrationLevel`, `0x81e788`). It still runs only in work mode 6, the factory raw-PPG run.
  - A level counts as stable after **6** consecutive samples within a tolerance the caller passes: 3 for the value with threshold 50, 10 for the value with threshold 150. 3.00.06 needed 10 samples within ±3.
  - It now tracks the highest and lowest averages.
  - A counter (`0x109388+10`) advances on samples of the threshold-50 value, and only once the threshold-150 value (`+0x7E`) is learned. After 200 samples (about 8 s at 25 Hz) the threshold drops to 30, so a fixture that can't reach 50 still finishes; on that relaxed path it also **adds 20** to the stored higher level (`+0x83`).
  - Its buffers shrank from 2 × 26 to 2 × 20 bytes (`VC30F_ResetCalibrationLearner`).
- **Factory commands** ([protocol.md](protocol.md)):
  - `[A1, 01]` now copies the current calibration values to RAM before zeroing them.
  - **New `[A1, 02]`** copies them back if they are still zero, which undoes an incomplete relearn. The copy is in RAM only and is lost on reset.
  - **New `[A1, 06]`** relearns the calibration without the wipe: it backs the values up, zeroes them and starts the raw PPG run.
  - `[A1, 02]` also stops the raw run; `[A1, 04]` also calls `0x80e6dc(−1)`, and `[A1, 05]` calls `0x80e6ec`, which clears those flags.
  - Together with the removal of the 0x69 wipe (B-03), losing the irreplaceable calibration values in the device-state sector is now much harder.
- **LED indication:** the find-device timer (`0x81d9c8`) passes different LED arguments. They were (1, 0) and (0, 0), and are now (1, 1) and (0, 1). The charge-done indication uses (0, 1) too ([power.md](power.md)).

## For the rewrite

Nothing here changes the register-level reference: the VC31B half of Espruino's driver (CLAUDE.md, References) plus the stock default block still apply. The new backup and restore commands suggest Colmi had trouble with these values in the field. Our firmware must read them from the device-state block (`+0x7C` to `+0x85`, flash `0x7B07C`; RAM `0x1042F8`–`0x104301` in 3.00.17, the same layout as 3.00.06), never erase them, and use them the way 3.00.17 does (subtract).
