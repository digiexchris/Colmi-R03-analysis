# Sensors: PPG, wear detection and accelerometer (RY03 3.00.28)

All findings are **inferred** (static analysis of `RY03_3.00.28_250401.bin`). Addresses are in the RY03 image (linked at `0x824000`).

## PPG sensor: not a VC30F

RY03 drives a different PPG chip from the R02's Vcare VC30F.

| Item | RY03 | R02 (VC30F) |
| --- | --- | --- |
| I²C address (7-bit) | **`0x44`** (`PPG_WriteReg` `0x83082a`, `PPG_ReadRegs` `0x83085c`, through the bus functions `0x82f990` and `0x82fa5c`, under a ROM mutex `0x133f4`/`0x1341c`) | `0x33` |
| ID check | Write register `0x01 = 0`, wait 5 ms, read register `0x00`; it must be **`0x27`** (`PPG_CheckId` `0x8308a6`, 3 tries; `0x831efa`, 10 tries) | Register `0x00` = `0x21` |
| FIFO | Count in register `0x40`, data port register `0x41`, 3 bytes per sample (`PPG_ReadFifo` `0x8308e4`) | Window register `0x80` |

The VC30F's default register block (`00 FD 8A …`, `80 23 57 57 27 16 56 16 00`) doesn't occur anywhere in the RY03 image, and no sensor name strings exist.

**Which chip: the Tianyihexin (TYHX) HX3918** (identified 2026-12-23, inferred). No HX3918 datasheet is public, but TYHX's driver for it (`hx3918.c` in the JieLi SDK copy [HK-bruc1/jl_ac701N_ear](https://github.com/HK-bruc1/jl_ac701N_ear/tree/main/SDK/apps/common/device/sensor/hr_sensor/hx3918), read for register facts only: it carries no licence) matches the RY03 driver point for point:

- the ID check writes `0x01 = 0` and reads register `0x00`, which must be `0x27` (`HX3918_ID`; the driver also accepts `0x28`, `HX3917_ID`, which RY03 doesn't);
- the FIFO count is register `0x40` and the data port `0x41`, 3 bytes and 21 bits per sample, reading (count − phases) / phases whole groups so one group stays in the FIFO;
- when the count was 64 (FIFO full), the same register-`0x3D` save, zero, 5 ms wait and restore, and a flag to discard one 3-byte sample on the next read;
- "off" is `0x2A = 0`, `0x2B = 0`, `0x16 = 0`.

The RY03 setup also fits the register roles described for the HX3918 in [atc1441/ATC_SR08_Ring issue #10](https://github.com/atc1441/ATC_SR08_Ring/issues/10) (a Colmi-style ring with the same chip at `0x44`, ID `0x27`): phase enables `0x16 = 0F`, sample period `0x18`–`0x19 = 0x0500` (32000 / 1280 = **25 Hz**), LED on-times `0x1C`–`0x1F`, LED enables in `0x23` bits 7–4, LED currents `0x26`–`0x29`, and LED selection `0x2A = 20`, `0x2B = 10`. Two other TYHX parts at `0x44` were ruled out with their datasheets: the HX3690Q (ID `0x69`, FIFO at `0x15`) and the HX3605 (ID `0x25`, FIFO at `0x31`). The same SDK folder ships TYHX's own HR, HRV, SpO₂ and blood-pressure algorithm libraries for the HX3918, so the block-based library in RY03 ([hr-hrv.md](hr-hrv.md)) is probably TYHX's.

### Register use

- **Measurement setup** (`PPG_InitMeasure` `0x8321e8`), in order:
  - `0x16=0F 0x17=F5 0x18=00 0x19=05 0x1A=00 0x1B=5E 0x1C=06 0x1D=06 0x1E=40 0x1F=40 0x20=00 0x21=00`
  - `0x23=AF 0x24=55 0x25=55 0x26=06 0x27..0x29=00 0x2A=20 0x2B=10 0x2C..0x2F=00 0x36=18 0x4E=00 0x6D=00`
  - `0xF0..0xFB = 22 28 04 70 32 89 2B 85 27 00 88 40`, then `0xF6=2B` again
  - `0x3D=83 0x3E=20 0x3C=1F 0x37=00 0x3B=00` then `0x3B=10`
  - `0x4D=01`, 5 ms, `0x4D=00`, 5 ms (a pulse, probably a reset or FIFO clear), then `0x832ab4`.
- **Wear-detect setup** (in `0x832b..`, around `0x832bb0`): `0x6A=00`, `0x55=30 0x57=2C 0x59=0C 0x5B=00 0x5D=25 0x5E=22 0x5F=11 0x66=08 0x67=00 0x68=08 0x69=00 0x6E=11 0x77=70`, `0x90=02`, `0x8F=00` or `03`, `0x95=00`, and in the second variant also `0x9C=00 0x85=0F 0xA3=FF 0xA4=0F 0x70=11`; finally `0x6A=03`. The wear thresholds are also programmed into the chip (`0x832a5c`).
- **Off** (`0x830ad8`): `0x2A=00 0x2B=00 0x16=00`, then `0x01`.
- **A trim routine** (`0x830baa`) reads `0x45`–`0x48`, writes them back under `0x4B=20`, and toggles `0x4B`–`0x4E`, when register `0x47` bits 7–6 are 0. Its purpose is unknown.
- **Levels** (`PPG_ReadLevels` `0x830a62`): 6 bytes from `0x02` and 6 from `0x08`, read as two 24-bit values each.

### FIFO samples

`PPG_ReadFifo` (`0x8308e4`) reads the count from `0x40` and does nothing until at least two slot groups are waiting. It then reads (count − slots) / slots whole groups, so **one group always stays in the FIFO**, as `count × 3` bytes from `0x41`. When the count is 64 (the FIFO is full), it saves register `0x3D`, writes 0 to it, waits (`0x8307e0(5)`), restores it, and sets a flag that makes the next read discard one 3-byte sample first; this looks like a FIFO reset after an overflow (checked 2026-12-23). Each sample is 3 bytes: a 21-bit value (low 16 bits plus 5 bits of the third byte), or a signed 20-bit value in a second mode, with **bits 5–6 of the third byte as a slot tag**. It uses the tag of the first sample to realign the buffer when a read starts mid-group.

### Modes

`PPG_SetMode` (`0x832546`) switches the chip: mode 0 runs the measurement setup and a 320 ms timer; mode 1 turns it off; modes 3 and 5 run the wear-detect setup and a 40 ms timer (5 is the "back to wear detection" mode); mode 4 stops wear detection; mode 2 calls `0x8324ac`.

## Wear detection

RY03 detects wear with the PPG chip both during and between measurements. The R02 checks contact only while the PPG runs (bug B-23 in the 3.00.06 synopsis).

1. **During a measurement** (`PPG_ReadBlock` `0x832852`): the 24-bit level from register `0x08` must lie in **100,000–400,000** (the code adds `−100000` and compares unsigned against `300001`). Three readings outside that band in a row switch the chip to mode 5.
2. **In wear-detect mode** (`PPG_WearDetect` `0x8325a8`): a 16-bit value (`0x832e28`) is compared with two thresholds in RAM, `g_WearOnThreshold` at `0x208474` (initial **1000**) and `g_WearOffThreshold` at `0x208478` (initial **800**). A counter from 0 to 5 gives hysteresis: readings below 800 count up, and the fifth makes the ring "not worn"; readings above 1000 count down to "worn"; readings in between change nothing. In factory state 3 it adds a second test with a double-precision factor of 0.3 (`0x3FD3333333333333`).
3. **On a change:** worn → modes 0 then 3 (and `0x83d178`); not worn → `0x8324ac`.
4. **What measurements see:** a "no contact" byte at RAM `0x20BC33` (measurement state `0x20BC30` + 3; read by `0x8312d8`). The sample handler `PPG_ProcessBlock` (`0x830ebc`) clears it on each block the driver reports as worn and sets it when the driver reports "not worn"; a failed ID check at measurement start also sets it (`0x8311f0`). The HR, HRV, stress and SpO₂ timers stop their run when it is set during their contact window ([hr-hrv.md](hr-hrv.md)). The driver's own worn state is RAM `0x20847D` (`0x20847C` + 1).

The thresholds' initial values come from the RW data that `APP_InitData` (`0x824450`) copies from the image ([memory-map.md](memory-map.md)). No code in the application writes them.

## Accelerometer

**I²C bus** (`0x82f6fc`, found 2026-12-24): I2C0 on pads `0x14` (SCL) and `0x15` (SDA), P2_4 and P2_5 in Realtek's numbering, at 300 kHz. After 30 failed transfers the bus is reset and set up again (`0x82f8de`). The charger at `0x07` is on the same bus ([power.md](power.md)).

**Detection** (`0x82e002`, read from the disassembly 2026-12-23) tries three I²C addresses in turn and keeps one ID byte:

1. **`0x19`:** it reads register `0x70` only to see whether a chip answers. If one does, it writes `0x21 = 0x44` (on the LIS2DW12, CTRL2: soft reset with address auto-increment), waits 50 ms and reads WHO_AM_I (`0x0F`). `0x44` is kept; **anything else is recorded as `0x11`** (SC7A20). A register-compatible Silan SC7A20H (WHO_AM_I `0x11`, VERSION `0x70` = `0x28`) would also end up as `0x11`.
2. **`0x1F`:** otherwise it soft-resets an STK8321 (`0x14 = 0xB6`), waits 100 ms and reads register `0x00`; `0x23` is kept.
3. **`0x20`:** otherwise it writes `0x3E = 0x01`, waits 25 ms, reads `0x0F` twice and keeps whatever it gets; for `0x48` it also sets bit 5 of register `0x10`.

The boot check `0x82e0ac` then succeeds for `0x48`, `0x44`, `0x11`, `0x23` and `0x28`, and fails for `0x33`, `0x15` and anything else. Helpers `0x82de38`, `0x82de82` and `0x82e118` also branch on `0x33`, `0x15` and `0x48`, so those parts have partial support. None of the IDs from address `0x20` is identified; `0x33` is the LIS3DH's WHO_AM_I, but the LIS3DH's I²C addresses are `0x18`/`0x19`.

`ACC_Init` (`0x82e778`) has setup branches for **`0x11`** (SC7A20, also in the R02 firmware), **`0x23`** (STK8321), **`0x28`** (a LIS3DH-style register map; its writes go to I²C `0x19`, although detection only keeps `0x28` from address `0x20`, which looks inconsistent) and **`0x44`**: very probably the **ST LIS2DW12**, whose WHO_AM_I is fixed at `0x44` and whose CTRL1, CTRL3, CTRL4_INT1, CTRL6, CTRL7 and wake-up registers (`0x20`–`0x25`, `0x34`, `0x35`, `0x3F`) are exactly what the `0x44` branch writes. A separate SPI driver exists (string `lis3dh_spi.c`), so some RY03 boards may use an ST LIS3DH-family part on SPI. The step detector and the shake gesture are the R02's ([steps-sleep.md](steps-sleep.md)).

## Open

- [ ] Confirm the HX3918 on a real RY03: register `0x00` at I²C `0x44` should read `0x27`. Its datasheet isn't public; the datasheets that are available are indexed in [references/datasheets/](../../../references/datasheets/README.md).
- [ ] Which accelerometer the owner's rings have, if they turn out to be RY03.
