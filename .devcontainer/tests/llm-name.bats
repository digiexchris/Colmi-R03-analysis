#!/usr/bin/env bats
# tools/llm-name: names functions with a language model on an Ollama server.
# Runs in the dev image, on a throwaway project made from the smoke firmware,
# against a fake server (fixtures/fake_ollama.py) that gives scripted answers.

RESET=0x803008  # Reset_Handler: nothing calls it
MAIN=0x803010   # app_main, which AnnotateSmoke names SMOKE_RunApplication
SUM=0x803034    # smoke::sum, called by app_main

setup_file() {
    export DC ROOT TOOL BASE
    DC=$(cd "$BATS_TEST_DIRNAME/.." && pwd)
    ROOT=$(cd "$DC/.." && pwd)
    TOOL="$ROOT/tools/llm-name"
    local build="$BATS_FILE_TMPDIR/build"
    SMOKE_BUILD_ROOT="$build" cmake --preset fw-gcc -S "$DC/tests/smoke" >/dev/null
    cmake --build "$build/fw-gcc" >/dev/null
    BASE="$BATS_FILE_TMPDIR/base"
    mkdir -p "$BASE"
    analyzeHeadless "$BASE" Smoke -import "$build/fw-gcc/smoke_fw.elf" -processor ARM:LE:32:Cortex \
        -scriptPath "$DC/tests/fixtures" -postScript AnnotateSmoke.java >"$BATS_FILE_TMPDIR/base.log" 2>&1
}

setup() {
    WORK="$BATS_TEST_TMPDIR/ghidra"
    cp -r "$BASE" "$WORK"
    CONFIG="$BATS_TEST_TMPDIR/llm-name.toml"
    LOG="$BATS_TEST_TMPDIR/requests.jsonl"
    : >"$LOG"
    SERVER=
    PROGRAMS="$BATS_TEST_TMPDIR/programs.toml"
    cat >"$PROGRAMS" <<'EOF'
[programs."smoke_fw.elf"]
family = "smoke"
version = "the smoke test"

[families.smoke]
brief = "You are naming functions in {version}. Answer with JSON only."
EOF
}

teardown() {
    if [ -n "$SERVER" ]; then kill "$SERVER" 2>/dev/null || true; fi
}

unname() {  # addresses: give these functions default names in the test project
    analyzeHeadless "$WORK" Smoke -process smoke_fw.elf -noanalysis -scriptPath "$DC/tests/fixtures" \
        -postScript UnnameFunctions.java "$@" 2>&1 | grep -q 'unnamed FUN_'
}

serve() {  # answers.json: start the fake server and write a config that points at it
    python3 -I "$DC/tests/fixtures/fake_ollama.py" "$1" "$LOG" "$BATS_TEST_TMPDIR/port" fake-model:7b &
    SERVER=$!
    for _ in $(seq 50); do [ -s "$BATS_TEST_TMPDIR/port" ] && break; sleep 0.1; done
    printf 'url = "http://127.0.0.1:%s"\nmodel = "fake-model:7b"\n' "$(cat "$BATS_TEST_TMPDIR/port")" >"$CONFIG"
}

answer() {  # name prototype confidence: one answer object
    printf '{"name": "%s", "prototype": "%s", "comment": "Does %s.", "confidence": "%s"}' "$1" "$2" "$1" "$3"
}

run_tool() {  # arguments after "run Smoke smoke_fw.elf"
    run "$TOOL" --config "$CONFIG" --programs "$PROGRAMS" run Smoke smoke_fw.elf --root "$WORK" "$@"
    echo "$output"
}

asked() {  # address: how many times the server was asked about it
    grep -c "at $1\\b" <(python3 -I -c 'import json,sys
for l in open(sys.argv[1]): print(json.loads(l)["messages"][-1]["content"].split("\n")[0])' "$LOG") || true
}

@test "check: a missing config names the example to copy" {
    run "$TOOL" --config "$BATS_TEST_TMPDIR/none.toml" check
    echo "$output"
    [ "$status" -eq 2 ]
    [[ "$output" == *"copy none.toml.example to none.toml and set url and model"* ]]
}

@test "check: an unknown setting and a server that doesn't answer are reported" {
    printf 'url = "http://127.0.0.1:9"\nmodel = "m"\nnum_cxt = 4096\n' >"$CONFIG"
    run "$TOOL" --config "$CONFIG" check
    [ "$status" -eq 2 ]
    [[ "$output" == *"unknown setting num_cxt"* ]]
    printf 'url = "http://127.0.0.1:9"\nmodel = "m"\n' >"$CONFIG"
    run "$TOOL" --config "$CONFIG" check
    echo "$output"
    [ "$status" -eq 2 ]
    [[ "$output" == *"the Ollama server at http://127.0.0.1:9 failed"* ]]
}

@test "check: the server answers and has the model, or says which models it has" {
    echo '{}' >"$BATS_TEST_TMPDIR/answers.json"
    serve "$BATS_TEST_TMPDIR/answers.json"
    run "$TOOL" --config "$CONFIG" check
    [ "$status" -eq 0 ]
    [[ "$output" == *"has fake-model:7b"* ]]
    sed -i 's/fake-model:7b/other:1b/' "$CONFIG"
    run "$TOOL" --config "$CONFIG" check
    [ "$status" -eq 2 ]
    [[ "$output" == *"the server has no model other:1b; it has fake-model:7b"* ]]
}

@test "run applies high and medium answers, marks medium for review, and leaves low ones unnamed" {
    unname "$RESET" "$MAIN" "$SUM"
    cat >"$BATS_TEST_TMPDIR/answers.json" <<EOF
{"$RESET": [$(answer SYS_ResetEntry "void SYS_ResetEntry(void)" high)],
 "$MAIN":  [$(answer APP_RunMain "void APP_RunMain(void)" medium)],
 "$SUM":   [$(answer MATH_SumValues "int MATH_SumValues(int *values, uint count)" low)]}
EOF
    serve "$BATS_TEST_TMPDIR/answers.json"
    printf '%s\n' "$RESET" "$MAIN" "$SUM" >"$BATS_TEST_TMPDIR/functions"
    run_tool --functions "$BATS_TEST_TMPDIR/functions"
    [ "$status" -eq 0 ]
    [[ "$output" == *"named 2 functions (1 marked for review), 1 left unnamed"* ]]
    xml="$WORK/export/Smoke/smoke_fw.elf.xml"
    grep -q 'NAME="SYS_ResetEntry"' "$xml"
    grep -q 'NAME="APP_RunMain"' "$xml"
    grep -q 'NAME="FUN_00803034"' "$xml"
    grep -q 'Named by language model fake-model:7b (tools/llm-name, .*), confidence high. Inferred' "$xml"
    grep -q 'confidence medium; needs review' "$xml"
    # Only the medium one has the review bookmark.
    [ "$(grep -c 'CATEGORY="Model name review"' "$xml")" -eq 1 ]
    grep -q 'ADDRESS="00803010" TYPE="Note" CATEGORY="Model name review"' "$xml"
    # The low answer was asked again in the second pass, then listed.
    [ "$(asked "$SUM")" -eq 2 ]
    [ "$(asked "$RESET")" -eq 1 ]
    run=$(ls -d "$WORK"/llm-runs/Smoke-smoke_fw-*)
    grep -qP '^0x803034\tFUN_00803034\tint MATH_SumValues\(int \*values, uint count\)\tlow\tlow confidence$' "$run/unresolved.tsv"
    [ "$(grep -vc '^#' "$run/named.tsv")" -eq 2 ]
    ls -d "$WORK"/backup/Smoke-*-before-llm-name/Smoke.rep
    # The server's address is only in the config, never in the project or the export.
    ! grep -rq '127.0.0.1' "$WORK/export" "$WORK/Smoke.rep"
}

@test "ApplyReviewedNames corrects and keeps model names, and leaves hand-made names alone" {
    unname "$RESET" "$MAIN"
    cat >"$BATS_TEST_TMPDIR/answers.json" <<EOF
{"$RESET": [$(answer SYS_ResetEntry "void SYS_ResetEntry(void)" medium)],
 "$MAIN":  [$(answer APP_RunMain "void APP_RunMain(void)" medium)]}
EOF
    serve "$BATS_TEST_TMPDIR/answers.json"
    printf '%s\n' "$RESET" "$MAIN" >"$BATS_TEST_TMPDIR/functions"
    run_tool --functions "$BATS_TEST_TMPDIR/functions"
    [ "$status" -eq 0 ]
    printf '%s\t%s\t%s\n' "$RESET" = "" \
        "$MAIN" "uint APP_Main(uint bootFlags)" "Runs the application." \
        "$SUM" "int MATH_Other(void)" "Not allowed." >"$BATS_TEST_TMPDIR/reviewed.tsv"
    run analyzeHeadless "$WORK" Smoke -process smoke_fw.elf -noanalysis -scriptPath "$ROOT/ghidra_scripts" \
        -postScript ApplyReviewedNames.java "$BATS_TEST_TMPDIR/reviewed.tsv" 2026-01-02
    [[ "$output" == *"SKIPPED $SUM"*"wasn't named by a model"* ]]
    [[ "$output" == *"reviewed names: 2 done, 1 skipped, 0 failed"* ]]
    "$ROOT/tools/ghidra-project" export --root "$WORK"
    xml="$WORK/export/Smoke/smoke_fw.elf.xml"
    grep -q 'NAME="SYS_ResetEntry"' "$xml"
    grep -q 'NAME="APP_Main"' "$xml"
    run grep -E 'NAME="APP_RunMain"|NAME="MATH_Other"|needs review|Model name review' "$xml"
    [ "$status" -eq 1 ]
    grep -q 'Named by language model fake-model:7b .*Reviewed against the code 2026-01-02' "$xml"
    grep -q 'Runs the application' "$xml"
    grep -q 'bootFlags' "$xml" "$WORK/export/Smoke/smoke_fw.elf.sidecar"
}

@test "an answer that fails a check, or runs out of room, is asked again; a function pointer becomes void *" {
    unname "$RESET" "$SUM"
    cat >"$BATS_TEST_TMPDIR/answers.json" <<EOF
{"$RESET": [$(answer SMOKE_RunApplication "void SMOKE_RunApplication(void)" high),
            $(answer SYS_ResetEntry "void SYS_ResetEntry(void)" high)],
 "$SUM":   [{"done_reason": "length"}, {"content": "not json"}, $(answer bad_name "int bad_name(void)" high),
            $(answer MATH_SumValues "int MATH_SumValues(int (*addFn)(int, int), uint8_t count)" high)]}
EOF
    serve "$BATS_TEST_TMPDIR/answers.json"
    printf '%s\n' "$RESET" "$SUM" >"$BATS_TEST_TMPDIR/functions"
    run_tool --functions "$BATS_TEST_TMPDIR/functions" --passes 4
    [ "$status" -eq 0 ]
    [[ "$output" == *"the name SMOKE_RunApplication is already used"* ]]
    [[ "$output" == *"done_reason 'length'"* ]]
    [[ "$output" == *"the answer isn't JSON"* ]]
    [[ "$output" == *"named 2 functions (0 marked for review), 0 left unnamed"* ]]
    run=$(ls -d "$WORK"/llm-runs/Smoke-smoke_fw-*)
    grep -qP '^0x803008\tvoid SYS_ResetEntry\(void\)\thigh\t1\t2$' "$run/named.tsv"
    grep -qP '^0x803034\tint MATH_SumValues\(void \* addFn, byte count\)\thigh\t1\t4$' "$run/named.tsv"
    grep -q 'NAME="MATH_SumValues"' "$WORK/export/Smoke/smoke_fw.elf.xml"
    [ "$(asked "$SUM")" -eq 4 ]
    [ "$(asked "$RESET")" -eq 2 ]
}

@test "without --functions, only unnamed functions that named code calls are asked, with the caller's code" {
    unname "$RESET" "$SUM"
    echo "{\"$SUM\": [$(answer MATH_SumValues "int MATH_SumValues(int *values, uint count)" high)]}" \
        >"$BATS_TEST_TMPDIR/answers.json"
    serve "$BATS_TEST_TMPDIR/answers.json"
    run_tool --rings 2
    [ "$status" -eq 0 ]
    [[ "$output" == *"1 functions to name in 2 ring(s): 1, 0"* ]]
    [ "$(asked "$SUM")" -eq 1 ]
    [ "$(asked "$RESET")" -eq 0 ]
    python3 -I -c 'import json,sys
body = json.loads(open(sys.argv[1]).readline())
prompt, system = body["messages"][1]["content"], body["messages"][0]["content"]
assert "// caller SMOKE_RunApplication" in prompt, prompt
assert system.startswith("You are naming functions in the smoke test."), system
assert "Module prefixes already used in this firmware, most used first: SMOKE_" in system, system
assert body["options"] == {"num_ctx": 20480, "temperature": 0.2} and body["think"] is True' "$LOG"
}

@test "run refuses a project that Ghidra has open, before it changes anything" {
    unname "$SUM"
    echo '{}' >"$BATS_TEST_TMPDIR/answers.json"
    serve "$BATS_TEST_TMPDIR/answers.json"
    analyzeHeadless "$WORK" Smoke -process -readOnly -noanalysis -scriptPath "$DC/tests/fixtures" \
        -postScript HoldProject.java 60 >"$BATS_TEST_TMPDIR/hold.log" 2>&1 &
    holder=$!
    for _ in $(seq 60); do
        grep -q 'HoldProject.java' "$BATS_TEST_TMPDIR/hold.log" 2>/dev/null && break
        sleep 1
    done
    run_tool
    kill "$holder"; wait "$holder" || true
    [ "$status" -eq 3 ]
    [[ "$output" == *"Smoke is open in Ghidra; exit Ghidra first"* ]]
    [ ! -d "$WORK/backup" ]
    [ ! -s "$LOG" ]
}

@test "a program with no entry in llm-name-programs.toml is refused" {
    echo '{}' >"$BATS_TEST_TMPDIR/answers.json"
    serve "$BATS_TEST_TMPDIR/answers.json"
    run "$TOOL" --config "$CONFIG" run Smoke other.bin --root "$WORK"
    [ "$status" -eq 2 ]
    [[ "$output" == *"other.bin isn't in tools/llm-name-programs.toml; add it with its family and version"* ]]
}

@test "two labels at one address are both kept" {
    cat >"$BATS_TEST_TMPDIR/ctx.json" <<'JSON'
{"program": "x", "app": [], "functions": [],
 "labels": [{"address": "0x1000", "name": "g_B", "size": 1, "type": "", "comment": ""},
            {"address": "0x1000", "name": "g_A", "size": 1, "type": "", "comment": ""}]}
JSON
    run python3 -I -c '
import sys
from importlib.machinery import SourceFileLoader
from importlib.util import module_from_spec, spec_from_loader
loader = SourceFileLoader("llm_name", sys.argv[1])
mod = module_from_spec(spec_from_loader("llm_name", loader))
loader.exec_module(mod)
ctx = mod.Context(mod.Path(sys.argv[2]))
print(" ".join(l["name"] for _, l in ctx.labels))' "$TOOL" "$BATS_TEST_TMPDIR/ctx.json"
    [ "$status" -eq 0 ]
    [ "$output" = "g_A g_B" ]
}

@test "64-bit and double types are accepted in Ghidra's spelling" {
    run python3 -I -c '
import sys
from importlib.machinery import SourceFileLoader
from importlib.util import module_from_spec, spec_from_loader
loader = SourceFileLoader("llm_name", sys.argv[1])
mod = module_from_spec(spec_from_loader("llm_name", loader))
loader.exec_module(mod)
print(mod.type_ok("uint64_t"), mod.type_ok("unsigned long long *"), mod.type_ok("double"), mod.type_ok("IIC_TypeDef *"))' "$TOOL"
    [ "$status" -eq 0 ]
    [ "$output" = "ulonglong ulonglong * double None" ]
}
