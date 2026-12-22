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
- **ADC:** the voltage comes from the SDK ADC driver (`0x80e1dc`, result in mV / 1000 in `0x811ba0`). `0x80f4a0` steps the ADC through channel or config codes `0x14 → 0x21 → 0x24 → 0x33` while not charging, three samples each.
- **Voltage → percentage:** the mapping isn't traced yet. Open item: find the writer of `*0x811b9c`.
- **Charger IC** at I²C `0x07` ([stk8321.md](stk8321.md)): charge state from register `0x08`. While charging the level is capped at 99; "done" sets it to 100.
- **Low battery:** `0x81be60` is the power-off path (also command 0x08/01). It stops all measurements, saves state, and stores a battery snapshot. The automatic low-battery threshold isn't traced yet.

## BLE

Advertising interval, connection parameters and slave latency weren't traced. They're in the SDK's app configuration and in `0x81e94c`'s init calls. Measure them on air with a phone or nRF sniffer instead: Gadgetbridge's log shows the negotiated connection interval.

## Open items

1. The voltage → percentage curve and the shutdown voltage.
2. The accelerometer's effective sample rate.
3. BLE advertising and connection parameters.
4. Sleep current: measure on the bench.
