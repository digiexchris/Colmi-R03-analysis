# Memory map, storage and OTA (RY03 3.00.28)

All findings are **inferred** (static analysis). Addresses are in the RY03 image.

## The OTA file

`RY03_3.00.28_250401.bin` (118,116 bytes) is a 0x50-byte Colmi wrapper followed by the image:

| Offset | Size | Value | Meaning |
| --- | --- | --- | --- |
| `0x00` | 4 | `0x81BDC3E5` | Magic (checked by `OTA_WriteChunk`) |
| `0x04` | 4 | `0x0001CD14` | Image length |
| `0x08` | 4 | `0x0001CD14` | Image length again |
| `0x0C` | 4 | `0x00AD1575` | **Byte sum of the image** (verified: the sum of the 0x1CD14 bytes after the wrapper) |
| `0x10` | 32 | `RY03_3.00.28_250401` | Version string |
| `0x30` | 32 | `RY03_V3.0` | Hardware string (checked for OTA type 1) |

The image starts with Realtek's own header at `0x824000` (the file offset `0x50` maps there) and the code at `0x824400`, a stub that jumps to `SystemInit` (`0x824664`, the Realtek SDK's). It ends at `0x840D14`. The header names `0x824400` as both execution and load base.

Other header fields (read 2026-12-25 with the SDK's `T_IMG_HEADER_FORMAT`, inferred): image ID `0x2793`, payload length `0x1C914`, SDK version 1.4.1. The encryption flag and the "check integrity at boot" flag are both clear, and the 260-byte RSA public key field at `0x70` is all zero, so stock images are very probably unsigned. The CRC-16 field is 0, which by the SDK's comment selects the SHA-256 at `0x174` instead. What that hash covers isn't known: no contiguous range from the header or payload to the end of the image reproduces it, with the hash field included, zeroed or skipped. atc1441's RTL8762E firmware also calls the algorithm unknown.

## CPU and address space

- **SoC: Realtek RTL8762E** (identified 2026-12-24; inferred, static analysis). The RTL8762E SDK's ROM symbol table, from [atc1441/ATC_RTL_BLE_OEPL](https://github.com/atc1441/ATC_RTL_BLE_OEPL) (commit `6b3b782`, `ATC_RTL_BLE_OEPL_8762ESL/sdk/lib/rom_symbol_gcc.axf`), names all 79 ROM functions the application calls (795 calls), for example `SystemCall_Stack` at `0x4926`, `__aeabi_memcpy` at `0x3f848` and `os_mutex_take` at `0x133f4`; the RTL8762A (Bee1) and RTL8762C tables match none of them. The RTL8762E is an ARMv6-M (Cortex-M0+) part, which fits the application using only Thumb-1 instructions (no `umull`, no Thumb-2 data processing). Which package (RTL8762E**SL**, **MF**, **KF** …) is not known.
- **ROM:** `0x000000`–`0x05FFFF`. No ROM dump exists, but `ApplyRomSymbols.java` named the 71 ROM functions in the Ghidra program and added the table's 350 other symbols as labels, from the SDK table above.
- **Flash:** memory-mapped from `0x800000`; the application at `0x824000`–`0x840D14`.
- **RAM:** the Ghidra block is `0x200000`–`0x21FFFF`, plus buffer RAM near `0x28D000`. Realtek's memory guide (read 2026-12-25) gives the real sizes: 88 KB of data RAM at `0x200000`–`0x215FFF`, then 8 KB of cache that can be used as RAM up to `0x217FFF`, and 16 KB of buffer RAM at `0x280000`. The application's part starts at `0x207C00`, which leaves it 57 KB including the shared heap. The guide also gives the ROM as 272 KB (`0x0`–`0x43FFF`).
- **Peripherals:** from `0x40000000` (the ADC at `0x40010000`, [power.md](power.md)).

The Ghidra program `Colmi-RY03` / `RY03_3.00.28_250401.bin` is set up with these blocks by `ghidra_scripts/SetupRTL8762.java`.

`ram_init` (`0x824450`) sets up RW data: it copies `0x7D8` bytes from `0x8401E8` to `0x207C00` and `0x28C` bytes from `0x8409C0` to `0x2083D8`, and zeroes `0x5634` bytes at `0x208664`. Strings at `0x83f688` and `0x83f68d` read `2.09`, and one at `0x83f692` reads `Feb 04 2015`: the version and date of **miniLZO 2.09**, whose code is at `0x82b838`–`0x82c5bf` (identified 2026-12-24).

## Code from other vendors

Identified 2026-12-24 by comparing the image with the Realtek SDK copy in `references/MIOT-RTL8762E-B12G` (inferred, static analysis):

- **Realtek SDK 1.4.1, compiled with Keil (armcc 5.06).** The firmware prints SDK version 1.4.1.0 with the same build time as that copy. 204 of the 244 functions of its Bluetooth library (`gap_utils.lib`) are in the image byte for byte. The peripheral drivers, start-up, `dfu_flash.c` and the battery service follow the SDK's sources, and `main` and the tasks follow its `ble_peripheral` sample.
- **miniLZO 2.09** (GPL-2.0), compressor and decompressor. Nothing in the image calls the decompressor.
- **Two PPG libraries:** one for heart rate, HRV and stress (its state is reached through `0x20851c`) and a separate one for SpO₂ (`0x83d948`–`0x83ead8`, state at `0x20c144` through `0x2084e0`). They have quarter-sine tables at `0x83faf8` (375 entries) and `0x83fc6f` (256). Their author isn't named in the image.
- **Leftovers:** touch-panel code and many other functions are present but never called.

The decompiled code in [../ghidra/decompiled/](../ghidra/decompiled/README.md) keeps all of this under `src/vendor/`, apart from `main` and the tasks, which Colmi adapted.

## Storage

Each record region is described by its own 12-byte descriptor `{base, size, (record size << 16) | segment size}`, not by one contiguous table (corrected 2026-12-23): activity at `0x83f6a0` (`{0x874000, 0x2000, 0x2001000}`), sleep at `0x83f6ac` (`{0x876000, 0x1000, 0x800800}`), SpO₂ at `0x83f6e0`, HR at `0x83f6ec`, stress at `0x83f724` (`{0x87B000, 0x1000, 0x1000800}`) and HRV at `0x83f730`. The first is labelled `g_StorageRegions` in Ghidra.

| Region | Size | Record | Contents | Writer / reader |
| --- | --- | --- | --- | --- |
| `0x874000` | 8 KB | 512 B | Per-day hourly activity, 12-byte entries | `ACT_SaveHour` `0x82d2ba`; V2 0x12 |
| `0x876000` | 4 KB | 128 B | Per-night sleep summary (100 bytes used) | `SLEEP_SaveSummary` `0x82d314`; V2 0x11 |
| `0x877000` | 4 KB | 128 B | Per-day SpO₂ hourly max and min | `SPO2_StoreMinMax` `0x82fd4e`, `0x82ff04`; V2 0x2A (`0x82fe3a`) |
| `0x878000` | 8 KB | 512 B | Per-day periodic HR | `HR_StorePeriodic` `0x82ff4c`, `0x82ff8a`, `0x83013c` |
| `0x87B000` | 4 KB | 256 B | Per-day stress, half-hour slots | `STRESS_Store` `0x8303e8`; 0x37 |
| `0x87C000` | 4 KB | 256 B | Per-day HRV, half-hour slots (only those at minute 0 are filled) | `HRV_Store` `0x830598`; 0x39 |
| `0x872000` | 2 × 4 KB | 128 B at 256-byte steps | Workout records (sports mode), up to 10 kept; the two pages are used alternately | `SPORT_SaveWorkout` `0x82c7f8` (only workouts of 60 s or more); V2 0x41 |

The generic record writer is `0x827382(region, …, day, offset, data, length)`; the matching reader is `0x827414`. The record field layouts weren't decoded beyond what the V2 senders show. Compared with the R02 (32 × 128 B per type, 8–15 days, B-27), the regions are similar in size. The HRV and stress records are 256 bytes, so their 48 half-hour slots (`+4` to `+195`) fit, unlike the R02's 128-byte stress record (B-06).

**Settings:** a 0xE8-byte block is compared with its flash copy at the top of every hour and rewritten only when it differs (`SETTINGS_SaveIfChanged` `0x82716a`). Where it lives in flash, and whether a factory calibration area like the R02's `0x7B000` exists, weren't traced.

## OTA

RY03 updates through the **QRing V2 service**, data IDs 1–7 (`QRING_V2Dispatch` `0x82b15c`):

1. **ID 2** (`OTA_Start` `0x82ac92`, 9 bytes): `[type, length (u16, then 2 more bytes as bits 16–31), u16, u16]`. The type must be 1 or 4, and `length − 0x2800` must be below `0x22851`: the declared length (wrapper included) is `0x2800`–`0x25050` bytes, so the image after the wrapper is at most `0x25000` bytes, which ends exactly at `0x872000`, the start of the workout region.
2. **ID 3** (`OTA_WriteChunk` `0x82ad2a`): `[seq (u16), data]`. The sequence number must be the previous one plus 1, and a chunk at most `0x600` bytes. The first chunk carries the 0x50-byte wrapper: its magic must be `0x81BDC3E5`, and for **type 1** its hardware string must be `RY03_V3.0`. The staging area at **`0x84D000`** is erased page by page and written. The last chunk's length isn't checked against the declared length, so that limit doesn't fully bound the writes (B-04); the rewrite must check every chunk against the space left.
3. **ID 4** (`OTA_CheckLength` `0x82ae26`): succeeds if the bytes received equal the declared length minus 0x50.
4. **ID 5** (`OTA_Finish` `0x82ae62`): saves state and reboots, leaving the install to Realtek's boot code.
5. IDs 1 and 7 only acknowledge; ID 6 falls to the default status-0 reply.

**The application never checks the byte sum** in the wrapper; whether the boot code checks it (or anything else) is unknown, because the boot code isn't in the OTA file. A **type 4** update skips the hardware-string check. This OTA path is Colmi's own, so atc1441's RF03 web flasher doesn't apply. An RF03 image fails this path's magic check (its header starts `0x12345678`), and couldn't run on this chip anyway. What an RF03 ring does with a RY03 file depends on its bootloader's checks ([../R02_3.00.06_240523/boot-ota.md](../R02_3.00.06_240523/boot-ota.md)).
