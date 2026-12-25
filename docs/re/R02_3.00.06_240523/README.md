# Reverse-engineering notes: stock R02 firmware 3.00.06_240523

The general rules for these notes are in [../README.md](../README.md).

**Image analysed:** `references/ATC_RF03_Ring/OTA_firmwares/R02_3.00.06_240523.bin`: the R02, hardware "R02_V3.0", the image atc1441's modified firmware is based on. The R03 uses the same board (CLAUDE.md); confirm that its firmware and sensors match before relying on these notes for the R03.

**Start with [firmware-synopsis.md](firmware-synopsis.md):** how the stock firmware works, its architecture, the bugs found, and possible improvements for the rewrite. Keep it in step with the area notes: any finding added or corrected below is reflected there in the same change. How this version differs from the others is in [../firmware-versions.md](../firmware-versions.md).

## Notes by area

| File | Contents |
| --- | --- |
| [firmware-synopsis.md](firmware-synopsis.md) | Overview: features, architecture, bugs, made-up values, improvement ideas for the rewrite |
| [protocol.md](protocol.md) | GATT layout, V1 16-byte commands, V2 big-data frames, every opcode, the Gadgetbridge subset |
| [log-formats.md](log-formats.md) | Flash ring buffers, day records (activity, HR, SpO₂, stress, sleep), the settings block |
| [memory-map.md](memory-map.md) | Flash and RAM layout, key RAM variables, time base |
| [vc30f.md](vc30f.md) | VC30F driver, register setup, work modes, oscillator calibration, the Vcare HR/SpO₂ libraries |
| [stk8321.md](stk8321.md) | Accelerometer detection (3 supported parts), STK8321 setup, the charger IC |
| [hr-hrv.md](hr-hrv.md) | Measurement scheduling, how HR, SpO₂ and stress are produced, HRV status |
| [steps-sleep.md](steps-sleep.md) | Step detector, distance and calorie formulas, sleep detection and staging |
| [power.md](power.md) | Sensor duty cycle, battery and charger (incomplete) |
| [boot-ota.md](boot-ota.md) | OTA file format, the V2 update path, the unused `bxotas` service, boot header, reset commands |

## Main findings

1. **Gadgetbridge's subset** is about 17 V1 commands plus V2 sleep and SpO₂ ([protocol.md](protocol.md), "Rewrite checklist").
   - The stock R02 3.00.06 sends nothing at all for HRV history (0x39), temperature (V2 0x25) or alarms (V2 0x2C), and an error for 0x3A.
   - The rewrite can add HRV.
2. **Many of the stock firmware's health values are made up**, using `rand()`:
   - Stress is entirely random.
   - Out-of-range HR is replaced with "plausible" random values.
   - SpO₂ is floored at 90 % or derived from HR.
   - Sleep staging uses a fixed table plus random splits.

   Details and addresses are in [hr-hrv.md](hr-hrv.md) and [steps-sleep.md](steps-sleep.md). This affects how the health-accuracy test should treat the stock ring.
3. **The VC30F sample period can be trimmed** against the MCU's 32.768 kHz RTC, and the stock firmware does so ([vc30f.md](vc30f.md)). This answers part of the CLAUDE.md oscillator note.
4. **The firmware supports three accelerometers** (DA2xx at 0x27, SC7A20 at 0x19, STK8321 at 0x1F) and has a charger IC at 0x07 ([stk8321.md](stk8321.md)).
5. **The HR and SpO₂ algorithms are closed Vcare libraries** (`spo2_vc30f_int_FV003`). The rewrite needs its own algorithms. Steps and sleep are Colmi's own code and are fully described.
6. **Security:** commands 0xBF and 0xC0 give unauthenticated read and write access to all memory over BLE ([protocol.md](protocol.md)). Don't carry them over.
7. **OTA goes over V2 frames.** The BlueX SDK's `bxotas` service (UUID 0x2600) is compiled in but never started (corrected 2026-12-25). The image is staged at flash `0x4C000` (128 KB limit) and installed by the bootloader, which checks its CRC-32 first ([boot-ota.md](boot-ota.md)).

## To confirm on hardware

Do these with the bench ring on SWD, a phone snoop log and the logic analyser:

- [ ] Gadgetbridge sync snoop log: command order, the 0x37 stress layout, whether V2 0x2A returns SpO₂ data on 3.00.06.
- [ ] VC30F register sequence: an I²C trace, or a breakpoint on `0x81c548`, for each work mode.
- [ ] STK8321 effective sample rate: about 25 Hz by the datasheet, to measure on the bench ring. (Register names checked against the datasheet on 2026-12-23.)
- [ ] The `rand()` substitutions: take repeated manual HR readings off-finger (expect 95–98) and look at the stored stress values.
- [ ] Bootloader fallback: disassembled statically ([boot-ota.md](boot-ota.md)); still to test with pulled power during the install, reading the progress codes at `0x12940C` over SWD.
- [ ] Back up the whole stock flash, especially the device-state sector `0x7B000` (VC30F calibration), over SWD before the first custom flash.
- [ ] Dump memory over BLE with the stock debug read 0xC0 ([protocol.md](protocol.md), B-02): it reads any address, so a BLE client (I-24) can copy the RAM of a running stock ring to replace inferred values with confirmed ones (settings, device state, battery state at `0x109AB8`, measurement state), and read the whole flash as a second backup that needs no SWD. Never send 0xBF, the matching write.
- [ ] R03 vs R02: same accelerometer ID (`0x23` at `0x1F`), VC30F at `0x33`, same hardware string.
- [ ] Board wiring: I²C on GPIO 2 (SCL) and 15 (SDA), VC30F INT on 17, accelerometer INT on 23, and whether 22 is the charger's INT ([memory-map.md](memory-map.md), "Board wiring"); read the charger's register `0x0A` (bits 7:4 should be `0xE`) and its marking.
