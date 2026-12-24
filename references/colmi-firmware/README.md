# Colmi stock firmware images

Stock OTA images from Colmi's own update server, kept so the reverse-engineering notes in `docs/re/` can be checked against the exact bytes. They are Colmi's copyrighted firmware, kept here for interoperability research only (as atc1441's repository does); nothing from them is copied into project code.

| File | Hardware string | SoC | Size (bytes) | SHA-256 | Source | Notes |
| --- | --- | --- | --- | --- | --- | --- |
| `R02_3.00.17_240903.bin` | R02_V3.0 | BlueX RF03 | 118688 | `df02a578fc90bd88703768cc0f94d17a1f2f65a32c0151b7297d48102a521701` | <http://api2.qcwxkjvip.com/download/ota/R02_V3.0/R02_3.00.17_240903.bin> (URL listed in atc1441's `OTA_firmwares/Firmware_URLs.txt`) | Newest known RF03 image. RF03-based R02 and R03 rings run it; RingCLI's author reports Colmi's app calls it up to date. Notes: `docs/re/R02_3.00.17_240903/` |
| `RY03_3.00.28_250401.bin` | RY03_V3.0 | Realtek RTL8762E (identified from its ROM symbols) | 118116 | `638cf60a919486aa1da4bd7b1d4ff15cf2ba3aecec692452c5f8cfd30d0b2ff9` | <http://api2.qcwxkjvip.com/download/ota/RY03_V3.0/RY03_3.00.28_250401.bin> | Newest known image for current R03s, reported on a real R03 in email-blip/Pulse-one PR #47. Notes: `docs/re/RY03_3.00.28_250401/` |

Downloaded 2026-12-23. Older images, including R02 3.00.06 (the first one analysed), are in the `references/ATC_RF03_Ring` submodule under `OTA_firmwares/`.

## Formats

- **RF03 (BlueX):** a 0x100-byte header (`u32` magic `0x12345678`, `u32` CRC-32 of the application, `u32` application length), then the application, linked at `0x803000`. See `docs/re/R02_3.00.06_240523/boot-ota.md`.
- **Realtek (RY02, RY03):** a 0x50-byte wrapper: `u32` magic `0x81BDC3E5`, the image length twice, a `u32` byte sum of the image, the version string at offset `0x10` and the hardware string at `0x30`; then a Realtek image linked at `0x824000`. See `docs/re/RY03_3.00.28_250401/memory-map.md`. A different chip, SDK and BLE stack; see `docs/re/firmware-versions.md`.

## Newer versions

No public list exists. Known versions come from community reports (Gadgetbridge issues, GitHub projects). Colmi's QRing app asks a signed API for the current version, which this project doesn't imitate.
