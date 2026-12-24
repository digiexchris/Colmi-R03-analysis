# Reverse-engineering notes: stock R02 firmware 3.00.17_240903

The general rules for these notes are in [../README.md](../README.md).

**Image analysed:** `references/colmi-firmware/R02_3.00.17_240903.bin` (118,688 bytes, SHA-256 in [references/colmi-firmware/README.md](../../../references/colmi-firmware/README.md)). It is the newest known image for hardware "R02_V3.0", the BlueX RF03 board the R03 shared at launch, and was downloaded from Colmi's own update server (the URL is in atc1441's `OTA_firmwares/Firmware_URLs.txt`). Its header CRC-32 matches the payload. Current R03s may instead be "RY03" rings with a Realtek SoC and different firmware; see [../firmware-versions.md](../firmware-versions.md).

**Start with [firmware-synopsis.md](firmware-synopsis.md).** These notes describe 3.00.17 as **differences from 3.00.06**, whose notes in [../R02_3.00.06_240523/](../R02_3.00.06_240523/README.md) are the full description. Anything not mentioned here is the same as in 3.00.06, at the address given in [address-map.md](address-map.md).

## How it was analysed

1. Imported into the Ghidra project `Colmi-R02` as program `R02_3.00.17_240903.bin`, set up exactly like 3.00.06 (`SetupRF03.java 0x00803000 0x4250`, the same ROM dump and ROM symbols, `FixRF03Switches.java`, `FixKeMsgSend.java`, `CreatePointedFunctions.java`).
2. Every function in both images was fingerprinted (`ghidra_scripts/ExportFunctionFingerprints.java`: mnemonics, registers and small immediates, with addresses and large constants masked), and `tools/match-functions` paired them: by unique fingerprint, then by unique unmatched callee or caller of a matched pair, then by position inside the gaps. **1253 of 1272** 3.00.06 functions were paired (914 on a unique fingerprint; 1174 pairs in all have identical masked fingerprints, which is not the same as byte-identical). The pairs were checked for call-graph consistency; the three that agreed least were confirmed by hand.
3. `ghidra_scripts/ApplyFunctionMatches.java` carried the 3.00.06 names, plate comments and tags to 3.00.17. A comment carried to a function whose body changed starts "Matches … but the body changed: recheck". `ghidra_scripts/ApplyLabels.java` added the table labels.
4. The 79 changed pairs were compared instruction by instruction; 22 differed only in how Ghidra ended the function. The other 57, the 19 removed and the 36 new functions (a few of them artefacts of how Ghidra split functions, listed in [address-map.md](address-map.md); one false pair, `0x81053e` ↔ `0x810900`) were read in full where they touch health data, the protocol, storage, power or OTA. Literal-pool constants were compared across all pairs; one that matters changed (the soft-off battery check interval, [power.md](power.md)).

Every finding is **inferred** (static analysis only), like the 3.00.06 notes. Addresses are in 3.00.17 unless marked "06".

## Notes by area

| File | Contents |
| --- | --- |
| [firmware-synopsis.md](firmware-synopsis.md) | What changed, which 3.00.06 bugs are fixed or carried over, new bugs, improvement ideas |
| [address-map.md](address-map.md) | Every named 3.00.06 function and cited address, with its 3.00.17 address |
| [protocol.md](protocol.md) | 0x39 HRV history, new 0x3C, 0x69 without the wipe, the date-time reply flag, 0x9C charger write (shipping mode) |
| [log-formats.md](log-formats.md) | The HRV log; everything else unchanged |
| [memory-map.md](memory-map.md) | Flash `0x79000` for HRV, RAM shift, the BLE MAC change |
| [hr-hrv.md](hr-hrv.md) | The HRV algorithm and its schedule; stress now runs the PPG 40 s; Vcare HR library change |
| [steps-sleep.md](steps-sleep.md) | Steps unchanged; sleep staging now produces REM by rule |
| [vc30f.md](vc30f.md) | Work mode 7 removed, wear detector and calibration learner changes, `[A1, 02]` restore |
| [stk8321.md](stk8321.md) | Accelerometer unchanged apart from the soft-off interrupt handling; charger IC settings and register 6 changes |
| [power.md](power.md) | **The battery voltage-to-percentage curve** (retuned from 3.00.06's, which it also documents), level smoothing, the charging ramp, the ADC offset, low-battery power-off, charger settings |
| [boot-ota.md](boot-ota.md) | Unchanged |

The hardware-facing code was also audited against 3.00.06 as a whole; see "Hardware audit against 3.00.06" below.

## Hardware audit against 3.00.06 (2026-12-23)

Both images are for the same RF03 board, so their hardware-facing code should agree. It was checked as follows (static, so **inferred**):

- **Method:** every function that loads a peripheral address (`0x2010_0000`–`0x2030_0000`, or the Cortex-M system space), plus three levels of its callers, was collected in both images: 319 in 3.00.06 and 318 in 3.00.17, 314 of them paired. For each pair the peripheral addresses, immediates, literal-pool constants and call targets were compared. Every GPIO and I²C driver call was listed with its arguments, and the inline switch tables of the VC30F driver were decoded. The function matcher masks switch tables, so one pair it calls `exact` (`0x81d258` ↔ `0x81d824`) turned out to differ; see below.
- **Identical:**
  - **Peripherals:** the same set of peripheral blocks is used.
  - **I²C:** all devices on IIC0, SCL on pin 2, SDA on pin 15, master, 400 kHz, 7-bit addresses, the same timing table (RAM `0x103d10`), and the same 9-clock bus recovery at boot (`BOARD_InitializeGpioAndI2cBus`, `0x8121d8`, 06 `0x811bc0`).
  - **GPIO:** pins 2, 15, 17, 22 and 23 get the same modes, pulls and interrupt settings in the same order. The pin map is in [../R02_3.00.06_240523/memory-map.md](../R02_3.00.06_240523/memory-map.md), "Board wiring".
  - **Sensor and charger addresses and register maps:** VC30F `0x33`, accelerometers `0x27`/`0x19`/`0x1F`, charger `0x07`. The charger register helpers (`0x810b58`, `0x810b84`, `0x810c9c`) and the accelerometer register functions are byte-for-byte the same once addresses are masked.
  - **VC30F set-up:** the 17-byte default block (`0x81df24`, 06 `0x81da44`: `00 1D 8A 00 03 1F 00 00 80 00 57 57 57 16 56 16 00`) and the per-mode patches for modes 0–6 and 8.
  - **ADC:** the sample read is the same; 3.00.17 only adds the offset ([power.md](power.md)).
- **Different** (behaviour, not wiring):
  - Charger settings: charge current 24 → 16 mA, termination 10 → 3 mA; the register 10 bit 3 writes dropped; `[9C, 9C]` sets register 6 bit 5 ([stk8321.md](stk8321.md)).
  - **New:** a failed charger ID check now still enables the charger's pin-22 interrupt and starts the battery monitor (`CHARGER_CheckChipId`, `0x80fb9c`; [stk8321.md](stk8321.md)).
  - VC30F work mode 7 removed in all three mode switches, including the per-mode FIFO step `0x81d824` and the routine it called, 06 `0x81d7ec` ([vc30f.md](vc30f.md)).
  - The accelerometer handler's soft-off exit ([stk8321.md](stk8321.md)), the find-device LED arguments ([protocol.md](protocol.md)), the soft-off battery check every 10 min instead of 1 h ([power.md](power.md)), and the BLE MAC loader ([memory-map.md](memory-map.md)).
- **Conclusion:** nothing suggests a different board. The two versions drive the same pins, buses, addresses and registers; the differences are tuning and features.

## To confirm on hardware

In addition to the 3.00.06 checklist:

- [ ] Gadgetbridge sync snoop log of a 3.00.17 ring: the 0x39 reply, the 0x3C reply, the date-time capability byte.
- [ ] HRV: values stored only at `hh:00` and none while asleep; the late-afternoon slots read past the record ([log-formats.md](log-formats.md)).
- [ ] Battery: read the ADC offset at RAM `0x10429A` (device state +0x1E) with command 0xC0, and compare the reported percentage with a bench supply at the table voltages ([power.md](power.md)).
- [ ] `[9C, 9C]`: whether the ring stays off until it is put on the charger.
- [ ] What the battery ADC reads while a charger is attached (3.00.17 assumes 4.5 V, the charger's programmed system output), and the marking on the charger IC (its registers match the MPS MP2662).


**Independent review (2026-12-23).** A second reviewer checked 144 claims against both images: 107 agreed, 6 were wrong, 27 partly right and 4 can't be decided statically. Every wrong and partly-right finding was re-checked against the code before it was fixed. The main corrections: the HRV beat gate (rate forced to 80, so 45–136 bpm), the HRV timing (50 s, very probably never in time, so the fallback), the HRV algorithm also running in every HR measurement and feeding 0x69 type 10, the charger register history (3.00.06 wrote register 10 bit 3, not register 6 bit 5), the region-erase addresses, the 0x39 packet sizes, `[A1, 06]`, the sleep rule order and table, and the match statistics. New: the record-31 log overflow probably crashes the ring (HRV here; stress in both versions).
