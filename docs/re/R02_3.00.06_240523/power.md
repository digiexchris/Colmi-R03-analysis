# Power behaviour (stock R02 firmware 3.00.06_240523)

What the stock firmware does that sets battery life. This is the starting point for the battery model; current draw itself has to be measured on the bench ring with a PPK2. All findings are **inferred**. This area is the least complete.

## Sensor duty cycle

| Activity | When | On-time | Notes |
| --- | --- | --- | --- |
| PPG periodic HR | Every auto-HR interval (default **30 min**, command 0x16) | 4–50 s; usually ≈36 s plus convergence | 25 Hz, 2 slots ([vc30f.md](vc30f.md)) |
| PPG periodic stress | When enabled (0x36) | ≈20 s | Result is random ([hr-hrv.md](hr-hrv.md)), so the energy is wasted |
| PPG periodic SpO₂ | When enabled (0x2C) | ≤35 s | 3 slots, higher LED current |
| PPG during sleep | Every 30 min of rest while sleep is tracked | Like periodic HR | |
| PPG manual / real-time | On request | ≤30 s / until stopped | Real-time stops 60 s after the last keep-alive |
| Accelerometer | Always | FIFO, low-power mode | ODR and sleep-duration codes in [stk8321.md](stk8321.md); measure the actual rate |
| LED indication | Find-device 10 s; charging | — | Uses the VC30F LED |

None of these start while charging, and the periodic ones don't start while the ring is not worn.

## Battery and charger

- **Level:** the reported level is cached at `*0x811b9c` and clamped to 0–100 (`0x811b90`).
- **ADC:** the voltage comes from the SDK ADC driver (`0x80e1dc`, result in mV / 1000 in `0x811ba0`). `0x80f4a0` is a 1 s timer that runs **while a charger is attached** (corrected 2026-12-23: `CHARGER_IsInputPowerAbsent` `0x80f37c` returns 0 when input power is present, so the earlier "while not charging" had the polarity backwards). On chip variants flagged at boot (`0x80b86c`), it steps an ADC configuration code `0x14 → 0x21 → 0x24 → 0x33` until three readings fall within 4400–4600 mV, then stores the code at device state `+0x1C`. Unlike 3.00.17, 3.00.06 has no ADC offset.
- **Voltage → percentage** (traced 2026-12-23 while analysing 3.00.17, whose code is the same): `0x818ed0` interpolates linearly in an 11-point table at `0x81F568`: 4050, 3966, 3877, 3828, 3783, 3738, 3695, 3651, 3601, 3531, 3250 mV for 100, 90 … 10, 0 %. The battery monitor `0x81c608` runs a burst of 4 readings 10 ms apart every 40 s (every hour when soft-off). It smooths them (pairwise mean, a 20-reading voltage average with a 6 mV glitch filter, then a 20-reading average of the curve percentages) and lets the reported level only fall while discharging, by 1 % per decision. While charging the level rises 1 % per 40 s up to 99, and the charger's "done" sets 100 at once. The full description, which 3.00.06 shares except for the table, the soft-off interval and the "done" step, is in [../R02_3.00.17_240903/power.md](../R02_3.00.17_240903/power.md).
- **Charger IC** at I²C `0x07` ([stk8321.md](stk8321.md)): charge state from register `0x08`. While charging the level is capped at 99; "done" sets it to 100.
- **Low battery:** `0x81be60` is the power-off path (also command 0x08/01). It stops all measurements, saves state, and stores a battery snapshot. **Automatic power-off** (lead from the 2026-12-23 re-review): the battery monitor (`0x81c746`–`0x81c77e`) counts consecutive low readings (byte +11 ≥ 7, or ≥ 2 with level 0). It does this only while not charging (charging flag `0x109B10` = 0, read by `0x81184c` at `0x81c6a2`; set from the charger IC state at `0x80f47c` and `0x80f626`) and while the ring isn't already soft-off (`0x1041E0` ≠ 1, `0x81c74c`). It then reports level 0 (`0x81c772`–`0x81c778`) and queues an internal V2 0xEF (`0x81bf18`), which runs `0x81be60`. There is no fixed cut-off voltage: "low" means the level is under 2 % or the smoothed curve reads 0 % (below 3250 mV) on 3 of the 4 readings in a burst. Once that holds, the 10 ms burst timer keeps running, so the 7 consecutive decisions take about 0.3 s, not minutes (B-30).

## BLE

**Connection settings** (traced 2026-12-24): normally 100–125 ms with latency 4, 25–50 ms just after connecting, and a faster setting for some V2 commands. The table (`0x81F110`) and the selection code (`0x80d2d4`) are the same as 3.00.17's, described in [../R02_3.00.17_240903/power.md](../R02_3.00.17_240903/power.md).

**Advertising** (traced 2026-12-25): every 375 ms for 60 s after a disconnect, then every second (`0x80c588`, `0x80c604`). It stops after an hour without motion during sleep and starts again on motion (`0x817d6c`). Same code as 3.00.17.

`0x81e94c` is a pre-init hook called at reset (the scatter loader itself runs from `0x8071e0`): when the bootloader passes `r3 = 0x3399` it stores `ota_base` and `data_base` from the boot header, and it clears RAM at `0x128000`–`0x12DABB` and `0x12F5CC` (0xA34 bytes). The BLE setup calls are elsewhere and still untraced. Measure advertising on air with a phone or nRF sniffer; Gadgetbridge's log shows the connection interval the phone granted.

## Open items

1. ~~The voltage → percentage curve and the shutdown voltage.~~ Traced 2026-12-23 (above).
2. The accelerometer's effective sample rate.
3. ~~BLE advertising settings and connection parameters.~~ Traced 2026-12-24 and 2026-12-25 (above); still to be measured on air.
4. Sleep current: measure on the bench.

## Audit (2026-12-22)

Static only, so every finding stays **inferred**.

Corrected: `0x81e94c` is a pre-init hook (the scatter loader runs from `0x8071e0`), not BLE setup. The BLE connection parameters are set elsewhere (traced 2026-12-24, see BLE above).

Re-review (2026-12-23), confirmed against the code: the reset handler `0x81e93c` calls the pre-init hook `0x81e94c`, then branches to `0x8071e0` (stack, scatter loader `0x808b10`, main); the per-minute function is `0x819340`; the automatic power-off runs only while not charging (`0x109B10` = 0) and not already soft-off.
