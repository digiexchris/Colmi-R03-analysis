#!/usr/bin/env bats
# Self-tests for the ci image. Run with: .devcontainer/tests/run-tests ci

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

# --- versions -------------------------------------------------------------

@test "Arm GNU Toolchain matches the pin" {
    run arm-none-eabi-gcc --version
    [ "$status" -eq 0 ]
    [[ "${output,,}" == *"${ARM_GNU_VERSION,,}"* ]]
}

@test "ATfE matches the pin" {
    run "$ATFE_HOME/bin/clang" --version
    [ "$status" -eq 0 ]
    [[ "$output" == *"$ATFE_VERSION"* ]]
}

@test "host compilers support C++23 (GCC >= 13, Clang >= 17) and CMake >= 3.28" {
    gcc_major=$(gcc -dumpversion | cut -d. -f1)
    clang_major=$(clang -dumpversion | cut -d. -f1)
    [ "$gcc_major" -ge 13 ]
    [ "$clang_major" -ge 17 ]
    run cmake -P /dev/stdin <<<'if(CMAKE_VERSION VERSION_LESS 3.28)
message(FATAL_ERROR "old")
endif()'
    [ "$status" -eq 0 ]
}

# --- host build -----------------------------------------------------------

@test "smoke core builds and its tests pass with GCC under ASan and UBSan" {
    cmake --preset host-gcc -S "$SMOKE"
    cmake --build "$SMOKE_BUILD_ROOT/host-gcc"
    run ctest --test-dir "$SMOKE_BUILD_ROOT/host-gcc" --output-on-failure
    [ "$status" -eq 0 ]
    [[ "$output" == *"100% tests passed"* ]]
}

@test "smoke core builds and its tests pass with Clang under ASan and UBSan" {
    cmake --preset host-clang -S "$SMOKE"
    cmake --build "$SMOKE_BUILD_ROOT/host-clang"
    run ctest --test-dir "$SMOKE_BUILD_ROOT/host-clang" --output-on-failure
    [ "$status" -eq 0 ]
    [[ "$output" == *"100% tests passed"* ]]
}

# --- firmware build -------------------------------------------------------

check_firmware() {
    local dir="$SMOKE_BUILD_ROOT/$1" readelf=$2
    run "$readelf" -h "$dir/smoke_fw.elf"
    [ "$status" -eq 0 ]
    [[ "$output" == *"ARM"* ]]
    run "$readelf" -A "$dir/smoke_fw.elf"
    [[ "$output" == *"Tag_CPU_arch: v6S-M"* ]]
    [[ "$output" == *"Tag_THUMB_ISA_use: Thumb-1"* ]]
    [ -s "$dir/smoke_fw.bin" ]
    [ -s "$dir/smoke_fw.size.txt" ]
}

@test "smoke firmware builds for Cortex-M0 with Arm GNU" {
    cmake --preset fw-gcc -S "$SMOKE"
    cmake --build "$SMOKE_BUILD_ROOT/fw-gcc"
    check_firmware fw-gcc arm-none-eabi-readelf
}

@test "smoke firmware builds for Cortex-M0 with ATfE" {
    cmake --preset fw-atfe -S "$SMOKE"
    cmake --build "$SMOKE_BUILD_ROOT/fw-atfe"
    check_firmware fw-atfe arm-none-eabi-readelf
}

# --- static analysis ------------------------------------------------------
# Each analyser must find the planted violations in seeded/ and nothing in core/.

configure_seeded() {
    [ -f "$SMOKE_BUILD_ROOT/seeded/compile_commands.json" ] || cmake --preset seeded -S "$SMOKE" >/dev/null
}

@test "clang-tidy reports the planted goto and uninitialised read" {
    configure_seeded
    run clang-tidy -p "$SMOKE_BUILD_ROOT/seeded" "$SMOKE/seeded/violation.cpp"
    [ "$status" -ne 0 ]
    [[ "$output" == *"cppcoreguidelines-avoid-goto"* ]]
    [[ "$output" == *"clang-analyzer-core.uninitialized"* ]]
}

@test "clang-tidy finds nothing in the smoke core" {
    configure_seeded
    run clang-tidy -p "$SMOKE_BUILD_ROOT/seeded" "$SMOKE/core/add.cpp"
    [ "$status" -eq 0 ]
}

@test "Cppcheck reports the planted uninitialised read" {
    run cppcheck --enable=warning --error-exitcode=1 --std=c++20 "$SMOKE/seeded/violation.cpp"
    [ "$status" -eq 1 ]
    [[ "$output" == *"uninitvar"* || "$output" == *"Uninitialized variable"* ]]
}

@test "Cppcheck finds nothing in the smoke core" {
    run cppcheck --enable=warning --error-exitcode=1 --std=c++20 -I "$SMOKE/core" "$SMOKE/core/add.cpp"
    [ "$status" -eq 0 ]
}

@test "envy-ast reports MISRA C++:2023 findings in the planted code" {
    run envy-ast analyse --std=c++23 -I "$SMOKE/core" "$SMOKE/seeded/violation.cpp"
    [ "$status" -ne 0 ]
    # envy-ast reports its own IDs; `envy-ast rules` maps them:
    # R360 = MISRA C++:2023 Rule 8.2.2 (C-style cast), R402 = Rule 11.6.2 (uninitialised read).
    [[ "$output" == *"[R360]"* ]]
    [[ "$output" == *"[R402]"* ]]
    [[ "$output" == *"MISRA C++:2023"* ]]
}

@test "envy-ast finds nothing in the smoke core" {
    run envy-ast analyse --std=c++23 -I "$SMOKE/core" "$SMOKE/core/add.cpp"
    [ "$status" -eq 0 ]
}

@test "CodeQL MISRA C++:2023 queries report findings in the planted code" {
    configure_seeded
    db="$BATS_FILE_TMPDIR/codeql-db"
    CCACHE_DISABLE=1 codeql database create "$db" --language=cpp --overwrite \
        --source-root="$SMOKE" \
        --command="cmake --build $SMOKE_BUILD_ROOT/seeded --clean-first --target smoke_seeded"
    codeql database analyze "$db" \
        "$CODEQL_CODING_STANDARDS/misra-cpp-coding-standards/codeql-suites/misra-cpp-default.qls" \
        --format=sarif-latest --output="$BATS_FILE_TMPDIR/misra.sarif" --threads=0
    run python3 -c 'import json,sys; print(sum(len(r["results"]) for r in json.load(open(sys.argv[1]))["runs"]))' "$BATS_FILE_TMPDIR/misra.sarif"
    [ "$status" -eq 0 ]
    [ "$output" -ge 1 ]
}

# --- Android --------------------------------------------------------------
# The smoke app is built in a copy so no build output lands in the workspace.

android_build() {
    local work="$BATS_FILE_TMPDIR/android-smoke"
    if [ ! -d "$work" ]; then
        mkdir -p "$work" && cp -r "$SMOKE/." "$work/"
    fi
    SMOKE_CMAKE_VERSION=$(cmake --version | head -1 | awk '{print $3}') \
        gradle --no-daemon --console=plain -p "$work/android" "$@"
}

@test "smoke Android app builds a debug APK with the NDK library" {
    run android_build assembleDebug
    [ "$status" -eq 0 ]
    apk="$BATS_FILE_TMPDIR/android-smoke/android/app/build/outputs/apk/debug/app-debug.apk"
    [ -f "$apk" ]
    run unzip -l "$apk"
    [[ "$output" == *"lib/arm64-v8a/libsmoke_jni.so"* ]]
    [[ "$output" == *"classes.dex"* ]]
    # The Kotlin activity was compiled and dexed.
    unzip -p "$apk" 'classes*.dex' | grep -aq 'Ldev/fossring/smoke/MainActivity;'
}

@test "smoke Android app rebuilds offline from the Gradle cache" {
    run android_build --offline clean assembleDebug
    [ "$status" -eq 0 ]
}
