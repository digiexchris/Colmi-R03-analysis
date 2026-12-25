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

@test "a program's own rules place functions by address, name and range, in that order" {
    decompile
    # Three functions in a row by address: a range over all, a name in it, an address in it.
    mapfile -t f < <(tail -n +2 "$OUT/index.tsv" | awk -F'\t' '$2 !~ /^FUN_/' | sort | head -3)
    [ "${#f[@]}" -eq 3 ]
    first=$(cut -f1 <<<"${f[0]}") second=$(cut -f1 <<<"${f[1]}") third=$(cut -f1 <<<"${f[2]}")
    name=$(cut -f2 <<<"${f[1]}")
    cat "$MODULES" - >"$BATS_TEST_TMPDIR/own.toml" <<TOML
[files."vendor/block"]
about = "A library's block of code"
[files."vendor/named"]
about = "One function by name"
[files."vendor/single"]
about = "One function by address"
[program."smoke_fw.elf"]
"vendor/block" = ["$first-$third"]
"vendor/named" = ["$name"]
"vendor/single" = ["$third"]
TOML
    run "$TOOL" --root "$WORK" --modules "$BATS_TEST_TMPDIR/own.toml" --replace Smoke smoke_fw.elf
    echo "$output"
    [ "$status" -eq 0 ]
    grep -qP "^$first\t.*\tsrc/vendor/block.c\taddress\t" "$OUT/index.tsv"
    grep -qP "^$second\t.*\tsrc/vendor/named.c\tname\t" "$OUT/index.tsv"
    grep -qP "^$third\t.*\tsrc/vendor/single.c\taddress\t" "$OUT/index.tsv"
}

@test "a guess never puts a function in vendor/" {
    python3 -I - "$TOOL" <<'PY'
import importlib.machinery, importlib.util, sys
sys.dont_write_bytecode = True
loader = importlib.machinery.SourceFileLoader("tool", sys.argv[1])
tool = importlib.util.module_from_spec(importlib.util.spec_from_loader("tool", loader))
loader.exec_module(tool)
def f(address, name="", callers=(), callees=()):
    return dict(address=address, name=name or f"FUN_{address:08x}", named=bool(name), callers=list(callers), callees=list(callees))
functions = [
    f(1, "LIB_Add"), f(2, "APP_Run"),
    f(3, callers=[1]),              # only the library calls it
    f(4, callees=[1]),              # only calls the library
    f(5, callees=[1, 1, 2]),        # library calls don't outvote the application
    f(6, callers=[1, 2]),           # shared by both: no agreement
]
tool.place(functions, {"LIB": "vendor/lib", "APP": "application/app"}, [], tool.Rules({}))
files = {x["address"]: x["file"] for x in functions}
print(files)
assert files == {1: "vendor/lib", 2: "application/app", 3: tool.UNSORTED, 4: tool.UNSORTED,
                 5: "application/app", 6: tool.UNSORTED}
PY
}

@test "a rule for a file that isn't described is an error" {
    { cat "$MODULES"; printf '[program."smoke_fw.elf"]\n"vendor/nowhere" = ["0x0"]\n'; } >"$BATS_TEST_TMPDIR/own.toml"
    run "$TOOL" --root "$WORK" --modules "$BATS_TEST_TMPDIR/own.toml" Smoke smoke_fw.elf
    echo "$output"
    [ "$status" -eq 1 ]
    [[ "$output" == *"vendor/nowhere"* ]]
}

@test "small arrays used as one value, and single bytes of a global, become valid C" {
    decompile
    grep -q 'long long undefined8;' "$OUT/include/ghidra.h"
    python3 -I - "$TOOL" <<'PY'
import importlib.machinery, importlib.util, sys
sys.dont_write_bytecode = True
loader = importlib.machinery.SourceFileLoader("tool", sys.argv[1])
tool = importlib.util.module_from_spec(importlib.util.spec_from_loader("tool", loader))
loader.exec_module(tool)
def c(body):
    text = "void f(void)\n\n{\n  undefined1 local_28 [2];\n  undefined1 local_8 [4];\n" + body + "\n}\n"
    out = tool.to_c(text, {"name": "f", "cname": "f"}, {}, [], set())
    return out.split("[4];\n", 1)[1].rsplit("\n}", 1)[0]
def check(given, want):
    got = c(given)
    assert got == want, f"{given}\n  want {want}\n  got  {got}"
check("  local_28 = (undefined1  [2])CONCAT11(a,b);", "  *(undefined2 *)local_28 = CONCAT11(a,b);")
check("  x = CONCAT12(g(a,(char)b) != 0,local_28);", "  x = CONCAT12(g(a,(char)b) != 0,*(undefined2 *)local_28);")
check("  x = (uint3)(ushort)local_28;", "  x = (uint3)*(undefined2 *)local_28;")
check("  x = (ushort)local_28[1];", "  x = (ushort)local_28[1];")
check("  g(1,local_28);", "  g(1,local_28);")
check("  DAT_00208528_3 = 1;", "  GH_PART(DAT_00208528,3,1) = 1;")
# A switch table that Ghidra names after the function it follows holds bytes, not code.
check("  code cVar1;\n  cVar1 = f[i + 2];\n  cVar1 = (code)0x11;",
      "  byte cVar1;\n  cVar1 = ((byte *)f)[i + 2];\n  cVar1 = (byte)0x11;")
check("  code *pcVar1;\n  code cVar2;\n  (*(code *)pcVar1)(1);",
      "  code *pcVar1;\n  code cVar2;\n  (*(code *)pcVar1)(1);")
PY
}

@test "a function Ghidra can't decompile keeps its comment and prototype, and comments declare nothing" {
    decompile
    python3 -I - "$TOOL" "$BATS_TEST_TMPDIR" "$MODULES" <<'PY'
import importlib.machinery, importlib.util, json, pathlib, sys
sys.dont_write_bytecode = True
loader = importlib.machinery.SourceFileLoader("tool", sys.argv[1])
tool = importlib.util.module_from_spec(importlib.util.spec_from_loader("tool", loader))
loader.exec_module(tool)
data, out = pathlib.Path(sys.argv[2]) / "data", pathlib.Path(sys.argv[2]) / "out"
data.mkdir()
common = {"size": 4, "thunk": False, "callers": [], "callees": []}
functions = [
    {"address": 0x100, "name": "LIB_Check", "qualified": "LIB_Check", "comment": "Checks a version.",
     "prototype": "int LIB_Check(uint version)", "error": "Low-level Error: no\nstructure", **common},
    {"address": 0x200, "name": "APP_Run", "qualified": "APP_Run", "comment": "", "prototype": "void APP_Run(void)",
     "code": "/* was FUN_00000999(1) */\nvoid APP_Run(void)\n\n{\n  FUN_00000888();\n  return;\n}\n", **common},
]
(data / "functions.jsonl").write_text("".join(json.dumps(f) + "\n" for f in functions))
(data / "globals.json").write_text("[]")
(data / "externals.json").write_text("[]")
(data / "types.h").write_text("typedef unsigned int uint;\n")
tool.write_output(data, out, "x.bin", tool.load_modules(pathlib.Path(sys.argv[3]), "x.bin"))
c, h = (out / "x.c").read_text(), (out / "include/functions.h").read_text()
assert "/* Checks a version. */\n// Ghidra could not decompile this function: Low-level Error: no structure\nint LIB_Check(uint version);" in c, c
assert "int LIB_Check(uint version);" in h, h
assert "FUN_00000888" in h and "FUN_00000999" not in h, h
PY
}

@test "a program's code ranges say which functions are written" {
    decompile
    # The first and the last named function, with others between them left out.
    mapfile -t f < <(tail -n +2 "$OUT/index.tsv" | cut -f1)
    [ "${#f[@]}" -gt 2 ]
    first=${f[0]} last=${f[-1]}
    { cat "$MODULES"; printf '[program."smoke_fw.elf"]\ncode = ["%s-%s", "%s-%s"]\n' "$first" "$first" "$last" "$last"; } \
        >"$BATS_TEST_TMPDIR/own.toml"
    run "$TOOL" --root "$WORK" --modules "$BATS_TEST_TMPDIR/own.toml" --replace Smoke smoke_fw.elf
    echo "$output"
    [ "$status" -eq 0 ]
    [ "$(tail -n +2 "$OUT/index.tsv" | cut -f1 | tr '\n' ' ')" = "$first $last " ]
}

@test "a code range that isn't one is an error" {
    { cat "$MODULES"; printf '[program."smoke_fw.elf"]\ncode = ["0x800000"]\n'; } >"$BATS_TEST_TMPDIR/own.toml"
    run "$TOOL" --root "$WORK" --modules "$BATS_TEST_TMPDIR/own.toml" Smoke smoke_fw.elf
    [ "$status" -eq 1 ]
    [[ "$output" == *'"code" for smoke_fw.elf'* ]]
}
