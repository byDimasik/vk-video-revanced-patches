#!/usr/bin/env bash
# Scenario 7 (#100): cold-launch survival x3 with a zero-FATAL / zero-VerifyError
# crash-buffer gate.
#
# A dex-rewriting patch that the ART verifier rejects kills the class silently on
# the JVM-passing build, so this is the only layer that can catch it. JVM tests
# cannot: run this against a build produced by this branch, never a stale one.
#
# Usage:
#   scripts/e2e/cold-launch.sh            # run on the default Samsung (R5CR20MZ88J)
#   E2E_SERIAL=<serial> scripts/e2e/cold-launch.sh
#   E2E_DRY_RUN=1 scripts/e2e/cold-launch.sh   # print the plan, no device needed
#
# Exit status: 0 only when every launch stays alive and the crash buffer is clean.
# This script does NOT touch the Pixel unless E2E_SERIAL is pointed at it.
#
# Leaves the device as it found it: an EXIT cleanup force-stops the app and
# locks the screen on success AND on failure (the mandatory device-test block).

set -euo pipefail
SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
# shellcheck source=lib.sh
source "${SCRIPT_DIR}/lib.sh"

LAUNCHES=3
ALIVE_SECONDS=10

BUFFER_RC=/data/system/dropbox
CRASH_TAGS='FATAL EXCEPTION|E AndroidRuntime|VerifyError'
# A bare `AndroidRuntime` would also match the benign debug lines `monkey`
# itself emits, so the crash tag is pinned at error level with `E `.

# adb drops connections at random; retry before treating a call as a failure.
adb_try() {
    local attempt
    for attempt in 1 2 3; do
        "$@" && return 0
        adb -s "$E2E_SERIAL" wait-for-device >/dev/null 2>&1 || true
        sleep 1
    done
    return 1
}

launch_activity() {
    adb_try adb_dev shell am force-stop "$E2E_PACKAGE" || die "force-stop failed before launch $1"
    adb_try adb_dev logcat -c || log "warning: logcat -c failed; the buffer may hold older lines"
    adb_try adb_dev shell monkey -p "$E2E_PACKAGE" -c android.intent.category.LAUNCHER 1 >/dev/null \
        || die "monkey launch $1 failed"
}

# The pid must still exist after ALIVE_SECONDS: an immediate ART reject exits
# long before that.
await_alive() {
    sleep "$ALIVE_SECONDS"
    local pid attempt
    pid=""
    for attempt in 1 2 3; do
        pid="$(adb_dev shell pidof "$E2E_PACKAGE" 2>/dev/null)" && break
        sleep 2
    done
    [[ -n "$pid" ]] || die "app died within ${ALIVE_SECONDS}s of launch $1"
}

scan_crashes() {
    local dump entries
    # An unreadable buffer must not look like a clean one: a live pid alone
    # cannot rule out an ART reject if logcat itself failed.
    if ! dump="$(adb_try adb_dev logcat -d 2>/dev/null)"; then
        die "crash buffer unreadable (logcat -d failed) after launch $1; cannot verify"
    fi
    [[ -n "$dump" ]] || die "crash buffer read returned no output after launch $1; cannot verify"
    # Full-input consumers only: `grep -q` can exit before the here-string is
    # fully written, and pipefail would then turn a match into a failure.
    if grep -E "$CRASH_TAGS" <<<"$dump" >/dev/null; then
        grep -E "$CRASH_TAGS" <<<"$dump" | tail -20 >&2
        die "crash markers in the buffer after launch $1"
    fi
    # Dropbox survives logcat -c and catches native/ART aborts logcat misses.
    entries="$(adb_try adb_dev shell "ls $BUFFER_RC 2>/dev/null | grep -E 'crash|anr'")" || true
    if [[ -n "$entries" ]]; then
        log "note: dropbox entries exist; inspect if the run looks suspicious"
    fi
}

# Mandatory end block, best effort and on every exit path: a die() must not
# leave the app running or the screen awake. Both commands are attempted and
# the original status is preserved; a dry run prints the two commands only.
cleanup() {
    local rc=$?
    trap - EXIT
    if [[ "$E2E_DRY_RUN" == "1" ]]; then
        printf '  $ adb -s %s shell am force-stop %s\n' "$E2E_SERIAL" "$E2E_PACKAGE"
        printf '  $ adb -s %s shell input keyevent KEYCODE_SLEEP\n' "$E2E_SERIAL"
    else
        adb_dev shell am force-stop "$E2E_PACKAGE" >/dev/null 2>&1 || true
        adb_dev shell input keyevent KEYCODE_SLEEP >/dev/null 2>&1 || true
    fi
    exit "$rc"
}

main() {
    require_device
    trap cleanup EXIT
    log "package=$E2E_PACKAGE serial=$E2E_SERIAL launches=$LAUNCHES"

    local i
    for i in $(seq 1 "$LAUNCHES"); do
        log "launch $i/$LAUNCHES"
        if [[ "$E2E_DRY_RUN" == "1" ]]; then
            printf '  $ adb -s %s shell am force-stop %s; logcat -c; monkey ...\n' "$E2E_SERIAL" "$E2E_PACKAGE"
            printf '  (then wait %ss, require a live pid, scan for %s)\n' "$ALIVE_SECONDS" "$CRASH_TAGS"
        else
            launch_activity "$i"
            await_alive "$i"
            scan_crashes "$i"
        fi
    done

    # The mandatory end block lives in cleanup() so a die() mid-run still
    # force-stops the app and locks the screen (and both are attempted).
    log "cold launch x$LAUNCHES passed"
}

main "$@"
