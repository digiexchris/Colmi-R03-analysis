# Reverse-engineering notes: stock R02 firmware 3.00.06

Behaviour notes on the stock Colmi firmware, written as the spec for the clean rewrite (CLAUDE.md, "Reverse engineering the stock firmware").

Rules for these notes:

- They describe behaviour; they never contain decompiled code.
- Every finding cites a function address in the stock image.
- Every finding is marked **confirmed** (seen on a live ring or in traces) or **inferred** (static analysis only).
- **As of 2026-12-22, everything is inferred.** No live ring, snoop log or I²C trace has been used yet.

**Image analysed:** `references/ATC_RF03_Ring/OTA_firmwares/R02_3.00.06_240523.bin`: the R02, hardware "R02_V3.0", the image atc1441's modified firmware is based on. The R03 uses the same board (CLAUDE.md); confirm that its firmware and sensors match before relying on these notes for the R03.

## Notes by area

| File | Contents |
| --- | --- |
| [protocol.md](protocol.md) | GATT layout, V1 16-byte commands, V2 big-data frames, every opcode, the Gadgetbridge subset |
| [log-formats.md](log-formats.md) | Flash ring buffers, day records (activity, HR, SpO₂, stress, sleep), the settings block |
| [memory-map.md](memory-map.md) | Flash and RAM layout, key RAM variables, time base |
| [vc30f.md](vc30f.md) | VC30F driver, register setup, work modes, oscillator calibration, the Vcare HR/SpO₂ libraries |
| [stk8321.md](stk8321.md) | Accelerometer detection (3 supported parts), STK8321 setup, the charger IC |
| [hr-hrv.md](hr-hrv.md) | Measurement scheduling, how HR, SpO₂ and stress are produced, HRV status |
| [steps-sleep.md](steps-sleep.md) | Step detector, distance and calorie formulas, sleep detection and staging |
| [power.md](power.md) | Sensor duty cycle, battery and charger (incomplete) |
| [boot-ota.md](boot-ota.md) | OTA file format, the `bxotas` service, boot header, reset commands |

## Main findings

1. **Gadgetbridge's subset** is about 17 V1 commands plus V2 sleep and SpO₂ ([protocol.md](protocol.md), "Rewrite checklist").
   - The stock R02 3.00.06 doesn't answer HRV history (0x39) or temperature (V2 0x25).
   - The rewrite can add HRV.
2. **Many of the stock firmware's health values are made up**, using `rand()`:
   - Stress is entirely random.
   - Out-of-range HR is replaced with "plausible" random values.
   - SpO₂ is floored at 90 % or derived from HR.
   - Sleep staging uses a fixed table plus random splits.

   Details and addresses are in [hr-hrv.md](hr-hrv.md) and [steps-sleep.md](steps-sleep.md). This affects how the health-accuracy test should treat the stock ring.
3. **The VC30F sample period can be trimmed** against the MCU's 32.768 kHz RTC, and the stock firmware does so ([vc30f.md](vc30f.md)). This answers part of the CLAUDE.md oscillator note.
4. **The firmware supports three accelerometers** (DA2xx at 0x27, SC7A20 at 0x19, STK8321 at 0x1F) and has a charger IC at 0x07 ([stk8321.md](stk8321.md)).
5. **The HR and SpO₂ algorithms are closed Vcare libraries** (`spo2_vc30f_int_FV003`). The rewrite needs its own algorithms. Steps and sleep are Colmi's own code and are fully described.
6. **Security:** commands 0xBF and 0xC0 give unauthenticated read and write access to all memory over BLE ([protocol.md](protocol.md)). Don't carry them over.
7. **OTA is the BlueX SDK `bxotas` service** (UUID 0x2600). The image is staged at about flash `0x40000` and installed by the bootloader ([boot-ota.md](boot-ota.md)).

## To confirm on hardware

Do these with the bench ring on SWD, a phone snoop log and the logic analyser:

- [ ] Gadgetbridge sync snoop log: command order, the 0x37 stress layout, whether V2 0x2A returns SpO₂ data on 3.00.06.
- [ ] VC30F register sequence: an I²C trace, or a breakpoint on `0x81c548`, for each work mode.
- [ ] STK8321 setup and effective sample rate. Check the register names against the datasheet; the container has no PDF tools (no `poppler-utils`).
- [ ] The `rand()` substitutions: take repeated manual HR readings off-finger (expect 95–98) and look at the stored stress values.
- [ ] Bootloader fallback: disassemble flash `0x0000`–`0x2FFF`; test with pulled power during OTA.
- [ ] R03 vs R02: same accelerometer ID (`0x23` at `0x1F`), VC30F at `0x33`, same hardware string.

## Ghidra project and scripts

- **Project:** `docs/re/ghidra/Colmi-R02.gpr`, the project for all reverse engineering (it replaced the owner's first project, which was at `ghidra/`). Git keeps it as a text export in [ghidra/export/Colmi-R02/](ghidra/export/Colmi-R02/), written when Ghidra exits; after a fresh clone, run `tools/ghidra-project rebuild` to recreate the project (see Development.md, "Ghidra projects in git").
- **Programs in the project:**
  - `R02_3.00.06_240523.bin`: the **reference program**, freshly imported and fully set up.
  - `R02_3.00.06_FasterRawValuesMOD.bin`: the owner's earlier program, with the stock byte at `0x80CA0A` restored. It has leftover bogus functions from the earlier analysis; don't use it for analysis.

Scripts in `ghidra_scripts/` (run headless with `analyzeHeadless … -scriptPath ghidra_scripts`):

| Script | Purpose |
| --- | --- |
| `SetupRF03.java <imageBase> <ramMirrorLength>` | Memory blocks for the RF03: flash, the RAM copy of the image, peripherals, ROM. Asks interactively when no arguments are given |
| `LoadRF03Rom.java <rom.bin> <rom_syms_armcc.txt>` | Loads the ROM dump and applies the SDK's ROM symbols |
| `FixRF03Switches.java` | Splits the RAM copy into code and data, makes flash read-only, and resolves Keil `__ARM_common_switch8` jump tables (with a comment mapping case labels to indexes) |
| `FixKeMsgSend.java` | Clears the false no-return flag on ROM `ke_msg_send` and repairs its 147 call sites |
| `CreatePointedFunctions.java` | Creates functions at Thumb pointers in data tables (GATT handlers, timers) |
| `ListNoReturn.java [fix …]` | Lists or clears no-return flags |
| `DecompileAll.java <out.c> [lo hi]` | Writes every function's C, each with a `//==== name @ addr (callers: n)` header |
| `ExportAnnotations.java <out>` | Exports the memory map, function names, user symbols and comments, as a quick summary |
| `ExportProgramXml.java <outdir>` | Exports the program as Ghidra XML; used by `tools/ghidra-project`, which keeps the projects in git |
| `RestoreStockByte.java` | Puts back the stock byte `0x7D` at `0x80CA0A` in the modified image |

Import used for the reference program:

```sh
analyzeHeadless docs/re/ghidra Colmi-R02 \
  -import references/ATC_RF03_Ring/OTA_firmwares/R02_3.00.06_240523.bin \
  -loader BinaryLoader -loader-baseAddr 0x803000 -loader-fileOffset 0x100 \
  -processor ARM:LE:32:Cortex -scriptPath ghidra_scripts \
  -preScript SetupRF03.java 0x00803000 0x41e0 \
  -preScript LoadRF03Rom.java <ROM dump> <SDK3>/components/bluex/ble/controller/rom_syms_armcc.txt \
  -preScript FixRF03Switches.java -postScript FixRF03Switches.java
```

Then, to get a whole-program decompile:

```sh
analyzeHeadless docs/re/ghidra Colmi-R02 -process R02_3.00.06_240523.bin \
  -scriptPath ghidra_scripts -preScript FixKeMsgSend.java \
  -postScript CreatePointedFunctions.java -postScript FixRF03Switches.java \
  -postScript DecompileAll.java <out.c> 0x100000 0x81ffff
```

The result is 1272 functions; one fails to decompile.

**Function names:** none of the analysed functions have been renamed in the Ghidra project yet. The notes use addresses. Naming them in Ghidra (CLAUDE.md method step 4) is a follow-up.
