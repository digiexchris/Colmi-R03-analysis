# Dev container design

Date: 2026-12-21. Owner: Chris. Status: draft for owner approval.

## Intent

The R03 Gesture Ring project needs one reproducible environment that builds, tests and analyses everything, so no tool is ever installed on the Linux host. That includes the portable C++ core, the RF03 firmware (to a flashable image), and the Android app. It also covers SWD debugging of the bench ring, reverse engineering of the stock firmware, and driving the phone. VS Code, Claude Code and local CI all use the same tools at the same versions. CLAUDE.md is the source of truth for the toolset; this document decides how the toolset is packaged and run.

## Goals

- One Dockerfile, two images:
  - `ci`: build, test and analysis, with no GUIs and no hardware access.
  - `dev`: `ci` plus debug, reverse-engineering and phone tools.
- Every tool pinned to an exact version, with downloads checked by SHA-256. A rebuild months later gives the same tools.
- Every tool CLAUDE.md lists, plus the decisions made while designing this:
  - envy-ast for MISRA on every build.
  - CodeQL Coding Standards for MISRA at the end of each feature.
  - scrcpy for phone mirroring.
  - Claude Code in `dev`.
- SWD debugging and flashing from inside `dev`, with CMSIS-DAP v1, CMSIS-DAP v2 and Picoprobe, and with probes replugged without restarting the container.
- The GUI tools (Ghidra, PulseView, Wireshark, scrcpy) shown on the host desktop.
- Tests for the container itself that prove each image can do its job. The images are built first and then tested; test-driven development applies to firmware code only.
- Documentation of every way to build, run and use the images.

## Non-goals

- Building the real firmware or app: neither exists yet. The images are proven with a small self-test project.
- Porting the BlueX SDK from Keil to GCC. That is firmware work in milestone 1.
- Hosted CI. CI is local for now (`./dev ci`); a hosted CI file comes later.
- An image registry. Images are built locally.
- Git credentials of any kind inside the container.
- Android Studio, an Android emulator, Bluetooth in the container, and audio mirroring from the phone.

## Anti-goals (failure even if it works)

- Any tool installed on the host, other than Docker itself and one udev rules file.
- `ci` and `dev` drifting apart: a build that passes in `ci` must build identically in `dev`.
- Unpinned or unverified downloads (`latest`, unchecked `curl | sh`).
- Mounting all of `/dev`, running privileged containers, or returning to the root-equivalent `docker` group.

## Constraints

- Host: Debian 13, x86-64, Wayland session with XWayland (`DISPLAY=:1`), rootless Docker 26.1.5 (overlay2, cgroup v2, systemd driver), linger on. Set up on 2026-12-21.
- The container runs as root, which maps to the owner's UID 1000 on the host, so files in bind mounts are owned by the owner. A non-root user inside the container would map to a subordinate UID and could not open USB devices.
- Under rootless Docker, the container can only open a USB device if the owner's user can open it on the host. Access comes from a udev rule with `TAG+="uaccess"`; group-based rules (`plugdev`) don't reach the container.
- Fixed by CLAUDE.md: Arm GNU Toolchain 15.2.Rel1, ATfE 23.1, CMake 3.28 or later, Ninja, a JDK for Android and Ghidra, and C++23 support in the host compilers (GCC 13+, Clang 17+).
- Licences: all tools are free and open-source, except the CodeQL CLI (free for open-source code; the project is MIT) and the Android SDK (Google's licence, accepted in the image).

## Approaches considered

| Approach | Trade-offs | Outcome |
| --- | --- | --- |
| **A. Ubuntu 26.04 LTS, pinned apt snapshot, checksummed upstream downloads** | Newest distro toolchains; glibc 2.43 runs the envy-ast viewer as released; reproducible through `snapshot.ubuntu.com`. Pins and checksums are bumped by hand (with a helper script). | **Chosen by the owner** |
| B. Debian 13, same pinning through `snapshot.debian.org` | Matches the host; older GCC 14 and Clang 19 need `apt.llvm.org`; glibc 2.41 means the envy-ast viewer must be built from source. | Rejected |
| C. A Nix flake inside the container | Strongest pinning, but a second package system that works against the Docker decision; ARM, Android and Ghidra lag or are packaged in unusual ways in Nix. | Rejected |

Also decided during design:
- **Probe access:** USB passthrough into the container, not a host GDB server, because nothing may be installed on the host.
- **Docker mode:** rootless Docker instead of the `docker` group.
- **GUIs:** Ghidra, PulseView and Wireshark run in `dev`; they are not left out and don't get an image of their own.
- **Android:** command-line build only; no Android Studio.
- **MISRA:** envy-ast plus clang-tidy on every build; CodeQL at the end of each feature.

## Decided design

### Files

```text
.devcontainer/
  Dockerfile              # stages: base -> ci -> dev
  compose.yaml            # services ci and dev: build target, pins as build args, mounts, volumes
  devcontainer.json       # VS Code: points at the compose service dev; extensions and settings
  pins.env                # every pinned version, URL and SHA-256 in one place
  udev/70-fossring.rules  # the only host-side file: probes, logic analysers, Android phones
  tests/
    run-tests             # entry point: ./run-tests ci|dev|hardware
    ci.bats, dev.bats, hardware.bats
    smoke/                # minimal C++ core + firmware + Android projects
dev                       # wrapper script at the repo root
tools/update-pins         # finds new versions, downloads, rewrites pins.env with new SHA-256s
Development.md            # user documentation (repo root)
```

### Stages and contents

**`base`** (FROM `ubuntu:26.04@sha256:<digest>`):
- apt sources pointed at `snapshot.ubuntu.com/ubuntu/<date>`.
- Locale, CA certificates, Python 3, git, curl, xz, unzip, ccache.

**`ci`** (FROM `base`):
- **Firmware compilers:**
  - Arm GNU Toolchain 15.2.Rel1 (`arm-none-eabi`, newlib-nano), the release compiler.
  - ATfE 23.1 (Clang, lld, picolibc), the second compiler.
  - Both are upstream tarballs, checked by SHA-256 and installed under `/opt`, with their `bin` directories on `PATH`.
- **Host build:**
  - CMake (3.28 or later, from the snapshot, or Kitware's release if the snapshot's is older) and Ninja.
  - Distribution GCC and Clang with C++23 support, and libc++ if needed.
  - GoogleTest and gcovr. GoogleTest comes from the distribution package or a pinned source tarball; the builder picks the one that works cleanly with CMake `find_package`.
  - ASan and UBSan (they come with the compilers).
- **Analysis:**
  - clang-tidy and clang-format, the newest LLVM release Ubuntu 26.04 ships; if it's older than LLVM 21, use pinned `apt.llvm.org` packages.
  - Cppcheck (open-source edition).
  - envy-ast at the pinned release (Linux tarball plus its `.sha256`).
  - The CodeQL CLI bundle and the `codeql-coding-standards` release packs for MISRA C++:2023.
  - GCC `-fanalyzer` (comes with GCC).
- **Android, command line:**
  - JDK 25.
  - Android command-line tools, with `platform-tools`, `build-tools`, `platforms;android-<N>` and an NDK, all at versions pinned through `sdkmanager`.
  - Licences accepted at build time.
  - A pinned Gradle distribution, used to bootstrap the wrapper; projects use their own Gradle wrapper.
  - `ANDROID_HOME` and `ANDROID_NDK_HOME` set.
- **Environment:**
  - `CCACHE_DIR`, `GRADLE_USER_HOME` and `CODEQL` caches point at paths that `./dev` mounts as named volumes.

**`dev`** (FROM `ci`):
- **Debug and flash:**
  - OpenOCD, built from a pinned source tag against libusb and the libusb backend of hidapi (`hidapi-libusb`). This way CMSIS-DAP v1 works through `/dev/bus/usb` with no `/dev/hidraw*`.
  - pyOCD, from pip with hash-locked requirements; this is the main flasher, because it loads the SDK's `APOLLO_00_*.FLM` flash algorithms.
  - probe-rs, a pinned release binary that includes `probe-rs target-gen`. Check that its CMSIS-DAP v1 support uses libusb, not hidraw; if it only uses hidraw, stop and ask the owner.
  - `gdb-multiarch`.
- **Reverse engineering:**
  - Ghidra, a pinned release zip on the shared JDK 25.
  - sigrok-cli, PulseView and the fx2lafw firmware.
  - Wireshark and tshark.
  - The envy-ast viewer comes with the envy-ast tarball.
- **Phone:**
  - `adb` (from `platform-tools` in `ci`).
  - scrcpy, a pinned release; it starts with `--no-audio` by default.
- **Claude Code:** the pinned CLI version.
- **GUI support:** the X11 client libraries plus Qt and Java font packages, enough for XWayland.

### Running

**`compose.yaml`** is the one place where build targets, mounts, volumes and environment are defined. Pins reach the build as args through `--env-file .devcontainer/pins.env`. `devcontainer.json` uses it through `dockerComposeFile` and `service: dev`, so VS Code and the terminal run identical containers.

**`./dev` wrapper** (bash, at the repo root): a thin layer over `docker compose`. It adds the rootless-daemon preflight check, the display check for GUIs and short command names.

| Command | What it does |
| --- | --- |
| `./dev build [ci\|dev]` | `docker compose build` of one or both images |
| `./dev test [ci\|dev\|hardware]` | Builds if needed, then runs the image self-tests |
| `./dev shell` | Interactive shell in `dev` |
| `./dev run <cmd…>` | Runs one command in `dev` |
| `./dev ci` | Runs the CI pipeline in `ci`, with no USB or display. Today that is the self-tests; once the project exists, `cmake --workflow --preset ci` |
| `./dev gui <ghidra\|pulseview\|wireshark\|scrcpy>` | Starts a GUI in `dev`, detached |
| `./dev claude` | Starts Claude Code in `dev` |
| `./dev update-pins` | Runs `tools/update-pins` inside `ci` |

**Mounts:**

| Mount | `ci` | `dev` | Details |
| --- | --- | --- | --- |
| Workspace | Yes | Yes | The repo, read-write, at the same path as on the host, so `compile_commands.json` paths and diagnostics match |
| Named volumes | Yes | Yes | ccache, Gradle and CodeQL caches |
| `/dev/bus/usb` | No | Yes | Read-write bind mount |
| `/tmp/.X11-unix` and the Xauthority file | No | Yes | Read-only; `DISPLAY` passed through |
| Claude Code configuration | No | Yes | The named volume `fossring-claude` at `/root/.claude`, so the container's login and settings are separate from the host's |
| Claude Code project data | No | Yes | Host `~/.claude/projects/-home-chris-repos-FOSSRing` bind-mounted read-write at `/root/.claude/projects/-home-chris-repos-FOSSRing`, so sessions (`/resume`) and project memory are shared between host and container. Claude Code keys this folder by the workspace path, which is the same in both. |

No `--privileged`, no `--device` and no host networking. The bind mount is enough under rootless Docker.

**No git credentials in the container** (owner's decision). There is no `~/.gitconfig` mount, no SSH agent forwarding and no credential helper. `devcontainer.json` turns off VS Code's automatic forwarding (`dev.containers.copyGitConfig: false`, `dev.containers.gitCredentialHelperConfigLocation: none`, and SSH agent forwarding off). A test checks this from inside. The owner commits from a host terminal.

**VS Code:** `devcontainer.json` uses the `dev` service from `compose.yaml`, so it gets the same mounts. It runs as root (`remoteUser: root`) and adds the C/C++, CMake Tools, clangd, Kotlin, Cortex-Debug and SonarQube for IDE extensions. To make VS Code use rootless Docker, set `docker.host` to `unix:///run/user/1000/docker.sock`, or rely on the `rootless` context.

**Host udev rules** (`70-fossring.rules`), installed once with `sudo cp` and `udevadm control --reload`:
- The upstream OpenOCD rules for CMSIS-DAP and debug probes, from the pinned OpenOCD tag, converted to `TAG+="uaccess"`.
- The Raspberry Pi debug probe and the legacy Picoprobe.
- sigrok's fx2lafw analysers.
- The common Android vendor IDs.

All rules use `TAG+="uaccess"`. Any unknown probe's VID:PID is added when the owner plugs it in.

### Tests

`bats` suites run inside the image under test.

- **`ci.bats`:**
  - **Versions:** every tool reports exactly the version in `pins.env`.
  - **Host build:** builds the smoke core with both GCC and Clang under ASan and UBSan, and its GoogleTest test passes.
  - **Firmware build:** builds a Cortex-M0 smoke firmware with both Arm GNU and ATfE, with `-mcpu=cortex-m0 -mthumb` and the freestanding flags. It checks that the ELF says Thumb and Cortex-M0 (`readelf -A`) and that `.bin` and a size report are produced.
  - **Static analysis:** clang-tidy, Cppcheck, envy-ast and CodeQL MISRA each run on the smoke code and each **detects a seeded violation** in a file kept for that purpose. This proves the tool actually works, not just that it is installed.
  - **Android:** the smoke Android project (a Kotlin activity plus an NDK library built from the same smoke core through CMake) produces a debug APK. The first Gradle run needs the network; later runs use the cache volume.
- **`dev.bats`:**
  - **GUI tools without a display:**
    - `analyzeHeadless` imports the smoke firmware ELF as ARM Cortex Thumb.
    - `tshark` reads a btsnoop sample file.
    - `sigrok-cli` decodes an I²C sample capture.
    - The PulseView, Wireshark and Ghidra GUIs start under `xvfb-run` and stay up for a few seconds.
  - **On the real desktop:** the owner confirms by eye that each GUI opens on the desktop.
  - **scrcpy:** installed, but not tested for now (owner's decision); its test comes later.
  - **Debug tools:** OpenOCD, pyOCD, probe-rs and `gdb-multiarch` start.
  - **Linkage:** `ldd` shows OpenOCD linked to `libhidapi-libusb`.
- **`hardware.bats`:** run by hand, and each test skips when its hardware is missing.
  - Each probe is listed by pyOCD, probe-rs and OpenOCD from inside the container.
  - A replug is detected without restarting the container.
  - `adb devices` shows the phone.
  - scrcpy mirrors the phone, checked by the owner looking at it.

### Documentation

`Development.md`, at the repository root, covers:
- **Host dependencies**, the complete list of what must be on the host, with the install commands:
  - Debian packages `docker.io`, `docker-compose`, `rootlesskit`, `uidmap`, `slirp4netns`, `dbus-user-session` (and `passt`, optional).
  - The rootless setup steps, including the Debian `PATH` workaround for `dockerd-rootless-setuptool.sh`, enabling the user service, the `rootless` context and linger.
  - The udev rules file.
  - VS Code with the Dev Containers extension.
  - An X server: XWayland on a Wayland desktop.
- **The udev rule:** what it grants and why `uaccess` rather than a group, how to install, reload and check it (`getfacl`), and how to add a new probe.
- **Git:** no git credentials go into the container; commit from a host terminal.
- **Building the images**, how long it takes and how big they are.
- **Every `./dev` command**, plus VS Code "Reopen in Container", and Claude Code inside the container.
- **Debugging:** SWD (pyOCD with the FLM files, OpenOCD with GDB, probe-rs and RTT), the logic analyser, the phone (adb and scrcpy, USB or wireless) and the GUIs.
- **Updating pins.**
- **Troubleshooting:** USB permissions, display errors and a host adb server.

CLAUDE.md links to this document.

## Left to the builder

- Exact versions and checksums, resolved at build time into `pins.env`:
  - Ubuntu image digest and snapshot date.
  - Ghidra, CodeQL, the coding standards packs, envy-ast, probe-rs, scrcpy and OpenOCD.
  - pyOCD, Claude Code and Gradle.
  - Android platform, build-tools and NDK. Default: the newest stable releases; the NDK must support C++23.
- Package names, layer order and BuildKit cache mounts.
- Whether a tool comes from the snapshot or upstream, when both meet the pins and C++23 requirements.
- The contents of the smoke projects, kept as small as possible.

## Settled during design

- **Commits:** the owner commits. Work stops for a commit at each major milestone; for this design, that is once both images are built and verified.
- **CI:** local only.
- **Licence:** the MIT `LICENSE` names Christopher Chatelain.
- **Datasheets:** the vendor datasheets are listed in `.gitignore`, and only `docs/datasheets/README.md` is committed. (Superseded 2026-12-23 by the owner: verified datasheets are committed in `references/datasheets/`.)
