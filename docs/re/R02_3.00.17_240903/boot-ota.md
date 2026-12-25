# Boot and OTA (stock R02 firmware 3.00.17_240903)

All findings are **inferred** (static analysis only). **Unchanged from 3.00.06.** The full description is in [../R02_3.00.06_240523/boot-ota.md](../R02_3.00.06_240523/boot-ota.md).

## Evidence

- **OTA file header:** start marker `0x12345678`, CRC-32 `0xD374B94F` (verified against bytes `0x100`…end), length `0x1CEA0` twice. Firmware version `R02_3.00.17_240903`, hardware version `R02_V3.0`. The layout is the same as 3.00.06.
- **The same code, byte for byte,** at new addresses:
  - the reset handler (`0x81ee1c`);
  - the BlueX OTA service, which is never started (3.00.06's boot-ota.md): `OTA_CreateBxotaService` `0x80f734`, `OTA_HandleControlWrite` `0x80fcac`, `OTA_WriteDataBlock` `0x80f79c`, `OTA_WriteStagingHeader` `0x80f6dc`, `OTA_CheckRequestValidity` `0x819494`;
  - the reboot path (`SYS_ScheduleReboot` `0x813e0c`, `V2_HandleRebootCommand` `0x81c490`);
  - the V2 transport (frame reassembly, routing, queue, CRC-16, replies).

  `V2_OnGattWriteRequest` (`0x81c934`) differs only where Ghidra ended the function. The function matching is in [address-map.md](address-map.md).
- **Unchanged behaviour:**
  - The image is staged at flash `0x4C000`, so the real OTA size limit is 128 KB minus the 256-byte header.
  - The application never checks the CRC; only the bootloader does.
  - Updates go over the V2 service, the only working path.
- **The bootloader** isn't in the OTA file, and no OTA path can replace it, so a ring updated to 3.00.17 keeps its factory bootloader.

## Related changes elsewhere

- The 0x69 handler no longer wipes the settings and logs (B-03 fixed, [protocol.md](protocol.md)).
- `[9C, 9C]` additionally sets charger register 6 bit 5, which is shipping mode on the MP2662, the charger whose registers match ([power.md](power.md)). That is a power-off a phone app can trigger that only a charger undoes.
