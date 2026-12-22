# Dev Container Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Build and test the `ci` and `dev` Docker images that hold every tool the R03 Gesture Ring project needs, plus the `./dev` wrapper, VS Code config, host udev rules and user documentation.

**Architecture:** One multi-stage Dockerfile (`base` → `ci` → `dev`) on Ubuntu 26.04 LTS. apt comes from a dated `snapshot.ubuntu.com` snapshot, and every upstream download is pinned in `.devcontainer/pins.env` and checked by SHA-256. `.devcontainer/compose.yaml` is the single definition of both services (build target, pins as build args, mounts, volumes, environment). `devcontainer.json` uses its `dev` service, and a thin bash wrapper `./dev` adds preflight checks and short commands. bats suites prove each image works by building, analysing and importing real smoke artefacts.

**Tech Stack:** Docker (rootless, BuildKit) with Docker Compose 2.26, bash, bats-core, CMake/Ninja, GCC/Clang, Arm GNU 15.2.Rel1, ATfE 23.1, clang-tidy, Cppcheck, envy-ast, CodeQL + codeql-coding-standards, Android cmdline-tools/SDK/NDK/Gradle/JDK 25, OpenOCD, pyOCD, probe-rs, gdb-multiarch, Ghidra, sigrok/PulseView, Wireshark, scrcpy, Claude Code.

**Spec:** `docs/superpowers/specs/2026-12-21-dev-container-design.md`. CLAUDE.md is the source of truth for the toolset.

## Global Constraints

- Base image: `ubuntu:26.04` pinned by digest. apt from `snapshot.ubuntu.com/ubuntu/<date>` only.
- Arm GNU Toolchain **15.2.Rel1** (`-mcpu=cortex-m0 -mthumb -mfloat-abi=soft`, newlib-nano). ATfE **23.1**. CMake **≥ 3.28**. Host compilers with C++23 (GCC ≥ 13, Clang ≥ 17).
- Freestanding profile flags in smoke code: `-std=c++23 -fno-exceptions -fno-rtti -fno-threadsafe-statics`.
- Every version, URL and SHA-256 lives in `.devcontainer/pins.env`; the Dockerfile receives them as build args and never hard-codes a version. No `latest`, and no unchecked `curl | sh`.
- The container runs as root (it maps to host UID 1000 under rootless Docker). No `--privileged`, no `--device`, no host networking, and never all of `/dev`.
- `dev` is `FROM ci`; nothing in `dev` replaces a `ci` tool with a different version.
- USB access only through a read-write bind mount of `/dev/bus/usb`, plus host udev rules using `TAG+="uaccess"`.
- Android: minSdk 29 (Android 10). Licences accepted in the image. JDK 25 is shared by Gradle and Ghidra.
- scrcpy starts with `--no-audio` by default. Claude Code's config lives in the named volume `fossring-claude`, except the project folder `~/.claude/projects/-home-chris-repos-FOSSRing`, which is bind-mounted from the host so sessions and memory are shared.
- No git credentials in any container: no `~/.gitconfig`, no SSH agent, no credential helper. VS Code's forwarding of these is turned off.
- Host-side scripts (`./dev`, `run-tests`, wrapper tests) need only bash and Docker; never bats or other tools on the host.
- Nothing is installed on the host except `.devcontainer/udev/70-fossring.rules`.
- The owner commits; never run `git commit`. Stop and hand over for a commit at the major milestone: when both images are built and verified (end of Task 9).
- **When something unexpected comes up that has more than one reasonable fix, stop and ask the owner which one; don't choose.**

## Review Focus

1. **A wrong or stale SHA-256 in `pins.env`:** the build must fail at that download with the file name in the error, not continue with an unchecked file. (Test in Task 1.)
2. **`./dev` run while the CLI points at the root daemon or no daemon:** it must exit with a message naming the rootless socket, not a raw Docker permission error. (Test in Task 7.)
3. **Files the container writes into the workspace:** they must be owned by UID 1000 on the host. (Test in Task 7.)
4. **No `DISPLAY`** (SSH, CI): `./dev shell`, `./dev run` and `./dev ci` still work; `./dev gui` exits non-zero with a clear message. (Test in Task 7.)
5. **A second Gradle build with the network blocked:** it succeeds from the cache volume (`--offline`). (Test in Task 4.)

---

### Task 1: Pins, base stage, compose file, test harness

**Files:**
- Create: `.devcontainer/pins.env`, `.devcontainer/Dockerfile` (stage `base`), `.devcontainer/compose.yaml`, `.devcontainer/tests/run-tests`, `.devcontainer/tests/base.bats`

**Interfaces:**
- Produces:
  - `pins.env`: `KEY=value` lines, sourced by bash and passed to Compose with `--env-file`, where `build.args` interpolate them. Naming scheme: `<TOOL>_VERSION`, `<TOOL>_URL`, `<TOOL>_SHA256`. Plus `UBUNTU_DIGEST` and `UBUNTU_SNAPSHOT` (format `YYYYMMDDTHHMMSSZ`).
  - Compose services `ci` and `dev` (images `fossring/ci:local` and `fossring/dev:local`, `build.target` set to match), plus a `base` service under the `build-only` profile for Task 1 tests.
  - `.devcontainer/compose` helper function in `./dev` and `run-tests`: `docker compose -f .devcontainer/compose.yaml --env-file .devcontainer/pins.env`.
  - `run-tests <suite>`: runs `bats /work/.devcontainer/tests/<suite>.bats` inside `fossring/<image>:local`, with the workspace at its host path.
  - Shell function in the Dockerfile, written as a `RUN` heredoc helper `/usr/local/bin/fetch <url> <sha256> <out>`: it downloads and runs `sha256sum -c`, and exits non-zero on a mismatch.

- [ ] **Step 1:** Resolve the current pins (image digest, snapshot date, and each upstream version with its SHA-256) from the official release pages and checksum files, and write `pins.env`. For any tool with no published checksum, download once and record the hash, with a comment saying so.
- [ ] **Step 2:** Write the `base` stage:
  - Pinned `FROM`, with the snapshot apt sources (`deb.sources` with `Snapshot:` or the snapshot URLs).
  - Packages: `ca-certificates curl git xz-utils unzip zstd python3 python3-venv ccache bats locales`.
  - Install `fetch`.
  - Locale `C.UTF-8`.
- [ ] **Step 3:** Write `base.bats`:
  - `/etc/os-release` reports `26.04`.
  - The apt sources contain `snapshot.ubuntu.com`.
  - `fetch` of a URL with a wrong hash exits non-zero.
- [ ] **Step 4:** Build and run. Run: `docker compose -f .devcontainer/compose.yaml --env-file .devcontainer/pins.env --profile build-only build base && .devcontainer/tests/run-tests base`. Expected: all tests pass.
- [ ] **Step 5 (Review Focus 1):** Temporarily corrupt one `_SHA256` in a copy of `pins.env` passed as `--env-file`. Expected: the build fails and the error names the file.

### Task 2: `ci` stage, compilers and smoke builds

**Files:**
- Modify: `.devcontainer/Dockerfile` (add stage `ci`, part 1)
- Create: `.devcontainer/tests/smoke/CMakeLists.txt`, `.devcontainer/tests/smoke/CMakePresets.json`, `.devcontainer/tests/smoke/core/{add.hpp,add.cpp}`, `.devcontainer/tests/smoke/test/add_test.cpp`, `.devcontainer/tests/smoke/fw/{main.cpp,startup.cpp,cortex_m0.ld}`, `.devcontainer/tests/smoke/cmake/{arm-gnu.cmake,atfe.cmake}`, `.devcontainer/tests/ci.bats`

**Interfaces:**
- Produces:
  - Smoke presets `host-gcc`, `host-clang`, `fw-gcc`, `fw-atfe`. Firmware target `smoke_fw` outputs `smoke_fw.elf`, `smoke_fw.bin` and `smoke_fw.size.txt`. The core function is `constexpr std::int32_t smoke::add(std::int32_t, std::int32_t) noexcept`.
  - Environment: `ARM_GNU_HOME=/opt/arm-gnu`, `ATFE_HOME=/opt/atfe`, both on `PATH`.

- [ ] **Step 1:** Add to `ci`:
  - Arm GNU and ATfE tarballs via `fetch`.
  - `cmake ninja-build gcc g++ clang lld libgtest-dev gcovr` from the snapshot. If the snapshot's CMake is < 3.28, pin Kitware's release instead.
- [ ] **Step 2:** Write the smoke project. The firmware is a vector table plus a `Reset_Handler` calling `smoke::add`, linked at the RF03 flash base from the datasheet (0x00800000, per atc1441's dump name `Flash_800000`) with 512 KB flash and 200 KB RAM in `cortex_m0.ld`. Both toolchain files set the Global Constraints flags.
- [ ] **Step 3:** Write the `ci.bats` compiler tests:
  - Each tool's `--version` matches `pins.env`.
  - `host-gcc` and `host-clang` build, and `ctest` passes under ASan and UBSan.
  - For both `fw-gcc` and `fw-atfe`:
    - `readelf -h` reports `ARM`.
    - `readelf -A` reports `Tag_CPU_arch: v6S-M` and `Tag_THUMB_ISA_use: Thumb-1`.
    - `smoke_fw.bin` is non-empty.
    - `smoke_fw.size.txt` exists.
- [ ] **Step 4:** Build and run. Run: `./dev build ci && .devcontainer/tests/run-tests ci` (until Task 7, call the compose command directly). Expected: the compiler tests pass.

### Task 3: `ci` stage, static analysis

**Files:**
- Modify: `.devcontainer/Dockerfile` (`ci`, part 2), `.devcontainer/tests/ci.bats`
- Create: `.devcontainer/tests/smoke/.clang-tidy`, `.devcontainer/tests/smoke/seeded/violation.cpp`

**Interfaces:**
- Produces:
  - Environment: `ENVY_AST_HOME`, `CODEQL_HOME` (the CLI bundle), `CODEQL_CODING_STANDARDS` (path to the unpacked MISRA C++ packs).
  - `seeded/violation.cpp` holds known violations: an old-style cast, an implicit narrowing conversion, `goto`, and an uninitialised local. It is built only by the `seeded` preset, never by the smoke presets.

- [ ] **Step 1:** Add the analysis tools:
  - clang-tidy and clang-format: the newest LLVM in the snapshot, ≥ 21; otherwise pinned `apt.llvm.org`.
  - `cppcheck`.
  - The envy-ast tarball, plus a check of its `.sha256`.
  - The CodeQL bundle and the `coding-standards-codeql-packs.zip` from the same `codeql-coding-standards` release, with versions compatible per that release's notes.
- [ ] **Step 2:** Write the analysis tests. Each one must report a finding on `seeded/violation.cpp` and none on `core/`:
  - clang-tidy (`cppcoreguidelines-pro-type-cstyle-cast`)
  - Cppcheck (uninitialised variable)
  - envy-ast (MISRA C++:2023 rule 8.2.2 for the C-style cast, or whichever rule ID envy-ast reports for it, recorded in the test)
  - CodeQL (`database create` with `--command` building the seeded preset, then `database analyze` with the MISRA C++:2023 suite; the SARIF has ≥ 1 result)
- [ ] **Step 3:** Build and run. Run: build `ci`, then `.devcontainer/tests/run-tests ci`. Expected: all `ci` tests so far pass.

### Task 4: `ci` stage, Android command-line build

**Files:**
- Modify: `.devcontainer/Dockerfile` (`ci`, part 3), `.devcontainer/tests/ci.bats`
- Create: `.devcontainer/tests/smoke/android/` (Gradle wrapper, `settings.gradle.kts`, `app/build.gradle.kts`, `app/src/main/AndroidManifest.xml`, `MainActivity.kt`, `app/src/main/cpp/CMakeLists.txt` that adds `../../../../core` and builds a JNI library `smoke_jni` exposing `add`)

**Interfaces:**
- Consumes: `smoke::add` from Task 2.
- Produces:
  - Environment: `ANDROID_HOME=/opt/android-sdk`, `ANDROID_NDK_HOME`, `JAVA_HOME` (JDK 25), `GRADLE_USER_HOME=/cache/gradle`.
  - Pinned `sdkmanager` packages: `platform-tools`, `build-tools;<v>`, `platforms;android-<v>`, `ndk;<v>`, `cmake;<v>` (only if AGP needs its own CMake).

- [ ] **Step 1:** Add `openjdk-25-jdk-headless`, the cmdline-tools via `fetch`, `yes | sdkmanager --licenses`, the pinned packages, and the pinned Gradle distribution under `/opt/gradle`.
- [ ] **Step 2:** Write the smoke Android app: `minSdk 29`, the pinned compileSdk, an `externalNativeBuild` that uses the smoke core with `-std=c++23 -fno-exceptions -fno-rtti`.
- [ ] **Step 3:** Write the Android tests:
  - `./gradlew assembleDebug` produces `app-debug.apk`.
  - `unzip -l` shows `lib/arm64-v8a/libsmoke_jni.so`.
  - **Review Focus 5:** a second `assembleDebug --offline` run inside `docker run --network none`, with the same cache volume, succeeds.
- [ ] **Step 4:** Build and run the `ci` suite. Expected: all `ci` tests pass. Record the `ci` image size.

### Task 5: `dev` stage, debug and flash tools

**Files:**
- Modify: `.devcontainer/Dockerfile` (stage `dev`, part 1)
- Create: `.devcontainer/tests/dev.bats`

**Interfaces:**
- Produces:
  - `openocd`, built from the pinned tag with `--enable-cmsis-dap --enable-cmsis-dap-v2 --enable-internal-jimtcl` against `libhidapi-dev` (libusb flavour) and `libusb-1.0-0-dev`, in a separate builder stage with only the install tree copied into `dev`.
  - `pyocd` in the venv `/opt/pyocd`, installed with `pip install --require-hashes -r .devcontainer/requirements-pyocd.txt` (create this file with hashes).
  - `probe-rs`, a release binary via `fetch`.
  - `gdb-multiarch` from the snapshot.

- [ ] **Step 1:** Add the builder stage `openocd-build` and the `dev` stage contents listed above.
- [ ] **Step 2:** Check probe-rs CMSIS-DAP v1. Inspect `ldd $(which probe-rs)` and the release notes for its HID backend. If it needs hidraw, stop and ask the owner (spec decision).
- [ ] **Step 3:** Write the debug tool tests in `dev.bats`:
  - Versions match `pins.env`.
  - `ldd $(which openocd)` contains `libhidapi-libusb` and not `libhidapi-hidraw`.
  - `openocd -c 'adapter driver cmsis-dap; shutdown'` exits with "no device found" (not "unknown driver").
  - `pyocd list` and `probe-rs list` exit 0.
  - `gdb-multiarch -batch -ex 'set architecture armv6-m'` exits 0.
- [ ] **Step 4:** Build and run. Run: build `dev`, then `.devcontainer/tests/run-tests dev`. Expected: these tests pass.

### Task 6: `dev` stage, reverse engineering, phone, Claude Code, GUI support

**Files:**
- Modify: `.devcontainer/Dockerfile` (`dev`, part 2), `.devcontainer/tests/dev.bats`
- Create: `.devcontainer/tests/fixtures/{i2c.sr,sample.btsnoop}`, both small and generated by the test setup or recorded with the tools themselves. No vendor data.

**Interfaces:**
- Produces: `ghidra`, `analyzeHeadless`, `pulseview`, `sigrok-cli`, `wireshark`, `tshark`, `scrcpy` and `claude` on `PATH`. Ghidra lives in `/opt/ghidra`. scrcpy is wrapped by `/usr/local/bin/scrcpy` adding `--no-audio`, and the real binary is at `/opt/scrcpy/scrcpy`.

- [ ] **Step 1:** Add:
  - Ghidra via `fetch`.
  - From the snapshot: `sigrok-cli pulseview sigrok-firmware-fx2lafw wireshark tshark xvfb xauth libxtst6 libxi6 fonts-dejavu`.
  - The scrcpy release via `fetch`, plus the wrapper.
  - Claude Code at the pinned version: npm with Node from the snapshot, or the pinned native binary via `fetch`, whichever has a verifiable checksum.
- [ ] **Step 2:** Write the GUI and tool tests:
  - `analyzeHeadless` imports `smoke_fw.elf` (built in-test with `fw-gcc`), and the log contains `ARM:LE:32:Cortex`.
  - `sigrok-cli -i fixtures/i2c.sr -P i2c` prints an address.
  - `tshark -r fixtures/sample.btsnoop` prints ≥ 1 packet.
  - `claude --version` reports the pin.
  - Each of `ghidra`, `pulseview` and `wireshark` runs under `xvfb-run` for 10 s without exiting (`timeout 10` returns 124).
  - scrcpy: no test for now (owner's decision); it is installed only.
- [ ] **Step 3:** Build and run the `dev` suite. Expected: all pass. Record the `dev` image size.
- [ ] **Step 4:** Open Ghidra, PulseView and Wireshark on the owner's desktop through `docker run` with the display mounts (or `./dev gui` once Task 7 exists), and **ask the owner to confirm each window is visible and usable**. Don't mark the task done until they confirm.

### Task 7: `./dev` wrapper, `devcontainer.json`, udev rules, hardware tests

**Files:**
- Create: `dev`, `.devcontainer/devcontainer.json`, `.devcontainer/udev/70-fossring.rules`, `.devcontainer/tests/wrapper-test.sh` (plain bash on the host, no bats), `.devcontainer/tests/hardware.bats`
- Modify: `.devcontainer/tests/run-tests` (add `wrapper` and `hardware` suites)

**Interfaces:**
- Produces: the commands `./dev build [ci|dev]`, `test [base|ci|dev|wrapper|hardware]`, `shell`, `run <cmd…>`, `ci`, `gui <ghidra|pulseview|wireshark|scrcpy>`, `claude`, `update-pins`.
  - Mounts and volumes are defined in `compose.yaml` (Task 1), which this task completes: workspace at its host path; named volumes `fossring-ccache`, `fossring-gradle`, `fossring-codeql`, `fossring-claude`; `dev` adds `/dev/bus/usb` read-write, `/tmp/.X11-unix` and `${XAUTHORITY}` read-only, `DISPLAY` passed through, and `${HOME}/.claude/projects/-home-chris-repos-FOSSRing` read-write at `/root/.claude/projects/-home-chris-repos-FOSSRing`.

- [ ] **Step 1:** Write `dev`:
  - `set -euo pipefail`. It resolves the repo root from the script path.
  - **Preflight:** `docker info` must report `rootless`. If not, it prints how to select it (`docker context use rootless`) and exits 2.
  - It runs `docker compose run --rm <service>`; the `ci` service for `ci` and `update-pins`, `dev` for the rest. `gui` uses `run -d`.
  - `gui` without `DISPLAY` exits 3 with the message "no display: run from a desktop session".
- [ ] **Step 2:** Write `devcontainer.json`:
  - `"dockerComposeFile": "compose.yaml"`, `"service": "dev"`, `"workspaceFolder"` set to the host path, and `remoteUser: root`. Pins reach Compose through `.devcontainer/.env`, a symlink to `pins.env`, since devcontainer.json can't pass `--env-file`.
  - Settings: `dev.containers.copyGitConfig: false`, `dev.containers.gitCredentialHelperConfigLocation: "none"`, and SSH agent forwarding off. If VS Code offers no setting to stop agent forwarding, stop and ask the owner.
  - Extensions: `ms-vscode.cpptools`, `ms-vscode.cmake-tools`, `llvm-vs-code-extensions.vscode-clangd`, `fwcd.kotlin`, `marus25.cortex-debug`, `SonarSource.sonarlint-vscode`.
- [ ] **Step 3:** Write `70-fossring.rules`:
  - The CMSIS-DAP and probe entries from the pinned OpenOCD tag's `contrib/60-openocd.rules`, with `MODE`/`GROUP` replaced by `TAG+="uaccess"`.
  - The Raspberry Pi probe `2e8a:000c` and the legacy Picoprobe `2e8a:0004`.
  - fx2lafw `0925:3881` and `1d50:608c`.
  - The common Android vendor IDs from `android-udev-rules`.
- [ ] **Step 4:** Write `wrapper-test.sh` (Review Focus 2, 3, 4):
  - With `DOCKER_HOST=unix:///var/run/docker.sock`, `./dev run true` exits 2 and prints `docker context use rootless`.
  - `./dev run touch .devcontainer/tests/.owner-probe`, then `stat -c %u` prints `1000`.
  - With `DISPLAY` unset, `./dev run true` exits 0 and `./dev gui ghidra` exits 3.
  - `./dev ci` exits 0.
  - In `./dev run`: `git config --global --list` is empty, `SSH_AUTH_SOCK` is unset, and `git config --get credential.helper` prints nothing.
  - A file written by `./dev run` into `/root/.claude/projects/-home-chris-repos-FOSSRing/` appears in the host folder (then is removed).
- [ ] **Step 5:** Write `hardware.bats`, which skips when hardware is absent:
  - For each probe VID:PID present in `lsusb`, `pyocd list`, `probe-rs list` and `openocd -f interface/cmsis-dap.cfg -c 'transport select swd; init; shutdown'` see it.
  - `adb devices` lists a device when a phone is attached.
- [ ] **Step 6:** Run: `.devcontainer/tests/wrapper-test.sh`. Expected: it passes. Ask the owner to install the udev rules and plug in each probe and the phone, then run `./dev test hardware`, including one unplug and replug. Then **ask the owner to confirm** Ghidra, PulseView and Wireshark open on the desktop through `./dev gui`, and that VS Code "Reopen in Container" works with no git credentials inside.

### Task 8: `tools/update-pins`

**Files:**
- Create: `tools/update-pins` (Python 3, standard library only), `.devcontainer/tests/update-pins.bats`

**Interfaces:**
- Produces: `tools/update-pins [--check] [TOOL…]`. `--check` prints, for each pin, the current and latest version and exits 1 if any are out of date. Without `--check`, it rewrites `pins.env` with the new version, URL and SHA-256 (downloaded and hashed, or taken from the upstream checksum file) and the new snapshot date and image digest. It never touches lines it can't resolve, and lists them instead.

- [ ] **Step 1:** Implement it, with one small resolver per tool (GitHub releases API, Arm's and Google's download listings, Docker Hub digest).
- [ ] **Step 2:** Write `update-pins.bats`:
  - `--check` runs offline-safe with the `--from-fixture` JSON listings in `tests/fixtures/pins/` and reports a known-old pin as outdated.
  - A rewrite against the fixtures changes only that pin's three lines.
- [ ] **Step 3:** Run: `./dev test ci` with `update-pins.bats` included. Expected: it passes.

### Task 9: Documentation and final verification

**Files:**
- Create: `Development.md` (repository root)
- Modify: `CLAUDE.md` (Dev container section: link to `Development.md`; record the resolved key versions)

- [ ] **Step 1:** Write `Development.md` with the sections listed in the spec's Documentation part, including the host dependencies (`docker.io`, `docker-compose`, `rootlesskit`, `uidmap`, `slirp4netns`, `dbus-user-session`, optional `passt`, VS Code with Dev Containers, XWayland), the rootless setup, the udev rule (what it grants, how to install, reload and check it), getting the container running from a fresh clone, day-to-day development use, Claude Code inside the container (shared sessions and memory, separate login), and that git credentials stay out of the container (commit from a host terminal). Give real commands, the measured image sizes and build times, and the troubleshooting entries: a USB permission denied (check `getfacl /dev/bus/usb/BBB/DDD` for `user:chris`), a host adb server conflict, display errors, and the root daemon being selected.
- [ ] **Step 2:** Do a full clean verification. Run: `./dev build --no-cache && ./dev test base && ./dev test ci && ./dev test dev && .devcontainer/tests/wrapper-test.sh`. Expected: everything passes. Report the results verbatim to the owner, including any skipped tests.
- [ ] **Step 3: Milestone.** Stop and hand over to the owner to commit the container work. Don't commit.
