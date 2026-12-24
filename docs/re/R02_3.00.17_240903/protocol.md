# Protocol: differences in stock R02 firmware 3.00.17_240903

Same as [3.00.06](../R02_3.00.06_240523/protocol.md) except as listed here: the GATT layout, the V1 and V2 framing, the checksum and CRC, and every command not listed. The command table for 0x00–0x2C (`0x81f538`) points to the same 45 handlers, and the dispatcher's switch tables (0x2E–0x38, 0x95–0x9A, 0xC0–0xC6) have the same layout. The only new opcode the dispatcher (`0x818a30`) compares against is 0x3C. All inferred.

## Changed and new commands

| Cmd | Name | Handler | Change from 3.00.06 |
| --- | --- | --- | --- |
| 0x01 | SET_DATE_TIME | `0x809d80` | The fixed capability block in the reply ends `… 01 00 30` instead of `… 01 00 10`: bit 5 of its last byte is new, probably announcing HRV. Gadgetbridge ignores the block. The time-jump rule is unchanged |
| 0x16 | AUTO_HR_PREF | `0x80bfa4` | The read reply gets a constant 5 in byte 4 |
| 0x38 | AUTO_HRV_PREF | `0x80c17c` (same code) | Same handler, but the enable bit (settings RAM `0x104366`, read by `0x81bfc8`) now switches the hourly HRV measurement on ([hr-hrv.md](hr-hrv.md)) |
| 0x39 | SYNC_HRV | `0x80c492` → `0x812dac`, `0x80ae28`, `0x812cf8` | **Now answered.** `[39, days_ago]`, clamped to 6. No record: `[39, FF, 0…]`. Otherwise a header `[39, 00, 05, 1E]` (packet 0, 5 packets, 30-minute slots), then 48 slot values in packets numbered 1–4 carrying **12, 13, 13 and 10** values; packet 1 starts with `days_ago`. A stored 0 or 0xFF is sent as 0. Sent through the multi-packet sender. This is the layout Gadgetbridge's `historicalHRV` reads |
| 0x3C | — | `0x80c2e0` | **New.** Replies `[3C, 00, 04, 0…]`, a constant; its purpose is unknown (perhaps a feature or version query from the QRing app). Gadgetbridge doesn't send it |
| 0x69 | MANUAL_HEART_RATE | `0x80a834` (rewritten) | **The wipe path is gone.** 3.00.06 ran the `[A1, 01]` settings-and-log wipe when the VC30F calibration values were zero (bug B-03); 3.00.17 has no calibration check. While charging it still replies `[69, type, 1]` (2 for type 6). Type 3 starts measurement mask 0x20 (SpO₂), every other type mask 1; type 6 keeps its start/stop/restart actions. The reply is `[69, type, 0]` |
| 0x9C | power off | `0x80ceb0` | `[9C, 9C]` (second byte also 0x9C) additionally writes the charger IC: register 6, bit 5 set (`0x810900(0)` → `CHARGER_UpdateRegisterField` `0x810b84`, called as (register 6, mask 1, shift 5, value 1)). On the MP2662, whose registers match this charger, that bit is shipping mode: the battery is disconnected until a charger is plugged in ([power.md](power.md)). Other second bytes behave as in 3.00.06 |
| 0xA0 | factory status | `0x80cee4` | The battery voltage includes the new ADC offset (device state +0x1E, see [power.md](power.md)); the other fields are unchanged (the `+128` at `0x80cf4a` only builds a pointer to device state `+0x80`) |
| 0xA1 | factory raw-sensor test | `0x80cf78` | `[A1, 01]` still wipes the settings and logs and zeroes the VC30F calibration, but first copies the calibration values to RAM. **New `[A1, 02]`** copies them back if the relearn left them zero (RAM only, so a reset in between loses them), then stops the raw run. **New `[A1, 06]`** backs up and zeroes the calibration values and starts the relearn **without** wiping the settings or logs (3.00.06 answered it like an unknown sub-command). `[A1, 04]` also calls `0x80e6dc(−1)`; `[A1, 05]` now also calls `0x80e6ec`, which clears the flags that set. Unknown sub-commands get `[A1, FF]`. See [vc30f.md](vc30f.md) |

## Unchanged, worth restating

- 0xBF and 0xC0 (memory write and read) are byte-identical (`0x80c11e`, `0x80c0da`), so bug B-02 remains, and 0xC0 can also be used to read a 3.00.17 ring's RAM and flash for confirmation work ([../R02_3.00.06_240523/firmware-synopsis.md](../R02_3.00.06_240523/firmware-synopsis.md), "Development").
- 0x3A still gets `[BA, EE]` (`0x80c2bc`). V2 0x25 and 0x2C still get no reply (the V2 router `0x8138bc` is the same code).
- 0x37 stress history is the same code (`0x8185d4`), including the re-randomisation of values outside 30–50.
- The factory reset 0x68 (`0x80c154`), 0x31 (`0x80c094`) and `[C6, 'l']` handlers are the same code, so the unauthenticated destructive commands (B-01) remain.
- Received V1 checksums are still not verified (B-08).

## Gadgetbridge subset

For Gadgetbridge, the visible differences are that 0x39 is answered (so its HRV sync no longer waits for a timeout) and the HRV values it stores. The rewrite's checklist in [../R02_3.00.06_240523/protocol.md](../R02_3.00.06_240523/protocol.md) already includes a real 0x39 reply.
