# Decompiled stock firmware

Ghidra's C for the newest image of each board, split into files by topic. It is meant to become code that compiles (owner's decision, 2026-12-24). Every file now passes a syntax check, but nothing has been linked or run.

**This is Colmi's firmware, not project code.** It also contains BlueX, Realtek and sensor-vendor code. The repository's MIT licence doesn't cover this folder, and nothing here goes into the new firmware, which will get its own repository.

| Folder | Image | Runs on |
| --- | --- | --- |
| `R02_3.00.17_240903/` | R02 3.00.17 | BlueX RF03, the project's target |
| `RY03_3.00.28_250401/` | RY03 3.00.28 | Realtek RTL8762E; the project's firmware can't run on it |

In each folder:

- `<program>.c`: every function in address order, as one file.
- `src/application/`: the code Colmi wrote or adapted, by topic: `protocol`, `ble`, `health`, `drivers`, `storage`, `system`.
- `src/vendor/`: the code that came with the chip, the sensor or the compiler:
  - R02: `bluex_sdk`, `vcare`, `minilzo`, `arm_runtime`;
  - RY03: `realtek_sdk`, `ppg_library`, `minilzo`, `arm_runtime`.
- `src/unsorted/`: functions nobody has placed yet (none at the moment).
- `include/`: types, globals with their stock addresses, prototypes, and `ghidra.h`, which defines Ghidra's own notation (`CONCAT31`, `GH_PART`, `GH_WIDE`).
- `index.tsv`: each function's address, name, file and why it was put there.
- `compile-check.txt`: the errors `arm-none-eabi-gcc` reports for each file (syntax check only, warnings off).

**How a function gets its file** ([tools/ghidra-decompile.toml](../../../../tools/ghidra-decompile.toml)): by a rule for its address or name, else by its name's prefix. An unnamed one (`FUN_…`) goes with the application functions that call it and is marked as a guess. A guess never puts a function in `vendor/`; that needs evidence:

- **RY03:** the compiled library functions of Realtek SDK 1.4.1 match byte for byte, and the rest was compared with the SDK's sources.
- **R02:** BlueX SDK3's sources were compiled and matched by constants, ROM calls, size and position. This is weaker than a byte match ([docs/bluex-sdk.md](../../../bluex-sdk.md), "SDK code in the stock firmware").
- `vendor/` means where the code came from, not that it is unchanged: Colmi edited some of it.

| | Functions | Application | Vendor | Unsorted | Files that compile | Errors |
| --- | --- | --- | --- | --- | --- | --- |
| R02 3.00.17 | 1241 | 648 | 593 | 0 | 37 of 37 | 0 |
| RY03 3.00.28 | 1231 | 765 | 466 | 0 | 36 of 36 | 0 |

**What stands between this and a firmware image:**

- Names and signatures come from reading the code, not from a running ring. If a call and a function don't match, `compile-check.txt` shows it: give the function its real signature in Ghidra and generate again. Every function in both images has a name. Parameters called `arg2`, `arg3` and so on are ones whose meaning isn't known, mostly in Vcare's heart-rate library.
- The R02's code at `0x101ea4`–`0x103a7b` runs from RAM; the boot code copies it there from flash `0x804ea4`. It is listed at its RAM address, and the flash copy is left out.
- Passing the check isn't proof of correct code. Variables named `in_…`, `unaff_…` and `extraout_…` are registers whose value Ghidra lost. In the R02 image:
  - `in_r3` and most other `in_…` are harmless: the function only reserves stack space by pushing the register.
  - `extraout_…` is left in 14 functions. The compiler kept a value in a register it knew the called function wouldn't touch, which C can't express, so read the value from the disassembly.
  - `unaff_…` and `in_stack_…` are left mainly in the ROM patches, the hard-fault handler and `VCARE_ProcessHeartRateWindow`, which don't follow the normal calling convention.
- Globals are only declared, at addresses fixed by the stock image. Their storage, the constant tables' contents, the start-up code and a linker script are still missing.
- One function in each image, miniLZO's start-up check `__lzo_init_v2`, can't be decompiled. Only its prototype and comment are there; search for "could not decompile".

**Fix names and signatures in Ghidra, not here,** for as long as these files are generated: `tools/ghidra-decompile --replace <project> <program>` writes them again and moves the old folder to `backup/`, hand edits included. Once a folder is edited by hand, stop regenerating it.
