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

OTA isn't part of the QRing protocol. It's the BlueX SDK's **`bxotas`** profile, compiled into the app image:

- GATT service **`0x2600`** (`ATT_SVC_BXOTA`), created by `0x80f144`. It has a control characteristic (write, indicate) and a data characteristic (write without response).
- **Control handler** `0x80f680`:
  - Opcode 0 starts a transfer: `u16` segment parameters, `u32` (CRC), `u32` image length. The firmware erases the staging area, `length + 0x100`.
  - Opcode 2 handles block acknowledgements.
  - Opcode 3 ends the transfer: it verifies the image (`0x818f3c`), then `0x80f0ec` writes the 12-byte `ota_image_header` `{0x12345678, crc32, length}` at the staging base.
- **Data** is buffered 256 bytes at a time and programmed with `0x810f48` at `ota_base + 0x100 + offset` (`0x80f1ac`).
- **Staging base:** `ota_base` (RAM `0x12DAC4`) comes from the boot header's `app_info`. The SDK example logs `ota_image_base = 0x40100`, and the app references `0x40000`, so staging probably starts at flash **`0x40000`**. That's erased in the dump and leaves 176 KB before the data area at `0x6C000`.

atc1441's web flasher (CLAUDE.md, References) implements the phone side of `bxotas`. Port it, rather than this description, to Kotlin.

## Boot

- **Boot header:** flash `0x00000` starts with the magic `"BX24"`, followed by words that look like the bootloader's RAM load address (`0x128000`), length (`0x141C`), entry point (`0x128219`) and two flash offsets (`0x4C000`, `0x6C000`). The bootloader occupies `0x0000`–`0x2FFF`, and the application starts at `0x3000`.
- **What the bootloader does (inferred from the SDK design):** it checks the staging header at `ota_base`. If `valid_flag == 0x12345678` and the CRC-32 matches, it copies the image to `0x3000`, then boots the application. Otherwise it boots the existing application.
- **Not yet answered:**
  - Whether the copy step is fail-safe: is the staging header invalidated only after a verified copy?
  - Where the "app valid" check is.

  Both need the bootloader disassembled (flash `0x0000`–`0x2FFF` of the dump, Thumb code at the RAM address above) and a pulled-power test on the bench ring. This is the **Boot and OTA** open question in CLAUDE.md.
- **Readout protection:** none is evident. atc1441 read the whole flash and the ROM, which shows these parts can be read (over SWD, per atc1441's notes).

## Commands that reboot or reset

| Trigger | Effect |
| --- | --- |
| `[08, 00]` | Save state, reboot after 2 s (`0x813914(2000)`) |
| `[08, 01]`, V2 0xEF | Save state and power off (`0x81be60`) |
| `[FF, 66, 66]` | Factory reset: erase the settings block and clear the activity, HR, sleep and other logs, then reboot after 1 s (`0x81be28`) |
| `[68]`, `[C6, 'l']` | Partial reset, then reboot |
| `[31, 01]` | Reset (`0x81be28`) after stopping sensors, if not charging |
| `[A1, 01]` | Factory test: **clears the logs** and streams raw PPG |

**Rewrite:** the new firmware must keep a working `bxotas` service, or a compatible OTA service, in every release (CLAUDE.md design principle 7). Until the bootloader's fallback behaviour is known, treat a bad application image as needing SWD recovery.
