#!/usr/bin/env bats
# tools/ghidra-decompile: writes a program's decompiled code as C files by topic.
# Runs in the dev image, on a throwaway project made from the smoke firmware.

setup_file() {
    export DC ROOT TOOL BASE
    DC=$(cd "$BATS_TEST_DIRNAME/.." && pwd)
    ROOT=$(cd "$DC/.." && pwd)
    TOOL="$ROOT/tools/ghidra-decompile"
    local build="$BATS_FILE_TMPDIR/build"
    SMOKE_BUILD_ROOT="$build" cmake --preset fw-gcc -S "$DC/tests/smoke" >/dev/null
    cmake --build "$build/fw-gcc" >/dev/null
    BASE="$BATS_FILE_TMPDIR/base"
    mkdir -p "$BASE"
    analyzeHeadless "$BASE" Smoke -import "$build/fw-gcc/smoke_fw.elf" -processor ARM:LE:32:Cortex \
        -scriptPath "$DC/tests/fixtures" -postScript AnnotateSmoke.java >"$BATS_FILE_TMPDIR/base.log" 2>&1
    cat >"$BATS_FILE_TMPDIR/modules.toml" <<'TOML'
[files."app/smoke"]
about = "The smoke test application"
prefixes = ["SMOKE"]
TOML
    export MODULES="$BATS_FILE_TMPDIR/modules.toml"
}

setup() {
    WORK="$BATS_TEST_TMPDIR/ghidra"
    cp -r "$BASE" "$WORK"
    OUT="$WORK/decompiled/smoke_fw.elf"
}

decompile() { "$TOOL" --root "$WORK" --modules "$MODULES" "$@" Smoke smoke_fw.elf; }

@test "functions keep their names, in the single file and in the file for their prefix" {
    run decompile
    echo "$output"
    [ "$status" -eq 0 ]
    grep -q '^// SMOKE_RunApplication @ ' "$OUT/smoke_fw.elf.c"
    grep -q '^// SMOKE_RunApplication @ ' "$OUT/src/app/smoke.c"
    grep -qP '\tSMOKE_RunApplication\tsrc/app/smoke.c\tname\t' "$OUT/index.tsv"
}

@test "every function is in the split files exactly once" {
    decompile
    grep -h '^// [^ ]* @ 0x' "$OUT/smoke_fw.elf.c" | sed 's/  (file.*//' | sort >"$BATS_TEST_TMPDIR/one"
    grep -rh '^// [^ ]* @ 0x' "$OUT/src" | sed 's/  (file.*//' | sort >"$BATS_TEST_TMPDIR/split"
    [ -s "$BATS_TEST_TMPDIR/one" ]
    diff "$BATS_TEST_TMPDIR/one" "$BATS_TEST_TMPDIR/split"
    [ "$(wc -l <"$BATS_TEST_TMPDIR/one")" -eq "$(tail -n +2 "$OUT/index.tsv" | wc -l)" ]
}

@test "the headers compile on their own and the check reports every file" {
    decompile
    arm-none-eabi-gcc -std=gnu17 -mcpu=cortex-m0 -mthumb -ffreestanding -fno-builtin -fsyntax-only -w \
        -x c "$OUT/include/firmware.h"
    [ "$(grep -c '^## src/' "$OUT/compile-check.txt")" -eq "$(find "$OUT/src" -name '*.c' | wc -l)" ]
}

@test "an existing output is kept, and --replace moves it to backup" {
    decompile
    echo "// my edit" >>"$OUT/src/app/smoke.c"
    run decompile
    [ "$status" -eq 1 ]
    [[ "$output" == *"--replace"* ]]
    grep -q 'my edit' "$OUT/src/app/smoke.c"
    decompile --replace
    ! grep -q 'my edit' "$OUT/src/app/smoke.c"
    grep -rq 'my edit' "$WORK/decompiled/backup"
}

@test "the project is not changed" {
    before=$(cd "$WORK" && find Smoke.rep -type f -name '*.gbf' -exec sha256sum {} + | sort)
    decompile
    after=$(cd "$WORK" && find Smoke.rep -type f -name '*.gbf' -exec sha256sum {} + | sort)
    [ -n "$before" ]
    [ "$before" = "$after" ]
}

@test "a missing project or program is an error" {
    run "$TOOL" --root "$WORK" Nope smoke_fw.elf
    [ "$status" -eq 1 ]
    [[ "$output" == *"no project Nope"* ]]
    run "$TOOL" --root "$WORK" Smoke nope.bin
    [ "$status" -eq 1 ]
    [ ! -e "$WORK/decompiled/nope" ]
}
