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
| `0x81f408` | `0x75000`, 4 KB | 32 × 128 B | SpO₂ (and the command 0x14 list) |
| `0x81f414` | `0x76000`, 4 KB | 32 × 128 B | Records for commands 0x0C, 0x0D and 0x0E |
| `0x81f44c` | `0x77000`, 4 KB | 32 × 128 B | Stress |

- **Record key:** every record starts with a `u32` **day number** (seconds since 2000-01-01 divided by 86400). An erased record reads `0xFFFFFFFF`.
- **Lookup** (`0x81c17e(desc, hint, day)`): checks the hinted slot first, then walks backwards one record at a time, wrapping. It returns the flash address or 0.
- **Write** (`0x81c1dc(desc, hint, day, offset, data, len)`):
  - Finds or allocates the day's record (`0x80b26c`). Allocation takes the first erased slot. If there's none, it recycles the oldest erase unit (`0x81c0f2`): a 4 KB unit is erased directly, and a 2 KB unit by read-modify-erase-write of its 4 KB sector.
  - Writes `data` at `offset` inside the record.
  - If the target bytes aren't erased and differ from `data`, it first moves the record (`0x80b22c`). NOR flash can only clear bits.

So history depth is **16 days** for activity and HR, and **32 records** for sleep, SpO₂ and stress. Command 0x37 serves at most 7 days of stress, and V2 0x2A at most 3 days of SpO₂.

## Activity record (512 B, region `0x70000`)

```text
+0     u32 day
+4     24 × 12-byte hourly entries, index = hour:
         u16 steps          (0xFFFF = no data)
         u16 unknown        (summed into today +0x38)
         u16 distance       (summed ×100 into today +0x1C; reported in metres)
         u16 calories       (summed ×10 into today +0x14)
         u8  active minutes?  (summed into today +0x30)
         3 bytes unused
```

- **When it's written:** `0x81a8cc` writes the current hour's entry (built by `0x81a9f0`) at most once a minute, and only when a total has changed. The write goes to offset `4 + 12 × hour`: the code computes `12 × ceil(minute_of_day / 60) − 8`.
- **Rebuilding today's totals:** at boot, `0x81ab00` rebuilds them (`0x109970`) from today's record. It also sums the step counts of the previous 6 days into a 6-entry array at `+0x40`, which the app summary uses.
- **Sent by** command 0x43, one packet per non-empty hour ([protocol.md](protocol.md)).

## HR record (512 B, region `0x73000`)

```text
+0     u32 day
+4     288 × u8 BPM, one per 5 minutes from 00:00 (0 = no measurement)
```

- **Read** by `0x812260(day, buf)`.
- **Sent** by command 0x15 as 23 data packets, after a header saying "24 packets, 5-minute interval".
- **Slot:** the periodic HR measurement stores its result in the slot for the current 5-minute boundary. With a 30-minute interval, only every sixth slot is filled.

## SpO₂ record (128 B, region `0x75000`)

```text
+0     u32 day
+4     24 × (u8 min, u8 max) per hour (0 = none)
```

- **Read** by `0x81a814(day, buf)`.
- **Sent** by V2 type 0x2A as `[days_ago, 48 bytes]`, oldest day first.
- **Gadgetbridge** averages min and max into one sample per hour, and stops parsing after `days_ago = 0`.

## Stress record (128 B, region `0x77000`)

`0x818094` reads it and command 0x37 sends it: a 14-byte header chunk, then 56 bytes of data. Gadgetbridge parses 48 values per day, one per 30 minutes: 12 in packet 1 starting at byte 3, then 13 per packet. A value of 0 means none.

The record layout beyond `u32 day` hasn't been traced yet. Open item: map the 14-byte header to Gadgetbridge's packet 0/1 layout.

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
| +0x20 | 8 bytes from `0x81bcc4` | User profile defaults |
| +0x28 | 15 | — |
| +0x29 | 0xA1 | Flag bits |
| +0x2E | 0xAC | — |
| +0x40 | 0x45 | — |
| +0xB7 | 30 | Auto-HR interval (min) |

The getters and setters at `0x81ba14`–`0x81bd98` hold the auto-HR, SpO₂, stress and HRV enables (commands 0x16, 0x2C, 0x36, 0x38), units and time format (0x0A), and the goals (0x21). Mapping each one to an offset is still open.

## Device state block (0x88 B at `0x7B000`)

Read and written whole by `0x810a4c` / `0x810aa8`. The dump shows counters, then at about `+0x26` 6 bytes of what looks like the BLE MAC (`39 d8 6c d6 15 d5`) followed by the advertised name `"R02_…"`.

**Rewrite:** keep the ring's MAC and name stable across the firmware swap, so Gadgetbridge recognises it as the same device.
