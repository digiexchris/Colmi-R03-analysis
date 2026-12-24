# Battery and scheduling (RY03 3.00.28)

All findings are **inferred** (static analysis). Addresses are in the RY03 image. Compare [../R02_3.00.17_240903/power.md](../R02_3.00.17_240903/power.md), which documents the R02 curves.

## Battery voltage to percentage

`BATT_VoltageToPercent` (`0x8264c0`) interpolates linearly between the 11 points of `g_BattCurveMv` (`0x83f054`), 10 % apart:

| % | 100 | 90 | 80 | 70 | 60 | 50 | 40 | 30 | 20 | 10 | 0 |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| mV | 4050 | 3966 | 3877 | 3828 | 3783 | 3738 | 3695 | 3651 | 3601 | 3531 | 3250 |

**This is R02 3.00.06's table**, not 3.00.17's retuned one (4080 … 3150 mV). RY03 has no learned ADC offset like 3.00.17's.

`BATT_ReadVoltage` (`0x826482`) takes 10 ADC readings (`0x8263de`), drops the highest and lowest, and divides the sum of the other 8 by 8.

`0x8263de` reads ADC channel 2 (peripheral `0x40010000`) and converts it in one of two ways, chosen by a flag at RAM `0x2098D8`:

- **Flag clear:** `mV = (raw × 0.2511 − 32.7247) × 4.8516` (the first two constants are doubles at `0x826644` and `0x82664c`, the factor is a float at `0x826640`). 4.8516 is probably the battery divider ratio.
- **Flag set:** an SDK conversion (`0x836cdc(2, raw, &err)`, probably using the chip's stored ADC calibration), then the same × 4.8516.

## Shown level

- **At start-up** (`BATT_InitLevel` `0x826528`): the stored level is kept if the curve value is within ±20 of it; otherwise the curve value is used, unless the flag tested by `0x826d48` is set (corrected 2026-12-23; an earlier version had this the other way round).
- **Every minute** (`BATT_MonitorMinute` `0x826562`, from `SCHED_MinuteTick`):
  - **Not charging:** the shown level moves **1 % per minute toward the curve**, normally only downward. It rises only when it is 29 % or less and the curve says 61 % or more (a big jump, such as after a swap or a wrong stored level). At 0 %, unless in factory state 4, it powers off (`0x825476`).
  - **Charging:** it adds 1616.16 (a double at `0x826664`) to a 16-bit accumulator each minute, and each whole 1000 adds 1 %, so about 1.6 % per minute or **97 % per hour**, regardless of the actual charge. When the level has reached the curve it steps only every 5th run, and only between 51 % and 99 %. It stops at 100 %.
  - It sends the battery notification `[73, 0C, level, charging]` after each update (0x73 sub-type 0x0C, which Gadgetbridge reads as the battery level).

This is the same idea as the R02 (bug B-30: the level follows time while charging, not charge), with a different rate (the R02 adds 1 % per 40 s) and the 29 %/61 % rule.

## Scheduler

`SCHED_MinuteTick` (`0x825134`) runs once a minute: battery, then, when the time is set and the device state is 3, the measurement starters ([hr-hrv.md](hr-hrv.md)); at minute 0 also `0x830134` (record housekeeping, `0x82ff04`) and `SETTINGS_SaveIfChanged` (`0x82716a`); the sleep step every minute; and `0x82d48e` once a day at midnight (when the time in seconds is a multiple of 86 400). Starters are skipped while charging, before the time is set, and in sleep state 1 ("not worn").

## Charger IC

Found 2026-12-24 while naming functions; an earlier version said the code had no charger driver. It is the R02's charger: I²C `0x07`, ID in register `0x0A` bits 7:4 = `0xE` (`CHARGER_Initialize` `0x826db2`, up to 5 reads), and the same register fields, which match the MPS MP2662 ([../R02_3.00.17_240903/power.md](../R02_3.00.17_240903/power.md), "Charger IC setup").

- **Setup** (`CHARGER_ApplyRegisterSetup` `0x826ccc`): the same values as R02 3.00.17, including 16 mA charge current, 3 mA termination, 4200 mV charge voltage and a 4500 mV system output, with the watchdog and temperature protections off (probably because no thermistor is fitted; see the R02 note).
- **Status** (register `0x08`): bit 1 = input power present (`CHARGER_IsInputPowerAbsent` `0x826c9c` returns 0 when it is set), bits 4:3 = charge state (`CHARGER_CompareChargeState` `0x826d4e`).
- **Power-off uses shipping mode.** `CHARGER_PowerOffRing` `0x826ff8`, called by `SYS_PowerOffDevice` (`0x825476`), sets register 6 bit 5 (`CHARGER_SetBatteryFetEnabled` `0x826fce`), which on the MP2662 disconnects the battery until a charger is plugged in. If input power appears instead, the ring resets.

## BLE connection settings

Found 2026-12-24. The ring asks the phone for new settings through `BLE_SetConnectionProfile` `0x82b36e`, from the table at `0x83f618` (entries of latency, a second byte, minimum and maximum interval in 1.25 ms units), with a 5 s supervision timeout. The structure is the R02's ([../R02_3.00.17_240903/power.md](../R02_3.00.17_240903/power.md), "BLE connection settings").

| Profile | Interval | Latency | When |
| --- | --- | --- | --- |
| 0 | 25–50 ms | 0 | For 10 s after bonding (`0x82946a`), then profile 2 |
| 1 | Depends on the phone, usually 12.5–15 ms | 0 | V2 commands 0x01, 0x02, 0x21, 0x31, 0x35, 0x36 and 0x61 |
| 2 | 100–125 ms | 4 | The normal idle state |
| 3 | 250–312.5 ms | 5 | Requested by `0x82b600` |
| 4 | 7.5 ms | 0 | Debug command C3 |

- **Phone-specific settings for profile 1:** phone type 1 (from command 0x04) gets 18.75–37.5 ms. DUK-AL20, VOG-AL00, SM-G975U and SM-N970U get 12.5–15 ms, and CLT-AL00 gets 18.75–25 ms (table at `0x83f638`), as on the R02.
- **If the phone refuses profile 1,** the ring tries 12.5–37.5, 12.5–25 and 18.75–37.5 ms in turn (`BLE_StepConnectionParams` `0x82b4f4`). The R02 has no such fallback in the code read so far.
- **Advertising interval:** 1000 ms (`BLE_StartAdvertising` `0x8295c8`).

Not analysed: low-power modes.
