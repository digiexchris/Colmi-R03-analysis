# Log formats: differences in stock R02 firmware 3.00.17_240903

Same as [3.00.06](../R02_3.00.06_240523/log-formats.md) except as listed here. The six 3.00.06 log regions have the same descriptors, now at `0x81f9c0` (activity), `0x81f9cc` (sleep), `0x81f8c8` (HR), `0x81f8d4` (SpO₂), `0x81f8e0` (0x0C–0x0E records) and `0x81f918` (stress); the writers, readers, allocation and recycling are the same code. The settings block and the device-state block keep their layouts, with the additions below. All inferred.

## New: HRV log

| Item | Value |
| --- | --- |
| Descriptor | `0x81f924` |
| Flash | `0x79000`, 4 KB (unused in 3.00.06) |
| Records | 32 × 128 bytes, one per day, like the stress log |
| Layout | `u32 day`, then one byte per 30-minute slot at `+4 + 4 × slot` (`0x812e70` writes 4 bytes there: the value and three zeros) |
| Writer | `0x812e70` (see [hr-hrv.md](hr-hrv.md)) |
| Reader | `0x812cf8`, for command 0x39 (see [protocol.md](protocol.md)) |
| Allocation and erase | Day records are allocated like the other logs (`LOG_FindOrAllocateDayRecord` `0x80b720`, which pre-erases the next 2 KB unit when it takes the last record of one). The whole region is erased by `0x812ce8` (`LOG_EraseRegion` `0x81c696` on descriptor `0x81f924`), called only from the log wipe `0x812914`, which the factory `[A1, 01]` and the settings reset use. (An earlier version named `0x8185c4` here; that one erases the **stress** region, descriptor `0x81f918`.) |

**It copies the stress log's overflow bug (3.00.06 B-06), and on the region's last record it probably crashes the ring.** A 128-byte record holds the day key and slots 0–30; slot 31 onwards (15:30 and later) is written and read past the end of the record. Because the measurement runs only at `hh:00` (even slots), the first slot *written* past the end is 32, 16:00 (`+132`). The reader goes up to `+192` for every request, so the afternoon and evening slots of a 0x39 reply carry bytes from the neighbouring record (another day's key and values) or 0xFF (sent as 0) when that space is erased.

For records 0–30 the overflow lands in the next record. For **record 31** (`0x79F80`) it lands in the **settings sector**: slot 32 at `0x7A004`, up to slot 46 at `0x7A03C`. `FLASH_WriteDataArea` allows it (the data area is `0x6C000`–`0x7BFFF`). The settings block is live, so those bytes aren't erased (`0x7A004` is `0x00` in atc1441's flash dump) and almost certainly differ from the new value. `LOG_WriteDayRecord` (`0x81c780`) then calls `LOG_BlankRecordTail` (`0x80b6e0`) with offset 132, and its `memset` length is `record size − offset` = 128 − 132, which wraps to about 4 GB (`0x80b6fc`–`0x80b706`, ROM `__aeabi_memset`). That overwrites RAM from the sector buffer upward, so the ring very probably faults or hangs at 16:00 on the first day that uses record 31, which with HRV on is about every 32 days, and may also have corrupted its settings. Inferred; worth confirming on the bench ring. The same `memset` underflow exists for any log write at an offset beyond the record size into bytes that aren't erased.

**The stress log has the same problem one cycle later, in 3.00.06 too.** Stress is stored every 30 minutes, so its record 31 (`0x77F80`) writes slots 31–47 to `0x78000`–`0x7803F`, a sector that belongs to no log region and is never erased. The first time record 31 is used those bytes are blank, so the writes succeed (outside the log); the next time round they aren't, and the slot-32 write takes the same `memset` path. See [../R02_3.00.06_240523/log-formats.md](../R02_3.00.06_240523/log-formats.md).

## Settings block

- **HRV enable** at settings +0x62 (RAM `0x104366`), a byte compared with 1, set by 0x38 and read by `0x81bfc8`. It defaults to off (0xFF becomes 0 at boot, `0x812de8`). In 3.00.06 the same byte was stored and read only by the 0x38 read reply (`0x81ba24`).
- The battery level is mirrored at settings +0x60 as level + 100 (RAM `0x104364`); see [power.md](power.md).

## Device-state block

- **+0x1E: battery ADC offset** (signed 16-bit millivolts, RAM `0x10429A`), new in 3.00.17. Learned on the charger, cleared at boot if outside ±500 mV; see [power.md](power.md).
- The VC30F calibration values (+0x7C to +0x85) are unchanged in place; their learner changed ([vc30f.md](vc30f.md)).
