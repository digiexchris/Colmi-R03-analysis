# Decompiled stock firmware

Ghidra's C for the newest image of each board, split into files by topic. It is meant to become code that compiles (owner's decision, 2026-12-24); it doesn't yet.

**This is Colmi's firmware, not project code.** It also contains BlueX, Realtek and sensor-vendor code. The repository's MIT licence doesn't cover this folder, and nothing here goes into the new firmware, which will get its own repository.

| Folder | Image | Runs on |
| --- | --- | --- |
| `R02_3.00.17_240903/` | R02 3.00.17 | BlueX RF03, the project's target |
| `RY03_3.00.28_250401/` | RY03 3.00.28 | Realtek RTL8762E; the project's firmware can't run on it |

In each folder:

- `<program>.c`: every function in address order, as one file.
- `src/<topic>/*.c`: the same functions grouped by topic. A named function goes where its prefix says ([tools/ghidra-decompile.toml](../../../../tools/ghidra-decompile.toml)). An unnamed one (`FUN_…`) goes with the functions that call it, and is marked as a guess, or goes to `src/unsorted/`.
- `include/`: types, globals with their stock addresses, prototypes, and `ghidra.h`, which defines Ghidra's own notation (`CONCAT31`, `GH_PART`, `GH_WIDE`).
- `index.tsv`: each function's address, name, file and why it was put there.
- `compile-check.txt`: the errors `arm-none-eabi-gcc` reports for each file (syntax check only, warnings off).

**What stands between this and a firmware image:**

- The errors in `compile-check.txt`. Most are calls whose arguments don't match the function's parameters, because Ghidra guessed the parameters. Give the function its real signature in Ghidra and generate again.
  - R02 3.00.17: every named application function has a reviewed signature (2026-12-24); the call errors left are all in calls to unnamed functions (`FUN_…`). Parameters called `arg2`, `arg3` and so on are ones whose meaning isn't known, mostly in Vcare's heart-rate library.
  - RY03 3.00.28: not done yet. `PPG_WriteReg` alone causes most of its errors.
- Passing the check isn't proof of correct code. Variables named `in_…`, `unaff_…` and `extraout_…` are registers whose value Ghidra lost, so that code compiles but does the wrong thing.
- Globals are only declared, at addresses fixed by the stock image. Their storage, the constant tables' contents, the start-up code and a linker script are still missing.
- Two functions in each image could not be decompiled at all; search for "could not decompile".

**Fix names and signatures in Ghidra, not here,** for as long as these files are generated: `tools/ghidra-decompile --replace <project> <program>` writes them again and moves the old folder to `backup/`, hand edits included. Once a folder is edited by hand, stop regenerating it.
