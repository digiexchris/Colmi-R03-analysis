# QRing protocol (stock R02 firmware 3.00.06_240523)

Behaviour of the stock firmware's BLE protocol, recovered from the stock image
`references/ATC_RF03_Ring/OTA_firmwares/R02_3.00.06_240523.bin` (application at
`0x803000`; see [memory-map.md](memory-map.md)). Every address is in that image.
Gadgetbridge's Yawell/Colmi driver (`devices/yawell/ring/`,
`service/devices/yawell/ring/`) is the reference for what the phone sends and
expects.

**Confidence:** everything here is **inferred** (static analysis only) unless
marked **confirmed**. Nothing has been checked on a live ring or in a snoop log
yet. The Gadgetbridge cross-checks raise confidence but don't make a finding
confirmed.

## GATT layout

| Service | UUID | Characteristic | UUID | Use |
| --- | --- | --- | --- | --- |
| V1 (Nordic-UART style) | `6e40fff0-b5a3-f393-e0a9-e50e24dcca9e` | write | `6e400002-…` | 16-byte commands |
| | | notify | `6e400003-…` | 16-byte replies and events |
| V2 ("big data") | `de5bf728-d711-4e47-af26-65e3012a5dc7` | write | `de5bf72a-…` | variable-length requests |
| | | notify | `de5bf729-…` | variable-length replies |

- V1 attribute table around `0x81ee5c`. UUID constants are at `0x81c458` (fff0), `0x81ee90` (0002) and `0x81eebc` (0003). Profile callbacks are at `0x81eee8` (init `0x81c3e4`).
- V1 message handlers, table `0x81eef8`:
  - `GATTC_WRITE_REQ_IND` → `0x81c4c4`
  - `GATTC_READ_REQ_IND` → `0x81c47c`
  - `GATTC_CMP_EVT` → `0x81c3ce`
- V2 UUIDs are at `0x81c324`, `0x81ef44` and `0x81ef70`. Handler table `0x81efac`: write → `0x81c390`.

## V1 packet format

Every V1 packet, in either direction, is exactly 16 bytes:

```text
byte 0      command
bytes 1-14  arguments, zero-padded
byte 15     checksum = (sum of bytes 0..14) mod 256      (0x80f310)
```

- The write handler (`0x81c4c4` → `0x80a56c`) drops any write whose length isn't 16. The stock firmware does **not** verify the checksum on received packets.
- **Error reply** (`0x80bd90`): `[cmd | 0x80, 0xEE, 0…, checksum]`. It's sent for unknown commands and for the explicitly unsupported ones listed below.
- **Short ack** (`0x80bf44(cmd, err)`): `[cmd (| 0x80 if err), 0…]`.
- **Multi-packet reply** (`0x80bf66(cmd, data, len)`): `len` bytes split into 14-byte chunks, each sent as `[cmd, chunk…, checksum]`.
- **Transmit queue** (`0x80d700`): 128 slots of 16 bytes at `*0x80d728`. The BLE task drains it, sending one notification per slot.
- **Deferred commands** (`0x80d1f0`): commands 0x01, 0x08, 0x1E, 0x1F, 0x44, 0x68, 0x77, 0x80, 0x81, 0xC7 and 0xFF aren't run in the GATT callback. They're copied into a 10-slot queue at `0x10615c` and run later from the main loop by `0x80d100`.

Multi-byte fields are **little-endian unless marked BE**. Several stock replies use big-endian 24-bit counters.

### Dispatcher

`0x8184f4` switches on byte 0:

- Commands `0x00`–`0x2C` go through a function-pointer table at `0x81f058`. Its empty slots point to `0x80d1e4`, which sends the error reply.
- Commands `0x2E`–`0x38`, `0x95`–`0x9A` and `0xC0`–`0xC6` use Keil `__ARM_common_switch8` tables.

## Commands Gadgetbridge uses

Gadgetbridge's sync order: battery, phone name, time, prefs reads → activity (0x43, 7 days) → HR log (0x15, 8 days) → stress (0x37) → SpO₂ (V2 0x2A) → sleep (V2 0x27) → HRV (0x39) → temperature (V2 0x25, only on rings that support it).

| Cmd | Name (GB) | Handler | Request | Reply |
| --- | --- | --- | --- | --- |
| 0x01 | SET_DATE_TIME | `0x809d98` (deferred) | `[01, yy, mm, dd, hh, mi, ss, lang]`, all **BCD**; `lang = 0xFF` keeps the language | First an unsolicited `[2F, n]` (PACKET_SIZE, n = `0x80d5c4()` if ≥ 51, else 20), then `[01, 00 01 00 22 00 00 00 00 01 00 30 01 00 10]`, a fixed capability block that Gadgetbridge ignores |
| 0x02 | BUTTON | `0x808b38` | `[02, x]`: only when not charging and the link state at `0x1041e0` is 3; x = 4 or 5 sets a flag, 6 clears it | `[02]`. The ring also sends `[02, x]` by itself (`0x809bba`) |
| 0x03 | BATTERY | `0x809f10` | `[03]` | `[03, level 0–100, charging 0/1]` |
| 0x04 | PHONE_NAME | `0x809ec8` | `[04, a, b, …]`. Gadgetbridge sends `[04, 02, 0A, 'G', 'B']` | `[04]`. Stores a; if a = 1, keeps byte 3 |
| 0x05 | DISPLAY_PREF | `0x80a43c` | read `[05, 01]`; write `[05, 02, x, y]` | read `[05, 01, 00, 00]`; write echoes `[05, 02, x, y]`. No display on the R02 |
| 0x07 | — | `0x809c62` | `[07, day]` | Two packets of daily summary: BCD date, steps, kcal, distance. Not used by Gadgetbridge |
| 0x08 | POWER_OFF | `0x80a224` / `0x81be60` (deferred) | `[08, 00]` saves and reboots after 2 s; `[08, 01]` saves and powers off | none |
| 0x0A | PREFERENCES | `0x80c6fc` | read `[0A, 01]`; write `[0A, 02, 12h, imperial, gender, age, height_cm, weight_kg, sys, dia, hr_warn]` | read `[0A, 01, 00, units]`; write `[0A, 02, 12h, imperial]`. The user profile (`0x81bd98`) is stored only when age ≠ 0 |
| 0x15 | SYNC_HEART_RATE | `0x80be64` | `[15, ts u32]`: local-time Unix seconds of the requested day | No data: `[15, FF]`. Otherwise a header `[15, 00, 18, 05]` (24 packets in all, 5-minute interval), then packets n = 1…23 of `[15, n, 13 bytes]` carrying 292 bytes: `ts u32` then 288 one-byte BPM values, one per 5 minutes from 00:00, 0 = no sample |
| 0x16 | AUTO_HR_PREF | `0x80ba7c` | read `[16, 01]`; write `[16, 02, enable (1 = on), interval_min]` | read `[16, 01, 1 on / 2 off, interval]`; write `[16, 02, enable]`. An interval of 0 or 0xFF is stored as 30 |
| 0x1E | REALTIME_HEART_RATE | `0x80be08` (deferred) | `[1E, 1]` start, `[1E, 2]` stop, `[1E, 3]` keep-alive | Streams HR. It stops after 60 s without a keep-alive; Gadgetbridge sends `[1E, 03]` every 30 packets |
| 0x21 | GOALS | `0x80c186` | read `[21, 01]`; write `[21, 02, steps u24, kcal u24, dist_m u24, sport_min u16, sleep_min u16]` | read `[21, 01, steps, kcal, dist]`; write echoes the request |
| 0x2C | AUTO_SPO2_PREF | `0x80bfd4` | read `[2C, 01]`; write `[2C, 02, en]` | `[2C, 01 or 02, en]` |
| 0x36 | AUTO_STRESS_PREF | `0x80bdb4` | same shape as 0x2C | `[36, op, en]` |
| 0x37 | SYNC_STRESS | `0x80bf36` | `[37, days_ago ≤ 6]` | A 14-byte header, then the stress day record, in 0x37 chunks (`0x818160`, `0x818094`); see [log-formats.md](log-formats.md) |
| 0x38 | AUTO_HRV_PREF | `0x80bc50` | same shape as 0x2C | `[38, op, en]` |
| 0x39 | SYNC_HRV | — | — | **Error reply.** HRV history isn't supported in 3.00.06 (the 0x2E–0x39 switch sends it to `0x80bd90`) |
| 0x43 | SYNC_ACTIVITY | `0x81a37c` | `[43, days_ago, ?, first, last, raw]`. Gadgetbridge sends `[43, d, 0F, 00, 5F, 01]` | No data: `[43, FF]`. Otherwise a header `[43, F0, n_records, raw]`, then one packet per hour that has data: `[43, yy, mm, dd (BCD), hour×4, i, n, kcal u16, steps u16, dist_m u16]`. With `raw = 0`, kcal is multiplied by 10. The ring stores **hourly** buckets: index = hour × 4. For today, `last` is capped at the current hour; for past days it's 23 |
| 0x48 | — | `0x81a2d8` | `[48]` | Today's totals: `[48, steps BE24, 0, 0, 0, kcal BE24, dist BE24, u16, u16]` |
| 0x50 | FIND_DEVICE | `0x809f4c` | `[50, 55, AA]` | `[50]`, then the LED is blinked for 10 s by a timer (`0x81d40d`). Wrong magic or not connected: `[D0]` |
| 0x69 | MANUAL_HEART_RATE | `0x80a2c8` | `[69, type, action]`. Types: 1 HR, 3 SpO₂, others below; type 6 takes action 1 start, 2 stop, 3 restart, 4 stop | Immediate `[69, type, 0]` = started. Charging: `[69, type, 1]` (2 for type 6). Not worn: `[69, type, 1]`. Results: see "Manual measurement" |
| 0x6A | — (stop) | `0x80a240` | `[6A, type, u16]` | `[6A, type]` |
| 0x73 | NOTIFICATION | ring → phone | — | `[73, sub, …]`. Sub 0x01: new HR data; 0x03: new SpO₂; 0x04: new steps; 0x0C: battery `[73, 0C, level, charging]`; 0x12: live activity `[73, 12, steps BE24, kcal BE24, dist BE24]` (`0x809be2`) |
| 0xFF | FACTORY_RESET | `0x80bc28` (deferred) | `[FF, 66, 66]` (Gadgetbridge) or `[FF, 66, 66, 66]` | `0x81be28()`, which resets settings; with the third 0x66 it also clears 0xA8 bytes of state at `*0x80bc4c` |

### Manual measurement results (0x69)

A 500 ms timer (`0x808f51` → `0x808b74`) counts ticks at offset +9 of the measurement state block `0x105fac`.

- **Failure:** after more than 6 ticks, if `0x81247c()` reports failure (not worn, or no signal), the ring sends `[69, type, 1]` and stops.
- **Result:** from tick 51 (≈25 s), once the algorithm state (`0x812410()`) is 2 (done), the ring sends `[69, type, 0, value]`:

| Type | Value sent |
| --- | --- |
| 3 (SpO₂) | `0x812454()`, **raised to 90 if below 90** |
| 8 | **`30 + rand() % 20`**, a random number; the type is unknown |
| 9 | `0x8117d0()`, derived from the HR result (`0x81241c()`) |
| 10 | `0x812434()` |
| 1 and others (HR) | `0x81241c()`. If it is outside 40–220 bpm, the ring sends **`95 + rand() % 4`** instead |
| 2, 5 | Also fills bytes 4–5 through `0x8188c0` / `0x818074`, probably a blood-pressure estimate from HR |

- **Timeout:** the measurement ends at tick 60 (30 s).
- **Type 6** (`0x808d24`) reports `0x808660(HR + rand() % 3 − 1)`, which adds ±1 bpm of random jitter, in 20-tick windows for up to 60 cycles.

**Rewrite note:** the stock firmware makes up values (the `rand()` paths above and the SpO₂ floor). The rewrite must report "no reading" instead. Gadgetbridge treats value 0 as no sample.

## Commands Gadgetbridge doesn't use

The rewrite doesn't need these. If it leaves them out, it should give each a "not supported" reply (CLAUDE.md, "QRing-compatible service").

| Cmd | Handler | Behaviour |
| --- | --- | --- |
| 0x06, 0x09, 0x19, 0x1A | — | No-ops, no reply |
| 0x0C | `0x80bb22` | `[0C, 01]` → 7-byte record from `0x80d820`; `[0C, 02]` → status ack |
| 0x0D | `0x80bb16` | `0x80d998()`, then `0x80a986()` |
| 0x0E | `0x80bb56` | `[0E, 00]` → `0x80da64()`, then `0x80a986()` |
| 0x10 | `0x80bafc` | If `0x81e2d0()` is set, `0x818b10(0)`; reply `[10]` |
| 0x12 | `0x80c120` | `[12, 1]` → `[12, 1, 2]`; `[12, 2]` → `[12, 2, …]` |
| 0x14 | `0x80bca4` | `[14, ts u32, flag, n]`: a list of timestamped two-value records, ending with `[14, FF FF FF FF FF]`. Probably the manual or blood-pressure log |
| 0x18 | `0x80c020` | Read (`p1 = 1`) or write (`p1 = 2, 0x12, 0x22, 0x32`) a stored string, up to 3 × 12 bytes, at `*0x80c11c` |
| 0x2E, 0x32 | — | Ignored, no reply |
| 0x2F, 0x30, 0x33–0x35, 0x39 | `0x80bd90` | Error reply |
| 0x31 | `0x80bb68` | `[31, 01]` when not charging: `0x819bc0()`, `0x810a84()`, `0x81be28()`; reply `[31, 00]` |
| 0x44, 0x77 | `0x81a352`, `0x81a194` (deferred) | Not yet analysed |
| 0x46 | `0x81a514` | `[46, u32 BE]` from `0x81aae0()` |
| 0x68 | deferred | `0x810ac0()`, `0x81c284()`, `0x81be28()`, then reboot after 2 s |
| 0x72 | — | Ignored, no reply (Gadgetbridge's PUSH_MESSAGE) |
| 0x81 | `0x80dbf8` (deferred) | Not yet analysed |
| 0x90–0x9F | `0x80cc04` … | **Factory test.** 0x93 returns `"3.00.06_240523"`, 0x9E returns `"R02_V3.0"`, 0x99 and 0x9B return one status byte, 0x9C saves and powers off |
| 0xA0 | `0x80c96c` | Factory status: battery %, battery voltage, sensor IDs |
| 0xA1 | `0x80c9f8` | Factory raw-sensor test. `[A1, 01]` **clears the health logs**, then streams PPG (measurement mask 0x40) every 1 s |
| 0xB0 | `0x80c25c` | `[B0, AA, sub, value]`: writes calibration values (sub 1–4 → `0x81af30`, `0x81af20`, `0x81af10`, `0x817a60`) |
| 0xBF | `0x80bbf2` | **Debug write to any memory address:** `[BF, addr BE32, len ≤ 8, data…]` |
| 0xC0 | `0x80bbae` | **Debug read from any memory address:** `[C0, addr BE32, len BE32 (0 → 16, at most 512)]`, sent back in 0xC0 chunks |
| 0xC5, 0xC8 | dispatcher | Set flag bytes 3 and 4 of the state at `0x1041e0` |
| 0xC6 | deferred | `[C6, 'l']` → `0x81be28()`, `0x810a4c()`, reboot |

**Security note:** 0xBF and 0xC0 let any connected client read and write all of RAM and read the flash with no authentication. The rewrite must not carry them over. Use SWD on the bench ring instead.

## V2 "big data" channel

**Frame**, in both directions (`0x813324` reassembles requests split across writes):

```text
byte 0      0xBC
byte 1      type
bytes 2-3   payload length (u16)
bytes 4-5   CRC-16/MODBUS of the payload (u16)   (0x8132c0: reflected 0xA001, init 0xFFFF; table at 0x81f184)
bytes 6..   payload
```

- **Bad CRC** → `0x80d6ac(type, 2)` (an error frame).
- **Request queue:** valid requests for types 0x25–0x2B (except 0x29), 0x2F and 0xAB go into a 1 KB queue (`0x8134c0`). The main loop serves it from `0x81343c`.
- **Replies** are built by `0x80d494(type, payload, len)`.

| Type | Gadgetbridge name | Request payload | Reply payload |
| --- | --- | --- | --- |
| 0x27 | SLEEP | `[days]`. Gadgetbridge sends `FF`; capped at 6 | `[n_days]`, then for each day: `[days_ago, len = 2k + 4, start_min u16, end_min u16, k × (stage, minutes)]`. Stages: 2 light, 3 deep, 4 REM, 5 awake (`0x811ab4`) |
| 0x2A | SPO2 | `[days]`, capped at 2 | For each day that has data: `[days_ago, 48 bytes]`, i.e. 24 hours × (min, max) (`0x81a74c`); see [log-formats.md](log-formats.md) |
| 0x28, 0x49 | — | `[days]` | The same as 0x2A |
| 0x25 | TEMPERATURE | — | **No reply.** The R02 has no temperature support |
| 0x26, 0x2B, 0x47, 0xF1 | — | — | Ignored |
| 0x29 | — | — | Flushes the queue |
| 0xEF | — | — | Powers off (`0x81be60`) |
| 0xF0 | — | — | `0x81beec()` |
| 0x2C | ALARM | — | Not handled in this image |

## Rewrite checklist

The minimum for Gadgetbridge (CLAUDE.md "Minimum set for v1"):

- **Commands:** 0x01, 0x03, 0x04, 0x08, 0x0A, 0x15, 0x16, 0x1E, 0x21, 0x2C, 0x36, 0x37, 0x38, 0x43, 0x50, 0x69 and 0x6A.
- **V2 types:** 0x27 and 0x2A.
- **Notifications:** `0x73` battery and live activity.
- **Error replies:** for everything else.

Two improvements over stock:

- Implement 0x39 HRV history.
- Never send made-up readings.
