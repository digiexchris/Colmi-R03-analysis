#!/usr/bin/env bats
# tools/ghidra-project: Ghidra projects kept in git as a text export.
# Runs in the dev image, on a throwaway project made from the smoke firmware.

setup_file() {
    export DC ROOT TOOL BASE
    DC=$(cd "$BATS_TEST_DIRNAME/.." && pwd)
    ROOT=$(cd "$DC/.." && pwd)
    TOOL="$ROOT/tools/ghidra-project"
    export SMOKE_BUILD_ROOT="$BATS_FILE_TMPDIR/build"
    cmake --preset fw-gcc -S "$DC/tests/smoke" >/dev/null
    cmake --build "$SMOKE_BUILD_ROOT/fw-gcc" >/dev/null
    # A project as someone would leave it: analysed, annotated, with a byte-mapped
    # block, plus one of each thing the XML export leaves out (SidecarSmoke).
    BASE="$BATS_FILE_TMPDIR/base"
    mkdir -p "$BASE"
    analyzeHeadless "$BASE" Smoke -import "$SMOKE_BUILD_ROOT/fw-gcc/smoke_fw.elf" \
        -processor ARM:LE:32:Cortex -scriptPath "$DC/tests/fixtures" \
        -postScript AnnotateSmoke.java -postScript SidecarSmoke.java >"$BATS_FILE_TMPDIR/base.log" 2>&1
}

setup() {
    # Each test works on its own copy of the base project.
    WORK="$BATS_TEST_TMPDIR/ghidra"
    cp -r "$BASE" "$WORK"
    XML="$WORK/export/Smoke/smoke_fw.elf.xml"
}

@test "export writes each program as XML plus its bytes and its sidecar" {
    run "$TOOL" export --root "$WORK"
    echo "$output"
    [ "$status" -eq 0 ]
    [[ "$output" == *"exported Smoke: 0 changed, 3 added, 0 removed"* ]]
    [ -s "$XML" ]
    [ -s "$WORK/export/Smoke/smoke_fw.elf.bytes" ]
    [ -s "$WORK/export/Smoke/smoke_fw.elf.sidecar" ]
    grep -q 'NAME="SMOKE_RunApplication"' "$XML"
    grep -q 'Annotated by AnnotateSmoke' "$XML"
    grep -q 'NAME="SmokeRecord"' "$XML"
}

@test "the export is normalised: byte-mapped blocks copied, no timestamps or bookkeeping" {
    "$TOOL" export --root "$WORK"
    grep -q '<MEMORY_SECTION NAME="RAM_MIRROR"' "$XML"
    ! grep -q '<BYTE_MAPPED' "$XML"
    ! grep -q 'TIMESTAMP=' "$XML"
    ! grep -q 'BYTES_PURGED=' "$XML"
    ! grep -q 'Analysis Times' "$XML"
    # Every bytes reference names the committed bytes file.
    [ "$(grep -o 'FILE_NAME="[^"]*"' "$XML" | sort -u)" = 'FILE_NAME="smoke_fw.elf.bytes"' ]
}

@test "exporting an unchanged project rewrites nothing" {
    "$TOOL" export --root "$WORK"
    before=$(stat -c %Y "$XML")
    sleep 1
    run "$TOOL" export --root "$WORK"
    [ "$status" -eq 0 ]
    [[ "$output" == *"Smoke: export unchanged"* ]]
    [ "$(stat -c %Y "$XML")" = "$before" ]
    run "$TOOL" export --root "$WORK" --quiet
    [ -z "$output" ]
}

@test "a rebuild from the export reproduces the project, and settles to an exact copy" {
    "$TOOL" export --root "$WORK"
    fresh="$BATS_TEST_TMPDIR/fresh"
    mkdir -p "$fresh"
    cp -r "$WORK/export" "$fresh/"
    run "$TOOL" rebuild --root "$fresh"
    echo "$output"
    [[ "$output" == *"rebuilt Smoke (1 programs)"* ]]
    [ -f "$fresh/Smoke.gpr" ]
    grep -q 'NAME="SMOKE_RunApplication"' "$fresh/export/Smoke/smoke_fw.elf.xml"
    # A project that was analysed rather than rebuilt can take a pass or two to
    # settle (Ghidra adds type comments); the tool warns while it does. Once
    # settled, a rebuild reproduces it exactly.
    for _ in 1 2 3; do
        "$TOOL" export --root "$fresh"
        run "$TOOL" rebuild --root "$fresh" --replace
        echo "$output"
        [[ "$output" == *"Smoke: rebuilt project matches the export"* ]] && break
    done
    [ "$status" -eq 0 ]
    run "$TOOL" rebuild --root "$fresh" --replace
    [ "$status" -eq 0 ]
    [[ "$output" == *"Smoke: rebuilt project matches the export"* ]]
    grep -q 'NAME="SMOKE_RunApplication"' "$fresh/export/Smoke/smoke_fw.elf.xml"
}

signature_report() {  # root project -> fixture output: counts, then the unstored names
    analyzeHeadless "$1" "$2" -process -readOnly -noanalysis -scriptPath "$DC/tests/fixtures" \
        -postScript SignatureSources.java 2>&1 | grep -oE '(unstored=[0-9]+ locked_empty=[0-9]+|UNSTORED.*\))' \
        | sed 's/ (GhidraScript)//'
}

@test "a rebuild keeps unstored signatures unstored, so the decompiler still infers parameters" {
    before=$(signature_report "$WORK" Smoke)
    echo "before: $before"
    [[ "$before" =~ unstored=([0-9]+) ]] && [ "${BASH_REMATCH[1]}" -gt 0 ]
    [[ "$before" == *"locked_empty=0"* ]]
    "$TOOL" export --root "$WORK"
    fresh="$BATS_TEST_TMPDIR/fresh"
    mkdir -p "$fresh"
    cp -r "$WORK/export" "$fresh/"
    # The first rebuild of an analysed project may warn that it exports
    # differently while it settles; that's the other test's subject.
    run "$TOOL" rebuild --root "$fresh"
    [[ "$output" == *"rebuilt Smoke (1 programs)"* ]]
    after=$(signature_report "$fresh" Smoke)
    echo "after: $after"
    # No function is locked to an empty signature, and every function that had
    # no stored signature still has none.
    [[ "$after" == *"locked_empty=0"* ]]
    for name in $(sed -n 's/^UNSTORED//p' <<<"$before"); do
        [[ " $(sed -n 's/^UNSTORED//p' <<<"$after") " == *" $name "* ]]
    done
}

program_state() {  # root project out: everything a rebuild must reproduce, decompile included
    analyzeHeadless "$1" "$2" -process -readOnly -noanalysis -scriptPath "$DC/tests/fixtures" \
        -postScript ProgramState.java "$3" 2>&1 | grep -q 'PROGRAM STATE'
}

@test "a rebuild reproduces what the XML leaves out, from the sidecar, down to the decompiled code" {
    program_state "$WORK" Smoke "$BATS_TEST_TMPDIR/before"
    "$TOOL" export --root "$WORK"
    sidecar="$WORK/export/Smoke/smoke_fw.elf.sidecar"
    # The fixture gave the program one of each kind of line.
    for kind in SIGSRC VARS FIXUP FLOW REF STKREF NS SYM TREE PROGOPT BLOCK FILEBYTES FBORIG; do
        grep -q "^$kind " "$sidecar" || { echo "no $kind line"; false; }
    done
    grep -qE '^SYM [0-9a-f]+ Label:0 USER_DEFINED [01] @[0-9a-f]+::override::jmp_[0-9a-f]+ :: case_1 :: ' "$sidecar"
    grep -q '^FUNCBODY 30000000 USER_DEFINED 30000000-30000009 SMOKE_CountDown$' "$sidecar"
    # The memory as built: a byte-mapped block and blocks loaded from the file.
    grep -qE '^BLOCK ram:20000000 0x[0-9a-f]+ [-rwx]{3} (true|false) (true|false) 0x0\+0x[0-9a-f]+=mapped:ram:[0-9a-f]+:1:1 :: RAM_MIRROR :: ' "$sidecar"
    grep -qE '^BLOCK .*=file:0:0x[0-9a-f]+ :: ' "$sidecar"
    fresh="$BATS_TEST_TMPDIR/fresh"
    mkdir -p "$fresh"
    cp -r "$WORK/export" "$fresh/"
    run "$TOOL" rebuild --root "$fresh"
    echo "$output"
    [[ "$output" == *"rebuilt Smoke (1 programs)"* ]]
    program_state "$fresh" Smoke "$BATS_TEST_TMPDIR/after"
    run diff "$BATS_TEST_TMPDIR/before" "$BATS_TEST_TMPDIR/after"
    echo "$output" | head -40
    [ "$status" -eq 0 ]
}

@test "a plain ELF import, with overlays, a class and a demangled signature, rebuilds exactly" {
    # A plain import has what the Smoke fixture lacks: the demangler's class
    # smoke and its __thiscall signature on smoke::sum, and the ELF file's
    # metadata blocks (not loaded, in overlays) with their comments and
    # references, which Ghidra's XML export drops.
    plain="$BATS_TEST_TMPDIR/plain"
    mkdir -p "$plain"
    analyzeHeadless "$plain" Plain -import "$SMOKE_BUILD_ROOT/fw-gcc/smoke_fw.elf" \
        -processor ARM:LE:32:Cortex >/dev/null 2>&1
    run "$TOOL" export --root "$plain"
    echo "$output"
    [ "$status" -eq 0 ]
    [[ "$output" != *"warning"* ]]
    sidecar="$plain/export/Plain/smoke_fw.elf.sidecar"
    for kind in SIGNATURE OVREF OVCMT BLOCK FILEBYTES; do
        grep -q "^$kind " "$sidecar" || { echo "no $kind line"; false; }
    done
    grep -qE '^BLOCK OTHER:[0-9a-f]+ .* :: \.symtab :: \.symtab :: ' "$sidecar"
    program_state "$plain" Plain "$BATS_TEST_TMPDIR/before"
    fresh="$BATS_TEST_TMPDIR/fresh"
    mkdir -p "$fresh"
    cp -r "$plain/export" "$fresh/"
    run "$TOOL" rebuild --root "$fresh" Plain
    echo "$output"
    [[ "$output" == *"Plain: rebuilt project matches the export"* ]]
    program_state "$fresh" Plain "$BATS_TEST_TMPDIR/after"
    grep -qE '^MEMBLOCK \.symtab .* loaded=false overlay=true ' "$BATS_TEST_TMPDIR/after"
    run diff "$BATS_TEST_TMPDIR/before" "$BATS_TEST_TMPDIR/after"
    echo "$output" | head -40
    [ "$status" -eq 0 ]
}

@test "rebuild leaves an existing project alone without --replace" {
    "$TOOL" export --root "$WORK"
    run "$TOOL" rebuild --root "$WORK"
    [ "$status" -eq 1 ]
    [[ "$output" == *"Smoke.gpr exists; pass --replace"* ]]
    [ ! -d "$WORK/backup" ]
}

@test "rebuild --replace moves the old project to backup/" {
    "$TOOL" export --root "$WORK"
    run "$TOOL" rebuild --root "$WORK" --replace
    echo "$output"
    [[ "$output" == *"moved the old Smoke project to"* ]]
    ls -d "$WORK"/backup/Smoke-*/Smoke.rep
    [ -f "$WORK/Smoke.gpr" ]
}

@test "export skips a project that Ghidra has open and says so" {
    "$TOOL" export --root "$WORK"
    cp "$XML" "$BATS_TEST_TMPDIR/before.xml"
    analyzeHeadless "$WORK" Smoke -process -readOnly -noanalysis -scriptPath "$DC/tests/fixtures" \
        -postScript HoldProject.java 60 >"$BATS_TEST_TMPDIR/hold.log" 2>&1 &
    holder=$!
    for _ in $(seq 60); do
        grep -q 'HoldProject.java' "$BATS_TEST_TMPDIR/hold.log" 2>/dev/null && break
        sleep 1
    done
    run "$TOOL" export --root "$WORK"
    kill "$holder"; wait "$holder" || true
    echo "$output"
    [ "$status" -eq 3 ]
    [[ "$output" == *"Smoke: not exported, the project is open in Ghidra"* ]]
    cmp "$XML" "$BATS_TEST_TMPDIR/before.xml"
}

@test "rebuild --replace refuses a project that Ghidra has open" {
    "$TOOL" export --root "$WORK"
    analyzeHeadless "$WORK" Smoke -process -readOnly -noanalysis -scriptPath "$DC/tests/fixtures" \
        -postScript HoldProject.java 60 >"$BATS_TEST_TMPDIR/hold.log" 2>&1 &
    holder=$!
    for _ in $(seq 60); do
        grep -q 'HoldProject.java' "$BATS_TEST_TMPDIR/hold.log" 2>/dev/null && break
        sleep 1
    done
    run "$TOOL" rebuild --root "$WORK" --replace
    kill "$holder"; wait "$holder" || true
    echo "$output"
    [ "$status" -eq 1 ]
    [[ "$output" == *"Smoke: not rebuilt, the project is open in Ghidra"* ]]
    [ -f "$WORK/Smoke.gpr" ]
    [ ! -d "$WORK/backup" ]
}

@test "a stale lock file left by a crash doesn't block a rebuild" {
    "$TOOL" export --root "$WORK"
    echo stale > "$WORK/Smoke.lock"
    run "$TOOL" rebuild --root "$WORK" --replace
    echo "$output"
    [[ "$output" == *"moved the old Smoke project to"* ]]
}

@test "with no projects, export does nothing and keeps an existing export" {
    "$TOOL" export --root "$WORK"
    rm -rf "$WORK/Smoke.gpr" "$WORK/Smoke.rep"
    run "$TOOL" export --root "$WORK"
    [ "$status" -eq 0 ]
    [ -s "$XML" ]
}

@test "the ghidra launcher exports when the GUI exits" {
    fake="$BATS_TEST_TMPDIR/repo"
    mkdir -p "$fake/tools"
    printf '#!/bin/sh\necho "$@" > "%s/called"\n' "$fake" > "$fake/tools/ghidra-project"
    chmod +x "$fake/tools/ghidra-project"
    FOSSRING_ROOT="$fake" xvfb-run -a ghidra >"$BATS_TEST_TMPDIR/gui.log" 2>&1 &
    launcher=$!
    # Close Ghidra the way the window would: end its Java process, found among
    # this launcher's descendants so no other Ghidra is touched.
    java=""
    for _ in $(seq 60); do
        java=$(descendants "$launcher" | while read -r p; do
            grep -qa ghidra.GhidraRun "/proc/$p/cmdline" 2>/dev/null && echo "$p"; done | head -1)
        [ -n "$java" ] && break
        sleep 1
    done
    [ -n "$java" ]
    sleep 5
    kill "$java"
    timeout 60 tail --pid="$launcher" -f /dev/null
    [ "$(cat "$fake/called")" = "export --quiet" ]
}

descendants() {
    local child
    for child in $(pgrep -P "$1"); do
        echo "$child"
        descendants "$child"
    done
}
