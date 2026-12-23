#!/usr/bin/env bats
# Self-tests for the dev image. Run with: .devcontainer/tests/run-tests dev

setup_file() {
    export DC
    DC=$(cd "$BATS_TEST_DIRNAME/.." && pwd)
    export SMOKE="$DC/tests/smoke"
    export SMOKE_BUILD_ROOT="$BATS_FILE_TMPDIR/build"
}

setup() {
    # shellcheck disable=SC1091
    set -a; source "$DC/pins.env"; set +a
}

# --- debug and flash tools ------------------------------------------------

@test "OpenOCD is built from the pinned commit" {
    run openocd --version
    [[ "$output" == *"g${OPENOCD_COMMIT:0:7}"* ]]
}

@test "OpenOCD uses the libusb flavour of hidapi, not hidraw" {
    run ldd "$(command -v openocd)"
    [[ "$output" == *"libhidapi-libusb"* ]]
    [[ "$output" != *"libhidapi-hidraw"* ]]
}

@test "OpenOCD has the CMSIS-DAP driver and looks for a probe" {
    run openocd -c 'adapter driver cmsis-dap' -c 'transport select swd' -c 'init'
    [ "$status" -ne 0 ]
    [[ "$output" == *"CMSIS-DAP"* ]]
    [[ "$output" != *"invalid command name"* ]]
}

@test "pyOCD matches the pin and can list probes" {
    run pyocd --version
    [ "$output" = "$PYOCD_VERSION" ]
    run pyocd list
    [ "$status" -eq 0 ]
}

@test "probe-rs matches the pin and can list probes" {
    run probe-rs --version
    [[ "$output" == *"$PROBE_RS_VERSION"* ]]
    run probe-rs list
    [ "$status" -eq 0 ]
}

@test "target-gen is available to import .FLM flash algorithms" {
    run target-gen --help
    [ "$status" -eq 0 ]
    [[ "$output" == *"arm"* ]]
}

@test "gdb-multiarch knows the Cortex-M0 architecture" {
    run gdb-multiarch -batch -ex 'set architecture armv6-m'
    [ "$status" -eq 0 ]
}

# --- reverse engineering --------------------------------------------------

@test "Ghidra imports the smoke firmware as ARM Cortex (Thumb)" {
    cmake --preset fw-gcc -S "$SMOKE" >/dev/null
    cmake --build "$SMOKE_BUILD_ROOT/fw-gcc" >/dev/null
    run analyzeHeadless "$BATS_TEST_TMPDIR" smoke -import "$SMOKE_BUILD_ROOT/fw-gcc/smoke_fw.elf" \
        -processor ARM:LE:32:Cortex -noanalysis -deleteProject
    [ "$status" -eq 0 ]
    [[ "$output" == *"Import succeeded"* ]]
    [[ "$output" == *"ARM:LE:32:Cortex"* ]]
}

@test "GhidraMCP plugin is installed for this Ghidra version" {
    ext=/opt/ghidra/Ghidra/Extensions/GhidraMCP
    grep -qx "version=$GHIDRA_VERSION" "$ext/extension.properties"
    [ -f "$ext/lib/GhidraMCP-$GHIDRA_MCP_VERSION.jar" ]
}

@test "GhidraMCP bridge matches the pin" {
    run /opt/ghidra-mcp/bin/python -c 'import importlib.metadata as m; print(m.version("ghidra-mcp-bridge"))'
    [ "$output" = "$GHIDRA_MCP_VERSION" ]
    run bridge-mcp-ghidra --help
    [ "$status" -eq 0 ]
}

@test "GhidraMCP bridge reaches Ghidra over MCP and lists the smoke firmware's functions" {
    cmake --preset fw-gcc -S "$SMOKE" >/dev/null
    cmake --build "$SMOKE_BUILD_ROOT/fw-gcc" >/dev/null
    # A private socket directory, so a Ghidra the owner has open isn't found.
    export TMPDIR="$BATS_TEST_TMPDIR/rt"
    mkdir -p "$TMPDIR"
    ghidra-mcp-headless --file "$SMOKE_BUILD_ROOT/fw-gcc/smoke_fw.elf" >"$BATS_TEST_TMPDIR/server.log" 2>&1 &
    server=$!
    for _ in $(seq 120); do
        ls "$TMPDIR"/ghidra-mcp-root/*.sock >/dev/null 2>&1 && break
        sleep 1
    done
    run timeout 120 python3 -I "$DC/tests/fixtures/mcp_probe.py" find_functions '{}' -- bridge-mcp-ghidra
    kill "$server"
    wait "$server" || true
    echo "$output"
    [ "$status" -eq 0 ]
    [[ "$output" == *'"name":"Reset_Handler"'* ]]
    [[ "$output" == *'"name":"app_main"'* ]]
}

@test "sigrok decodes an I2C write to the VC30F address 0x33" {
    python3 "$DC/tests/fixtures/make_i2c_vcd.py" "$BATS_TEST_TMPDIR/i2c.vcd" 0x33
    run sigrok-cli -I vcd -i "$BATS_TEST_TMPDIR/i2c.vcd" -P i2c:scl=scl:sda=sda -A i2c=address-write
    [ "$status" -eq 0 ]
    [[ "$output" == *"Address write: 33"* ]]
}

@test "tshark reads a Bluetooth HCI snoop log" {
    python3 "$DC/tests/fixtures/make_btsnoop.py" "$BATS_TEST_TMPDIR/hci.btsnoop"
    run tshark -r "$BATS_TEST_TMPDIR/hci.btsnoop"
    [ "$status" -eq 0 ]
    [[ "$output" == *"HCI_CMD"* ]]
    [[ "$output" == *"Reset"* ]]
}

@test "pdftotext extracts the text of a PDF (for datasheets)" {
    python3 "$DC/tests/fixtures/make_pdf.py" "$BATS_TEST_TMPDIR/sheet.pdf" "FOSSRing poppler check"
    run pdftotext -layout "$BATS_TEST_TMPDIR/sheet.pdf" -
    [ "$status" -eq 0 ]
    [[ "$output" == *"FOSSRing poppler check"* ]]
}

# --- GUIs start (headless, under Xvfb) ------------------------------------
# A GUI still running when timeout stops it (exit 124) started without error.
# Whether it shows on the real desktop is checked by the owner.

@test "Ghidra GUI starts" {
    # No FOSSRING_ROOT: the launcher must not export the real projects here.
    FOSSRING_ROOT= run timeout 30 xvfb-run -a ghidra
    [ "$status" -eq 124 ]
}

@test "PulseView GUI starts" {
    run timeout 15 xvfb-run -a pulseview
    [ "$status" -eq 124 ]
}

@test "Wireshark GUI starts" {
    run timeout 15 xvfb-run -a wireshark
    [ "$status" -eq 124 ]
}

# --- Claude Code ----------------------------------------------------------

@test "Claude Code matches the pin and its auto-updater is off" {
    run claude --version
    [[ "$output" == *"$CLAUDE_CODE_VERSION"* ]]
    [ "$DISABLE_AUTOUPDATER" = "1" ]
}
