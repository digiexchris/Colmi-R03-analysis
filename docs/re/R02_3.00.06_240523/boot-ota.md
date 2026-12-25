# Boot and OTA (stock R02 firmware 3.00.06_240523)

How the stock ring boots and accepts new firmware over BLE. Sources:

- The full flash dump `references/ATC_RF03_Ring/Firmware_Dump/Flash_800000_3.0.06_Firmware.bin`.
- The OTA images.
- atc1441's header description (`references/ATC_RF03_Ring/OTA_Firmware_Header_description.png`) and web flasher.
- BlueX SDK3 v3.3.6: `components/bluex/ble/profiles/bxotas*.c`, `components/bluex/ble/controller/driver/ota_image.h`.

All findings are **inferred** unless marked otherwise.

## OTA file format (atc1441, matches the stock files)

```text
0x00  u32 0x12345678          start marker  (SDK OTA_AVAILABLE_FLAG)
0x04  u32 CRC-32 of bytes 0x100..end
0x08  u32 length of the image from 0x100
0x0C  u32 length again
0x10  char[32] firmware version  "R02_3.00.06_240523"
0x30  char[16] hardware version  "R02_V3.0"
0x40  zero padding to 0x100
0x100 application image (runs at flash 0x803000; first word = initial SP 0x10BFA0, second = reset 0x81E93D)
```

The QRing app and atc1441's flasher compare the hardware string `R02_V3.0` (also returned by factory command 0x9E). The firmware version string is returned by factory command 0x93.

## OTA transport

OTA isn't part of the 16-byte QRing protocol. **The working path is Colmi's own, over V2 frames** (next section). The BlueX SDK's `bxotas` service is compiled in too, but it is never started.

**Corrected 2026-12-25 (inferred):** earlier notes called `bxotas` the main path. The application asks the BLE stack for only three services (message `0xD1B`): device information, V1 and V2 (list at `0x81f4ac` in 3.00.17). Nothing calls the code that creates service `0x2600`; it is only reachable through the profile's own table, which the stack never gets. To confirm on a ring, list its GATT services: `0x2600` should be missing.

### The unused `bxotas` service

Kept here because it writes the same staging format:

- GATT service **`0x2600`** (`ATT_SVC_BXOTA`), which `0x80f144` would create. It has a control characteristic (write, indicate) and a data characteristic (write without response).
- **Control handler** `0x80f680`:
  - Opcode 0 starts a transfer: `u16` segment parameters, `u32` (CRC), `u32` image length. It's accepted only as a write request. The app task then erases the staging area (`bxotas_erase_flash`, `length + 0x100` plus the header).
  - Opcode 2 starts a new block (SDK `OTA_NEW_BLOCK_CMD`): it stores the block id and clears the ack map.
  - Opcode 3 ends the transfer. `0x818f3c` is the SDK's `request_validity_check`: it only checks that a transfer is in progress (state 2) on the same connection. Then `0x80f0ec` (`bxotas_image_validation`) writes the 12-byte `ota_image_header` `{0x12345678, crc32, length}` at the staging base, using the CRC **the phone sent**.
  - **The application never computes or checks the CRC** (corrected in the 2026-12-22 audit; an earlier version said opcode 3 verifies the image). The bootloader checks it before installing (see "Boot").
- **Data** is buffered 256 bytes at a time and programmed with `0x810f48` at `ota_base + 0x100 + offset` (`0x80f1ac`).
- **Staging base:** `ota_base` = flash **`0x4C000`**, from the boot header's `app_info` `{0x4C000, 0x6C000}` at flash `0x10`. The bootloader passes it to the app (`r0` → app_info, `r3 = 0x3399`), and `0x81e94c` stores it at RAM `0x12DAC4` (`data_base` at `0x12DAC8`). The staging window is `0x4C000`–`0x6BFFF`, **128 KB** (corrected in the 2026-12-22 audit; earlier notes guessed `0x40000` from the SDK example).
- **Size limit:** an image must fit in 128 KB − 0x100. `bxotas` doesn't check this, so a larger image would overwrite the data area at `0x6C000`. The V2 path below does check it.

## The working OTA path: V2 frames

Found in the 2026-12-22 audit. The application accepts an image over the QRing V2 service, through the slot dispatcher `0x813754` (state at `0x106F44`, replies as V2 frames via `0x8132ec`):

| Type | Handler | Meaning |
| --- | --- | --- |
| 2 | `0x8135c8` | Start: 9-byte payload; byte 0 is 1 or 4; `u32` total size, `0x2800` ≤ total ≤ `data_base − ota_base` |
| 3 | `0x813654` | Data: `u16` sequence number, starting at 1 and +1 each frame; at most `0x600` bytes. The raw file, **header included**, is written at `ota_base + offset`; each 4 KB sector is erased when first reached |
| 4 | `0x813534` | Finish: accepted when received == total or total − 256 |
| 5 | `0x813578` | Apply: save, then reboot after 999 ms |
| 7 | `0x813520` | Status: `[0, state, received u32]` |

The application computes no CRC here either; the bootloader's check is the only one. 0x73 notifications are suppressed while this transfer is active (`0x813510`).

atc1441's web flasher (CLAUDE.md, References) uses this path: it writes V2 frames to service `de5bf728-…`, and its 9-byte start payload is `01, length u32, CRC-16 u16, byte sum u16` (checked in its source, 2026-12-25). Port it to Kotlin.

## Boot

- **Where the bootloader is:** not in the OTA file. `R02_3.00.06_240523.bin` is a 0x100-byte header plus the application only (its zlib CRC-32 matches the header). The bootloader is only in atc1441's full flash dump `Firmware_Dump/Flash_800000_3.0.06_Firmware.bin`, at `0x0000`; the dump's application at `0x3000` is byte-identical to the OTA image. A Colmi OTA can't replace the bootloader, and neither can ours.
- **Boot header:** flash `0x00000` starts with the magic `"BX24"`, followed by words that look like the bootloader's RAM load address (`0x128000`), length (`0x141C`), entry point (`0x128219`) and two flash offsets (`0x4C000`, `0x6C000`). The bootloader occupies `0x0000`–`0x2FFF`, and the application starts at `0x3000`.
- **What the bootloader does** (disassembled in the 2026-12-22 audit; it runs at `0x128008`):
  1. Reads 256 bytes at `ota_base` and checks for `0x12345678`.
  2. Computes a CRC-32 (polynomial `0x04C11DB7`) over `length` bytes at `ota_base + 0x100` and compares it with the header. On a mismatch it copies nothing and boots the existing application.
  3. Copies the image to `0x3000` one 4 KB sector at a time, erasing each destination sector first, then the last partial sector.
  4. Doesn't read back or verify the copy, and doesn't bounds-check `length` against the application area.
  5. Only after the whole copy, erases the `ceil((length + 0x100) / 4 KB)` staged sectors, header included.
  6. Writes progress codes `0x1001`…`0x1006` and `0x2000` to `0x12940C`.
  7. **Has no radio.** Its only calls outside itself are the ROM's `memcpy` (`0x1AD9`) and `memset` (`0x1B0F`), and its literal pools hold no other ROM symbol address, so it never starts BLE. Once it has jumped to `0x3000`, OTA works only if that application starts BLE and its V2 service. An application that passes the CRC but crashes before then (or breaks OTA) can be recovered only over SWD; a bad *staged* image is harmless, because it fails the CRC and the old application boots. (Checked 2026-12-23 on the code at flash `0x18`–`0x1433`, run address `0x128008`; inferred.)
- **Progress codes for testing:** the codes at `0x12940C` can be read over SWD after a power cut to see which step it hit.
- **Fail-safe, statically:** because the staging header is erased only after a complete copy, a power cut mid-copy should leave a valid header, and the copy reruns at the next boot. A power cut during the final erase could leave a partly erased stage with an intact application. **Confirm both with a pulled-power test on the bench ring.** This is the **Boot and OTA** open question in CLAUDE.md.
- **Partition table** in the image at `0x81f8dc`: bootloader `0x0`/`0x3000`, app `0x3000`/`0x2D000`, kvdb `0x30000`/`0x10000`.
- **Readout protection:** none is evident. atc1441 read the whole flash and the ROM, which shows these parts can be read (over SWD, per atc1441's notes).

## Commands that reboot or reset

| Trigger | Effect |
| --- | --- |
| `[08, 00]` | Save state, reboot after 2 s (`0x813914(2000)`) |
| `[08, 01]`, factory 0x9C, automatic low-battery power-off | Save state and power off (`0x81be60`). V2 0xEF from the phone does nothing ([protocol.md](protocol.md)) |
| `[FF, 66, 66]` | Factory reset: erase the settings block and clear the activity, HR, sleep and other logs, then reboot after 1 s (`0x81be28`) |
| `[68]` | No magic bytes. Full factory reset (`0x81be28`), plus clearing device state +0x44/+0x48 (`0x810ac0`) and the first-set time (`0x81c284`), then reboot |
| `[C6, 'l']` | Factory reset, then **erases the device-state sector `0x7B000`** (`0x810a4c`), losing the VC30F calibration, then reboot |
| `[31, 01]` | Factory reset only if device state +0x19 = 0xAC; that marker's only setter is unreachable, so on 3.00.06 it just replies `[31, 00]` |
| `[A1, 01]` | No magic bytes. Factory test: **erases the settings sector and clears the logs**, then streams raw PPG |
| `[69, …]` with zero calibration bytes at `0x10428C` | Runs the `[A1, 01]` wipe ([protocol.md](protocol.md)) |
| V2 OTA type 5 | Saves state, reboots after 999 ms (`0x813578`) |

**Rewrite:** the new firmware must keep a working OTA service in every release (CLAUDE.md design principle 7). Until the bootloader's fallback behaviour is known, treat a bad application image as needing SWD recovery.

## Audit (2026-12-22)

Static only, so every finding stays **inferred**; "checked" means re-read against the code after the notes were written.

Checked against the code and the SDK3 sources `bxotas.c` and `bxotas_task.c`: the control handler `0x80f680`, `0x818f3c` and `0x80f0ec`.

Corrected: opcode 2 starts a new block; opcode 3 doesn't verify the image, and the application never checks the CRC. From the independent reviewer, re-checked against the code: the staging base is `0x4C000` (128 KB); the bootloader checks the CRC and erases the stage only after a full copy; there's a second OTA path over V2 frames; two more reboot triggers.

Re-review (2026-12-23), confirmed against the code: V2 0xEF from the phone does nothing; soft-off comes from `[08, 01]`, factory 0x9C and the automatic low-battery power-off; the V2 OTA path uses types 1–5 and 7.
