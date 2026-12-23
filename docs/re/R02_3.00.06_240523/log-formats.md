# Log formats and stored settings (stock R02 firmware 3.00.06_240523)

How the stock firmware stores health history and settings in flash, and how it pages them out over BLE. Flash offsets are from `0x800000`; see [memory-map.md](memory-map.md). All findings are **inferred** unless marked otherwise.

## Ring-buffer regions

Each log is a circular region of fixed-size records, described by a constant descriptor in flash:

```text
+0  u32 base offset          +4  u32 region size
+8  u16 erase unit (0x1000 or 0x800)   +10 u16 record size
```

| Descriptor | Region | Records | Contents |
| --- | --- | --- | --- |
| `0x81f4e8` | `0x70000`, 8 KB | 16 × 512 B | Activity, one day per record |
| `0x81f4f4` | `0x72000`, 4 KB | 32 × 128 B | Sleep sessions |
| `0x81f3fc` | `0x73000`, 8 KB | 16 × 512 B | HR, one day per record |
| `0x81f408` | `0x75000`, 4 KB | 32 × 128 B | SpO₂ |
| `0x81f414` | `0x76000`, 4 KB | 32 × 128 B | Scheduled hourly measurement (commands 0x0C–0x0E): day key, then a 4-byte entry per hour at 4 + 4 × hour ([hr-hrv.md](hr-hrv.md)) |
| `0x81f44c` | `0x77000`, 4 KB | 32 × 128 B | Stress |

- **Record key:** every record starts with a `u32` **day number** (seconds since 2000-01-01 divided by 86400). An erased record reads `0xFFFFFFFF`.
- **Lookup** (`0x81c17e(desc, hint, day)`): checks the hinted slot first, then walks backwards one record at a time, wrapping. It returns the flash address or 0.
- **Write** (`0x81c1dc(desc, hint, day, offset, data, len)`):
  - Finds or allocates the day's record (`0x80b26c`). Allocation takes the first erased slot. When the slot it takes is the last one in its erase unit, it pre-erases the **next** unit (with wrap): a 4 KB unit directly, a 2 KB unit by read-modify-erase-write of its 4 KB sector. If no slot is erased at all, `0x81c0f2` erases every non-blank sector of the **whole region** (corrected in the 2026-12-22 audit).
  - Writes `data` at `offset` inside the record.
  - If the target bytes aren't erased and differ from `data`, `0x80b22c` reads the 4 KB sector, sets the record from `offset` to its end to `0xFF`, erases and rewrites the sector, then programs the new data. It doesn't move the record: **any data stored after `offset` in that record is lost** (corrected in the 2026-12-22 audit). NOR flash can only clear bits.

So history depth is at most **16 days** for activity and HR, and **32 records** for sleep, SpO₂ and stress, and in practice less, because the next erase unit is always kept blank. Command 0x37 serves at most 7 days of stress, and V2 0x2A at most 3 days of SpO₂.

## Activity record (512 B, region `0x70000`)

```text
+0     u32 day
+4     24 × 12-byte hourly entries, index = hour:
         u16 steps          (0xFFFF = no data)
         u16 motion count   (summed into today +0x38; the same count the sleep detector gets)
         u16 distance       (summed ×100 into today +0x1C; reported in metres)
         u16 calories       (summed ×10 into today +0x14)
         u8  active minutes   (summed into today +0x30)
         3 bytes unused
```

- **When it's written:** once an hour, at `hh:00`, the minute tick `0x81aa30` (called from the per-minute function `0x819340`) closes the hour that just ended through `0x81b63c`, at offset `4 + 12 × (hour − 1)` (the code computes `12 × ceil(minute_of_day / 60) − 8`). At `00:00` it writes yesterday's record at `+0x118` (hour 23). `0x81b63c` then sends `[73, 04]`.
- **Also written** by the shutdown flush `0x81a8cc` via `0x81be00` (reboot `0x80a224`; power-off `0x81bed4`, which covers `[08, 01]`, factory 0x9C and the automatic low-battery power-off; V2 OTA apply `0x81359a`; only once the time is set). A forward time jump (protocol 0x01) instead runs one minute tick at the next 15-minute boundary, which writes the hour only if that boundary is `hh:00`. The flush lacks the midnight branch, so if it runs at `00:00` with seconds ≠ 0 it computes offset −8, which goes through the read-modify-erase path: it overwrites today's day key with the entry's last 4 bytes (orphaning today's record) and writes 8 bytes into the previous slot (a stock bug).
- **Active minutes:** each minute whose step total changed adds 1 to the counter at today +0x30 (`0x1099A0`). The hourly entry's u8 is that counter minus its snapshot at +0x34, taken after each hourly write (`0x81aa06`, `0x80b128`). The tick also increments a 24-byte array at settings RAM `0x104294 + 0x64` (index `(hour + 23) % 24`, cleared at 00:00 by `0x81aa8c`), but nothing in the image reads it.
- **Hours sent by 0x43:** steps ∉ {0, 0xFFFF}, or steps = 0 with calories ≠ 0.
- **Rebuilding today's totals:** at boot, `0x81ab00` rebuilds them (`0x109970`) from today's record. It also sums the step counts of the previous 6 days into a 6-entry array at `+0x40`, which the app summary uses.
- **Sent by** command 0x43, one packet per non-empty hour ([protocol.md](protocol.md)).

## HR record (512 B, region `0x73000`)

```text
+0     u32 day
+4     288 × u8 BPM, one per 5 minutes from 00:00 (0 = no measurement)
```

- **Stored** by `0x812138` only when 40 ≤ HR ≤ 220 (an earlier audit edit said 10–190, a decompiler misreading). Its caller has already replaced implausible values with made-up ones ([hr-hrv.md](hr-hrv.md)).
- **Read** by `0x812260(day, buf)`, which zeroes any value outside 40–220 (so erased `0xFF` slots read as 0).
- **Sent** by command 0x15 as 23 data packets, after a header saying "24 packets, 5-minute interval".
- **Slot:** the periodic HR measurement stores its result in the slot for the current 5-minute boundary. With a 30-minute interval, only every sixth slot is filled.

## SpO₂ record (128 B, region `0x75000`)

```text
+0     u32 day
+4     24 × (u8 max, u8 min) per hour (0 = none; values below 90 stored as 90)
```

- **Written** once an hour, at `hh:00`, by `0x81a7e0` from the hour's running max and min kept by `0x81a79c` ([hr-hrv.md](hr-hrv.md)).
- **Read** by `0x81a814(day, buf)`, which also overlays the current hour's pending pair.
- **Sent** by V2 type 0x2A as `[days_ago, 48 bytes]`, oldest day first.
- **Gadgetbridge** averages min and max into one sample per hour, and stops parsing after `days_ago = 0`.

## Stress record (128 B, region `0x77000`)

Command 0x37 sends a header packet `[37, 00, 05, 1E, 0…]`, then 53 bytes in four packets: `[37, 1, days_ago, 12 values]`, `[37, 2, 13 values]`, `[37, 3, 13 values]`, `[37, 4, 10 values]` (`0x818094`, `0x80a9b4`) (corrected in the 2026-12-22 audit). No record: `[37, FF]`. Gadgetbridge parses 48 values per day, one per 30 minutes: 12 in packet 1 starting at byte 3, then 13 per packet. A value of 0 means none.

**Layout:** `u32 day`, then one value per 30-minute slot at `+4 + 4 × slot` (`0x81821c`, read with the same stride). With 48 slots that reaches `+192`, **past the 128-byte record**, a stock bug. The values are `30 + rand() % 20`, and the sender replaces anything outside 30–50 again ([hr-hrv.md](hr-hrv.md)).

**On the region's last record the overflow probably crashes the ring** (found 2026-12-23 while reviewing 3.00.17; inferred). For records 0–30, slots 31–47 land in the next record. For record 31 (`0x77F80`) they land at `0x78000`–`0x7803F`, a sector that belongs to no log region and is never erased (the region descriptor `0x81f44c` is `0x77000`, 4 KB, 2 KB erase units, 128-byte records). The first time record 31 is used those bytes are blank and the writes go through. The next time, about 32 recorded days later, they aren't: `LOG_WriteDayRecord` (`0x81c1dc`) sees non-blank bytes that differ from the new value and calls `LOG_BlankRecordTail` (`0x80b22c`) with the slot's offset. Its `memset` length is `record size − offset`; for slot 32 (16:00, offset 132) that is 128 − 132, which wraps to about 4 GB and overwrites RAM from the 4 KB sector buffer upward, so the ring very probably faults or hangs. Worth confirming on the bench ring. The rewrite must bound every log write to its record.

## Sleep session (100 B in RAM at `0x109904`, stored in 128 B records at `0x72000`)

```text
+0     u32 day    (session day: start_day, +1 if the session started after 18:00)
+4     u8  flag (session accepted)
+5     u8  number of updates
+6     u16 total minutes
+0xE   u16 start minute of day
+0x10  u16 end minute of day
+0x13  u8  n = number of segments (max 40)
+0x14  u8  stage[40]        2 light, 3 deep, 4 REM, 5 awake (Gadgetbridge's codes)
+0x3C  u8  minutes[40]      segment lengths (≤ 255; longer runs are split)
```

- **Built by** `0x81abc4`; see [steps-sleep.md](steps-sleep.md).
- **Read** by `0x81aec4(day, buf)`.
- **Sent by** V2 type 0x27 as `[days_ago, 2n+4, start u16, end u16, n × (stage, minutes)]`.
- **REM (4)** is accepted when merging segments, but no code path that creates REM was found.

## Settings block (200 B at `0x7A000`)

- **Validity:** valid when byte 0 is `0x02` (`0x81bcfc`).
- **Defaults:** if the block is invalid, `0x81bbe8` fills it with defaults.
- **Saving:** `0x81bdd4` saves it when it differs from flash.
- **Reset:** `0x81be28` (factory reset, and the 0x31/0x68/0xC6 paths) erases it.

Known fields (offsets, defaults; byte values as they appear in the dump):

| Offset | Default | Meaning |
| --- | --- | --- |
| +0 | 0x02 | Valid marker |
| +3 | 1 | — |
| +6 | 5000 | u16 step goal (also at +0x10) |
| +8, +9 | 1, 1 | Feature enables |
| +0xA | 20 | — |
| +0xB | 2 | — |
| +0xC | 0x36 | — |
| +0xD | 2 | — |
| +0x10 | 5000 | u32 step goal (command 0x21) |
| +0x14 | 300000 in the dump | u32 calorie goal, probably in calories, i.e. 300 kcal |
| +0x18 | 3000 in the dump | u32 distance goal (m) |
| +0x1C | 120 | u16 sport-minutes goal |
| +0x1E | 480 | u16 sleep goal (min) |
| +0x20 | 8 bytes from `0x81f560` (`00 1e aa 41 82 55 a0 00`; `0x81bcc4` holds the pointer) | User profile defaults |
| +0x28 | 15 | — |
| +0x29 | 0xB7 (corrected; the dump agrees) | Flag bits |
| +0x2E | 0xAC | — |
| +0x40 | 0x45 | — |
| +0xB7 | 30 | Auto-HR interval (min) |
| +0xC0–+0xC5 | `00 3C 0000 0564` | Scheduled hourly measurement: enabled, interval (min), start and end minute of day (u16); defaults set by `0x80d9e4` when 0xFF ([hr-hrv.md](hr-hrv.md)) |

The getters and setters at `0x81ba14`–`0x81bd98` hold the auto-HR, SpO₂, stress and HRV enables (commands 0x16, 0x2C, 0x36, 0x38), units and time format (0x0A), and the goals (0x21). Mapping each one to an offset is still open.

## Device state block (0x88 B at `0x7B000`)

Saved whole by `0x810a84`: erase the sector, set the RAM copy's validity byte `0x10420C = 2`, write (12 callers). `0x810a4c` only erases the sector (corrected 2026-12-22 from the decompiled code; earlier notes called it the reader). `0x810aa8` stores a value at `0x104254` once, the first time the date is set, then saves; `0x810ac0` clears `0x104250`/`0x104254` and saves (command 0x68). The boot-time reader is `0x810a58`: it reads `0x88` bytes into `0x10420C` and zeroes the copy if byte 0 isn't 2. Bytes `+0x7C`–`+0x85` (`0x104288`–`0x104291`, flash `0x7B07C`) are the VC30F calibration values ([vc30f.md](vc30f.md), "Calibration learner"); command 0x69 runs the factory wipe if two of them are zero ([protocol.md](protocol.md)). The dump shows counters, then the BLE MAC at `+0x26` (`39 d8 6c d6 15 d5`, the same as flash `0x2000`; see [memory-map.md](memory-map.md), "BLE MAC") followed by the advertised name `"R02_…"`.

**Rewrite:** keep the ring's MAC and name stable across the firmware swap, so Gadgetbridge recognises it as the same device. The MAC's source is flash `0x2000` ([memory-map.md](memory-map.md), "BLE MAC").

## Audit (2026-12-22)

Static only, so every finding stays **inferred**; "checked" means re-read against the code after the notes were written.

Checked against the code and Gadgetbridge (commit 78df276): the region descriptors, the activity record and its 0x43 encoding, the HR record and its 0x15 encoding, the sleep record and its V2 0x27 encoding.

An independent reviewer audited this file blind, from the plain decompile, the image and Gadgetbridge, then compared its findings with these notes. I re-checked its main disagreements against the code.

Corrected: the HR store range (40–220); the SpO₂ pair order; the stress reply length and record layout (which overflows its record); what `0x80b22c` does (it blanks the rest of the record, it doesn't move it); allocation and the practical history depth; two settings defaults; the device-state reader. Added: the activity record's motion field and the HR read filter.

Re-review (2026-12-23), each finding confirmed against the code: the active-minutes byte is today +0x30 minus its hourly snapshot (`0x81aa06`–`0x81aa0c`), not the 24-byte array; the shutdown flush's callers are reboot, power-off (including the internal low-battery power-off) and V2 OTA apply, not V2 0xF0; the midnight −8 write overwrites today's day key with entry bytes 8–11 (the record's key is at +0, entries start at +4); SpO₂ pairs are written by `0x81a7e0` from the per-minute function `0x819340`.
