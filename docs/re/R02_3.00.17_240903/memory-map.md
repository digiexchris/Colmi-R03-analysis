# Memory map (stock R02 firmware 3.00.17_240903)

All findings are **inferred** (static analysis only). The layout is the same as 3.00.06's ([../R02_3.00.06_240523/memory-map.md](../R02_3.00.06_240523/memory-map.md)) except for the points below. Every renamed or moved address is listed in [address-map.md](address-map.md).

## Flash

| Offset | Size | Contents | Change from 3.00.06 |
| --- | --- | --- | --- |
| `0x00000`–`0x02FFF` | 12 KB | Bootloader and the factory BLE MAC at `0x2000` | Not in the OTA file; unchanged |
| `0x03000`– | about 116 KB | Application (load address `0x803000`) | 3.00.17's OTA file is 1,172 bytes larger (118,688 against 117,516 bytes, both with the 256-byte header) |
| `0x4C000`–`0x6BFFF` | 128 KB | OTA staging area | Unchanged ([boot-ota.md](boot-ota.md)) |
| `0x70000`–`0x77FFF` | 32 KB | Activity, sleep, HR, SpO₂, record-list and stress logs | Unchanged |
| **`0x79000`** | 4 KB | **HRV log**: 32 × 128 B day records, descriptor `0x81F924` | **New.** Unused in 3.00.06 ([log-formats.md](log-formats.md)) |
| `0x7A000` | 4 KB | Settings block, 200 bytes | The HRV enable at `+0x62` (stored but unused in 3.00.06) now gates the hourly HRV |
| `0x7B000` | 4 KB | Device-state block, 0x88 bytes | New field: ADC offset at `+0x1E` ([power.md](power.md)) |

- The scatter-load table (`Region$$Table`, `{0x803000, 0x100000, 0x100, …}`) moved to `0x81FE30` (3.00.06 `0x81F99C`). The log-region descriptors are elsewhere (`0x81f8c8` onwards, [log-formats.md](log-formats.md)).
- The log wipe (`0x812914`, used by `[A1, 01]` and the settings reset) also erases the whole HRV region (`0x812ce8`).
- `0x78000`–`0x78FFF` belongs to no log region and is never erased, but the stress log's overflow writes into it, and the HRV log's overflow writes into the settings sector at `0x7A000` ([log-formats.md](log-formats.md)).

## RAM

- **Shifted globals:** most application globals moved up by about `0x70` because of the new HRV state; the exact pairs are in [address-map.md](address-map.md). Some examples:

  | 3.00.06 | 3.00.17 | Contents |
  | --- | --- | --- |
  | `0x1041E0` | `0x104250` | System state (1 = soft-off, 3 = ready) |
  | `0x10420C` | `0x10427C` | Device-state block |
  | `0x104294` | `0x104304` | Settings block |

- **New:**
  - HRV state at `0x109944`;
  - HRV statistics at `0x104118`;
  - the HRV enable copy at `0x104366`;
  - the ADC offset at `0x10429A`.
- **The retained block above the stack** moved from `0x10BFA0` to `0x10C3A8`. It still has magic `0xA1B2C3E5` and still holds the battery level across a reset.
- **Removed:** the `MEAS` measurement-state structure shrank by 12 bytes; its later fields moved down (for example `+0x5C` → `+0x50`). No logic changed.

## BLE MAC (`0x80e190`)

What 3.00.17 does at boot:

1. If the device state's MAC bytes (`+0x26` and `+0x2B`) are both 0, it reads the MAC from flash `0x2000`.
2. If those bytes are then both `0xFF` (blank), it makes a random MAC and programs it at flash `0x2000`.

**Compared with 3.00.06:**
- 3.00.06 also replaced the SDK's default MAC. 3.00.17 doesn't check for it.
- 3.00.06 saved the device state after setting the MAC. 3.00.17 doesn't, so the MAC is re-read from flash `0x2000` at every boot until something else saves the device state.

**The rewrite rule is unchanged:** read the MAC from flash `0x2000` and never erase that sector.
