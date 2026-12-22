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
| `0x00000` | 12 KB | Boot header (magic `"BX24"`) and the second-stage bootloader | Dump; see [boot-ota.md](boot-ota.md) |
| `0x03000` | ≈114 KB (`0x1CA0C`) | Application image, the same bytes as the OTA file from offset `0x100` | `Region$$Table` at `0x81f99c` |
| `0x20000`–`0x6BFFF` | — | Erased in the dump. Probably OTA staging (the literal `0x40000` is in `0x81e94c`; the SDK example stages at `0x40000`) | Inferred, see [boot-ota.md](boot-ota.md) |
| `0x6C000`–`0x7BFFF` | 64 KB | **Data area.** The flash-write wrapper `0x818a76` refuses any address outside it | `0x818a76` |
| `0x70000` | 8 KB | Activity log: 16 × 512 B day records | Descriptor `0x81f4e8` |
| `0x72000` | 4 KB | Sleep log: 32 × 128 B | Descriptor `0x81f4f4` |
| `0x73000` | 8 KB | HR log: 16 × 512 B | Descriptor `0x81f3fc` |
| `0x75000` | 4 KB | SpO₂ log, plus the list read by command 0x14: 32 × 128 B | Descriptor `0x81f408` |
| `0x76000` | 4 KB | Record list used by commands 0x0C, 0x0D and 0x0E: 32 × 128 B | Descriptor `0x81f414` |
| `0x77000` | 4 KB | Stress log: 32 × 128 B | Descriptor `0x81f44c` |
| `0x7A000` | 4 KB | Settings block, 200 bytes, valid when byte 0 is `0x02` | `0x81bcfc`, `0x81bbe8` |
| `0x7B000` | 4 KB | Device state block, 0x88 bytes: counters, the BLE name `"R02_…"` and the MAC | `0x810a4c`…`0x810aa8` |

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
| `0x803100` | `0x100100` | `0x1DA4` | RAM code, run from SRAM for speed or for flash-busy safety |
| `0x804EA4` | `0x101EA4` | `0x1BD8` | RAM code, second part |
| `0x806A7C` | `0x103A7C` | `0x764` | Initialised data (`.data`) |

- **Zero-initialised:** `0x1041E0` (`0x6CC0` bytes) and `0x129DC8` (`0x410` bytes).
- **Stack:** the initial stack pointer is `0x10BFA0`.
- **Reset vector:** `0x81E93D`.
- `EM_START` (BLE exchange memory) is cleared by `0x81e94c`.

### Notable RAM variables

| Address | Meaning | Used by |
| --- | --- | --- |
| `0x1041E0` | Link/app state: byte 0 = link state (3 = connected and ready); byte 3 = raw-stream mode (set by command 0xC5); byte 4 = flag (command 0xC8) | `0x809f4c`, dispatcher |
| `0x10428C` | Wear/contact state for manual measurements | `0x80a2c8` |
| `0x103D64` | User profile: +2 adjusted height, +3 weight, +4 gender, +5 activity mode, +0xC weight factor W% | `0x817294`, `0x80b17c` |
| `0x105C18`, `0x105E1C`, `0x12DAC4` | OTA write offset, OTA buffer, OTA base address | `0x80f0ec` |
| `0x105FAC` | Manual-measurement state: +7 type, +8 action, +9 tick count, +0xC timer | `0x80a2c8`, `0x808b74` |
| `0x10615C` | Deferred command queue: 10 × 16 B, read/write indices at +0/+2 | `0x80d1f0`, `0x80d100` |
| `*0x80d728` | Transmit queue: 128 × 16 B | `0x80d700` |
| `0x106A2C` | V2 reassembly buffer | `0x813324` |
| `0x107560` / `0x107BA4` | V2 request queue: indices / 1 KB data | `0x8134c0`, `0x81343c` |
| `0x109310`, `0x10936C` | Measurement results: +2 HR, +4 SpO₂, +5 worn, +6 algorithm state (2 = done) | `0x81241c` and the functions around it |
| `0x109260` | VC30F configuration: +0 period (ms), +2 sample rate (Hz), +4 work mode | `0x81d89c` |
| `0x109904` | Sleep session being built (100 B) | `0x81abc4` |
| `0x1098D0` / `0x1098D4` | Sleep detector: per-minute counters / state | `0x819d0c` |
| `0x109970` | Today's activity totals: +4 steps, +0x14 kcal, +0x1C distance ×100, +0x30, +0x38 | `0x81a9ac` and nearby |
| `0x109B28`, `0x109C28` | Step-detector state | `0x81704c`, `0x816eb0` |

## Time base

- The device RTC counts **seconds since 2000-01-01 00:00 local time**. `0x81c24c` converts from Unix time by subtracting `946684800` (`0x386D4380`).
- The day number is `seconds / 86400` (`0x811a1c`). Every log record is keyed by it. For example, the first activity record in the dump is day `0x22E1` = 8929, which is 2024-06-12.
- `0x811a04` gives the minute of the day.
