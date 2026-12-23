# Datasheets

Vendor datasheets for the parts that Colmi's ring firmware drives, for both R03 boards: the BlueX RF03 board (stock R02 and R03 firmware, `docs/re/R02_*`) and the Realtek board ("RY03", `docs/re/RY03_3.00.28_250401/`). The PDFs are copyrighted by their vendors and are committed here as references for interoperability work. Only datasheets checked against the firmware go in this folder: each row says how the part was tied to the firmware. All of these identifications are **inferred** from static analysis until the part is read on a real ring.

| File | Part | Used by | How it was identified | Source | SHA-256 |
| --- | --- | --- | --- | --- | --- |
| `BLueX_RF03-01_Datasheet-V3.2.pdf` | BlueX Micro RF03 (datasheet V3.2) | RF03 | The SoC of the R02 and older R03 (atc1441's board notes); the stock image's memory map and SDK match it | [atc1441/ATC_RF03_Ring](https://github.com/atc1441/ATC_RF03_Ring) at commit `7b2e78e0e9f42b7cec95dd1e733670f533089bbb` | `e814e39e608855e1f8e5d776e62f4c9887cd028062689d70d57d3345997233f1` |
| `Vcare_VC30F_Datasheet-V1.0.3_zh.pdf` | Vcare VC30F, solution datasheet V1.0.3, 2023-02-09, in Chinese | RF03 | PPG sensor at I²C `0x33`. No register map | [LCSC (szlcsc.com)](https://atta.szlcsc.com/upload/public/pdf/source/20230801/244778E513C3486333E0411205047030.pdf) | `5e181eea1ac6cb303aac273ec9f1f3a1d8de5ff1c988a079110fec10242b0826` |
| `Vcare_VC31B_Datasheet-V1.54_zh.pdf` | Vcare VC31B, datasheet V1.54, 2021-10-20, in Chinese | RF03 (reference only) | Not fitted: the VC30F reports the VC31B's chip ID (`0x21`) and the firmware uses the VC31B register map, so the VC31B is the driver reference (CLAUDE.md, 2026-12-23). This datasheet gives pins and electrical data, no register map; that comes from Espruino's driver. A machine translation to English is attached to [an Espruino forum post](https://espruino.com/forumattachments/f35a4d29e5f1ab54ca362d87705c23b1ec1da59f.pdf) | [espruino.com](https://www.espruino.com/datasheets/VC31B.pdf) | `ed4bc1d85fa0bd161f0338b694f472cac687a375e23630315c431881c3723d34` |
| `Sensortek_STK8321_v0.9.4.pdf` | Sensortek STK8321, preliminary datasheet v0.9.4, 2018-03-01 | RF03 and RY03 | Accelerometer at I²C `0x1F`, chip ID `0x23` at register `0x00`, as both firmwares expect. Same register map as v0.9.1 (in atc1441's repository), except that v0.9.1 gives the chip ID as `0x21` | [hackaday.io](https://cdn.hackaday.io/files/1822057795458720/STK8321.pdf) | `df151215d211ab74ea33a32a8746882d2e1edd6215c44eb525942e0eb1aff283` |
| `MiraMEMS_DA217_Rev0.2.pdf` | MiraMEMS DA217, Rev 0.2, June 2017 | RF03 | Accelerometer the R02 firmware probes first: I²C `0x27` (DA217: `0x26` or `0x27` by SA0), CHIP_ID register `0x01` = `0x13` | [Heltec](https://resource.heltec.cn/download/sensor/DA217/DA217-%E8%BF%90%E5%8A%A8.pdf) | `ab8f85f925ab2beffc10c3255f161c8abbe4bdd43392b38f58fcec02043ddf7b` |
| `Silan_SC7A20_v0.4_zh.pdf` | Silan SC7A20, specification v0.4, in Chinese | RF03 and RY03 | Accelerometer at I²C `0x19`, WHO_AM_I (`0x0F`) = `0x11` | [LCSC, part C5126709](https://datasheet.lcsc.com/datasheet/pdf/cb3f81cb7184f8526c664ffdd22fa485.pdf) | `89ae1261ceff21d6e0833704ff0139b814336c64691473ab74334a9b279bb307` |
| `ST_LIS2DW12_DS11811-Rev9.pdf` | ST LIS2DW12 (DS11811 Rev 9, September 2024) | RY03 | Accelerometer, ID `0x44`: WHO_AM_I is fixed at `0x44`; detection soft-resets it (CTRL2 `0x21` = `0x44`), and the `0x44` branch writes exactly this part's CTRL1, CTRL3, CTRL4_INT1, CTRL6, CTRL7 and wake-up registers (`0x20`–`0x25`, `0x34`, `0x35`, `0x3F`) | [st.com](https://www.st.com/resource/en/datasheet/lis2dw12.pdf) | `5208623aa91c63a33be0e930518c20f5210c4eb76932350f35369687ae1d0dd5` |
| `ST_LIS3DH_DocID17530-Rev2.pdf` | ST LIS3DH (DocID17530 Rev 2) | RY03 | The image contains a separate SPI driver named `lis3dh_spi.c`, and helper routines branch on ID `0x33`, the LIS3DH's WHO_AM_I (the boot check treats `0x33` as a failure, so how this part is used isn't clear) | [st.com](https://www.st.com/resource/en/datasheet/lis3dh.pdf) | `852bfcf1a993f04cc147f26a26612a22fdc307c234f3e53d2c24c850ad421533` |

## Still missing

**RF03 board**

- **VC30F register map:** no Vcare document with registers is public. The setup comes from the stock firmware ([vc30f.md](../../docs/re/R02_3.00.06_240523/vc30f.md)) and Espruino's VC31B driver; to confirm with an I²C trace.
- **RF03 reference manual** (peripheral registers, flash controller, boot): none is public. The BlueX SDK's `doc/编程手册.pdf` (in `references/bx3-sdk`) is an SDK programming guide, not a chip manual; the SDK's register headers are the nearest thing to one.
- **Charger IC** at I²C `0x07`: the part isn't identified. Read the marking off the bench ring.
- **Battery:** the cell's datasheet (capacity, discharge curve, cut-off). Only "17 mAh LiPo" is known.

**RY03 board**

- **TYHX HX3918** (PPG sensor, I²C `0x44`, chip ID `0x27`): no public datasheet (searched 2026-12-23). It was identified from a vendor driver (`hx3918.c` in [HK-bruc1/jl_ac701N_ear](https://github.com/HK-bruc1/jl_ac701N_ear/tree/main/SDK/apps/common/device/sensor/hr_sensor/hx3918), which has no licence, so it is read for register facts only) that matches the RY03 driver register for register ([sensors.md](../../docs/re/RY03_3.00.28_250401/sensors.md)). Two TYHX datasheets that were checked are **not** this part: HX3690Q (ID `0x69`) and HX3605 (ID `0x25`).
- **The Realtek SoC:** the exact part (RTL8762 family) isn't known.
- **The accelerometers probed at I²C `0x20`:** detection keeps whatever WHO_AM_I (`0x0F`) a chip at `0x20` returns. The code sets up `0x28`, accepts `0x48`, and names `0x33` and `0x15` in helper routines. None is identified: `0x33` is the LIS3DH's ID, but the LIS3DH's own I²C addresses are `0x18`/`0x19` ([sensors.md](../../docs/re/RY03_3.00.28_250401/sensors.md)).
- **Charger IC** and **battery:** not identified; no charger driver was found in the code read so far.

**Checked and not added:** the Silan SC7A20H (v0.7) is register-compatible with the SC7A20 and also answers WHO_AM_I `0x11`, so both firmwares would treat it as an SC7A20. Its VERSION register (`0x70`) reads `0x28`, and the RY03's detection reads `0x70` at `0x19`, but only to see whether a chip answers there: the ID it keeps comes from `0x0F`. Nothing ties an SC7A20H to either ring, so its datasheet isn't here.
