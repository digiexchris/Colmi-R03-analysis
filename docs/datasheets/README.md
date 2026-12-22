# Datasheets

Vendor datasheets for the parts on the Colmi R03 board. These documents are copyrighted by their vendors, so the PDFs are listed in `.gitignore` and only this index is committed. Download them from the sources below and check the SHA-256.

| File | Part | Role | Source | SHA-256 |
| --- | --- | --- | --- | --- |
| `BLueX_RF03-01_Datasheet-V3.2.pdf` | BlueX Micro RF03 | SoC: Cortex-M0, BLE | [atc1441/ATC_RF03_Ring](https://github.com/atc1441/ATC_RF03_Ring) at commit `7b2e78e0e9f42b7cec95dd1e733670f533089bbb` | `e814e39e608855e1f8e5d776e62f4c9887cd028062689d70d57d3345997233f1` |
| `Accl_Datasheet_STK8321.pdf` | Sensortek STK8321 (preliminary datasheet v0.9.1) | 3-axis accelerometer | Same repository and commit | `34fa58754c0eb8009f5838649e66096bcf3ceb7be3ab7a716764de4dd238849c` |
| `Vcare_VC30F_Datasheet-V1.0.3_zh.pdf` | Vcare VC30F, solution datasheet v1.0.3, 2023-02-09, in Chinese | PPG sensor (HR, SpO₂) | [LCSC (szlcsc.com)](https://atta.szlcsc.com/upload/public/pdf/source/20230801/244778E513C3486333E0411205047030.pdf) | `5e181eea1ac6cb303aac273ec9f1f3a1d8de5ff1c988a079110fec10242b0826` |

## Still needed

- **Vcare VC30F register map:** the datasheet above has no register map. The register setup must come from reverse engineering the stock firmware, confirmed on the bench ring.
- **Charger IC and battery-sense circuit:** part number unknown; read the marking off the bench ring.
- **RF03 reference manual:** peripherals, flash controller, boot and OTA. Check the SDKs folder in atc1441's repository.

## Notes

- **VC30F:** I²C 7-bit address `0x33`, clock up to 1 MHz. The INT pin signals the host when data is ready and needs no pull-up. The datasheet covers the power-up sequence, the reset and the optical design (light-blocking materials, window), but no registers.
- **STK8321:** the datasheet lists these interrupt sources: any-motion (slope), significant motion and data-ready, plus a 32-frame FIFO. It has no hardware tap detection, so taps are detected on the MCU.
