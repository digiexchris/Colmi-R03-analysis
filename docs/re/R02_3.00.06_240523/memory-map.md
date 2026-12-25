# Memory map (stock R02 firmware 3.00.06_240523)

How the stock firmware lays out flash and RAM. Sources:

- `references/ATC_RF03_Ring/OTA_firmwares/R02_3.00.06_240523.bin` (OTA image).
- `references/ATC_RF03_Ring/Firmware_Dump/Flash_800000_3.0.06_Firmware.bin` (full 512 KB flash read from a ring running 3.00.06).
- `references/ATC_RF03_Ring/Firmware_Dump/ROM_0_first128k_Bootloader_BLE_stack.bin` (ROM).
- BlueX SDK3 v3.3.6.

All findings are **inferred** (static analysis and the dumps) unless marked otherwise.

## Address space

| Range | What | Notes |
| --- | --- | --- |
| `0x00000000`–`0x0001FFFF` | Mask ROM, 128 KB | BLE stack, kernel and C library. Symbols come from the SDK's `rom_syms_armcc.txt`; `ghidra_scripts/LoadRF03Rom.java` applies them |
| `0x00100000`–`0x0012FFFF` | SRAM | See "RAM" |
| `0x00800000`–`0x0087FFFF` | QSPI flash, memory-mapped, 512 KB | See "Flash" |
| `0x20110000`… | Peripherals | Bases from the SDK: SYSC_BLE `0x20111000`, DMAC `0x20120000`, TIMER `0x20130000`, WDT `0x20131000`, SYSC_CPU `0x20132000`, ADC `0x20136000`, SPIM0/1 `0x20140000`/`0x20141000`, UART0/1 `0x20143000`/`0x20144000`, IIC0/1 `0x20145000`/`0x20146000`, PWM `0x20147000`, GPIO `0x20148000`, SYSC_PER `0x20149000`, RTC `0x20200000`, SYSC_AWO `0x20201000`, QSPI `0x20300000` |

## Flash

The offsets below are from the flash base `0x800000`. The full dump has data only in `0x00000`–`0x1FFFF`, `0x70000`–`0x70FFF` and `0x7A000`–`0x7BFFF`; everything else is erased (`0xFF`).

| Offset | Size | Contents | Evidence |
| --- | --- | --- | --- |
| `0x00000` | 8 KB | Boot header (magic `"BX24"`) and the second-stage bootloader; the dump uses `0x0000`–`0x141F` | Dump; see [boot-ota.md](boot-ota.md) |
| `0x02000` | 4 KB | **Factory BLE MAC**, 6 bytes at `0x2000` (`39 d8 6c d6 15 d5` in the dump; the rest of the sector is erased). Copied to the device state at boot; if blank, the app programs a random MAC here (see "BLE MAC") | `0x80db60` |
| `0x03000` | ≈114 KB (`0x1CA0C`) | Application image, the same bytes as the OTA file from offset `0x100` | `Region$$Table` at `0x81f99c` |
| `0x20000`–`0x4BFFF` | — | Erased in the dump; unused | |
| `0x4C000`–`0x6BFFF` | 128 KB | OTA staging. `ota_base = 0x4C000` and `data_base = 0x6C000` come from the boot header; the bootloader passes them to the app, which stores them at `0x12DAC4`/`0x12DAC8` (`0x81e94c`) (corrected in the 2026-12-22 audit) | Inferred, see [boot-ota.md](boot-ota.md) |
| `0x6C000`–`0x7BFFF` | 64 KB | **Data area.** The flash-write wrapper `0x818a76` refuses any address outside it | `0x818a76` |
| `0x70000` | 8 KB | Activity log: 16 × 512 B day records | Descriptor `0x81f4e8` |
| `0x72000` | 4 KB | Sleep log: 32 × 128 B | Descriptor `0x81f4f4` |
| `0x73000` | 8 KB | HR log: 16 × 512 B | Descriptor `0x81f3fc` |
| `0x75000` | 4 KB | SpO₂ log: 32 × 128 B | Descriptor `0x81f408` |
| `0x76000` | 4 KB | Record list used by commands 0x0C, 0x0D and 0x0E: 32 × 128 B | Descriptor `0x81f414` |
| `0x77000` | 4 KB | Stress log: 32 × 128 B | Descriptor `0x81f44c` |
| `0x7A000` | 4 KB | Settings block, 200 bytes, valid when byte 0 is `0x02` | `0x81bcfc`, `0x81bbe8` |
| `0x7B000` | 4 KB | Device state block, 0x88 bytes: counters, the BLE name `"R02_…"` and the MAC | Save `0x810a84`, erase `0x810a4c` |

The record formats are in [log-formats.md](log-formats.md).

Flash primitives:

- `0x818a30(addr, buf, len)` reads.
- `0x818a5e(addr)` erases a 4 KB sector.
- `0x818a76(addr, buf, len)` programs, but only inside the data area. It calls `0x810f48`, which the OTA writer also uses.

## RAM

The scatter loader at reset (`Region$$Table` at `0x81f99c`) copies:

| From flash | To RAM | Length | Contents |
| --- | --- | --- | --- |
| `0x803000` | `0x100000` | `0x100` | Vector table copy |
| `0x803100` | `0x100100` | `0x1DA4` | All zeros: the SDK kernel's state (`bx_kernel`: a queue of 128 messages, the timers and the task table, between guard words at `0x100100` and `0x101EA0`). Corrected 2026-12-24: it isn't code |
| `0x804EA4` | `0x101EA4` | `0x1BD8` | RAM code: the flash and QSPI driver, DMA, clock gating, sleep entry and exit, and the BLE sleep patches. It must run from RAM because flash or the cache is off while it works |
| `0x806A7C` | `0x103A7C` | `0x764` | Initialised data (`.data`) |

- **Zero-initialised:** `0x1041E0` (`0x6CC0` bytes), `0x129DC8` (`0x410` bytes) and `0x12A1D8` (`0x38E4` bytes).
- **Stack:** the initial stack pointer is `0x10BFA0`.
- **Reset vector:** `0x81E93D`.
- `EM_START` (BLE exchange memory) is cleared by `0x81e94c`.

### Notable RAM variables

| Address | Meaning | Used by |
| --- | --- | --- |
| `0x1041E0` | System state: byte 0 = 1 soft-off (set by `0x81be60`), 3 ready (`0x80c528`, `0x8197ea`), 5 about to reset (`0x81be3e`, `0x81befe`); byte 2 = time set since boot; byte 3 = raw-stream mode (set by command 0xC5); byte 4 = flag (command 0xC8) | `0x809f4c`, dispatcher |
| `0x104288`–`0x104291` | Device-state block +0x7C to +0x85 (flash `0x7B07C`): VC30F calibration values: either the higher level (+0x7C), lower level (+0x7E) and their difference (+0x80, `0x10428C`) as u16s, or the lower level (+0x82), higher level (+0x83) and midpoint − 5 (+0x85, `0x104291`) as bytes. Learned during the factory raw-PPG run (mask 0x40, VC30F mode 6) while zero ([vc30f.md](vc30f.md)), zeroed by `[A1, 01]`, saved with the block by `0x810a84`, reported by factory command 0xA0. The dump holds `22 01 68 ac 00 85` at +0x80. If `0x10428C` or `0x104291` is zero, command 0x69 runs the factory wipe | `0x810a58`, `0x80c9c8`, `0x80a2c8` |
| `0x103D64` | User profile: +2 adjusted height, +3 weight, +4 gender, +5 activity mode, +0xC weight factor W% | `0x817294`, `0x80b17c` |
| `0x105C18`, `0x105E1C`, `0x12DAC4` | OTA write offset, OTA buffer, OTA base address | `0x80f0ec` |
| `0x105FAC` | Manual-measurement state: +7 type, +8 action, +9 tick count, +0xC timer | `0x80a2c8`, `0x808b74` |
| `0x10615C` | Deferred command queue: 10 × 16 B, read/write indices at +0/+2 | `0x80d1f0`, `0x80d100` |
| `*0x80d728` | Transmit queue: 128 × 16 B | `0x80d700` |
| `0x106A2C` | V2 reassembly buffer | `0x813324` |
| `0x107560` / `0x107BA4` | V2 request queue: indices / 1 KB data | `0x8134c0`, `0x81343c` |
| `0x109310`, `0x10936C` | Measurement results: +2 HR, +4 SpO₂, +5 no contact (1 = no contact), +6 algorithm state (2 = done) | `0x81241c` and the functions around it |
| `0x109260` | VC30F configuration: +0 period (ms), +2 sample rate (Hz), +4 work mode | `0x81d89c` |
| `0x109904` | Sleep session being built (100 B) | `0x81abc4` |
| `0x1098D0` / `0x1098D4` | Sleep detector: per-minute counters / state | `0x819d0c` |
| `0x109970` | Today's activity totals: +4 steps, +0x14 kcal, +0x1C distance ×100, +0x30, +0x38 | `0x81a9ac` and nearby |
| `0x109B28`, `0x109C28` | Step-detector state | `0x81704c`, `0x816eb0` |

## Time base

- The device RTC counts **seconds since 2000-01-01 00:00 local time**. `0x81c24c` converts from Unix time by subtracting `946684800` (`0x386D4380`).
- The day number is `seconds / 86400` (`0x811a1c`). Every log record is keyed by it. For example, the first activity record in the dump is day `0x22E1` = 8929, which is 2024-06-12.
- `0x811a04` gives the minute of the day.

## BLE MAC

Found 2026-12-23 (`0x80db60`, called from four places during BLE set-up). The MAC is kept in the device-state block at +0x26–+0x2B (`0x104232`; its RAM copy starts at `0x10420C`):

1. If byte +0x26 is non-zero, the stored MAC is used as it is.
2. If the stored MAC is `00 00 10 20 10 B5` (apparently an SDK default), a random one is made (`0x818b74`: seeds `rand()` with the word at `0x20200000` XOR the word at `0x104F54`, then takes six `rand()` bytes) and the device state is saved.
3. If the stored MAC is empty (+0x2B = 0), it is read from flash `0x2000` (`0x1033ba`). If that is blank (`FF…FF`), a random MAC is made the same way and **programmed into flash `0x2000`** (`0x810f48`, SPI page program, no erase). If it reads `00 00 10 20 10 B5`, a random one replaces it in the device state.

In atc1441's dump both copies hold `39 d8 6c d6 15 d5`. Inferred.

**Rewrite:** read the MAC from flash `0x2000` (falling back to the device-state copy) and never erase that sector, so Gadgetbridge keeps recognising the ring. The bootloader ends at `0x141F`, so the sector holds only the MAC.

## Board wiring (GPIO and I²C)

Recovered from the GPIO and I²C driver calls (added 2026-12-23). All **inferred**; the pin roles follow from which handler each pin's interrupt calls. The driver functions are the BlueX SDK's (`bxd_gpio.c`, `bxd_iic.c`), and the mode and pull values decode with the SDK's enums. 3.00.17 makes the same calls ([../R02_3.00.17_240903/README.md](../R02_3.00.17_240903/README.md), "Hardware audit").

| Pin | Role | Set-up | Where |
| --- | --- | --- | --- |
| 2 | I²C SCL (IIC0) | Input with pull-down for the bus check, then handed to IIC0 | `BOARD_InitializeGpioAndI2cBus` (`0x811bc0`) |
| 15 | I²C SDA (IIC0) | As pin 2 | `0x811bc0` |
| 17 | VC30F INT | Input, pull-up, external interrupt on the falling edge (mode 12) | `0x811bc0`; handled by `VC30F_HandleGpioInterrupt` (`0x812490`, tests status bit 17) |
| 22 | Charger IC INT (probably) | Input; pulled down, set to falling edge with its interrupt disabled, then after a 400-count delay switched to pull-up (`CHARGER_InitializeInterruptPin`, `0x80f3ac`). Enabled after the charger answers its ID check (`0x80f5d0`) | Its interrupt only sets a flag (`CHARGER_HandlePinInterrupt`, `0x80f494`) |
| 23 | Accelerometer INT | Input, pull-down, external interrupt on the rising edge (mode 11) | `0x811bc0`; `ACCEL_ProcessFifoSamples` (`0x817a78`) tests status bit 23 |

- **GPIO block** `0x20148000`; the input register is at `+0x50` (`GPIO_ReadInputPort`, `0x80e364`). Pull enable and select are in the always-on block's `GPIOPE`/`GPIOPS` (`GPIO_SetPinPull`, `0x80e408`: 0 = up, 1 = down, 2 = none).
- **Interrupt dispatch:** one callback (`GPIO_DispatchPinInterrupt`, `0x80dcf4`, registered by `0x80deb0`) routes pin 17 to the VC30F code (`0x8124e8`), pin 22 to `0x80f494`, and pin 23 to the accelerometer: it disables the pin's interrupt, posts an event (`0x8111b8(0, 23)`), and re-enables it.
- **I²C bus:** everything (VC30F `0x33`, the accelerometers, the charger `0x07`) is on **IIC0** (`0x20145000`). IIC1 (`0x20146000`) has driver code but no caller sets it up. IIC0 is set to master (`IIC_SetMasterMode(0)`, `0x80e748`), **400 kHz** (`IIC_SetBusSpeed(1)`, `0x80e85c`; the timing table at RAM `0x103d10`, copied from flash `0x806d10`, gives 40/30/3/6 at 32 MHz), 7-bit addresses (`IIC_SetAddressBits(0)`, `0x80e704`).
- **Bus recovery at boot:** if SCL reads high and SDA low (a slave holding the bus), pin 2 is made an output and toggled 9 times before IIC0 takes the pins.
- **No other pins:** the driver is called for pins 2, 15, 17, 22 and 23 only, so there is no GPIO-driven LED, button or motor (the only light is the VC30F's LED). The battery is read on the ADC ([power.md](power.md)).
- **To confirm on the bench ring:** pin numbers against the board, and whether pin 22 is really the charger's INT.

## Audit (2026-12-22)

Static only, so every finding stays **inferred**.

Corrected: the device-state block at `0x7B000` is saved whole by `0x810a84` (erase, mark valid, write); `0x810a4c` only erases it. From the independent reviewer, re-checked against the code: OTA staging is `0x4C000`–`0x6BFFF`; `0x10428C` is calibration-like device-state data, not a wear flag; a third zero-initialised RAM region; `0x75000` isn't read by command 0x14.

**Rewrite rule:** our firmware must never erase or reuse the device-state sector at flash `0x7B000`. It holds the per-ring VC30F calibration. The stock firmware relearns it from PPG samples when it's zero, but the levels it learns probably depend on what the sensor sees during that run (likely a factory fixture), so a relearned value may not match the original. Back it up, with the rest of the stock flash, over SWD before the first custom flash. If it's lost and stock is later restored, the first manual HR or SpO₂ request from Gadgetbridge wipes the stock settings and logs.

Re-review (2026-12-23), confirmed against the code: `0x10936C` +5 is "no contact" (1 = not worn); the calibration fields at `0x104288`–`0x104291` hold one of two layouts (see vc30f.md).
