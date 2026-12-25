# Reverse-engineering notes

Behaviour notes on the stock Colmi firmware, written as the spec for the clean rewrite (CLAUDE.md, "Reverse engineering the stock firmware").

Rules for these notes:

- They describe behaviour; they never contain decompiled code.
- Every finding cites a function address in the stock image.
- Every finding is marked **confirmed** (seen on a live ring or in traces) or **inferred** (static analysis only).
- **As of 2026-12-23, everything is inferred.** No live ring, snoop log or I²C trace has been used yet.
- Each firmware version has its own folder, named after the image (`<hardware>_<version>_<build date>`), with one note per area and a `firmware-synopsis.md`. Keep each version's synopsis in step with its area notes.

## Firmware versions

| Folder | Image | Hardware | Status |
| --- | --- | --- | --- |
| [R02_3.00.06_240523/](R02_3.00.06_240523/README.md) | `references/ATC_RF03_Ring/OTA_firmwares/R02_3.00.06_240523.bin` | R02_V3.0, BlueX RF03 | Full analysis, audited twice |
| [R02_3.00.17_240903/](R02_3.00.17_240903/README.md) | `references/colmi-firmware/R02_3.00.17_240903.bin` | R02_V3.0, BlueX RF03 | Differences from 3.00.06, function by function |
| [RY03_3.00.28_250401/](RY03_3.00.28_250401/README.md) | `references/colmi-firmware/RY03_3.00.28_250401.bin` | RY03_V3.0, Realtek (not this project's target) | Health, sensor, protocol, storage, battery and OTA paths, compared with R02 3.00.17 |

How the versions differ, health algorithms first, is in [firmware-versions.md](firmware-versions.md).

## Ghidra project and scripts

- **Projects:** `docs/re/ghidra/Colmi-R02.gpr`, the project for the RF03 images (it replaced the owner's first project, which was at `ghidra/`), and `docs/re/ghidra/Colmi-RY03.gpr` for the Realtek RY03 image (program `RY03_3.00.28_250401.bin`, set up as in [RY03_3.00.28_250401/README.md](RY03_3.00.28_250401/README.md)). Each project has its own lock, so one can be open in the GUI while the other is used headless. Git keeps each as a text export in [ghidra/export/](ghidra/export/), one folder per project, written when Ghidra exits; after a fresh clone, run `tools/ghidra-project rebuild` to recreate the project (see Development.md, "Ghidra projects in git").
- **Programs in the project:**
  - `R02_3.00.06_240523.bin`: the **reference program**, freshly imported and fully set up.
  - `R02_3.00.17_240903.bin`: the newest RF03 image, set up the same way, with names and comments carried over from the reference program by function matching ([R02_3.00.17_240903/README.md](R02_3.00.17_240903/README.md)).
  - `R02_3.00.06_FasterRawValuesMOD.bin`: the owner's earlier program, with the stock byte at `0x80CA0A` restored. It has leftover bogus functions from the earlier analysis; don't use it for analysis.

Scripts in `ghidra_scripts/` (run headless with `analyzeHeadless … -scriptPath ghidra_scripts`):

| Script | Purpose |
| --- | --- |
| `SetupRF03.java <imageBase> <ramMirrorLength>` | Memory blocks for the RF03: flash, the RAM copy of the image, peripherals, ROM. Asks interactively when no arguments are given |
| `LoadRF03Rom.java <rom.bin> <rom_syms_armcc.txt>` | Loads the ROM dump and applies the SDK's ROM symbols |
| `FixRF03Switches.java` | Splits the RAM copy into code and data, makes flash read-only, and resolves Keil `__ARM_common_switch8` jump tables through `FixArmccSwitch8.java` (with a comment mapping case labels to indexes) |
| `FixKeMsgSend.java` | Clears the false no-return flag on ROM `ke_msg_send` and repairs its 147 call sites |
| `CreatePointedFunctions.java [BLOCK [LOW HIGH]]` | Creates functions at Thumb pointers in data tables (GATT handlers, timers), repeating until nothing new is found; with no arguments it scans the RF03 image |
| `ListNoReturn.java [fix …]` | Lists or clears no-return flags |
| `DecompileAll.java <out.c> [lo hi]` | Writes every function's C, each with a `//==== name @ addr (callers: n)` header |
| `ExportCSource.java <outdir> <lo> <hi> [<lo> <hi> …]` | Read-only: writes the C of every function in the address ranges with its callers and callees, the globals and the types; used by `tools/ghidra-decompile`, which turns them into the files in [ghidra/decompiled/](ghidra/decompiled/README.md) |
| `ExportAnnotations.java <out>` | Exports the memory map, function names, user symbols and comments, as a quick summary |
| `ExportProgramXml.java <outdir>` | Exports the program as Ghidra XML; used by `tools/ghidra-project`, which keeps the projects in git |
| `ExportSidecar.java <outdir>` | Writes `<program>.sidecar`, what the XML leaves out (signatures and their sources, analysis and stack references, local variables, flow overrides, namespaces and classes, symbol sources, tree order, the bodies of functions that start with a jump, overlay comments and references, and the memory layout with the original file's bytes); used by `tools/ghidra-project` |
| `RebuildProgram.java <program.xml> <program.sidecar>` | Run by `rebuild` on a header-only import: recreates the file bytes and memory blocks from the sidecar, writes the bytes from the XML, then loads the XML's markup |
| `ApplySidecar.java <file.sidecar> [merge]` | Applies a sidecar's markup after `RebuildProgram.java`. `merge` applies it to a project that has newer work, keeping user names and comments; it was used once to repair 3.00.06 |
| `RestoreDefaultSignatures.java` | Turns the empty `undefined NAME(void)` signatures an XML import stores back into unstored ones, so the decompiler infers them again; run by `rebuild` |
| `ApplySignaturesFromTsv.java <file.tsv>` | Applies function names, prototypes and comments from a table (address, name, prototype, comment) |
| `RestoreStockByte.java` | Puts back the stock byte `0x7D` at `0x80CA0A` in the modified image |
| `ExportFunctionFingerprints.java <out.tsv>` | One line per function: entry, name, size, callers, callees and a fingerprint of its instructions with addresses and large constants masked |
| `ApplyFunctionMatches.java <matches.tsv>` | Carries names, plate comments and tags from one version to another using `tools/match-functions` output; marks comments on changed bodies "recheck" |
| `ApplyLabels.java <labels.tsv>` | Applies data labels (address, name) |
| `RewriteNotePaths.java <old> <new>` | Rewrites note paths in plate comments after the notes moved into per-version folders |
| `SetupRTL8762.java` | Memory blocks and entry point for a Colmi Realtek (RY02/RY03) image loaded at `0x824000` |
| `FixArmccSwitch8.java [helper]` | Resolves armcc `__ARM_common_switch8` jump tables at every call of the helper: the given address, or every function named `__ARM_common_switch8…`; `FixRF03Switches.java` uses it |
| `AnnotateFromTsv.java <file.tsv> [force]` | Applies function names, labels and plate comments from a tab-separated list (address, name, comment) |
| `ApplyRomSymbols.java <symbol file>` | Names ROM functions and labels from an SDK symbol table: armlink symdefs (`0x… T name`, BlueX) or GNU ld (`name = 0x… ;`, Realtek's `rom_symbol_gcc.axf`); renames only default-named functions |
| `ExportNamingContext.java <out.json>` | Read-only: writes every function (name, signature, callers, callees, decompiled C and the data words it reads) and the user labels as JSON; used by `tools/llm-name` |
| `ApplyModelNames.java <file.tsv>` | Applies names, prototypes and plate comments from a table (address, prototype, comment, review); skips functions that are no longer default-named and bookmarks the ones marked for review; used by `tools/llm-name` |
| `ApplyReviewedNames.java <file.tsv> <date>` | Records a review of the model's names from a table (address, `=` or new name or prototype, comment): corrects them, marks the plate comment as reviewed and removes the review bookmark; leaves functions named by hand alone |

Import used for the reference program:

```sh
analyzeHeadless docs/re/ghidra Colmi-R02 \
  -import references/ATC_RF03_Ring/OTA_firmwares/R02_3.00.06_240523.bin \
  -loader BinaryLoader -loader-baseAddr 0x803000 -loader-fileOffset 0x100 \
  -processor ARM:LE:32:Cortex -scriptPath ghidra_scripts \
  -preScript SetupRF03.java 0x00803000 0x41e0 \
  -preScript LoadRF03Rom.java "references/ATC_RF03_Ring/Firmware_Dump/ROM_0_first128k_Bootloader_BLE_stack.bin" references/bx3-sdk/components/bluex/ble/controller/rom_syms_armcc.txt \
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

**Function names:** the functions, globals and records the notes cite are named, typed and commented in the reference program (2026-12-22 annotation pass), with plate comments pointing back to these notes (`docs/re/R02_3.00.06_240523/…`). The notes still cite addresses, so they work without the project.
