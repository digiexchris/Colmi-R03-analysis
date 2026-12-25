# CLAUDE.md — R03 Gesture Ring

Project spec and working instructions for Claude Code. Owner: Chris. Spec dated 2026-12-21.

**How to use this file**

- This is the source of truth for the project's intent, decisions and constraints. Read "Background and design intent" before making design changes.
- Follow "Rules for maintainers" and the coding standards in "Development environment and coding standards" for every change.
- All work happens inside the project's Docker dev container on a Linux host; don't install tools on the host.
- When a change conflicts with this file, stop and ask the owner instead of choosing.
- Always do things the ideal way, not the shortcut or quick hack. If the ideal way would make a very large change, or one that may be out of scope, ask the owner before starting it.
- The owner makes all git commits. Never run `git commit`; at each major milestone (for example, when the dev container is built and verified), stop and hand the work over for the owner to commit.
- When a decision changes with the owner's approval, update this file in the same change: the "Key decisions" table, the affected sections, and the open questions.

## Overview and goals

A phone-only system that turns a Colmi R03 smart ring into a 9-gesture media remote while it keeps working as a health tracker. Custom ring firmware detects gestures on the ring and sends one event per gesture over BLE; an Android app flashes that firmware, maps each gesture to an Android action, records training data and tunes the detector.

Goals:

- **Phone only for the user.** Flashing, calibration, recording, tuning and mapping all happen in the Android app. A PC is needed only to build the firmware.
- **Health tracking keeps working.** The new firmware implements the part of the QRing protocol that Gadgetbridge uses, so Gadgetbridge keeps syncing HR, sleep and steps to Health Connect.
- **9 user-mappable gestures** with very few false triggers during walking and shop work.
- **The user picks the power/accuracy trade-off** through exposed sample rates, windows and thresholds.
- **One firmware image** with two runtime modes: Normal and Record.

## Background and design intent

This section records why the project exists and why it is built this way, so anyone maintaining it, Claude Code included, can make changes that match the owner’s intent. When a change conflicts with anything here, stop and ask the owner instead of choosing.

### Owner and use

- The owner is a senior software engineer with an electronics bench, a machine shop and a 3D printer, and builds and tests the hardware himself.
- He wears the ring all day, including while walking and doing shop work, and uses an Android phone.
- He wants his health data in Health Connect so he can use the health app he prefers instead of the vendor’s app.
- He wants hands-free media control while working, without wearing a smartwatch.

### Why this project exists

- Rings in the $20–40 range give usable resting HR, steps and sleep duration, but weak HRV and sleep staging. Most of that gap is firmware (low PPG sample rate, short windows, weak artifact rejection), not hardware.
- Colmi publishes no firmware source. RF03-based Colmi rings have no code signing or encryption, so the firmware can be replaced over BLE.
- Owning the firmware lets the same ring do both jobs: health tracking and gesture control.

### Design principles, in priority order

1. **Health sync never breaks.** Every release keeps Gadgetbridge syncing to Health Connect.
2. **A missed gesture is better than a false one.** The user retries a missed gesture; a false one interrupts what they are doing. Tune for precision.
3. **Phone only for the user.** Flashing, calibrating, recording and tuning all happen in the Android app. No PC and no SWD in normal use.
4. **The user owns the trade-offs.** Expose power and accuracy settings with an estimated battery impact instead of hard-coding one compromise.
5. **Detect on the ring, act on the phone.** The ring sends one small event per gesture. Raw data streams only in Record mode.
6. **Data before thresholds.** Thresholds come from recordings and are tested on the phone before they reach the ring.
7. **Every release is safe to flash.** No release may leave a ring unrecoverable over OTA.

### Key decisions

| Decision | Choice | Why | Rejected |
| --- | --- | --- | --- |
| Firmware base | Clean rewrite on the BlueX RF03 SDK | Colmi publishes no source; the owner wants full control | Binary patching the stock image (kept as a fallback) |
| Rewrite spec source | Behaviour notes from reverse engineering the stock firmware | The only full record of how the ring works; notes keep the rewrite clean | Translating decompiled code |
| Firmware language | C++23 under MISRA C++:2023, with a deviation for a short list of newer features | The owner’s choice for reliability; MISRA C++:2023 covers C++17 only | Strict C++17 (loses `std::span`, `std::expected` and others) |
| MISRA checking | clang-tidy and envy-ast on every build for fast iteration; CodeQL Coding Standards at the end of each feature to verify; an optional commercial trial before major releases | No hobbyist licence exists for full MISRA C++:2023 checkers; a fast open checker in the loop plus a mature independent one at feature end | Paying for a commercial checker; running CodeQL on every build (too slow) |
| Toolchain | Free and open-source only, with one exception: the CodeQL CLI, which is free for open-source projects. Arm GNU Toolchain as the release compiler, ATfE as a second compiler in CI | Modern free tooling; two compilers catch compiler-specific code | Vendor IDEs, Keil and other commercial compilers |
| Dev environment | Linux host with rootless Docker; one Dockerfile with two pinned images: `ci` (build, test, analysis) and `dev` (`ci` plus debug, reverse-engineering and phone tools), used by VS Code and Claude Code | Reproducible builds; `dev` is built on `ci`, so both use identical toolchains while CI stays lean | Tools installed directly on the host; one image with GUI tools in CI; the `docker` group (root-equivalent) |
| Licence | MIT for all project code | The owner's choice; also lets CodeQL be used for free | — |
| Build system | CMake with presets for every target, plus `analyze`, `misra-verify`, `format` and `coverage` targets | One command builds, tests and checks any target | Make, vendor project files |
| Shared code | One portable C++ core for the ring, host tests and the Android app (NDK) | Phone-side results on recordings match the ring exactly | A separate Kotlin detector |
| Debugging | SWD on a dedicated bench ring | In-circuit debugging is worth breaking one ring’s seal | OTA-only development |
| Health sync | Implement the QRing protocol subset Gadgetbridge uses | Gadgetbridge and Health Connect keep working unchanged | A new protocol plus a Gadgetbridge fork; writing Health Connect from the gesture app |
| App coexistence | Separate GATT service for gestures | Two apps share one BLE link without interfering | Gesture support inside a Gadgetbridge fork |
| Gesture vocabulary | Pose plus circle direction, and pose plus double tap | Accelerometer only, no gyroscope; circle direction survives ring rotation and walking | Air-drawn symbols (template matching, less reliable); tap rhythms (people don’t repeat them consistently) |
| Play and pause | Separate Play and Pause keys | Sending the current state again does nothing, so false triggers are harmless | A single toggle |
| Ring orientation | Learned while walking, plus a manual calibration | The ring is symmetric and can be worn either way round | Requiring one wearing direction |
| Record data path | Buffer in RAM, then send in bulk | No dropped samples from BLE timing | Live streaming |
| Target ring | Colmi R03 | Titanium shell, about $20, same board as the well-studied R02; the R02 is being discontinued | R06 (aluminium scratches in the shop), R12 (display costs more and drains the battery) |
| Development method | Test-driven development for firmware code (the portable core, `hal/` and the firmware application): write a failing test, see it fail, then write the code that makes it pass. Other work (the dev container, build scripts, the Android app) is built and then tested | The owner's choice; every firmware behaviour is specified by a test before it exists | Writing firmware tests after the code |

When a decision changes, update its row and note the date and reason below the table.

- 2026-12-21: added test-driven development as the development method, at the owner's request, scoped to firmware code; the dev container, build scripts and Android app are built and then tested.
- 2026-12-21: split the dev container into `ci` and `dev` images so CI doesn't carry GUI and debug tools; moved to rootless Docker; probes reach the container over USB passthrough, not a host GDB server, so no tools go on the host.
- 2026-12-21: moved ATfE from 22.1 to 23.1 (Arm's newest release, September 2026), and pinned OpenOCD to a master commit, because its last release, 0.12.0, is from 2023. Both at the owner's choice.
- 2026-12-21: chose the MIT licence and added CodeQL Coding Standards as the end-of-feature MISRA verification, the one exception to the open-source-only toolchain.
- 2026-12-22: Ghidra projects are stored in git as a text export, not as their binary databases, which grew the repository by about 9 MB on every saved change. The export (Ghidra's XML format, normalised by `tools/ghidra-project`) is written when Ghidra exits and diffs line by line; a rebuild from it reproduces the project exactly (owner's decision). GhidraMCP was added so Claude Code can work in the owner's open Ghidra.
- 2026-12-23: the claim above that a rebuild reproduces the project exactly was wrong. Ghidra's XML leaves out analysis-made signatures, references, stack variables, flow overrides and namespaces, so 3.00.17 and RY03 rebuilt with most function parameters lost, and 3.00.06, which had been rebuilt in the migration, had lost them in the working project too. The export now adds a sidecar file for everything the XML leaves out (owner's decision: text only, no binary `.gzf` copies), a test checks that a rebuild decompiles identically, and 3.00.06 was repaired from its pre-migration backup.
- 2026-12-24: the rebuild now reproduces the memory layout as well (owner's decision: as accurate as possible). The sidecar also records every memory block's type and the original file's bytes, full signatures, and the overlay comments and references Ghidra's XML export drops; `rebuild` imports the XML's header, recreates the memory first, then loads the markup. Every program in both projects rebuilds with identical memory, state, references and decompiled code. 3.00.06 and its MOD copy got their byte-mapped RAM blocks and file-backed flash back from the pre-migration backup.
- 2026-12-24: added `tools/llm-name`, which asks a language model on an Ollama server the owner runs on his own machine to name functions and their parameters in the Ghidra projects (owner's decision, to cut Claude Code's token use). Its server address lives in a gitignored config file; answers the model marks high or medium confidence are applied, medium ones bookmarked for review, and every name it gives is marked inferred. Process chosen from an A/B test on 32 hand-reviewed functions. Its names in R02 3.00.17 and RY03 3.00.28 were all reviewed against the code the same day, and the functions it left were named by Claude Code. High confidence isn't proof: 12 of its 38 high-confidence RY03 names had to be changed. See Development.md.
- 2026-12-24: the decompiled code of the newest image of each board (R02 3.00.17, RY03 3.00.28) is kept in git in `docs/re/ghidra/decompiled/`, split by topic by `tools/ghidra-decompile`, with the aim of getting it to compile (owner's decision). It is Colmi's code and isn't covered by the MIT licence. The new firmware will get its own repository later, and this one will be renamed to a Colmi R03 firmware analysis (owner's decision); until then everything stays here. The new firmware still follows "Specify, don't translate": nothing is copied from that folder into it.
- 2026-12-24: the decompiled code is split into `application/` (Colmi's) and `vendor/` (SDKs, sensor libraries, compiler runtime) directories (owner's decision). A function goes in `vendor/` only on evidence: RY03 3.00.28 was matched against the Realtek SDK 1.4.1 copy, R02 3.00.17 against BlueX SDK3 (`docs/bluex-sdk.md`). Both stock images also contain miniLZO, which is GPL-2.0; our firmware must not take it over.
- 2026-12-23: Espruino's VC31B driver is the reference for the VC30F driver (owner's decision). The stock firmware identifies the VC30F by register `0x00` = `0x21`, the VC31B's ID, and uses the VC31B register map. The driver is MPL-2.0, so it is read for behaviour only; our driver is written fresh to MISRA, and no code is copied.
- 2026-12-23: datasheets checked against the firmware are committed in `references/datasheets/`, one folder for both boards, instead of being gitignored in `docs/datasheets/` with only an index committed (owner's decision). They are kept for interoperability research; the README records each one's source, SHA-256 and how it was tied to the firmware.
- 2026-12-23: the BlueX SDK is a vendored dependency even though its licence isn't open source (owner's decision). It comes from [osresearch/bx3-sdk](https://github.com/osresearch/bx3-sdk), identical to atc1441's SDK3 v3.3.6, as a submodule. It stays outside MISRA scope behind `hal/`, is never built for host or Android (its licence limits use to BlueX chips), and our GCC port files live beside it, not in it. Assessment: `docs/bluex-sdk.md`.
- 2026-12-21: settled dev container details with the owner: one JDK 25 for Gradle and Ghidra; Android SDK packages downloaded directly instead of through `sdkmanager`; probe-rs used with CMSIS-DAP v2 probes only; VS Code started with `./dev code` so the SSH agent is never forwarded. See "Dev container".

### Constraints

- 17 mAh battery: about 140 µA average for about 5 days.
- The STK8321 has no gyroscope, so gestures must be readable from acceleration alone.
- The R03 has no vibration motor; all feedback comes from the phone.
- 200 KB RAM and 512 KB flash; the BLE stack is in ROM.
- Shop use means impacts, vibration and hand tools, which the gesture detectors must reject. The ring should come off around rotating machinery.

### Rules for maintainers

- Use test-driven development for firmware code, meaning the portable core, `hal/` and the firmware application: write the test first, run it and see it fail for the expected reason, then write the least code that makes it pass, then refactor with the tests green. A firmware bug fix starts with a test that reproduces the bug. Code that touches hardware is tested on the host through fakes of the `hal/` interfaces. Everything else, including the dev container, build scripts and the Android app, is built first and then tested.
- Gadgetbridge’s Colmi driver is the reference for the QRing protocol. Don’t change protocol behaviour that Gadgetbridge depends on.
- Keep thresholds conservative. A change that could raise false triggers needs evidence from recordings.
- A change to power defaults must also update the battery model.
- Ask the owner before changing the gesture set, changing BLE UUIDs or packet formats after the first release, changing OTA or boot behaviour, or adding network access or anything that sends data off the phone.

### References

- [atc1441/ATC\_RF03\_Ring](https://github.com/atc1441/ATC_RF03_Ring): RF03 hardware notes, datasheets, SDKs folder, firmware dumps and an example modified firmware. Included as a shallow git submodule at `references/ATC_RF03_Ring`, pinned to commit `7b2e78e`. It is GPL-3.0 and is used for reference only; nothing from it is copied into project code.
- [ATC RF03 web OTA flasher](https://atc1441.github.io/ATC_RF03_Writer.html): the OTA protocol to port to Kotlin
- [Gadgetbridge Colmi/Yawell support](https://gadgetbridge.org/gadgets/rings/yawell/) and [Gadgetbridge source](https://codeberg.org/Freeyourgadget/Gadgetbridge): the QRing protocol as Gadgetbridge uses it (driver in `devices/yawell/ring/` and `service/devices/yawell/ring/`). Included as a shallow git submodule at `references/Gadgetbridge`, pinned to commit `78df276`, the version the reverse-engineering notes were checked against. It is AGPL-3.0 and used for reference only; nothing from it is copied into project code.
- [colmi\_r02\_client](https://github.com/tahnok/colmi_r02_client): a Python client and protocol notes for the same ring family
- [Espruino `libs/misc/hrm_vc31.c`](https://github.com/espruino/Espruino/blob/e16f56357557bdde0a04038fb966f5e8494ce2b4/libs/misc/hrm_vc31.c): included as a shallow git submodule at `references/Espruino`, pinned to commit `e16f563`. The Bangle.js 2 driver for the VC31 and VC31B. Its VC31B half is the reference for the VC30F driver (register map, start-up, FIFO, wear detection, LED and gain adjustment). It is MPL-2.0 and used for reference only; nothing from it is copied into project code.
- [osresearch/bx3-sdk](https://github.com/osresearch/bx3-sdk): the BlueX RF03 SDK (SDK3 v3.3.6, byte-identical to the zip in atc1441's SDKs folder), included as a shallow git submodule at `references/bx3-sdk`, pinned to commit `4b76069`. Its own BlueX licence is BSD-style but restricts use to BlueX chips and forbids reverse engineering its binaries, so it is not open source; it is a vendored dependency of the firmware (see `docs/bluex-sdk.md`). It also holds the ROM symbol table (`components/bluex/ble/controller/rom_syms_armcc.txt`) and the CMSIS flash algorithms.
- [atc1441/ATC_RTL_BLE_OEPL](https://github.com/atc1441/ATC_RTL_BLE_OEPL): firmware for Realtek RTL8762E electronic shelf labels that carries part of Realtek's RTL8762E SDK. Included as a shallow git submodule at `references/ATC_RTL_BLE_OEPL`, pinned to commit `6b3b782`, for its ROM symbol table (`ATC_RTL_BLE_OEPL_8762ESL/sdk/lib/rom_symbol_gcc.axf`), which names every ROM function the RY03 firmware calls and identified the RY03's SoC as the RTL8762E. The repository has no licence and the SDK files say "Copyright Realtek, all rights reserved", so it is used for reference only; nothing from it is copied into project code.
- [shan-hongzhi/MIOT-RTL8762E-B12G](https://github.com/shan-hongzhi/MIOT-RTL8762E-B12G): a third-party project that carries what looks like Realtek's complete RTL8762E ("Bee3") SDK 1.4.1, in `vendor/realtek/BEE3_SDK_V1.4.1`. Included as a shallow git submodule at `references/MIOT-RTL8762E-B12G`, pinned to commit `2a0d1bd` (owner's decision, 2026-12-24), to name the Realtek code in the RY03 firmware: RY03 3.00.28 prints the same SDK version and build time, and most of the SDK's Bluetooth library is in it byte for byte. It is an unofficial copy: the SDK has no licence there and some files are marked confidential, so it is used for reference only and nothing from it is copied into project code. The official SDK (1.5.0) needs an account on [Realtek's site](https://www.realmcu.com/en/Resources/SDK/RTL8762E-Series).
- `references/datasheets/`: the datasheets of the parts both boards' stock firmware drives (BlueX RF03, Vcare VC30F, Sensortek STK8321, MiraMEMS DA217, Silan SC7A20, ST LIS2DW12 and LIS3DH, and the MPS MP2662 charger, identified 2026-12-24 by its register map, not yet by its marking), plus the Vcare VC31B as the VC30F driver reference, each checked against the firmware and committed, with sources, SHA-256 and what is still missing in its README. No HX3918 datasheet is public.
- `references/colmi-firmware/`: stock OTA images downloaded from Colmi's own update server (R02 3.00.17, the newest RF03 image, and RY03 3.00.28, the newest Realtek R03 image), committed so the notes in `docs/re/` can be rechecked against the exact bytes. Colmi's copyrighted firmware, kept for interoperability research only; nothing from it is copied into project code.
- [NovaSolver: PPG signal and SpO₂ simulator](https://novasolver.jp/en/tools/photoplethysmography-ppg.html): explains the red/infrared ratio, perfusion index, motion and signal quality, and why wearables hide SpO₂ during exercise (owner's reference, 2026-12-25). Used for the principle, not the numbers: its quality score is a simplified formula made for the simulator, it models a fingertip sensor rather than a ring, and its worked example doesn't follow its own curve.
- [Memfault Interrupt: Smart Ring Development](https://interrupt.memfault.com/blog/smart-ring-development-part-2): background on ring hardware design

## Scope and non-goals

In scope:

- Ring firmware for the R03, rewritten from scratch: health logging, a QRing-compatible protocol for Gadgetbridge, gesture detection, Record mode, a config store and a custom GATT service.
- An Android app: OTA flashing, gesture-to-action mapping, calibration, recording, a tuning UI and a background service that runs the actions.
- Coexistence with Gadgetbridge on the same BLE link.

Non-goals for v1:

- Replacing Gadgetbridge or writing to Health Connect from this app.
- Clinical accuracy. The rewritten health algorithms aim to match or beat the stock firmware, not medical devices.
- iOS support.
- Rings other than the RF03 family. The R02, R06 and R10 share the R03’s PCB per Colmi’s FCC letter, so they may work, but they are not a v1 target.
- Hardware changes. SWD is for bench recovery only and is never needed in normal use.

## Target hardware: Colmi R03

The R03 uses the same RF03-based board as the Colmi R02, which [atc1441 has already reverse engineered and reflashed](https://github.com/atc1441/ATC_RF03_Ring).

| Part | Component | Notes |
| --- | --- | --- |
| SoC | BlueX Micro RF03 (Cortex-M0) | 200 KB RAM, 512 KB flash, BLE stack in ROM |
| PPG sensor | Vcare VC30F | Internal oscillator, I²C, FIFO; datasheet sparse |
| Accelerometer | Sensortek STK8321 | 3-axis, no gyroscope, FIFO and interrupt pin |
| Battery | 17 mAh LiPo | About 140 µA average budget for about 5 days |
| Charging | Contact pins (magnetic cable / case) | Not inductive |
| Debug | SWD on P00 (SWCK) and P01 (SWD) | Pads under epoxy; bench rings only |
| Shell | Titanium alloy, 2.7 mm thick | Resin inner window over the sensors |

Before any work on a ring, confirm its BLE name, firmware version and SoC ID match the RF03 family. Sellers ship some R02/R03/R06 units with different hardware and a different app.

## Reverse engineering the stock firmware

The stock firmware is the only full description of how the ring’s health tracking, sensor setup and protocol work, so it is reverse engineered before the rewrite. The output is a written spec of behaviour, not code: the rewrite is implemented from these notes.

### Inputs

- The stock application image: from atc1441’s `Firmware_Dump` folder, matched to the R03’s firmware version, or read directly over SWD from the bench ring (if readout protection allows it).
- The datasheets in `references/datasheets/` (the RF03 datasheet first came from atc1441’s repository).
- A snoop log of Gadgetbridge syncing a stock R03, and I²C traces from the bench ring captured with a logic analyser.
- A live stock ring on SWD: breakpoints on handlers confirm what static analysis suggests.

### Method

1. Load the image in Ghidra as ARM Cortex-M0, Thumb, little-endian, at the flash base from the datasheet or OTA header. Add memory blocks for RAM, peripherals and the BLE ROM.
2. Start from known anchors: the vector table, strings, I²C writes to the VC30F and STK8321 addresses, and BLE notify calls.
3. Find the command dispatcher (a switch on byte 0 of each 16-byte packet). Map every opcode to its handler and reply format, checked against Gadgetbridge’s driver and the snoop log.
4. Name functions and globals in Ghidra as they are understood. Git keeps each project as a text export in `docs/re/ghidra/export/`, written automatically when Ghidra exits, so names are never lost and every change can be reviewed as a diff.
5. Work outwards from handlers into the health code: sampling, filtering, peak detection, step counting, sleep scoring and log storage.

**Identify vendor code first.** The stock image very likely has vendor code compiled in: the BlueX SDK and Vcare's VC30F driver and heart-rate algorithm library. Naming it early leaves only Colmi's own code to work through.

- **BLE ROM:** apply the SDK's ROM symbol table (`rom_syms_armcc.txt`, about 630 symbols) to the ROM dump, so calls into ROM are named.
- **BlueX SDK:** match the image against SDK3 functions. Use Ghidra Function ID or BSim with signatures from SDK code built with symbols; compare the SDK's driver and kernel sources against the decompiled code by hand when that is quicker.
- **VC30F driver and algorithm:** find the I²C transactions to address `0x33` (`0x66`/`0x67` on the bus), then follow callers and callees to the driver's init, FIFO read and interrupt handler. Look for Vcare version strings, and for the large fixed-point or float-heavy routine typical of a vendor HR/SpO₂ library. Record the register sequence and the driver's behaviour in `docs/re/R02_3.00.06_240523/vc30f.md`. The specify-don't-translate rule applies: vendor code is described, never copied.

Claude can analyse Ghidra exports (decompiled C, function lists, cross-references, strings) a few related functions at a time and turn them into the notes below.

### What to extract

| Area | Questions to answer | Feeds into |
| --- | --- | --- |
| Protocol | Every opcode, request and reply layout, error replies, timing | QRing-compatible service |
| Log formats | How steps, HR, HRV and sleep are stored and paged back | Health subsystem |
| VC30F setup | Register sequence, sample rate, LED current, FIFO, interrupts | Health subsystem, tunable parameters |
| STK8321 setup | Range, data rate, FIFO, interrupt configuration | Gesture pipeline |
| HR and HRV | Window length, filters, peak detection, motion rejection | Health subsystem |
| Steps and sleep | Step detector, sleep onset and staging rules | Health subsystem |
| Power | Sleep modes, measurement scheduling, BLE parameters | Battery model |
| Boot and OTA | Loader location, image header, fallback behaviour | OTA flashing and recovery |

### Rules

- **Specify, don’t translate.** Notes describe behaviour (inputs, constants, thresholds, outputs). Decompiled Colmi code is never pasted into the firmware source.
- **Cite addresses.** Every finding records the function address in the stock image and the firmware version, so it can be rechecked.
- **Keep notes in the repository** under `docs/re/`, in one folder per firmware version named after the image (for example `docs/re/R02_3.00.06_240523/`), with one file per area in the table above. `docs/re/firmware-versions.md` records how the versions differ (owner's instruction, 2026-12-23).
- **Mark confidence.** Each finding is marked as confirmed (seen on the live ring or in traces) or inferred (static analysis only).
- **Keep the synopsis current.** Each version folder's `firmware-synopsis.md` (for example `docs/re/R02_3.00.06_240523/firmware-synopsis.md`) summarises how that stock firmware works, its bugs and the improvement ideas for the rewrite. Whenever a finding about the stock firmware is added or corrected in an area note, update the synopsis in the same change (owner's instruction, 2026-12-23).

## System architecture

The ring exposes two GATT services over one BLE link: a QRing-compatible service, which Gadgetbridge uses for health data, and the new Gesture service, which only the gesture app uses. Because the two apps never touch each other’s characteristics, they share the link without conflicts.

```text
Colmi R03 ring                                  Android phone
+--------------------------------+              +-----------------------------------+
| Sensors                        |              | Your health app                   |
|   STK8321 accel, VC30F PPG     |              |   reads from Health Connect       |
+---------------+----------------+              +-----------------^-----------------+
                v                                                 |
+--------------------------------+              +-----------------+-----------------+
| Custom RF03 firmware           |              | Health Connect                    |
|   health logging (rewritten)   |              |   HR, sleep, steps                |
|   gesture detector, Record mode|              +-----------------^-----------------+
|   config store in flash        |                                |
+---+-----------+----------------+              +-----------------+-----------------+
    |           v                               | Gadgetbridge                      |
    |   +------------------------+   one BLE    |   decodes QRing, exports health   |
    |   | QRing-compatible svc   |<------------>|                                   |
    |   +------------------------+    link      +-----------------------------------+
    |
    |   +------------------------+              +-----------------------------------+
    +-->| Gesture service (new)  |<------------>| Gesture app (this project)        |
        | Event/Control/Data/Info|              |   flash, map, record, tune        |
        +------------------------+              +-----------------+-----------------+
                                                                  v
                                                +-----------------------------------+
                                                | Android actions                   |
                                                |   media keys, volume, intents     |
                                                +-----------------------------------+
```

Health data takes the existing Gadgetbridge path to Health Connect; gesture events take the new path to Android media, volume and intent actions.

## Firmware design

The firmware is a clean rewrite on the BlueX RF03 SDK, because Colmi publishes no source. It implements three things: health logging served over a QRing-compatible protocol so Gadgetbridge keeps working, gesture detection, and Record mode with its custom GATT service.

### Modes

- **Normal:** health logging plus gesture detection. The accelerometer runs at the configured low rate; tap detection is boosted only after a pose matches.
- **Record:** entered by an app command. The accelerometer runs at the record rate (100–200 Hz) into a RAM buffer for a set duration, then the buffer is sent to the phone in bulk. The ring returns to Normal on timeout, a stop command or low battery.

Both modes are in one image and switch at runtime. Health logging continues in Record mode.

### Health subsystem

The rewrite has to replace everything the stock firmware measured, because Gadgetbridge only stores what the ring reports.

| Data | v1 | Method |
| --- | --- | --- |
| Steps and activity | Yes | Step detection on accelerometer data, logged per interval |
| Heart rate, periodic | Yes | PPG windows on the configured interval; peak detection with motion rejection |
| Heart rate, real-time | Yes | Continuous PPG while Gadgetbridge requests it |
| HRV | Yes | RMSSD over clean beat intervals only; longer windows overnight |
| Sleep | Yes | Motion plus heart rate; stages only as reliable as the data allows |
| Battery level, time sync | Yes | Battery voltage; time set from the phone on connect |
| SpO₂ | Later | Ratio of the red and infrared pulse signals (AC/DC of each); needs calibration data. When to show a reading is still open: see "SpO₂ signal quality" below |
| Stress | Later | Derived from HRV; no standard definition |

**SpO₂ signal quality** (proposals, none decided; idea I-05 in the firmware synopsis has the details). The ring would report no reading for a window unless:

- no LED current or sensor gain change happened inside it (or the parts are evaluated separately);
- the red/infrared ratio agrees from beat to beat;
- the hand was at rest for the whole window, with no workout running (owner's proposal, 2026-12-25);
- the perfusion index (pulse signal as a share of the total light, AC/DC) was high enough in both the red **and** the infrared channel, because one weak channel is enough to spoil the ratio (owner's proposal, 2026-12-25).

Whichever are chosen, their limits would come from recordings compared with a reference oximeter, like every other threshold.

Logs are kept in a ring buffer in flash, in the record formats the QRing protocol uses, with timestamps from the RTC. Health accuracy is checked against a stock-firmware ring and a Polar H10 worn at the same time.

### Gesture pipeline

1. **Gravity estimate:** low-pass the accelerometer (about 0.5 Hz) to get the gravity vector.
2. **Pose gate:** classify the finger as Up, Forward or Down when the gravity vector sits inside a configurable cone (default 25°) and stays there for the hold time (default 300 ms). A steady direction counts as still, so walking does not block it.
3. **Circle detector:** high-pass the two axes across the finger, then look for phase-locked quadrature oscillation at 0.8–3 Hz. Require a minimum number of cycles, an amplitude ratio near 1 and a phase offset near 90°. The sign of the phase gives the direction.
4. **Tap detector:** after a pose holds, two sharp impulses within the double-tap window, detected by jerk, not magnitude.
5. **Walking guard:** use the step detector’s cadence to notch the step frequency and reject impulses that line up with expected heel strikes.
6. **Cooldown:** after a gesture fires, ignore new gestures for the cooldown time.
7. **Emit:** send one gesture event (ID, cycle count, confidence, timestamp) on the custom service.

Volume gestures emit one event per completed circle, so the user keeps circling to keep changing the volume.

### Ring orientation

The ring is symmetric, so it can go on facing either way. That flips the ring’s long axis, which swaps Up with Down and clockwise with counter-clockwise. The firmware stores an orientation sign:

- **Automatic:** while walking, the hand mostly hangs down, so the dominant sign of gravity on the long axis sets the orientation. It is re-learned after each charge.
- **Manual:** the app’s calibration step has the user point up and hold for 2 seconds.

### Config store

All tunables live in one versioned config block in flash with a CRC. A bad or missing block falls back to compiled defaults. Changes from the app are applied live and saved on request.

## Development environment and coding standards

Firmware is written in C++23 under MISRA C++:2023, with one recorded deviation: MISRA C++:2023 covers C++17 only, so a short list of newer features is allowed by a formal deviation and everything else stays inside the C++17 subset MISRA checks.

### Language and MISRA

- **Standard:** [MISRA C++:2023 (TC1:2026)](https://misra.org.uk/product/misra-cpp2023/), the current edition. It targets C++17, and its Rule 4.1.1 requires code to conform to C++17. The owner keeps a personal copy of the standard; the rules are followed as the project’s coding standard, not for certification.
- **Compiler mode:** `-std=c++23`.
- **Deviation D-001, Rule 4.1.1:** only these post-C++17 features may be used: `std::span`, `std::expected`, `consteval`, `constinit`, `std::to_underlying`, `std::byteswap`, designated initializers, and `[[likely]]` / `[[unlikely]]`. Adding a feature to this list needs the owner’s approval and an entry in the deviation record.
- **Freestanding embedded profile:** `-fno-exceptions -fno-rtti -fno-threadsafe-statics`, no heap after start-up, no `iostream`, fixed-width integer types, `std::array` and static buffers only. Errors are returned as `std::expected` or status enums. The same profile applies to host and Android builds of the portable core.
- **Deviation record:** `docs/misra/deviations.md` lists every deviation with its rule, scope, reason and approval date.
- **Checking:** clang-tidy and envy-ast run on every build for fast iteration. CodeQL Coding Standards runs at the end of each feature, and its findings are fixed or recorded as deviations before the feature is finished. Full commercial MISRA C++:2023 checkers have no hobbyist licence.

### Static analysis tooling

No single free tool checks all of MISRA C++:2023, so several run together. Commercial checkers have no hobbyist tier: Cppcheck Premium requires a minimum of 5 users and SonarQube puts full MISRA C++:2023 in its Enterprise editions.

| Tool | What it catches | When it runs |
| --- | --- | --- |
| GCC and Clang warnings | Implicit and sign conversions, shadowing, old-style casts, fallthrough, undefined macros (`-Wall -Wextra -Wpedantic -Wconversion -Wsign-conversion -Wshadow -Wold-style-cast -Werror` and more) | Every build |
| clang-tidy | `bugprone-*`, `cert-*`, `cppcoreguidelines-*`, `hicpp-*`, `misc-*`, `performance-*`, `portability-*` and selected `readability-*` checks; many overlap MISRA and AUTOSAR rules | Every build |
| Clang Static Analyzer | Path-sensitive bugs: null dereferences, leaks, uninitialised values | Every build, through clang-tidy’s `clang-analyzer-*` checks |
| Cppcheck (open source) | Undefined behaviour, bounds errors, dead code; its MISRA add-on covers C only | Every build |
| envy-ast | Open-source (Apache-2.0) MISRA C++:2023 analyser, claims 173 of 179 rules; first released November 2026, so its accuracy is still being proven | Every build |
| CodeQL Coding Standards | MISRA C++:2023 queries (175 rules) maintained by GitHub on the CodeQL engine; independent of Clang, with deep data-flow analysis. The queries are MIT; the CodeQL CLI is proprietary but free for open-source code | End of each feature (`misra-verify` target) |
| GCC `-fanalyzer` | Path-sensitive analysis; C++ support is partial | CI |
| ASan and UBSan | Out-of-bounds access, use-after-free, signed overflow and other undefined behaviour at run time | Host unit tests |
| SonarQube for IDE (free) | MISRA-derived C++ rules while editing | In the editor |
| clang-format | Consistent formatting | Every build (check), on save (fix) |

Optionally, before a major release, run a commercial MISRA checker on its free trial (AbsInt offers 30 days) and fix or record what it finds.

### Toolchains

The host is Linux. All tools below are free and run in the dev container.

| Purpose | Tool | Notes |
| --- | --- | --- |
| Firmware compiler, primary | Arm GNU Toolchain 15.2.Rel1 (`arm-none-eabi-gcc` 15) | `-mcpu=cortex-m0 -mthumb -mfloat-abi=soft`, newlib-nano; most likely to match the vendor SDK; builds releases |
| Firmware compiler, second | [Arm Toolchain for Embedded](https://learn.arm.com/install-guides/llvm-embedded/) (ATfE) 23.1 | Free, open-source LLVM toolchain (Clang, lld, picolibc); builds in CI to catch compiler-specific code; not fully GCC-compatible, so the SDK may need changes |
| Build | CMake 3.28 or later, Ninja | C++23 support, presets |
| Host builds and tests | Distribution GCC and Clang, GoogleTest, gcovr | Unit tests with sanitizers and coverage |
| Debug and flash | OpenOCD or pyOCD as GDB server, probe-rs, `gdb-multiarch` | probe-rs has RTT built in and accepts a custom target with a flash algorithm |
| Logging | SEGGER RTT target code | BSD-licensed; works with all three debug tools |
| Android | Android SDK, NDK (Clang), Gradle | The NDK builds the portable core from the same CMake project |
| Reverse engineering | Ghidra with [GhidraMCP](https://github.com/bethington/ghidra-mcp) (Apache-2.0), sigrok and PulseView, Wireshark | Firmware analysis, I²C traces, Bluetooth snoop logs; GhidraMCP lets Claude Code work in the Ghidra the owner has open, so he can watch |

### Build system

CMake drives everything, so a single command configures, builds, tests and checks any target. The CMake files are written in phase 1 to this plan:

- **One project, several targets:** `r03_core` (the portable library), host unit tests, the firmware image, and the Android NDK library, which uses the same `core` CMake through Gradle’s `externalNativeBuild`.
- **Presets** (`CMakePresets.json`): `host-gcc` (debug, ASan and UBSan, tests), `host-clang` (with clang-tidy), `fw-gcc` and `fw-atfe` (cross builds), and a `ci` workflow preset that configures, builds, tests and analyses in one step.
- **Toolchain files** for each firmware compiler set the CPU flags and mark the build as a firmware build.
- **Shared CMake functions** apply the warning set, the embedded profile and the sanitizers to every project target, so no target can skip them.
- **Vendor SDK** builds as a separate C library with its includes marked as system headers, outside the warning and analysis scope.
- **Firmware outputs:** ELF, `.bin`, map file, a size report against the flash and RAM budgets, and the OTA image with its header and CRC.
- **Custom targets:** `analyze` (clang-tidy, Cppcheck and envy-ast over `compile_commands.json`), `misra-verify` (CodeQL Coding Standards, run at the end of each feature), `format` and `format-check`, and `coverage`.

### Dev container

How to set up the host, build, run and use the containers is in [Development.md](Development.md).

- **One Dockerfile, two images,** defined in `.devcontainer/` with every tool at a pinned version. `.devcontainer/compose.yaml` is the single definition of how they are built and run (mounts, volumes, environment); `devcontainer.json` and the `./dev` wrapper both use it.
  - `ci`: compilers, CMake and Ninja, host test tools, all static analysis (CodeQL included) and the command-line Android build. CI and `misra-verify` use it.
  - Base: Ubuntu 26.04, pinned by digest, with apt pinned to a dated Ubuntu snapshot. Every download is checked against a SHA-256 in `.devcontainer/pins.env`, which `./dev update-pins` keeps current.
  - Key versions (2026-12-21): Arm GNU 15.2.Rel1, ATfE 23.1.0, GCC 15, Clang 22, CMake 4.2, envy-ast 1.1.0, CodeQL 2.23.9 with Coding Standards 2.63.0, JDK 25 (shared by Gradle and Ghidra 12.2, which requires it), Gradle 9.9, Android platform 37.0, build-tools 37.0.0, NDK r30, OpenOCD master `6cd330fa`, pyOCD 0.47.0, probe-rs 0.32.0, GhidraMCP 7.2.0 (added 2026-12-22).
  - The Android SDK packages are downloaded directly by URL and SHA-256, with no `sdkmanager`: command-line tools 23 and later fetch an unpinned Android CLI at run time and send usage metrics (owner's decision, 2026-12-21).
  - `dev`: built on `ci`, adding the debug tools (OpenOCD, pyOCD, probe-rs, `gdb-multiarch`, RTT), `poppler-utils` for reading datasheets (added 2026-12-23), the reverse-engineering GUIs (Ghidra with the GhidraMCP plugin and its MCP bridge, PulseView, Wireshark), and `adb` and scrcpy for the phone. VS Code, CLion and Claude Code work inside it.
- **Rootless Docker:** the host runs Docker in rootless mode. The container runs as root, which maps to the owner's user on the host, so files in bind mounts stay owned by the owner.
- **Debug probe and USB access:** the host's `/dev/bus/usb` is bind-mounted into `dev`, so probes, the logic analyser and the phone can be replugged without restarting the container. Two udev rules files in the repository (OpenOCD's probe rules, and one for the logic analyser and the phone) grant the owner access through `TAG+="uaccess"`; with Docker itself and a few VS Code settings, they are the only host-side changes. Supported probes: CMSIS-DAP v1 and v2, including the Raspberry Pi debug probe and Picoprobe. pyOCD (the main flasher) and OpenOCD reach both over libusb. probe-rs reaches HID probes only through `/dev/hidraw`, which the container doesn't get, so it is used with CMSIS-DAP v2 probes only (owner's decision, 2026-12-21).
- **GUIs:** `dev` shows Ghidra, PulseView, Wireshark and scrcpy on the host desktop through XWayland.
- **`.git` is read-only in the containers** (owner's decision, 2026-12-21), so container code can't plant a hook or config entry that later runs on the host with the owner's credentials. Git can be read there; staging and commits happen on the host.
- **No git credentials in the containers:** no `~/.gitconfig`, SSH agent or credential helper is passed in. VS Code's git config, credential and GitHub sign-in forwarding are turned off (host settings, and `devcontainer.json` inside the container), and because the Dev Containers extension always forwards a running SSH agent, VS Code is started with `./dev code`, which removes `SSH_AUTH_SOCK`. A check runs on every attach and fails loudly if any credential is reachable (owner's decision, 2026-12-21). Commits are made from a host terminal.
- **Claude Code** runs on the host while the images are built, and inside `dev` (VS Code "Reopen in Container") after that. Its project folder under `~/.claude/projects/` is bind-mounted, so sessions and memory are shared between host and container; its login stays separate.
- **Bluetooth:** the container doesn’t need it; the phone does all BLE work.
- **Not in the image:** commercial checkers used on trial, and Ghidra’s projects. They live in `docs/re/ghidra/`; git keeps a text export of them (Ghidra XML, normalised, plus a sidecar for what the XML leaves out) instead of the binary databases, and `tools/ghidra-project rebuild` recreates the projects from it.

### Code layout

- **SDK boundary:** the BlueX SDK is C. It sits behind a thin C++ hardware layer (`hal/`), and only that layer calls SDK functions. SDK code is outside MISRA scope; the hardware layer and everything above it are inside.
- **Portable core:** the gesture pipeline, health algorithms and protocol encoding are plain C++ with no SDK or hardware calls.
- **Same code on three targets:** the portable core builds for the ring, for host unit tests on a PC, and for the Android app through the NDK. The app’s phone-side detector and recording replay use the exact code the ring runs, so results on recordings match results on the ring.
- **Android app:** Kotlin, with the portable core as a JNI library. MISRA does not apply to the app.

### Bench setup

One R03 is the bench ring with its SWD pads brought out; the second stays sealed and is only flashed over OTA.

- **Wiring:** SWDIO (P01), SWCLK (P00), GND and VDD sense on fine magnet wire to a small connector, potted afterwards. Add nRESET if a pad is found.
- **Probe:** J-Link or CMSIS-DAP. Halting, stepping and memory access work as on any Cortex-M0; flash programming may need a custom flash algorithm for the RF03.
- **Debug limits:** the Cortex-M0 has 4 hardware breakpoints, 2 watchpoints and no SWO trace. Logging uses SEGGER RTT over SWD.
- **Power measurement:** a bench supply in place of the battery, through a current analyser (such as a Nordic PPK2), to build the battery model.
- **Logic analyser** on the I²C lines for sensor traces.

## Gesture set and action mapping

There are nine gestures: a clockwise circle, a counter-clockwise circle and a double tap in each of three poses. Every gesture maps to any action in the app; the defaults are below.

| ID | Pose | Motion | Default action | Android API |
| --- | --- | --- | --- | --- |
| G1 | Up | Clockwise circle | Next track | `KEYCODE_MEDIA_NEXT` |
| G2 | Up | Counter-clockwise circle | Previous track | `KEYCODE_MEDIA_PREVIOUS` |
| G3 | Up | Double tap | Unassigned | — |
| G4 | Forward | Clockwise circle | Play | `KEYCODE_MEDIA_PLAY` |
| G5 | Forward | Counter-clockwise circle | Pause | `KEYCODE_MEDIA_PAUSE` |
| G6 | Forward | Double tap | Unassigned | — |
| G7 | Down | Clockwise circle | Volume up, per circle | `adjustStreamVolume(ADJUST_RAISE)` |
| G8 | Down | Counter-clockwise circle | Volume down, per circle | `adjustStreamVolume(ADJUST_LOWER)` |
| G9 | Down | Double tap | Unassigned | — |

Play and Pause are sent as separate keys, not a toggle, so a false trigger in the current state does nothing. Down is the riskiest pose because the hand hangs there while walking, so its gestures default to stricter thresholds (3+ cycles, tighter circularity).

### Available actions

- Media keys: play, pause, play/pause toggle, next, previous, fast-forward, rewind, stop.
- Volume: up, down, mute toggle (per event or per circle).
- Phone: open an app, start or stop the flashlight, silence the ringer.
- Automation: broadcast an Android intent with the gesture ID, for Tasker or Home Assistant.
- Feedback: a short vibration or tone on the phone when an action runs. The R03 has no vibration motor.
- None (gesture disabled).

## BLE protocol

The firmware adds a separate GATT service next to the QRing-compatible service. The gesture app only ever uses this service, and Gadgetbridge only uses the QRing one, so the two apps share the BLE link without interfering.

### QRing-compatible service

This service copies the stock ring’s GATT layout, UUIDs, advertised name pattern and 16-byte request/response packets, so Gadgetbridge sees an ordinary Colmi ring. Only the commands Gadgetbridge actually sends need to be implemented; anything else gets a well-formed “not supported” reply instead of silence.

The protocol reference is Gadgetbridge’s Colmi driver source. Confirm it against an HCI snoop log of Gadgetbridge syncing a stock R03, which shows the exact commands, order and timing. Store that log in the repository as the compatibility test fixture.

Minimum set for v1: time sync, battery, device info, step and activity history, heart-rate history and its interval setting, real-time heart rate, sleep history, HRV history, and “find device” (answered, with no motor to drive).

### Custom service

The service and characteristic UUIDs are one random 128-bit base with a different 16-bit field for each, fixed once at the first build.

| Characteristic | Properties | Purpose |
| --- | --- | --- |
| Event | Notify | One packet per gesture |
| Control | Write, Notify | Commands from the app and their acks |
| Data | Notify | Bulk record data and config reads |
| Info | Read | Firmware version, build ID, config schema version, orientation sign |

### Packets

Every packet starts with an opcode byte and a sequence byte, so the app can detect drops. Multi-byte values are little-endian. Packets fit the default 20-byte notification payload, so no MTU negotiation is needed.

- **Gesture event:** `opcode, seq, gesture_id, cycles, confidence, timestamp_ms (u32)`.
- **Record chunk:** `opcode, seq, chunk_index (u16)`, then samples as int16 x, y, z (2 samples per 20-byte packet, or 5 with 8-bit samples).

### Control commands

| Command | Arguments | Effect |
| --- | --- | --- |
| `GET_INFO` | — | Returns the Info fields |
| `SET_PARAM` | Param ID, value | Applies live; does not save |
| `GET_PARAM` | Param ID | Returns the value on Data |
| `SAVE_CONFIG` | — | Writes the config block to flash |
| `RESET_CONFIG` | — | Restores compiled defaults |
| `RECORD_START` | Rate, duration, label | Enters Record mode |
| `RECORD_STOP` | — | Ends recording early |
| `RECORD_FETCH` | From chunk | Streams the buffer on Data |
| `CALIBRATE_ORIENTATION` | — | Samples a 2 s point-up hold and stores the sign |
| `GESTURE_ENABLE` | Bitmask of 9 | Turns gestures on or off on the ring |
| `LIVE_DEBUG` | On/off | Streams detector state (pose, phase, amplitude) for tuning |

Each command is acknowledged on Control with its opcode and a status byte.

## Android app

The app runs as a foreground service that keeps the gesture link alive, plus five screens. It is written in Kotlin, targets Android 10 and later, and bundles the firmware image.

### Screens

1. **Ring:** scan, connect, show the BLE name, firmware version, battery, orientation and link state. Warns if Gadgetbridge is not connected, since health sync depends on it.
2. **Firmware:** shows the bundled and installed versions, runs the pre-flash checks and the OTA update (see OTA flashing and recovery).
3. **Gestures:** the 9 gestures, each with an on/off switch, an action picker and a per-gesture sensitivity slider. Includes a test view that lights up each gesture as it fires.
4. **Record:** pick a gesture label, a duration and a rate, record, fetch and save. A plot of the last recording, a list of saved sessions, and export as CSV through the Android share sheet.
5. **Tuning:** every parameter from the tunable parameters table, grouped as Power, Gestures and Health, with live values, an estimated battery life and Save / Reset buttons. A live debug view plots pose, phase and amplitude while the user gestures.

### Background service

- Holds a GATT client to the ring and subscribes to Event. It never writes to the QRing characteristics.
- Reconnects automatically. If Gadgetbridge drops the link to save power, the service brings it back up.
- Runs actions through `AudioManager.dispatchMediaKeyEvent`, `AudioManager.adjustStreamVolume` and intents. No accessibility service is needed for media and volume.
- Logs every fired gesture with its confidence, so false triggers can be reviewed against recordings.

### Permissions

`BLUETOOTH_SCAN`, `BLUETOOTH_CONNECT`, `FOREGROUND_SERVICE_CONNECTED_DEVICE`, `POST_NOTIFICATIONS`. Flashlight and ringer actions ask for their own permissions only when those actions are mapped.

## Tunable parameters and power/accuracy

Every parameter below can be changed from the Tuning screen and takes effect live. The defaults are starting points to be replaced with values from recorded data. LED pulses and BLE airtime use the most power, so the PPG and connection settings matter most for battery life.

The PPG chip’s oscillator cannot be retuned from firmware, as far as is known; what firmware does control is the sample rate. A measured clock-correction factor (sensor samples counted against the RF03’s BLE sleep clock) fixes timing error in software.

### Power

| Parameter | Default | Range | Higher value means |
| --- | --- | --- | --- |
| PPG sample rate | 25 Hz | 25–200 Hz | Better HRV timing, more LED power |
| PPG measurement interval | 30 min | 5–60 min | Less frequent HR, longer battery |
| PPG window length | 30 s | 15–180 s | Steadier HRV, more LED power |
| Overnight HRV mode | Off | On/Off | Longer windows during sleep only |
| Accelerometer rate, idle | 25 Hz | 12.5–100 Hz | Faster pose detection, more power |
| Accelerometer rate, tap boost | 200 Hz | 100–400 Hz | Sharper taps, more power while boosted |
| BLE connection interval | 50 ms | 15–500 ms | Slower gesture response, less power |

### Gestures

| Parameter | Default | Range |
| --- | --- | --- |
| Pose cone half-angle | 25° | 10–45° |
| Pose hold time | 300 ms | 100–1000 ms |
| Circle frequency band | 0.8–3 Hz | 0.5–5 Hz |
| Minimum cycles (Up, Forward / Down) | 2 / 3 | 1–6 |
| Circularity tolerance (axis amplitude ratio) | 0.6–1.6 | 0.3–3 |
| Phase tolerance from 90° | ±30° | ±10–60° |
| Minimum circle amplitude | 0.3 g | 0.1–1.5 g |
| Tap jerk threshold | Calibrated | User-set |
| Double-tap window | 400 ms | 200–800 ms |
| Walking guard | On | On/Off |
| Cooldown after a gesture | 800 ms | 0–3000 ms |

### Battery estimate

The app shows an estimated battery life for the current settings, from a power model calibrated against the bench ring. The model sums the PPG LED duty cycle, accelerometer current at each rate, BLE connection airtime and MCU sleep current.

## OTA flashing and recovery

The app flashes the ring over BLE using the RF03 OTA protocol that [atc1441’s web flasher](https://atc1441.github.io/ATC_RF03_Writer.html) uses, ported to Kotlin. The stock firmware does not check signatures, but the flasher cannot tell a wrong image from a right one, so the app does the checks.

### Pre-flash checks (all must pass)

1. The BLE name, SoC ID and stock firmware version are on a known-good list.
2. The bundled image’s header, size and CRC are valid, and its target matches the ring.
3. Ring battery is at least 50%, or the ring is on its charger.
4. Gadgetbridge is told to disconnect, or the user confirms they closed it, so nothing else talks to the ring during the flash.
5. The user confirms, with a warning that a failed flash may need SWD recovery.

### Flash

- Shows progress and keeps the screen on.
- Retries a failed chunk up to 3 times, then aborts cleanly.
- After reboot, reads Info and confirms the new version and build ID before reporting success.
- Keeps a copy of the stock image the ring shipped with, if it can be read back, so the user can go back to stock.

### Recovery

- **Flash failed and the ring still boots:** re-run the flash from the app.
- **Ring does not boot:** SWD recovery on P00/P01 with a CMSIS-DAP or J-Link probe. This needs the epoxy removed, so it is a bench procedure, not a user one.
- **Bad config:** the CRC fails and the ring falls back to compiled defaults; the app’s Reset button does the same on purpose.

## Test and validation plan

Two rings are used: a bench ring wired for SWD and power measurement, and a sealed ring that is only ever flashed over OTA and worn.

| Test | Method | Pass criterion |
| --- | --- | --- |
| MISRA compliance | Static analysis on every build | No findings outside the deviation record |
| Unit tests | Portable core built for the host, run on every build | All pass |
| Protocol compatibility | Replay the Gadgetbridge snoop-log fixture against the firmware | Every command answered in the stock format |
| Health sync | Gadgetbridge sync and Health Connect export after flashing | Same data types as stock |
| Health accuracy | Worn beside a stock R03 and a Polar H10 for 7 nights and days | Resting HR within ±3 BPM of the H10; steps within 10% of stock |
| Detection rate | 50 deliberate attempts per gesture, by the wearer | At least 95% per gesture |
| Misclassification | Same attempts, wrong gesture fired | Under 1% |
| False triggers, walking | 30 min walking with music playing | 0 |
| False triggers, shop work | One full shop day, gesture log reviewed | At most 1 per day |
| Latency | Gesture end to media action, phone log timestamps | Under 200 ms at the default connection interval |
| Battery | Default settings, sealed ring, full charge to shutoff | At least 4 days |
| Orientation | Ring worn both ways, auto and manual calibration | All 9 gestures map correctly both ways |
| OTA | 20 flash cycles on the bench ring, including pulled-power aborts | No unrecoverable state |
| Coexistence | Gadgetbridge sync while gestures fire | No dropped gestures or sync errors |

The detection-rate and false-trigger tests run on recordings first, on the phone, before the thresholds are put on the ring.

## Risks and open questions

The biggest risk is the toolchain. The rewrite depends on a buildable BlueX RF03 SDK; atc1441’s repository has an SDKs folder, but what it contains is not yet confirmed. If it can’t build a full image, the fallback is patching the stock image, which atc1441’s modified R02 firmware shows is possible.

### Open questions

- [ ] **SDK:** does atc1441’s SDKs folder hold a buildable BlueX RF03 SDK, with linker scripts and headers for the BLE stack in ROM? Which compiler does it expect, and does it build with a GCC or Clang new enough for C++23 (GCC 13+, Clang 17+)? Partly answered 2026-12-21 from the SDK3 v3.3.6 file list (not yet built): it is the `apollo00` (BX2400) platform, with full C sources for the drivers, kernel and BLE profiles. It is **Keil MDK only**: `.uvprojx` projects, armasm-syntax `.s` startup and ROM patch files, scatter files (`config/user_link.txt`), and the ROM symbols in armlink symdefs format (`rom_syms_armcc.txt`). There is no GCC support, so a GCC/ATfE port needs a GNU linker script, startup and patches in GNU assembler syntax, and the ROM symbols turned into a linker symbol file. Its tools folder holds a bootloader hex, a Windows image tool and `srec_cat`. Whether this is a large job is still unknown. Further answered 2026-12-23 (`docs/bluex-sdk.md`): the SDK is now vendored from bx3-sdk. A syntax check of all 183 core `.c` files with Arm GNU 15 and ATfE 23 gave the same result for both: 122 compile unchanged; 59 fail only on RivieraWaves' `compiler.h`, which `#error`s without armcc (one replacement header fixes them); two need trivial fixes. The port also needs 13 armasm files (661 lines) rewritten, a GNU linker script and the ROM symbol conversion, so it looks moderate. Still to do: an actual build and a test on the bench ring.
- [ ] **SDK licence:** what licence the BlueX SDK is under, and whether the firmware image (MIT project code linked with SDK code) can be published. Answered 2026-12-23 (`docs/bluex-sdk.md`): a BlueX BSD-style licence with two non-free clauses. Clause 4 limits use to BlueX chips, so SDK code is never built for host tests or the Android app. Clause 5 forbids reverse engineering binaries provided under it. The OTA image falls under clause 2's exception for software updates, so it can be published with the SDK as a marked non-free submodule. **Still open for the owner:** whether clause 5 covers the chip ROM and the BlueX code compiled into the stock firmware, both of which our reverse-engineering notes disassemble.
- [ ] **Readout protection:** can the stock image be read over SWD, or is it locked? Partly answered 2026-12-22: atc1441's full flash and ROM dumps of a 3.00.06 ring show both can be read; still to confirm on the bench ring.
- [ ] **SWD flashing:** does the probe software support RF03 flash, or is a custom flash algorithm needed? Likely answered: SDK3 ships CMSIS flash algorithms (`tools/bluex/prog_tool_v2/BlueX/APOLLO_00_1V8.FLM` and `APOLLO_00_3V3.FLM`). pyOCD can load `.FLM` files directly and probe-rs can import them with `target-gen`; OpenOCD cannot use them. To confirm on the bench ring.
- [ ] **envy-ast:** it runs on every build, but it is new. Measure its false positives and missed rules on real project code against CodeQL's results; if it does badly, move it to advisory.
- [ ] **Boot and OTA:** is the OTA loader in ROM or protected flash, so a bad application image can always be re-flashed? Is there a fallback bank? Partly answered 2026-12-22 from static analysis (`docs/re/R02_3.00.06_240523/boot-ota.md`): OTA is in the application, not in ROM: Colmi's own transfer over the QRing V2 service, which is also what atc1441's flasher uses. The BlueX SDK's `bxotas` service (UUID 0x2600) is compiled in but never started (corrected 2026-12-25, inferred; check a ring's GATT service list). The transfer stages the image with a `{0x12345678, CRC-32, length}` header at flash `0x4C000`, and the bootloader at `0x0000`–`0x2FFF` ("BX24" header) installs it. Whether the copy is fail-safe is unknown until the bootloader is disassembled and tested with pulled power. The 2026-12-22 audit disassembled the bootloader statically: it checks a CRC-32 of the staged image before copying (the application never checks it), and erases the staging area at flash `0x4C000` (128 KB, the real OTA size limit) only after a complete copy, so a power cut mid-copy should rerun the copy at the next boot. Still to confirm with a pulled-power test on the bench ring. The bootloader is not in the OTA file (which holds only the application); it exists only in atc1441's full flash dump, and no OTA path can replace it. It has no radio (checked 2026-12-23): it never starts BLE, so an image that passes its CRC but crashes before starting BLE can only be recovered over SWD; a recovery stage at `0x3000` (improvement I-30) would close that gap. For the pulled-power test, the bootloader's progress codes at RAM `0x12940C` show over SWD where the cut landed.
- [ ] **QRing subset:** the exact commands, order and record formats Gadgetbridge uses, from its driver plus a snoop log of a stock R03. Partly answered 2026-12-22 from static analysis (`docs/re/R02_3.00.06_240523/protocol.md`, `docs/re/R02_3.00.06_240523/log-formats.md`): every opcode, the reply layouts and the record formats of stock R02 3.00.06 are mapped. That firmware sends no reply to HRV history (0x39) or temperature (V2 0x25). The snoop log is still needed to confirm the order and the stress layout.
- [ ] **VC30F:** the public datasheet (`references/datasheets/`, in Chinese) gives the I²C address `0x33`, 1 MHz maximum clock, INT behaviour and power-up timing, but no register map. Recover the register setup from the stock firmware and I²C traces. Partly answered 2026-12-22 (`docs/re/R02_3.00.06_240523/vc30f.md`): the register setup, nine work modes, FIFO handling and oscillator calibration were recovered statically. To confirm with an I²C trace. Found 2026-12-23: stock accepts only chip ID `0x21` (register `0x00`), the VC31B's ID, and every register it uses matches the VC31B map, so Espruino's VC31B driver is the driver reference (see "Key decisions"). Still to confirm on the R03: register `0x00` reads `0x21`.
- [x] **STK8321:** does it have a hardware tap or slope interrupt, or must taps be found on the MCU? Answered from the datasheet in `references/datasheets/`: no tap detection; it has any-motion (slope), significant-motion and data-ready interrupts and a 32-frame FIFO. Taps are detected on the MCU; the slope interrupt can wake it.
- [ ] **Sleep records:** what Gadgetbridge expects in sleep data, and how stages are encoded. Answered statically 2026-12-22 (`docs/re/R02_3.00.06_240523/log-formats.md`, `docs/re/R02_3.00.06_240523/steps-sleep.md`): V2 type 0x27, per day `[days_ago, len, start u16, end u16, (stage, minutes)…]`, stages 2 light, 3 deep, 4 REM, 5 awake. The stock R02 never produces REM. To confirm with a snoop log. Gadgetbridge reads segment minutes as signed bytes, so it skips stock segments of 128–255 minutes and shifts every later stage that night; splitting at 127 minutes in our firmware is improvement I-11, and an upstream Gadgetbridge fix is being prepared (not to be submitted without the owner).
- [ ] **R03 vs R02:** confirm the R03 units have the same SoC, sensors and pinout as the R02s atc1441 documented. The stock R02 firmware supports three accelerometers (DA2xx, SC7A20, STK8321) and has a charger IC at I²C `0x07` whose registers match the MPS MP2662 (`docs/re/R02_3.00.17_240903/power.md`), so read the R03's accelerometer ID (`0x23` at `0x1F` for the STK8321) and its hardware string (`R02_V3.0` on the R02). Found 2026-12-23: current R03s may instead report hardware `RY03_V3.0` and run Colmi's RY03 firmware for a Realtek SoC (an RTL8762E, a Cortex-M0+ part, identified 2026-12-24 from its ROM symbol table; not the BlueX RF03) with a different PPG sensor (the TYHX HX3918 at I²C `0x44`, identified 2026-12-23 from TYHX's driver; not the VC30F), which this project's firmware can't run on. Its health code is the R02's application ported, with random sleep staging and no real-time HR (0x1E) for Gadgetbridge (`docs/re/firmware-versions.md`, `docs/re/RY03_3.00.28_250401/`). The owner's rings haven't arrived; check their firmware version string first (QRing or Gadgetbridge shows it: `RY03_…` means Realtek, `R02_…` or `R03_…` RF03).
- [ ] **Sizing:** the R03 manual and Colmi’s current size chart disagree by 0.2–0.3 mm.
- [ ] **ATfE and the SDK:** does the vendor SDK build with Arm Toolchain for Embedded, or does it need GCC-only changes? Partly answered 2026-12-23: ATfE 23's Clang syntax-checks the SDK core exactly as GCC does (same 122 of 183 files unchanged, same causes), so nothing GCC-specific blocks it so far; a full build is still to do.
- [ ] **Stock health values are partly made up** (found 2026-12-22, `docs/re/R02_3.00.06_240523/hr-hrv.md`, `docs/re/R02_3.00.06_240523/steps-sleep.md`): the stock firmware uses `rand()` for stress, replaces out-of-range HR and failed SpO₂ with plausible values, and stages sleep with a fixed table and random splits. Decide how the health-accuracy test should use the stock ring, perhaps for steps only, with HR checked against the Polar H10 alone. Colmi's later R02 firmware 3.00.17 (analysed 2026-12-23, `docs/re/R02_3.00.17_240903/`) adds hourly HRV (off by default), but stores a random 40–59 when its algorithm has no result, which is very probably every hourly run because the measurement stops just before the algorithm can finish, and a made-up 100–154 when it finds fewer than 16 beats; stress is still random. Its HRV log also overflows into the settings sector on the log's last record and probably crashes the ring there (the stock stress log has the same flaw one cycle later). The Realtek RY03 3.00.28 (`docs/re/RY03_3.00.28_250401/`) can report real stress and HRV from a different library, but adds noise to stress, never reports SpO₂ below 91 %, and stages sleep entirely at random (`docs/re/firmware-versions.md`).
- [ ] **PPG sample timing:** the stock firmware trims the VC30F sample-period divider (registers `0x14`–`0x15`) against the 32.768 kHz RTC (`docs/re/R02_3.00.06_240523/vc30f.md`). That contradicts the note in "Tunable parameters and power/accuracy" that only software correction is possible. Decide whether the rewrite trims in hardware like stock, and update that section.
- [ ] **Firmware improvements:** `docs/re/R02_3.00.06_240523/firmware-synopsis.md`, "Possible improvements", lists ideas I-01 to I-33 gathered while reverse engineering the stock firmware (no made-up values, measurement-based sleep staging that tells still-but-awake from asleep, HRV, safer OTA, removing the debug memory commands, longer log depth, and others). None is decided. Review the list with the owner while planning the new firmware, decide each one, and record the decisions here and in the affected sections.
- [ ] **Ring test tool over a BLE dongle** (improvement I-24): a development tool that runs in the dev container and talks to the ring through a USB BLE dongle (for example Google's Bumble, over the existing `/dev/bus/usb` passthrough), so firmware and protocol work can be tested without the phone. This changes "Bluetooth: the container doesn't need it" in "Dev container"; the owner decides before it's built.
- [ ] **Stock flash backup:** before the first custom flash, back up the whole stock flash over SWD. The device-state sector at flash `0x7B000` holds the per-ring VC30F calibration values; stock relearns them only during a factory raw-PPG run (`[A1, 01]`/`[A1, 04]`), and probably needs a factory fixture to learn them correctly, so treat the stored ones as irreplaceable; our firmware must never erase or reuse it (`docs/re/R02_3.00.06_240523/memory-map.md`). Flash `0x2000` holds the ring's factory BLE MAC (found 2026-12-23), which Gadgetbridge pairs by, so our firmware reads it from there and never erases that sector either. This is part of the phase-1 gate "the ring can be restored to stock". The sealed ring has no SWD, so back it up over BLE instead with the stock firmware's debug read command 0xC0, which reads any address (improvement I-29; never send 0xBF, the matching write).
- [ ] **Dev container hardware checks:** deferred by the owner on 2026-12-22 until the probes and phone are first needed in phase 1. The software side is built and tested. Still to do: install the two udev rules files, then run `./dev test hardware` with each probe (CMSIS-DAP v1, CMSIS-DAP v2 or Picoprobe) and the phone plugged in, including the unplug-and-replug run in one shell (Development.md, "udev rules" and "SWD probes").

### Risks

| Risk | Impact | Mitigation |
| --- | --- | --- |
| SDK missing or incomplete | No rewrite possible | Fall back to patching the stock image |
| Gadgetbridge sync breaks | Health data lost | Snoop-log compatibility fixture; health sync test on every release |
| Rewritten health algorithms worse than stock | Worse health data | Side-by-side tests against a stock ring and a Polar H10; health parity before gestures |
| VC30F undocumented | PPG control is guesswork | Copy the stock firmware’s register setup from the dump and I²C traces |
| Flash bricks the worn ring | Ring lost | Develop on the bench ring; pre-flash checks; SWD recovery |
| False triggers in the shop | Unwanted actions | Pose gate, circle-direction check, walking guard, cooldown, separate play and pause |
| Battery life drops | Charging too often | Tap boost only after a pose match; battery estimate in the app |
| New rings ship with signed firmware | OTA route closes | Never update rings through QRing; keep stock image backups |
| New R03s use the Realtek RY03 board | The firmware can't run on them | Check each ring's firmware version string on arrival; RF03-based rings (`R02_V3.0` hardware) are the target; see `docs/re/firmware-versions.md` |
| No gyroscope | Fewer gestures possible | Gesture set limited to what an accelerometer detects well |

## Milestones

The phases run in order, and each one ends with a gate that must pass before the next starts. The first gate decides whether the project is feasible at all.

1. **Bench ring, toolchain and reverse engineering.** Bring out the SWD pads on the bench ring, connect the probe and RTT, confirm the RF03 on both rings, build the dev container and CMake presets, get the SDK building in C++23 with the analysis tools, dump the stock firmware, record a snoop log of Gadgetbridge syncing a stock R03, and reverse engineer the protocol and sensor setup into `docs/re/`.
   - Gate: a minimal image built from source (advertises, reports battery) runs under the debugger and flashes over OTA, and the ring can be restored to stock.
2. **QRing-compatible core.** Time sync, battery, steps, periodic and real-time HR, from the reverse-engineering notes.
   - Gate: Gadgetbridge pairs and syncs steps and HR into Health Connect, and the snoop-log fixture passes.
3. **Health parity.** HRV and sleep, tested side by side against a stock ring and a Polar H10.
   - Gate: the health accuracy criteria pass.
4. **Record mode and recorder app.** Custom GATT service, Record mode and bulk fetch; the app’s Ring and Record screens.
   - Gate: clean recordings of all 9 gestures, plus walking and shop-work sessions.
5. **Detector development on the phone.** Run the portable C++ gesture pipeline in the app through the NDK against the recordings, and tune its thresholds.
   - Gate: the detection-rate and false-trigger criteria pass on recorded data.
6. **On-ring detection.** Build the same pipeline into the firmware, add the config store, orientation and Event notifications; the app’s Gestures and Tuning screens.
   - Gate: the live tests pass on the bench ring, and Gadgetbridge still syncs.
7. **In-app OTA and hardening.** Kotlin OTA with pre-flash checks, battery model from bench power measurements.
   - Gate: 20 clean OTA cycles, battery at least 4 days at defaults.
8. **Daily use.** Flash the sealed ring from the app and wear it for two weeks, reviewing the gesture log.
   - Gate: false triggers within target in real use.
