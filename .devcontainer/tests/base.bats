#!/usr/bin/env bats
# Self-tests for the base stage. Run with: .devcontainer/tests/run-tests base

@test "base is Ubuntu 26.04" {
    run grep -E '^VERSION_ID="26\.04"$' /etc/os-release
    [ "$status" -eq 0 ]
}

@test "apt sources point only at the dated snapshot" {
    run grep -rhE '^URIs:' /etc/apt/sources.list.d/
    [ "$status" -eq 0 ]
    [[ "$output" == *"https://snapshot.ubuntu.com/ubuntu/2"* ]]
    [[ "$output" != *"archive.ubuntu.com"* ]]
    [[ "$output" != *"security.ubuntu.com"* ]]
}

@test "fetch accepts a file whose SHA-256 matches" {
    printf 'hello\n' > "$BATS_TEST_TMPDIR/src"
    sha=$(sha256sum "$BATS_TEST_TMPDIR/src" | cut -d' ' -f1)
    run fetch "file://$BATS_TEST_TMPDIR/src" "$sha" "$BATS_TEST_TMPDIR/out"
    [ "$status" -eq 0 ]
    [ -f "$BATS_TEST_TMPDIR/out" ]
}

@test "fetch rejects a wrong SHA-256, names the file and deletes it" {
    printf 'hello\n' > "$BATS_TEST_TMPDIR/src"
    run fetch "file://$BATS_TEST_TMPDIR/src" "$(printf '0%.0s' {1..64})" "$BATS_TEST_TMPDIR/out"
    [ "$status" -ne 0 ]
    [[ "$output" == *"SHA-256 mismatch for src"* ]]
    [ ! -e "$BATS_TEST_TMPDIR/out" ]
}

@test "fetch rejects a malformed SHA-256" {
    run fetch "file:///etc/hostname" "not-a-hash" "$BATS_TEST_TMPDIR/out"
    [ "$status" -eq 65 ]
}
