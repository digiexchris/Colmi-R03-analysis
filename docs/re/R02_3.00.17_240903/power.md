# Power behaviour (stock R02 firmware 3.00.17_240903)

What the stock firmware does that sets battery life, and how it turns the battery voltage into the percentage Gadgetbridge shows. All findings are **inferred** (static analysis only). Addresses are in 3.00.17; the 3.00.06 equivalents are in [address-map.md](address-map.md). Only the differences from 3.00.06 are repeated in full; the rest is in [../R02_3.00.06_240523/power.md](../R02_3.00.06_240523/power.md).

## Sensor duty cycle

Same as 3.00.06, with these changes:

| Activity | When | On-time | Change from 3.00.06 |
| --- | --- | --- | --- |
| PPG periodic HRV | At minute 0 of every hour, when HRV is enabled (command 0x38), the time is set, not asleep and not charging (wear isn't checked at the start; it stops from tick 4 without skin contact) | about 50 s (the timer gives up at tick 50; the algorithm needs 1250 samples = 50.0 s, so it very probably never finishes in time) | **New** ([hr-hrv.md](hr-hrv.md)) |
| PPG periodic stress | When enabled (0x36) | 40 s | Was 20 s. The result is still `rand()`, so twice the energy is now wasted |
| Battery monitor | Every 40 s; every 10 min when soft-off | A burst of 4 ADC readings, 10 ms apart | Soft-off interval was 1 h |

## Battery measurement

- **ADC:** `BATT_ReadVoltage` (`0x8121ac`) reads the RF03's ADC (`0x20136000`), divides by 1000 to get mV, and **adds a signed offset** from the device state (`+0x1E`, RAM `0x10429A`, flash `0x7B01E`). 3.00.06 had no offset.
- **There is no fuel gauge.** The charger IC at I²C `0x07` reports only states (input power present, charging, done), so the percentage comes entirely from voltage while discharging and from a timer while charging.
- **Offset learning** (`BATT_SampleAdcChannels`, `0x80fa88`). This is a 1 s timer that runs only while input power is present.
  - It stops itself after three polls without input power in total (the counter at `0x109b94` is only reset when it reaches 3, so the polls needn't be in a row). Each time that happens it also reapplies the charger setup, clears the charging flag and sets the LED.
  - If the offset is still unset (0 or `0xFFFF`), it learns it once: `offset = 4500 − ADC mV`. The offset is kept only if it is within ±500 mV, then saved with the device state. The boot check (`0x80aa00`) also clears an offset outside ±500 mV.
  - **Why it expects 4500 mV:** the firmware assumes the measured node sits at 4.5 V whenever a charger is attached. That can't be the cell itself, which the charger limits to 4.2 V. It is probably the charger's system output, which would also explain why the percentage ignores the voltage while charging (below). To confirm on the bench ring: read RAM `0x10429A` with command 0xC0, and measure the ADC pin.
- **ADC trim code.** At boot `0x80bd94` reads chip identification bytes. For some chip variants it then sets a flag (`0x105B08`) that makes the same 1 s timer step an ADC configuration code (`0x14 → 0x21 → 0x24 → 0x33`) until three readings fall within 4400–4600 mV. On the `0x21 → 0x24` step it also stores `0x24` to device state `+0x1C` (`0x80fb60`), which ends the trim at the next poll, so in practice the stepping stops at `0x24` after at most two steps (3.00.06 `0x80f4a0` does the same). It stores the code at device state `+0x1C`. Other variants pick the code from 5 internal measurements instead. This code is the same as in 3.00.06.

## Voltage → percentage

### The curve

`BATT_VoltageToPercent` (`0x819428`, the same code as 3.00.06's `0x818ed0`) interpolates linearly in a table of 11 voltages, one every 10 %. Each version has its own table:

| % | 100 | 90 | 80 | 70 | 60 | 50 | 40 | 30 | 20 | 10 | 0 |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| **3.00.17** (`0x81FA40`), mV | 4080 | 3986 | 3907 | 3878 | 3833 | 3798 | 3755 | 3711 | 3671 | 3541 | 3150 |
| 3.00.06 (`0x81F568`), mV | 4050 | 3966 | 3877 | 3828 | 3783 | 3738 | 3695 | 3651 | 3601 | 3531 | 3250 |

- At or above the 100 % voltage it reads 100; below the 0 % voltage it reads 0.
- **What 3.00.17 changed:** every point from 90 % down to 20 % is 20–70 mV higher, and 0 % is 100 mV lower. The new curve reports a lower percentage at the same voltage, so 3.00.06 read high through the middle of the discharge, then fell steeply at the end.
- **The shape** is that of an ordinary 4.2 V lithium-cobalt cell (the charger is set to 4.2 V, below) measured under light load. It tops out at 4080 mV rather than 4.2 V because the voltage relaxes after charging and sags under load.

### Smoothing

Each monitor run:

1. **Voltage:** `v = (previous v + new reading) / 2`, stored at `+0x12`. While charging, if the curve gives under 80 % for `v`, the run uses `v − 30 mV`.
2. **20-reading voltage average** (`0x81cb28`, `+0x14`). A reading 6 mV or more away from the average is ignored up to 4 times in a row and accepted on the 5th. This is a glitch filter for load steps.
3. **Estimate** (`0x81ce8c`, `+0x00`): the mean of the last 20 curve percentages of that average, taken only when the average is above 340 mV.

Both averages fill completely from the first sample, and they also refill whenever their oldest entry is 0. That is a quirk: at a true 0 %, the percentage history refills on every run.

### Reported level

The level Gadgetbridge sees (command 0x03, and the live-activity notification 0x0C) is the byte at RAM `0x103D62` (clamped to 100 by `0x81219c`).
- **Two other copies:** level + 100 in the settings at `+0x60` (RAM `0x104364`, flash `0x7A060`), and in a block above the stack at `0x10C3A8 + 0xC`. That block has magic `0xA1B2C3E5` and survives a reset; boot restores the level from it.
- **Battery bars:** `(level − 5) / 10`, 0 below 5 %, giving 0–9 (`0x80d682`).

The monitor reads 4 times, 10 ms apart, every 40 s, and decides on the 4th reading:

- **Not charging:**
  - The first decision after boot copies the estimate.
  - After that the level only goes down. While the estimate is below the level, the level drops 1 % per decision. Above 90 % it waits for 5 lower decisions in a row (about 3 min 20 s) first.
  - Each change is sent as notification 0x0C.
  - The level never rises without a charger, even if the voltage recovers.
- **Charging:**
  - The level rises by **1 % per decision (about 90 %/h)** up to 99 %, whatever the voltage. The firmware treats charging time as charge.
  - It reaches 100 % only when the charger IC reports "done" (register `0x08` bits 4:3 = 3) and the level is already ≥ 99. It then also sets the LED to (0, 1).
  - **Change from 3.00.06:** there, "done" set 100 % straight away from any level.
- **Factory test state:** when the factory test state (`0x108014`, set by `[A1, 04]`, the VC30F calibration relearn) is 4, the **critical**-battery counter (`+9`) is cleared. If the curve also gives 0 %, the stored level copies are set to 0 % and the settings are saved. This block is **new in 3.00.17**; its purpose is unknown.

### Low battery and automatic power-off

Two counters, each counted over one burst of 4 readings and reset at every decision:

- **Low:** level below 11 % on at least 3 of the 4 readings sets the battery state `+0x02 = 1`. It clears after 3 decisions without that condition. No other code reads this flag, so its only effect is internal.
- **Critical:** at least 3 of 4 readings with level below 2 % or estimate 0 % sets `+0x02 = 2`.
  - The firmware also compares the voltage with 4300 mV. That test is almost always true, because the battery can't exceed 4.2 V, so in effect it does nothing.
  - While critical, the 10 ms timer **keeps running** instead of stopping after the burst, so decisions come every 40 ms.
  - After 7 critical decisions in a row, or 2 when the estimate is 0 %, the ring **powers off**: the stored level becomes 0 %, the soft-off flag `+0x03` is set, and an internal V2 request 0xEF runs `SYS_PowerOffDevice` (`0x81c404`).
  - This happens **within about 0.3 s** of the battery becoming critical. Only a 3-of-4 burst gates it, not the 19 minutes that one decision per 160 s would suggest.
  - Not done when the ring is already soft-off.
- **No fixed cut-off voltage:** power-off follows the smoothed curve reaching 0 %, which needs the 20-reading average below 3150 mV, or the level counting down below 2 %.

This logic is the same as 3.00.06 apart from the 3.00.17 changes noted above, plus one in the soft-off case: 3.00.06 (`0x81c746`) did nothing when critical while soft-off, while 3.00.17 (`0x81cd0e`) sends a soft-off ring through the low/normal branch, so it can now set state `+2` = 1.

## Charger IC setup

`0x810ab4` (3.00.06 `0x810440`) programs the charger at I²C `0x07` from the charger poll. It writes fields through setters with these formulas. The chip isn't identified, so all of these are inferred, and the meanings are guesses from the formulas. (An earlier version compared them with TI's BQ2560x register map; nothing supports that, so it is withdrawn.)

| Register, field | Setter, formula | 3.00.06 | 3.00.17 | Likely meaning |
| --- | --- | --- | --- | --- |
| 2 [5:0] | `0x810a40`, (p − 8) / 8 | 24 | **16** | Charge current, mA |
| 3 [3:0] | `0x810b30`, (p − 1) / 2 | 10 | **3** | Termination current, mA |
| 3 [7:4] | `0x810a6e`, (p − 200) / 200 | 2000 | 2000 | Precharge setting |
| 4 [7:2] | `0x810bcc`, (p − 3600) / 15 | 4200 | 4200 | Charge voltage, mV |

- **Charge current:** 16 mA is about 1 C for the 17 mAh cell, so a full charge takes about an hour, which matches the 90 %/h display ramp. 3.00.06 charged at 24 mA, about 1.4 C. 3.00.17 is gentler on the cell.
- **Termination:** 3 mA instead of 10 mA, so the charge now runs closer to full before "done".
- **`[9C, 9C]`** sets register 6 bit 5 through `CHARGER_UpdateRegisterField` (`0x810b84`). What that bit does is unknown; ship mode (battery disconnected until a charger is attached) is only a guess. 3.00.06 never wrote it; what 3.00.06 did write when input power was absent was register 10 bit 3, which 3.00.17 dropped ([stk8321.md](stk8321.md), [protocol.md](protocol.md)).

**Polarity correction (applies to 3.00.06 too):** `CHARGER_IsInputPowerPresent` (`0x80f96c`, 3.00.06 `0x80f37c`) returns **0 when input power is present** (register `0x08` bit 1 set) and 1 when it is absent or the I²C read fails 3 times. The callers treat it that way. Its name is kept so the projects stay comparable.

## Improvements for the rewrite

- **I-22 and I-28** in [../R02_3.00.06_240523/firmware-synopsis.md](../R02_3.00.06_240523/firmware-synopsis.md): a measured curve, learned per ring.
- **Charging:**
  - Show charge progress from the charger IC's state and the measured voltage once the charger stops, not from a time ramp.
  - Confirm what the ADC actually measures while on the charger before carrying over the 4.5 V offset learning.
- **Power-off:** give it a minimum dwell, a few minutes below the threshold, so that a single brief load sag at the end of a measurement can't shut the ring down within 0.3 s.
