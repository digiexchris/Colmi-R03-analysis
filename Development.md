# Development

How to set up the host, build and run the dev containers, and use them day to day. The decisions behind this setup are in [CLAUDE.md](CLAUDE.md) ("Dev container") and the [design doc](docs/superpowers/specs/2026-12-21-dev-container-design.md).

All tools run in containers. The host needs only Docker, two udev rules files and VS Code.

| Image | What it has | Used by |
| --- | --- | --- |
| `ci` | Arm GNU and ATfE firmware compilers, host GCC and Clang, CMake and Ninja, GoogleTest, gcovr, clang-tidy, Cppcheck, envy-ast, CodeQL with the MISRA C++:2023 packs, the Android SDK, NDK and Gradle (command line), JDK 25 | Local CI, `misra-verify` |
| `dev` | Everything in `ci`, plus OpenOCD, pyOCD, probe-rs, `gdb-multiarch`, Ghidra with GhidraMCP, PulseView and sigrok, Wireshark, `poppler-utils` (`pdftotext` for datasheets), `adb`, scrcpy and Claude Code | VS Code, terminals, Claude Code |

Both come from one Dockerfile, so they have the same toolchains. Every version is pinned in [.devcontainer/pins.env](.devcontainer/pins.env).

## 1. Host setup

These steps are for Debian 13. Run them once.

### Packages

```bash
sudo apt install docker.io docker-compose rootlesskit uidmap slirp4netns dbus-user-session
sudo apt install passt        # optional: faster rootless networking
```

You also need:

- **VS Code** with the **Dev Containers** extension (`ms-vscode-remote.remote-containers`).
- **An X server.** On a Wayland desktop, XWayland provides one; GNOME and KDE run it by default. The container's GUIs use X11.

Don't install `adb`, compilers or debug tools on the host. They live in the container, and a host `adb` server would compete with the container's for the phone.

### Rootless Docker

The Docker daemon runs as your user, not as root. Root inside a container maps to your user, so files the container writes in the repository are yours, and the container can open exactly the USB devices you can. Don't add yourself to the `docker` group: that is equivalent to root.

```bash
# Stop the system (root) daemon; the socket unit would restart it otherwise
sudo systemctl disable --now docker.service docker.socket

# Set up the per-user daemon. Debian keeps the setup script off PATH.
PATH=/usr/share/docker.io/contrib:$PATH dockerd-rootless-setuptool.sh install
```

On Debian the script's last check fails with `/usr/share/docker.io/contrib/docker: not found`. That check is the only part that fails; finish by hand:

```bash
systemctl --user enable --now docker
docker context create rootless --docker host=unix:///run/user/$(id -u)/docker.sock
docker context use rootless

# Keep the daemon running when you log out
sudo loginctl enable-linger "$USER"

# Check
docker info --format '{{.SecurityOptions}}'   # contains name=rootless
docker run --rm hello-world
```

`./dev` refuses to run against the root daemon.

### udev rules: USB access for probes, logic analyser and phone

The container sees the host's `/dev/bus/usb` through a bind mount, so devices can be unplugged and replugged without restarting it. Under rootless Docker the container can open a device only if your user can, so these rules grant your user access:

| File | Grants |
| --- | --- |
| [.devcontainer/udev/60-openocd.rules](.devcontainer/udev/60-openocd.rules) | Debug probes: CMSIS-DAP v1 and v2 (any device whose product name contains "CMSIS-DAP"), the Raspberry Pi Debug Probe and Picoprobe, J-Link, ST-Link, FTDI and others. OpenOCD's upstream file, unchanged, at the pinned OpenOCD commit; GPL-2.0-or-later, as its header says. |
| [.devcontainer/udev/70-fossring.rules](.devcontainer/udev/70-fossring.rules) | fx2lafw logic analysers (Saleae clones, `0925:3881`, `1d50:608c`), and any Android phone with USB debugging on (ADB interface `ff/42/01`). |

Both use `TAG+="uaccess"`. That gives the user logged in at the desktop read-write access through a file ACL. A group rule such as `GROUP="plugdev"` doesn't work here: Docker resets supplementary groups, so the group never reaches the container. The cost of `uaccess` is that it applies only while you have a local desktop session, not over SSH alone.

Install and load them:

```bash
sudo cp .devcontainer/udev/60-openocd.rules .devcontainer/udev/70-fossring.rules /etc/udev/rules.d/
sudo udevadm control --reload
sudo udevadm trigger --subsystem-match=usb
```

Then unplug and replug the device. To check access, find it and look for your user in its ACL:

```bash
lsusb                                   # e.g. Bus 001 Device 014: ID 2e8a:000c ...
getfacl /dev/bus/usb/001/014            # expect a line: user:<you>:rw-
```

**Adding a device the rules don't cover:** get its `VID:PID` from `lsusb`, add a line to `70-fossring.rules`, then reinstall and reload as above:

```text
ATTRS{idVendor}=="1234", ATTRS{idProduct}=="abcd", TAG+="uaccess"
```

The probes in use, all covered by `60-openocd.rules`:

- Raspberry Pi Debug Probe and Picoprobe on current `debugprobe` firmware (`2e8a:000c`): CMSIS-DAP v2.
- Generic CMSIS-DAP v1 and v2 probes.

### VS Code

Add these to your **host** user settings (`~/.config/Code/User/settings.json`). They stop the Dev Containers extension from copying your git config and from installing credential helpers in the container. They're machine-scoped settings, which VS Code ignores in a project's settings, so they can't go in the repository:

```json
"dev.containers.copyGitConfig": false,
"dev.containers.gitCredentialHelperConfigLocation": "none",
"dev.containers.dockerCredentialHelper": false
```

The repository's [.vscode/settings.json](.vscode/settings.json) sets the other two, `git.terminalAuthentication` and `github.gitAuthentication`, to `false`. That stops VS Code's git extension from answering git's password prompts from your GitHub sign-in. They apply on the host and in the container. `devcontainer.json` also sets them as the container's machine settings, and the credential guard checks them there.

The extension also forwards your SSH agent whenever `SSH_AUTH_SOCK` is set, and no setting turns that off. Start VS Code with `./dev code` instead (see "Git and credentials").

## 2. Getting started from a fresh clone

```bash
git clone --recurse-submodules <repo-url> FOSSRing
cd FOSSRing
./dev build              # builds ci, then dev
./dev test base && ./dev test ci && ./dev test dev && ./dev test wrapper
```

If you cloned without `--recurse-submodules`, run `git submodule update --init` for the reference submodules: `references/ATC_RF03_Ring`, `references/Gadgetbridge` and `references/Espruino` (all shallow, each pinned to one commit; see CLAUDE.md, "References").

**Build time and size**, measured on this machine on 2026-12-21 with `--no-cache` (apt's download cache still warm):

| Image | Build time | Size |
| --- | --- | --- |
| `base` | 46 s | 343 MB |
| `ci` | 3 min 6 s | 9.6 GB |
| `dev` | 5 min | 11.9 GB (includes `ci`) |

About 9 minutes in all on a fast connection; the downloads (about 5 GB) are most of it.

Most of `ci` is the Android NDK and SDK and the CodeQL bundle. Later builds reuse Docker's layer cache, and changing one pin rebuilds only from that tool's layer on.

Then open the repository in the container:

```bash
./dev code               # with every VS Code window closed
```

VS Code offers **Reopen in Container**; accept it (or run **Dev Containers: Reopen in Container** from the command palette). The first time takes a minute while VS Code installs its server and the extensions listed in `devcontainer.json`.

## 3. The `./dev` commands

`./dev` is a thin wrapper over `docker compose`. [.devcontainer/compose.yaml](.devcontainer/compose.yaml) is the single definition of how the images are built and run (mounts, volumes, environment); VS Code uses the same file. Every command first writes `.devcontainer/.env` (pins plus this session's paths, host name and X cookie file; gitignored). `DISPLAY` comes from your environment and checks that Docker is rootless.

| Command | What it does |
| --- | --- |
| `./dev build [base\|ci\|dev\|all] [--no-cache]` | Build images (default `all`: `ci` and `dev`). |
| `./dev test base\|ci\|dev\|hardware\|wrapper` | Run a test suite: the image self-tests, the hardware checks, or the wrapper's own tests. |
| `./dev shell` | Interactive shell in `dev`, at the repository path. |
| `./dev run <cmd...>` | Run one command in `dev`, e.g. `./dev run cmake --preset host-gcc`. |
| `./dev ci` | Local CI in the `ci` image: `cmake --workflow --preset ci` once the project has it, the `ci` image's self-tests until then. |
| `./dev gui ghidra\|pulseview\|wireshark\|scrcpy [args]` | Start a GUI on your desktop. Each runs in its own container, which stops when you close the window. |
| `./dev claude [args]` | Start Claude Code in `dev`, in this terminal. |
| `./dev code` | Start VS Code without your SSH agent (refuses while any VS Code window is open). |
| `./dev update-pins [--check] [tool...]` | Check for, or apply, newer tool versions (see "Updating pins"). |
| `./dev env` | Only write `.devcontainer/.env`. |

The repository is mounted at the same path inside the container as on the host, so compiler messages and `compile_commands.json` paths work on both sides. Its `.git` folder is mounted **read-only** in the containers: `git status`, `diff`, `log` and `blame` work, but staging, committing, stashing and switching branches are done on the host (see "Git and credentials"). These named volumes persist between runs: `fossring-ccache`, `fossring-gradle`, `fossring-codeql`, `fossring-claude` and `fossring-ghidra-config` (Ghidra's user settings).

## 4. Day-to-day development

Work inside `dev`, either in VS Code attached to the container or with `./dev shell`. The project's CMake presets (`host-gcc`, `host-clang`, `fw-gcc`, `fw-atfe`, `ci`) arrive with the firmware code in phase 1; [.devcontainer/tests/smoke/](.devcontainer/tests/smoke/) is a small working example of the same layout, used by the image tests.

- **Firmware:** Arm GNU (`arm-none-eabi-gcc`, on `PATH`) builds releases; ATfE (`$ATFE_HOME/bin/clang`) is the second compiler, used in CI.
- **Host tests:** GCC or Clang with GoogleTest, ASan and UBSan; `gcovr` for coverage.
- **Analysis:** clang-tidy, Cppcheck and envy-ast run on every build; CodeQL Coding Standards runs at the end of each feature (`misra-verify`). envy-ast reports its own rule IDs; `envy-ast rules` maps them to MISRA C++:2023 rules (for example, `R360` is Rule 8.2.2).
- **Android:** `gradle` from `/opt/gradle`, with `ANDROID_HOME` and `ANDROID_NDK_HOME` set. The Gradle cache lives in the `fossring-gradle` volume, so offline rebuilds work.

### Claude Code inside the container

`dev` has Claude Code (`claude`), pinned like every other tool. It's available in VS Code's terminal, through the Claude Code extension, or with `./dev claude`.

- **Sessions and memory are shared** with the host: the host's `~/.claude/projects/<this repo>/` folder is mounted at the same place in the container, so `/resume` and project memory work across both.
- **The login is separate.** The container keeps its own Claude Code state (login and settings) in the `fossring-claude` volume, through `CLAUDE_CONFIG_DIR=/root/.claude`. Log in once inside the container; it lasts across `./dev claude` runs and container rebuilds.
- **The updater is off** (`DISABLE_AUTOUPDATER=1`). New versions come through `./dev update-pins`.

### Git and credentials

No git, SSH or Docker credentials go into the container: no `~/.gitconfig`, no SSH agent, no credential helper, no VS Code git sign-in. Code in the container, Claude Code included, can't commit as you or push anywhere, and because `.git` is read-only there, it can't plant a hook or config entry that would run on the host when you commit. **Make commits from a host terminal.**

How that is enforced:

- `./dev` and `compose.yaml` never pass them in.
- `./dev code` starts VS Code with `SSH_AUTH_SOCK` removed, so the Dev Containers extension has no agent to forward. A VS Code instance that is already running would keep its own environment, so `./dev code` refuses to start while any VS Code window is open.
- Your host user settings stop git config and credential-helper forwarding. The project's `.vscode/settings.json` and `devcontainer.json` turn off VS Code's git sign-in.
- `.git` is mounted read-only in every container.
- Every time VS Code attaches, and in every interactive shell, [.devcontainer/scripts/check-no-credentials](.devcontainer/scripts/check-no-credentials) runs and shows a large banner if it finds an agent socket, a key in `/root/.ssh`, a git identity, credential helper or token in a remote URL (any config scope), VS Code's git askpass, or Docker credentials. If you see the banner, close every VS Code window and reopen with `./dev code`.

## 5. Debugging and hardware

### SWD probes

The tools, in order of use:

- **pyOCD**, the main flasher. It can load the CMSIS flash algorithms that come with the BlueX SDK: `tools/bluex/prog_tool_v2/BlueX/APOLLO_00_1V8.FLM` and `APOLLO_00_3V3.FLM`, in the `references/bx3-sdk` submodule (SDK3 v3.3.6). Defining the RF03 as a pyOCD target from them is phase 1 work.
- **OpenOCD**, the backup GDB server. It's built with libusb-based hidapi, so CMSIS-DAP v1 works through `/dev/bus/usb`.
- **probe-rs**, for fast RTT. **CMSIS-DAP v2 probes only** (the Raspberry Pi Debug Probe and Picoprobe): probe-rs reaches v1 (HID) probes only through `/dev/hidraw*`, which the container doesn't get. Use pyOCD or OpenOCD with a v1 probe.

```bash
pyocd list                                    # probes pyOCD can see
pyocd gdbserver --target cortex_m --persist   # GDB server on port 3333
pyocd rtt --target cortex_m                   # RTT log (finds the control block in RAM)

openocd -f interface/cmsis-dap.cfg -c "transport select swd" -c "adapter speed 1000" \
        -c "swd newdap rf03 cpu -enable" -c "dap create rf03.dap -chain-position rf03.cpu" \
        -c "target create rf03.cpu cortex_m -dap rf03.dap"

probe-rs list
probe-rs info
target-gen elf <flash-algorithm.elf> <out.yaml>   # flash algorithm into a probe-rs target

gdb-multiarch build/fw-gcc/r03.elf -ex 'target extended-remote :3333'
```

`cortex_m` is pyOCD's generic Cortex-M target: halting, stepping and memory access work, and flash programming needs the RF03 target. The Cortex-M0 has 4 hardware breakpoints, 2 watchpoints and no SWO, which is why logging uses RTT.

To check every plugged-in probe and the phone from inside the container:

```bash
./dev test hardware     # each test skips if its device isn't plugged in
```

Each `./dev test hardware` starts a fresh container, so to check that a replugged device appears in a container that is already running (the VS Code case), run the suite twice in one shell:

```bash
./dev shell
bats .devcontainer/tests/hardware.bats      # devices plugged in
# unplug and replug every device, then:
bats .devcontainer/tests/hardware.bats      # must pass again in the same container
```

### Logic analyser

An fx2lafw analyser (Saleae clone) works with `sigrok-cli` and PulseView. It captures the I²C traffic between the RF03 and its sensors on the bench ring (the VC30F is at 7-bit address `0x33`):

```bash
sigrok-cli --scan
./dev gui pulseview
```

### Phone

`adb` and scrcpy run in the container, over USB or wireless debugging:

```bash
adb devices                       # accept the authorisation prompt on the phone the first time
./dev gui scrcpy                  # mirror and control the phone; audio stays on the phone (--no-audio)
adb pair <ip>:<port>              # wireless: pair once, using the code from the phone's Wireless debugging screen
adb connect <ip>:<port>
```

### GUIs

`./dev gui ghidra`, `./dev gui pulseview`, `./dev gui wireshark` and `./dev gui scrcpy` show on your desktop through X11 (XWayland). The container uses your host name and X cookie, which `./dev env` refreshes on every command, so it keeps working across logins. In VS Code's container terminal you can also start them directly (`ghidra &`).

- **Ghidra:** reverse engineering the stock firmware. Keep projects under `docs/re/`.
- **PulseView:** I²C captures from the logic analyser.
- **Wireshark:** Bluetooth snoop logs of Gadgetbridge syncing a stock ring. It warns that it's running as root: inside a rootless container that root is your own user, so the warning doesn't apply.

### Ghidra with Claude Code (GhidraMCP)

[GhidraMCP](https://github.com/bethington/ghidra-mcp) lets Claude Code drive the Ghidra you have open: it reads the decompiler output and renames functions, sets types and adds comments, and you watch the changes appear. It has two parts, both pinned in `dev`:

- **The Ghidra plugin**, installed in `/opt/ghidra` for every user. It serves the open program over a Unix socket (`/tmp/ghidra-mcp-root/`) and on `127.0.0.1:8089`, inside the container only.
- **The MCP bridge**, `bridge-mcp-ghidra`. Claude Code starts it from the project's [.mcp.json](.mcp.json) and asks you once to approve the `ghidra` server.

Ghidra and Claude Code must run in **the same container**, because the socket is in the container's `/tmp`. So start Ghidra from VS Code's container terminal, not with `./dev gui ghidra`, which uses a separate container:

```bash
ghidra &
```

**Once,** enable the plugin. In the project window, choose **File > Configure**, click **Configure** under **Utility**, and tick **GhidraMCPPlugin**. The setting is kept in the `fossring-ghidra-config` volume, so it survives rebuilds. Check that it answers with `curl -s http://127.0.0.1:8089/check_connection`.

Then open the program in the CodeBrowser. The stock firmware is `R02_3.00.06_240523.bin` in [docs/re/ghidra/](docs/re/ghidra/). Claude Code finds the running Ghidra by itself.

- **Scripts stay off:** the endpoints that run arbitrary Ghidra scripts are disabled unless `GHIDRA_MCP_ALLOW_SCRIPTS=1` is set, and it isn't.
- **Without the GUI**, `ghidra-mcp-headless --file <binary>` serves a program the same way (`--help` for options). The image tests use it.
- **Saving:** changes made through the plugin are ordinary Ghidra edits. Save the program in Ghidra (Ctrl+S) to keep them; Claude Code saves its own changes with the plugin's `save_program`.

### Ghidra projects in git

Ghidra's project databases are binary and rewritten on every save, so git ignores them (`docs/re/ghidra/*.gpr`, `*.rep/`). Git keeps a text export instead, in [docs/re/ghidra/export/](docs/re/ghidra/export/): each program as Ghidra XML (`<program>.xml`), its raw bytes (`<program>.bytes`) and a sidecar (`<program>.sidecar`), so a rename or comment shows up as a one-line diff.

- **The export is automatic.** When Ghidra exits, the `ghidra` launcher runs `tools/ghidra-project export`, which writes only the files that changed. Only saved work is exported; a program closed without saving isn't. Exit Ghidra before committing.
- **By hand:** `tools/ghidra-project export`. It needs Ghidra closed: an open project is skipped with a message (exit status 3), because Ghidra locks it.
- **Fresh clone, or a lost project:** `tools/ghidra-project rebuild` recreates every project in `docs/re/ghidra/` from the export, then checks that the result exports back to exactly the committed text. It leaves an existing project alone unless you pass `--replace`, which first moves it to `docs/re/ghidra/backup/` (gitignored; delete old backups when you no longer need them).
- **The sidecar** holds what Ghidra's XML format leaves out, one sorted line per item: which function signatures are stored and which the decompiler infers, every stored signature in full (calling convention, types, storage), references made by analysis, stack references and local variables, flow overrides and call fixups, namespaces and classes (such as the `override::jmp_…` jump-table overrides) with the symbols in them, symbol sources, the order of the program tree, stack purge sizes, functions whose entry isn't code or that start with a jump inside themselves (Ghidra's XML loader would split those in two), the comments and references in overlay blocks (Ghidra's XML export keeps only the first of each there), the "Analyzed" flag, and the memory layout: every block with its type (from the file, byte-mapped, bit-mapped, initialized, uninitialized), permissions and overlay, and the original file's bytes, including patched bytes and file bytes no block shows. It's written by `ghidra_scripts/ExportSidecar.java`.
- **How a rebuild works:** `rebuild` imports only the XML's header, with a one-byte placeholder block because Ghidra won't import a program with no memory. `RebuildProgram.java` then removes the placeholder, recreates the original file's bytes (checked against their SHA-256) and every memory block as it was built, writes the bytes from the XML, and only then loads the XML's markup. `RestoreDefaultSignatures.java` and `ApplySidecar.java` follow. The rebuilt project reproduces the original's memory layout, program state, references and decompiled code exactly; this was checked on every program in both projects and on a plain ELF import, and the tests in `.devcontainer/tests/ghidra-project.bats` check it on every run. The XML loader's own messages about markup it can't place (which the sidecar then repairs) are shown as `note: XML loader:` lines.
- **What the export changes:** Ghidra 12.2's XML importer can't read byte-mapped memory blocks, so the XML stores each one as an ordinary block holding a copy of the bytes it maps, which keeps the XML importable on its own; the rebuild recreates the mapping from the sidecar. Timestamps, analysis timings and other bookkeeping are left out, and the repository path is written as `$REPO_ROOT`, so the export is the same on any machine.
- **A project that was analysed rather than rebuilt** (one you just imported) can take one or two rebuilds to settle, because Ghidra adds informational type comments. `rebuild` warns until it settles; after that, a rebuild reproduces the project exactly.

### Decompiled code as C files

`tools/ghidra-decompile` writes a program's decompiled code to [docs/re/ghidra/decompiled/](docs/re/ghidra/decompiled/README.md), as one file and split by topic, with headers and a compile check. It only reads the project, which must be closed in Ghidra.

- **Run:** `tools/ghidra-decompile Colmi-R02 R02_3.00.17_240903.bin`, or `tools/ghidra-decompile Colmi-RY03 RY03_3.00.28_250401.bin`. An existing output is left alone unless you pass `--replace`, which first moves it to `docs/re/ghidra/decompiled/backup/` (gitignored).
- **Grouping:** `tools/ghidra-decompile.toml` decides which file each function goes in, under `application/` (Colmi's code) or `vendor/` (SDK, sensor library, compiler runtime). It maps name prefixes to files for every program, and each program can add its own rules by address, address range or name, which win. Unnamed functions without a rule are placed by a guess, never in `vendor/`.
- **Code ranges:** a program's `code` key lists the address ranges to write. The R02 needs it because its boot code copies part of the flash to RAM and runs it there; the flash copy would decompile with wrong call targets, so only the RAM version is written.
- **Not automatic:** unlike the text export, it doesn't run when Ghidra exits, because the files may have been edited by hand.
- **Tests:** `.devcontainer/tests/ghidra-decompile.bats`, part of `./dev test dev`.

### Naming functions with a local language model (optional)

`tools/llm-name` asks a language model served by [Ollama](https://ollama.com) to name unnamed functions in a Ghidra program and give each a prototype with parameter names. It's optional and only needs an Ollama server you can reach over HTTP; nothing in the containers depends on it.

- **Set-up:** copy `tools/llm-name.toml.example` to `tools/llm-name.toml` (gitignored) and set `url` and `model`. `tools/llm-name check` confirms the server answers and has the model. Per-firmware briefs (the system prompt) are in `tools/llm-name-programs.toml`, which is committed.
- **What it sends to the server:** decompiled code of the firmware being named, its callers and callees, the names of known globals, and the brief. Nothing else from the repository or the machine.
- **Run:** with Ghidra closed, `tools/llm-name run Colmi-R02 R02_3.00.17_240903.bin`. It works outwards from the functions that already have names (`--rings`, default 3), or on a list of addresses (`--functions`), and asks in two passes (`--passes`): the names accepted in one pass are applied and become context for the next.
- **What gets applied:** answers the model marks high or medium confidence, if their name and prototype pass the checks. Medium ones get a "Model name review" bookmark. Every applied function gets a plate comment naming the model, the date and the confidence. Low-confidence answers are not applied; they're listed in `unresolved.tsv`.
- **Before it changes anything** it copies the project to `docs/re/ghidra/backup/`, and at the end it runs `tools/ghidra-project export`, so the result shows up as a diff to review before committing.
- **Logs:** every prompt and reply is kept in `docs/re/ghidra/llm-runs/<project>-<program>-<time>/` (gitignored), with `named.tsv` and `unresolved.tsv`.
- **Quality:** when all 243 names it gave in R02 3.00.17 were reviewed against the code (2026-12-24, `qwen4:35b-a3b`), 2 of the 35 high-confidence names and 58 of the 208 medium ones were wrong or misleading, and it left 116 of 359 functions unnamed. On RY03 3.00.28, where less was known beforehand, it did worse: the same review changed 12 of its 38 high-confidence names and 123 of the 180 medium ones, some only for consistency with the R02 or Realtek's SDK, and it left 168 of 386 unnamed. Wrong names come with confident explanations, so review all of them, not only the bookmarked ones.
- **Recording a review:** list each function's address, the right name or prototype (`=` keeps the model's) and a comment in a tab-separated file, and run `ghidra_scripts/ApplyReviewedNames.java` on it. It changes only functions the model named or that have no name, says in the plate comment that the name was reviewed, and removes the bookmark. Then run `tools/ghidra-project export`.
- **Tests:** `.devcontainer/tests/llm-name.bats`, against a fake Ollama server (`fixtures/fake_ollama.py`), part of `./dev test dev`.

## 6. Updating pins

[.devcontainer/pins.env](.devcontainer/pins.env) holds every version, URL and SHA-256. Don't hand-edit checksums; use the tool:

```bash
./dev update-pins --check          # table of current and latest; exit 1 if anything is out of date
./dev update-pins                  # rewrite every out-of-date pin
./dev update-pins scrcpy ghidra    # only these tools (names: ./dev update-pins --list)
./dev build && ./dev test ci && ./dev test dev
```

Notes:

- **Checksums** come from upstream where it publishes SHA-256 (GitHub release digests, Arm's `.sha256asc`, Gradle, Claude Code's manifest). Google publishes only SHA-1 for Android packages, so the tool downloads each one, checks the SHA-1 and records the SHA-256.
- **Versions only move forward.** Claude Code follows its `stable` channel.
- **The Ubuntu base** is re-pinned when its image digest changes; the apt snapshot moves to that day.
- **pyOCD is manual**, because its Python dependencies are pinned by hash too. The tool reports a new version; update it with:

  ```bash
  ./dev run bash -c 'python3 -m venv /tmp/pt && /tmp/pt/bin/pip install -q pip-tools &&
      echo "pyocd==NEW" > /tmp/in.txt &&
      /tmp/pt/bin/pip-compile --allow-unsafe --generate-hashes --strip-extras \
          --output-file=.devcontainer/requirements-pyocd.txt /tmp/in.txt'
  ```

  then set `PYOCD_VERSION=NEW` in `pins.env`.
- **GhidraMCP is manual** too. Its plugin must be built for the pinned Ghidra (the image build checks `extension.properties`), and its bridge is pinned by hash. The tool reports a new version with its URL and SHA-256; update it with:

  ```bash
  ./dev run bash -c 'python3 -m venv /tmp/pt && /tmp/pt/bin/pip install -q pip-tools &&
      echo "ghidra-mcp-bridge @ https://github.com/bethington/ghidra-mcp/releases/download/vNEW/ghidra_mcp_bridge-NEW-py3-none-any.whl" > /tmp/in.txt &&
      /tmp/pt/bin/pip-compile --allow-unsafe --generate-hashes --strip-extras \
          --output-file=.devcontainer/requirements-ghidra-mcp.txt /tmp/in.txt'
  ```

  then set the three `GHIDRA_MCP_*` lines in `pins.env` to what the tool printed. Bump Ghidra and GhidraMCP together.
- **The Android platform** pin also decides the app's compile SDK, so read the release notes before bumping it.
- **ATfE** has to stay compatible with the BlueX SDK, and the CodeQL CLI version follows what the coding-standards release supports.

The update tool's own tests run offline as part of `./dev test ci`.

## 7. Troubleshooting

**`dev: the Docker CLI is talking to the root daemon`** or **`can't reach the Docker daemon`.** Select the rootless daemon with `docker context use rootless` and `unset DOCKER_HOST`. If the user daemon isn't running: `systemctl --user status docker`, then `systemctl --user start docker`.

**USB permission denied, or a probe or phone missing in the container.** `lsusb` inside the container lists every device, accessible or not.
- Check the device's ACL on the host: `getfacl /dev/bus/usb/BBB/DDD` must show `user:<you>:rw-`.
- If it doesn't, the rules aren't installed or not loaded (see "udev rules"), or the device isn't in them (add it).
- `uaccess` needs a local desktop session; it doesn't apply over SSH alone.

**`adb` doesn't see the phone, or keeps disconnecting.** Another `adb` server, on the host or in another container, holds the phone. Stop it (`adb kill-server` wherever it runs) and keep `adb` off the host. Also check that the phone shows "USB debugging connected" and that you accepted its authorisation prompt.

**GUI errors: `cannot open display`, `Authorization required` or `No protocol specified`.**
- Run from a terminal inside your desktop session, so `DISPLAY` and `XAUTHORITY` are set; `./dev gui` refuses without a display (exit 3).
- After logging out and back in, any command (or `./dev env`) refreshes the cookie path in `.devcontainer/.env`. A VS Code container started before the new login needs **Dev Containers: Rebuild Container** or a restart.
- Under Wayland, make sure XWayland is running (`ls /tmp/.X11-unix/`).

**The credentials banner when VS Code attaches.** VS Code was started with your SSH agent. Close every VS Code window and run `./dev code`.

**A build fails with `fetch: SHA-256 mismatch`.** Upstream changed a file behind a version. Don't edit the hash by hand: run `./dev update-pins --check` and find out why the file changed.
