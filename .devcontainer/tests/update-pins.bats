#!/usr/bin/env bats
# tools/update-pins against an offline fixture built from the current pins.

setup() {
    ROOT=$(cd "$BATS_TEST_DIRNAME/../.." && pwd)
    UP="$ROOT/tools/update-pins"
    PINS="$BATS_TEST_TMPDIR/pins.env"
    FIX="$BATS_TEST_TMPDIR/upstream.json"
    cp "$ROOT/.devcontainer/pins.env" "$PINS"
    python3 -I "$BATS_TEST_DIRNAME/fixtures/make_upstream.py" "$PINS" "$FIX"
}

# Edits the fixture with a Python expression on f (the parsed JSON).
fixture_edit() {
    python3 -I -c 'import json,sys; p=sys.argv[1]; f=json.load(open(p)); exec(sys.argv[2]); json.dump(f, open(p,"w"))' "$FIX" "$1"
}

changed_keys() {
    diff "$ROOT/.devcontainer/pins.env" "$PINS" | sed -n 's/^> \([A-Z0-9_]*\)=.*/\1/p' | sort | tr '\n' ' '
}

@test "--check reports the one outdated pin and exits 1" {
    run python3 -I "$UP" --check --pins "$PINS" --from-fixture "$FIX"
    echo "$output"
    [ "$status" -eq 1 ]
    [[ "$output" =~ scrcpy\ +[0-9.]+\ +[0-9.]+\ +out\ of\ date ]]
    [ "$(grep -c 'out of date' <<<"$output")" -eq 1 ]
    cmp -s "$ROOT/.devcontainer/pins.env" "$PINS"
}

@test "every tool but scrcpy is up to date (decoys skipped, no downgrade)" {
    run python3 -I "$UP" --check --pins "$PINS" --from-fixture "$FIX"
    [ "$(grep -c 'up to date' <<<"$output")" -eq "$(( $(python3 -I "$UP" --list | wc -l) - 1 ))" ]
    [[ "$output" =~ claude-code.*up\ to\ date ]]
    [[ "$output" != *unresolved* ]]
}

@test "rewriting one tool changes only its three lines" {
    run python3 -I "$UP" --pins "$PINS" --from-fixture "$FIX" scrcpy
    echo "$output"
    [ "$status" -eq 0 ]
    [ "$(changed_keys)" = "SCRCPY_SHA256 SCRCPY_URL SCRCPY_VERSION " ]
    [ "$(diff "$ROOT/.devcontainer/pins.env" "$PINS" | grep -c '^>')" -eq 3 ]
    grep -qx "SCRCPY_SHA256=$(printf '5%.0s' {1..64})" "$PINS"
}

@test "rewriting all tools changes only the outdated one" {
    run python3 -I "$UP" --pins "$PINS" --from-fixture "$FIX"
    echo "$output"
    [ "$status" -eq 0 ]
    [ "$(changed_keys)" = "SCRCPY_SHA256 SCRCPY_URL SCRCPY_VERSION " ]
}

@test "an unreachable upstream is listed, its lines untouched, exit 2" {
    fixture_edit 'del f["responses"]["https://api.github.com/repos/Genymobile/scrcpy/releases?per_page=100"]'
    run python3 -I "$UP" --pins "$PINS" --from-fixture "$FIX"
    echo "$output"
    [ "$status" -eq 2 ]
    [[ "$output" == *"unresolved, left unchanged: scrcpy"* ]]
    cmp -s "$ROOT/.devcontainer/pins.env" "$PINS"
}

@test "an Android package whose SHA-1 doesn't match Google's is refused" {
    fixture_edit 'u=[k for k in f["hashes"] if "android-ndk" in k][0]; f["hashes"][u]["sha1"]="0"*40'
    run python3 -I "$UP" --check --pins "$PINS" --from-fixture "$FIX" android-ndk
    echo "$output"
    [ "$status" -eq 2 ]
    [[ "$output" == *"SHA-1 mismatch"* ]]
}

@test "pyOCD is reported as a manual update and not rewritten" {
    fixture_edit 'f["responses"]["https://pypi.org/pypi/pyocd/json"]["info"]["version"]="99.0.0"'
    run python3 -I "$UP" --pins "$PINS" --from-fixture "$FIX" pyocd
    echo "$output"
    [ "$status" -eq 2 ]
    [[ "$output" == *"manual: pyocd"*"requirements-pyocd.txt"* ]]
    cmp -s "$ROOT/.devcontainer/pins.env" "$PINS"
}

@test "GhidraMCP is reported as a manual update and not rewritten" {
    fixture_edit 'r=f["responses"]["https://api.github.com/repos/bethington/ghidra-mcp/releases?per_page=100"]; r.insert(0, {"tag_name": "v99.0.0", "draft": False, "prerelease": False, "assets": [{"name": "GhidraMCP-99.0.0.zip", "browser_download_url": "https://example.invalid/GhidraMCP-99.0.0.zip", "digest": "sha256:" + "6"*64}]})'
    run python3 -I "$UP" --pins "$PINS" --from-fixture "$FIX" ghidra-mcp
    echo "$output"
    [ "$status" -eq 2 ]
    [[ "$output" == *"manual: ghidra-mcp"*"requirements-ghidra-mcp.txt"*"GHIDRA_MCP_VERSION=99.0.0"* ]]
    cmp -s "$ROOT/.devcontainer/pins.env" "$PINS"
}

@test "an unknown tool name exits 64" {
    run python3 -I "$UP" --check --pins "$PINS" --from-fixture "$FIX" nosuchtool
    [ "$status" -eq 64 ]
}

@test "a pins file missing one of a tool's keys leaves that tool alone, exit 2" {
    sed -i '/^SCRCPY_SHA256=/d' "$PINS"
    cp "$PINS" "$BATS_TEST_TMPDIR/before"
    run python3 -I "$UP" --pins "$PINS" --from-fixture "$FIX" scrcpy
    echo "$output"
    [ "$status" -eq 2 ]
    [[ "$output" == *"missing ['SCRCPY_SHA256']"* ]]
    cmp -s "$BATS_TEST_TMPDIR/before" "$PINS"
}
