#!/bin/bash
# wrapper-test.sh: tests ./dev and the container's host integration. Runs on
# the host (it tests the wrapper itself), so it is plain bash, not bats.
# Usage: ./dev test wrapper   (or .devcontainer/tests/wrapper-test.sh)
set -uo pipefail

ROOT=$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd -P)
DEV="$ROOT/dev"
GUARD=check-no-credentials           # the copy installed in the dev image
KEY=${ROOT//[^a-zA-Z0-9]/-}
NODOCKER=(env DOCKER_HOST=unix:///nonexistent/docker.sock)
pass=0 fail=0 skip=0

ok()   { echo "ok   - $1"; pass=$((pass + 1)); }
bad()  { echo "FAIL - $1"; shift; printf '       %s\n' "$@"; fail=$((fail + 1)); }
skipped() { echo "skip - $1 ($2)"; skip=$((skip + 1)); }

# expect <name> <exit code> <text the output must contain, or ''> -- <cmd...>
expect() {
    local name=$1 want=$2 text=$3; shift 4
    local out rc
    out=$("$@" 2>&1); rc=$?
    if [[ $rc -ne $want ]]; then
        bad "$name" "exit $rc, expected $want" "$(tail -c 600 <<<"$out")"
    elif [[ -n $text && $out != *"$text"* ]]; then
        bad "$name" "output lacks '$text'" "$(tail -c 600 <<<"$out")"
    else
        ok "$name"
    fi
}

expect "unknown command exits 64" 64 "usage:" -- "$DEV" bogus
expect "argument errors come before Docker: unknown command" 64 "usage:" -- "${NODOCKER[@]}" "$DEV" bogus
expect "argument errors come before Docker: gui without a display" 3 "no display" -- \
    "${NODOCKER[@]}" env -u DISPLAY "$DEV" gui ghidra
expect "argument errors come before Docker: test without a suite" 64 "name a suite" -- "${NODOCKER[@]}" "$DEV" test
expect "a stopped daemon gets the start hint" 2 "systemctl --user start docker" -- "${NODOCKER[@]}" "$DEV" run true

expect "root daemon is refused with a pointer to the rootless context" 2 \
    "docker context use rootless" -- \
    env DOCKER_HOST=unix:///var/run/docker.sock "$DEV" run true

probe="$ROOT/.wrapper-test-owner.$$"
"$DEV" run touch "$probe" >/dev/null 2>&1
if [[ -e $probe ]] && [[ $(stat -c %u "$probe") == "$(id -u)" ]]; then
    ok "files written in the container belong to $(id -un) on the host"
else
    bad "files written in the container belong to $(id -un) on the host" \
        "owner: $(stat -c '%u' "$probe" 2>&1)"
fi
rm -f "$probe"

expect "run works without a display" 0 "" -- env -u DISPLAY "$DEV" run true
expect "gui without a display exits 3" 3 "no display" -- env -u DISPLAY "$DEV" gui ghidra
expect "gui rejects an unknown app" 64 "gui: name one of" -- "$DEV" gui firefox

expect "no git, SSH or Docker credentials in the container" 0 \
    "no git, SSH or Docker credentials reachable" -- "$DEV" run "$GUARD"
expect "guard catches an SSH agent socket" 1 "SSH agent socket" -- \
    "$DEV" run bash -c 'python3 -c "import socket; socket.socket(socket.AF_UNIX).bind(\"/tmp/agent.sock\")" &&
        SSH_AUTH_SOCK=/tmp/agent.sock '"$GUARD"
expect "guard catches a key in /root/.ssh" 1 "/root/.ssh holds files" -- \
    "$DEV" run bash -c 'mkdir -p /root/.ssh && touch /root/.ssh/id_ed25519 && '"$GUARD"
expect "guard catches a git identity" 1 "user.email" -- \
    "$DEV" run bash -c 'git config --global user.email x@example.invalid && '"$GUARD"
expect "guard catches a system-wide credential helper" 1 "credential.helper" -- \
    "$DEV" run bash -c 'git config --system credential.helper store && '"$GUARD"
expect "guard catches a token in a remote URL" 1 "embedded credentials" -- \
    "$DEV" run bash -c 'git config --global remote.x.url https://u:t@example.invalid/r.git && '"$GUARD"
expect "guard catches VS Code's git askpass" 1 "GIT_ASKPASS" -- "$DEV" run env GIT_ASKPASS=/x "$GUARD"
if out=$("$DEV" run "$GUARD" --terminal 2>&1) && [[ -z $out ]]; then
    ok "guard --terminal prints nothing when clean"
else
    bad "guard --terminal prints nothing when clean" "$out"
fi
expect "an interactive shell shows the banner when askpass is set" 0 "CREDENTIALS ARE REACHABLE" -- \
    "$DEV" run env GIT_ASKPASS=/x bash -ic true

expect "git can read the repository in the container" 0 "" -- "$DEV" run git status --short
expect ".git is read-only in the container (no hooks can be planted)" 1 "Read-only file system" -- \
    "$DEV" run touch "$ROOT/.git/hooks/wrapper-test"

marker="wrapper-test-$$"
"$DEV" run touch "/root/.claude/projects/$KEY/$marker" >/dev/null 2>&1
if [[ -e "$HOME/.claude/projects/$KEY/$marker" ]]; then
    ok "Claude Code project folder is shared with the host"
else
    bad "Claude Code project folder is shared with the host" "$marker not found on host"
fi
rm -f "$HOME/.claude/projects/$KEY/$marker"

"$DEV" run bash -c 'echo persisted > "$CLAUDE_CONFIG_DIR/.wrapper-test"' >/dev/null 2>&1
expect "Claude Code state (login) persists between runs" 0 "persisted" -- \
    "$DEV" run bash -c 'cat "$CLAUDE_CONFIG_DIR/.wrapper-test" && rm "$CLAUDE_CONFIG_DIR/.wrapper-test" &&
        test "$CLAUDE_CONFIG_DIR" = /root/.claude'

if pgrep -u "$(id -u)" -x code >/dev/null; then
    expect "code refuses while VS Code is running" 4 "already running" -- "$DEV" code
else
    skipped "code refuses while VS Code is running" "VS Code is not running"
fi

if [[ ${WRAPPER_TEST_SKIP_CI:-0} == 1 ]]; then
    skipped "ci runs the local CI" "WRAPPER_TEST_SKIP_CI=1"
else
    expect "ci runs the local CI" 0 "" -- "$DEV" ci
fi

echo "wrapper-test: $pass passed, $fail failed, $skip skipped"
(( fail == 0 ))
