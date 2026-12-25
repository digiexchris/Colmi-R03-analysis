# Reverse-engineering notes: stock RY03 firmware 3.00.28_250401

The general rules for these notes are in [../README.md](../README.md).

**Image analysed:** `references/colmi-firmware/RY03_3.00.28_250401.bin` (118,116 bytes, SHA-256 in [references/colmi-firmware/README.md](../../../references/colmi-firmware/README.md)), downloaded from Colmi's own update server. It is the newest known image for hardware "RY03_V3.0", the **Realtek-based** board in current R03s, reported on a real R03 in email-blip/Pulse-one PR #47. Its wrapper's byte sum matches the image.

**This firmware is not for the hardware this project targets.** The project's firmware is built for the BlueX RF03. These notes exist because the owner's rings hadn't arrived and could be either kind, and to show how Colmi's health code differs between the two lines. **Start with [firmware-synopsis.md](firmware-synopsis.md).**

## How it was analysed

1. Imported into its own Ghidra project, `docs/re/ghidra/Colmi-RY03`, with `SetupRTL8762.java` as the pre-script (`-loader BinaryLoader -loader-baseAddr 0x824000 -loader-fileOffset 0x50 -loader-length 0x1cd14 -loader-blockName app`). It adds the ROM, RAM, flash and peripheral blocks and the entry point. There is no ROM dump; see step 6 for the ROM's names.
2. `CreatePointedFunctions.java app 0x824000 0x840d14` created functions at code pointers in data, and `FixArmccSwitch8.java 0x83865c` resolved the armcc `switch8` tables (same format as the RF03's). The command dispatcher at `0x828792`, reached only by a tail branch, was created by hand. Result: 1094 functions covering 94,814 of 118,036 code bytes.
3. Because RY03 runs the same Colmi application as the R02, each function's integer constants were compared with every R02 3.00.17 function (TF-IDF cosine similarity) to find its counterpart. The health paths compared in these notes were checked by reading both functions; a few others (the shake gesture, the blood-pressure helpers) are "same" by their constants only, and say so. Weak matches that the code contradicted were dropped (for example `0x82fd4e`, first matched to a VC30F function, is the SpO₂ min/max store).
4. The protocol dispatchers were walked for every command byte, every `rand()` call (39 in 14 functions) was followed, and the health, sensor, storage, battery and OTA paths were read in full.
5. `AnnotateFromTsv.java` applied the names and plate comments listed in [address-map.md](address-map.md).
6. `ApplyRomSymbols.java` named the calls into ROM (2026-12-24) from the RTL8762E SDK's ROM symbol table in [atc1441/ATC_RTL_BLE_OEPL](https://github.com/atc1441/ATC_RTL_BLE_OEPL) (commit `6b3b782`, `ATC_RTL_BLE_OEPL_8762ESL/sdk/lib/rom_symbol_gcc.axf`): 71 ROM functions named and 350 labels added. That every ROM call target is in this table is what identifies the SoC as an RTL8762E ([memory-map.md](memory-map.md)).
7. The image was matched against the Realtek SDK 1.4.1 copy in `references/MIOT-RTL8762E-B12G` (2026-12-24): compiled library functions byte for byte, the rest by reading them next to the SDK's sources. This gave 379 functions their SDK names, corrected about 25 names given earlier, and added functions that Ghidra had missed. All 1231 functions now have a name, and all but the one Ghidra can't decompile are in the C files, which pass the compiler's syntax check.

Every finding is **inferred** (static analysis only). Addresses are in the RY03 image unless marked otherwise.

## Notes by area

| File | Contents |
| --- | --- |
| [firmware-synopsis.md](firmware-synopsis.md) | What RY03 is, how its health code compares with the R02's, bug status, new bugs, what it means for the rewrite |
| [address-map.md](address-map.md) | Every name given in the Ghidra program |
| [protocol.md](protocol.md) | V1 command table (0x1E missing), the debug read, 0xFE, the V2 IDs |
| [hr-hrv.md](hr-hrv.md) | The HR library, periodic HR, HRV, stress, SpO₂, manual measurements, blood pressure |
| [steps-sleep.md](steps-sleep.md) | Steps (three changed parameters), sleep detection, random staging, the fake-night command |
| [sensors.md](sensors.md) | The PPG chip at `0x44` and its registers, wear detection, accelerometer IDs |
| [power.md](power.md) | **The battery voltage-to-percentage curve**, the ADC conversion, level smoothing and charging, the scheduler |
| [memory-map.md](memory-map.md) | The OTA wrapper, CPU and address space, storage regions, the OTA procedure |

## To confirm on hardware (only if a ring turns out to be RY03)

- [ ] The firmware version string (QRing or Gadgetbridge): `RY03_…` confirms this line.
- [ ] Read I²C `0x44` register `0x00` (expect `0x27`) to identify the PPG chip; 0xC0 can read the ring's memory over BLE ([protocol.md](protocol.md)).
- [ ] A Gadgetbridge sync snoop log: the 0x1E error reply, 0x39, V2 0x27 and 0x2A.
- [ ] Battery: the ADC conversion and the curve against a bench supply ([power.md](power.md)).

## Independent review (2026-12-23)

A separate reviewer checked 87 claims in these notes against the code: 51 agreed, 7 were wrong, 22 were partly right and 7 couldn't be checked at reasonable cost. Every wrong or partly-right finding was re-checked against the code before the notes were changed. The main corrections:

- **HRV and stress were the wrong way round.** The routines now carry the names the protocol gives them (0x38/0x39 HRV, 0x36/0x37 stress), which is what Gadgetbridge shows ([hr-hrv.md](hr-hrv.md), "Schedule").
- The battery start-up rule was inverted, and the notification after each battery update is the battery-level packet, not live activity ([power.md](power.md)).
- The step detector's swing tolerance is 0.5 × mean, a third changed parameter ([steps-sleep.md](steps-sleep.md)).
- 0x3A gets no reply at all; 0x0E, 0x72, 0x7A and 0xC7 are dropped; 0xCD and 0xCE are further debug commands ([protocol.md](protocol.md)).
- The storage descriptors, the build strings and the FIFO read were described inexactly ([memory-map.md](memory-map.md), [sensors.md](sensors.md)).

One reviewer finding didn't hold up: it read command 0xC8 as setting a flag, but in the dispatcher's switch C8 falls through to the error reply (`0x8288bc`).

