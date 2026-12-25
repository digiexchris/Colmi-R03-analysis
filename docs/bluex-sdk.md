# BlueX SDK: licence, build and MISRA suitability

Assessment of the BlueX RF03 SDK as a vendored dependency of the firmware, made 2026-12-23 at the owner's request. The SDK is not open source, but the owner has decided to use it as a vendored dependency; this note records what that involves.

## What it is

- **Source:** [osresearch/bx3-sdk](https://github.com/osresearch/bx3-sdk), one commit, `4b760693f8ab1d89760e5200d7f4ef1f95c4c6b3` (2023-06-06). Included as a submodule at `references/bx3-sdk`, pinned to that commit.
- **Same as atc1441's copy:** byte-for-byte identical (`diff -rq`, no differences) to `SDK3-release-v3.3.6-20230606` in atc1441's SDKs folder. The submodule replaces unpacking that zip.
- **Platform:** `apollo00` (BX2400, sold as the RF03), Cortex-M0, BLE stack in ROM.
- **Contents:** 985 `.c` and 1541 `.h` files, most of them examples. The part a firmware build needs, `platform/bluex`, `components/bluex`, `kernel` and `include`, is 183 `.c` and 377 `.h` files, about 182,000 lines. The BLE host and controller code and profiles are RivieraWaves (CEVA) code, copyright 2009–2016; the drivers and platform are BlueX's.
- **Also useful to us:**
  - `components/bluex/ble/controller/rom_syms_armcc.txt`: the ROM symbol table (630 entries, armlink symdefs format). It's the file `ghidra_scripts/LoadRF03Rom.java` applies to name the ROM, and the firmware link will need it, converted to a GNU linker symbol file.
  - `tools/bluex/prog_tool_v2/BlueX/APOLLO_00_1V8.FLM` and `APOLLO_00_3V3.FLM`: CMSIS flash algorithms for SWD flashing with pyOCD.
- **Binary libraries:** none in the core. The only `.lib` files are in two examples (`examples/demo/mpu9250`).
- **Third-party code:** SEGGER RTT 6.46 only.

## Licence

The whole SDK is under one BlueX licence (`license.txt`, copyright 2020 BlueX Microelectronics). It reads like BSD-3-Clause with two extra clauses, which make it **not** open source:

| Clause | Says | What it means for us |
| --- | --- | --- |
| 1 | Source redistribution keeps the notice | The submodule and any file we change keep BlueX's notice |
| 2 | Binary redistribution reproduces the notice, **except** when embedded in a BlueX chip in a product, or in a software update for such a product | Our OTA image and a ring flashed with it fall under the exception. Shipping the notice with the app anyway costs nothing |
| 3 | No endorsement using BlueX's name | No effect |
| 4 | "This software, with or without modification, must only be used with a BlueX Microelectronics integrated circuit" | A field-of-use restriction, which is what makes it non-free. Fine for the ring. **It matters for host builds:** compiling SDK code for host unit tests or into the Android app would arguably be use without a BlueX chip, so SDK code must stay out of the portable core and out of host and NDK builds. That matches CLAUDE.md's layering (only `hal/` calls the SDK; host tests use fakes of `hal/`) |
| 5 | "Any software provided in binary form under this license must not be reverse engineered, decompiled, modified and/or disassembled" | Applies to binaries BlueX provides under this licence: in this SDK, the flash algorithms, the bootloader and the Windows tools. Using them is fine; disassembling them is not. **Open point for the owner:** whether the chip's ROM and the BlueX code compiled into Colmi's stock firmware count as "provided under this license". Our reverse-engineering notes disassemble both. This is a question to settle, not a legal opinion |

The project's own code stays MIT. The firmware image combines MIT code with BlueX code, which the licence allows (clauses 1 and 2). The firmware image as a whole can't be called open source while it contains SDK code; the source repository can, with the SDK as a clearly marked non-free submodule. This answers part of CLAUDE.md's "SDK licence" open question.

## Building it with GCC and ATfE

The SDK only supports Keil (armcc 5, `.uvprojx` projects, armasm syntax, scatter files). I syntax-checked every `.c` file in the core with both firmware compilers (`-mcpu=cortex-m0 -mthumb -std=gnu11 -fsyntax-only`, with an example project's config headers on the include path). Both compilers gave the same result:

- **122 of 183** files compile unchanged.
- **59** fail only because they include `components/bluex/ble/controller/driver/compiler.h` (RivieraWaves), which stops with `#error "File only included with RVDS!"` unless `__ARMCC_VERSION` is defined. A GCC version of that one header fixes all 59.
- **1** needs `__disable_irq`, which CMSIS's GCC header provides (`cmsis_gcc.h` is already in the SDK).
- **1** includes the application's `app.h`, which the firmware supplies.
- Every file needs the project configuration headers (`bx_config.h`, `bx_sdk_config.h`, `bx_sys_config.h`, `bx_pcb_config.h`, `rf_power_set.h`), which come from the firmware project, as they do in the SDK's examples.

What a port still has to write (a syntax check doesn't cover it):

- **Assembly:** 13 armasm files, 661 lines in all: the two startup files and 11 ROM patch files (`components/bluex/ble/controller/patch/*_asm.s`). Mostly `AREA`/`EXPORT`/`IMPORT`/`DCD`, which translate directly to GNU syntax.
- **Linking:** a GNU linker script from the scatter file (`config/user_link.txt` in each example), and the ROM symbols converted to a linker symbol file.
- **Testing:** proving the GCC build behaves like the Keil one (ROM patches applied, BLE working), which needs the bench ring.

So the port looks moderate, not large: one header, about 660 lines of assembly, a linker script and a symbol conversion. This updates CLAUDE.md's "SDK" and "ATfE and the SDK" open questions; the build itself is still untried.

## MISRA suitability

**The SDK is not MISRA-clean and shouldn't be made so.** It's C, not C++; MISRA C++ doesn't apply to it, and CLAUDE.md already puts vendor code outside MISRA scope behind `hal/`. I measured it against MISRA C:2012 anyway, to know what's behind that wall.

- **Constructs MISRA restricts,** counted in the core: 1,554 `__INLINE`, 11 inline `__asm`, 34 `__attribute__`, 2 `#pragma`, 5 `__weak`, 2 `__irq`, 2 `goto`, 86 `union`, 46 uses of varargs, and a kernel heap (`ke_malloc` 84 calls, `ke_free` 132) that the ROM BLE stack needs. The heap can't be removed: it's the ROM's.
- **Cppcheck's MISRA C:2012 add-on** (Cppcheck 2.19) on a sample of five BlueX drivers (`bxd_iic`, `bxd_gpio`, `bxd_adc`, `bxd_tim`, `bxd_spim`; 2,451 lines) found 6,698 violations. Most are noise for us: 5,095 of rule 2.5 (unused macros), 409 of 2.4 (unused tags), 265 of 21.1 (reserved identifiers). About 1,200 are substantive: essential-type mixing (10.4 ×192, 10.1 ×62), casts (11.5 ×52, 11.4 ×42), loop and control-flow rules (15.5 ×124, 14.4 ×32, 15.6 ×26), `#include` placement (20.9 ×46), and others.
- **Real defects** among them, checked by hand:
  - `platform/bluex/apollo/apollo00/driver_service/bxd_gpio.c:572` `get_reason()` has no return on the path where the mode is neither "IT" nor "EIT". Its two callers only pass those two, so it's latent.
  - `bxd_gpio.c:627` and `:652`: `0x1 << i` with `i` up to 31 shifts into the sign bit of an `int`, which is undefined behaviour in C. GCC and Clang produce the intended result in practice; a stricter optimiser could break the pin-31 interrupt.
  - `bxd_spim.c` lines 179, 360 and 380: redundant member accesses, harmless.
- **C++ compatibility:** 131 of the 377 core headers have `extern "C"` guards; the rest need wrapping when `hal/` includes them. No header uses C++ keywords as identifiers (the `this` and `operator` hits are in comments).

## SDK code in the stock firmware

The stock R02 firmware was built from this SDK, or one close to it. 478 functions of R02 3.00.17 are identified as SDK code (467 on 2026-12-24, the rest on 2026-12-25) (inferred, static analysis), so that the decompiled code can keep them apart from Colmi's ([re/ghidra/decompiled/](re/ghidra/decompiled/README.md)).

- **Order:** Keil's linker sorted the image's functions by their original names, uppercase before lowercase, from about `0x809b44` to the end. An SDK function can therefore only be in one place, between its alphabetical neighbours.
- **Matching:** 179 SDK source files were compiled with GCC for the Cortex-M0. Each function's constants, ROM calls and size were compared with the firmware's, in name order. This gave 98 matches; one was wrong (`0x80e9f8` is `bxd_gpio_set_pull`, not `bxd_gpio_toggle`).
- **The rest** was placed by its position between two matches together with what its code does, from the SDK's source where there is one. The ROM patches at `0x807268`–`0x807289` aren't in name order and were placed by what they do.
- **Limits:** the compilers differ, so nothing matches byte for byte. The firmware also has driver functions that this SDK version lacks, so Colmi used another version or changed it. Timer functions built on `bx_kernel` that aren't in this SDK (`0x818ec0`, `0x818fec`, `0x81900c`) are kept with the application.
- **Code that runs from RAM:** the boot code copies `0x804ea4`–`0x806a7b` to RAM at `0x101ea4`. 143 of the 144 functions there were matched to the SDK, by its source order and by code: the flash and QSPI driver, DMA, clock gating, sleep entry and exit, and the BLE sleep patches. They must be read at their RAM addresses; in the flash copy the calls into ROM point to the wrong places.
- **Names:** SDK functions that had no name now have the SDK's name and signature, each with a comment that gives the source file. Functions that already had one of our names kept it, except nine whose old name was wrong or vague (renamed 2026-12-25). The ROM functions the application calls have the prototypes from the SDK's headers.
- **Two swapped names, fixed 2026-12-24:** `IIC_SetAddressBits` (`0x80ecf4` in 3.00.17, `0x80e704` in 3.00.06) is the SDK's `bxd_iic_set_addr_bit`, and `IIC_SetMasterMode` (`0x80ed38`, `0x80e748`) is `bxd_iic_set_mode`.
- **Sorting:** the rules that sort the files are in `tools/ghidra-decompile.toml`.

## Recommendation

1. **Vendor it as a pinned submodule** at `references/bx3-sdk`, read-only, like the other references.
2. **Keep our port beside it, not inside it.** A folder of our own, for example `firmware/vendor/bluex-port/`, would hold the GCC `compiler.h`, the GNU startup and patch assembly, the linker script and the converted ROM symbols, each keeping BlueX's notice where it's derived from SDK files. CMake puts that folder ahead of the SDK on the include path. The submodule is never edited.
3. **Build it as its own C library,** with its includes as system headers and outside the warning and analysis scope, as CLAUDE.md's build plan already says. Analysis tools would drown in the SDK's findings otherwise.
4. **Wrap it in `hal/`.** Only `hal/` includes SDK headers, inside `extern "C"`. The MISRA boundary is the `hal/` interface.
5. **Fix only defects we hit,** with a replacement file in the port folder, and avoid the affected functions where we can. For the GPIO interrupt dispatch, `hal/` can own the interrupt handler instead of using `bxd_gpio.c`'s.
6. **Never build SDK code for host or Android** (clause 4), which the layering already ensures.

Decisions for the owner: the clause 5 question above, and whether the port folder approach is the one to use.
