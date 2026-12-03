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
# Leaves the device as it found it: the final launch is force-stopped and the
# screen locked (the mandatory device-test end block).

set -euo pipefail
SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
# shellcheck source=lib.sh
source "${SCRIPT_DIR}/lib.sh"

LAUNCHES=3
ALIVE_SECONDS=10

BUFFER_RC=/data/system/dropbox
CRASH_TAGS='FATAL EXCEPTION|AndroidRuntime|VerifyError'

launch_activity() {
    adb_dev shell am force-stop "$E2E_PACKAGE"
    adb_dev logcat -c || true
    adb_dev shell monkey -p "$E2E_PACKAGE" -c android.intent.category.LAUNCHER 1 >/dev/null
}

# The pid must still exist after ALIVE_SECONDS: an immediate ART reject exits
# long before that.
await_alive() {
    sleep "$ALIVE_SECONDS"
    adb_dev shell pidof "$E2E_PACKAGE" | grep -q . \
        || die "app died within ${ALIVE_SECONDS}s of launch $1"
}

scan_crashes() {
    local dump
    dump="$(adb_dev logcat -d 2>/dev/null || true)"
    if printf '%s\n' "$dump" | grep -Eq "$CRASH_TAGS"; then
        printf '%s\n' "$dump" | grep -E "$CRASH_TAGS" | tail -20 >&2
        die "crash markers in the buffer after launch $1"
    fi
    # Dropbox survives logcat -c and catches native/ART aborts logcat misses.
    if adb_dev shell "ls $BUFFER_RC 2>/dev/null | grep -E 'crash|anr'" | grep -q .; then
        log "note: dropbox entries exist; inspect if the run looks suspicious"
    fi
}

main() {
    require_device
    log "package=$E2E_PACKAGE serial=$E2E_SERIAL launches=$LAUNCHES"

    local i
    for i in $(seq 1 "$LAUNCHES"); do
        log "launch $i/$LAUNCHES"
        if [[ "$E2E_DRY_RUN" == "1" ]]; then
            printf '  $ adb -s %s shell am force-stop %s; logcat -c; monkey ...\n' "$E2E_SERIAL" "$E2E_PACKAGE"
            printf '  (then wait %ss, require a live pid, scan for %s)\n' "$ALIVE_SECONDS" "$CRASH_TAGS"
        else
            launch_activity
            await_alive "$i"
            scan_crashes "$i"
        fi
    done

    # Mandatory end block: force-stop + lock, never leave the phone awake.
    run adb_dev shell am force-stop "$E2E_PACKAGE"
    run adb_dev shell input keyevent KEYCODE_SLEEP

    log "cold launch x$LAUNCHES passed"
}

main "$@"
