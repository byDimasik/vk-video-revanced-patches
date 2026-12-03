#!/usr/bin/env bash
# Shared plumbing for the deterministic adb e2e scripts.
# Sourced, not executed. Never runs in CI -- these scripts need a device.

set -euo pipefail

E2E_PACKAGE="${E2E_PACKAGE:-com.vk.vkvideo}"
# Samsung SM-G998W is the default lane; override with E2E_SERIAL.
E2E_SERIAL="${E2E_SERIAL:-R5CR20MZ88J}"
E2E_DRY_RUN="${E2E_DRY_RUN:-0}"

log() { printf '[e2e] %s\n' "$*" >&2; }
die() { printf '[e2e] FAIL: %s\n' "$*" >&2; exit 1; }

# adb wrapper: every device call goes through -s so a second attached phone
# (the Pixel) can never be hit by accident.
adb_dev() { adb -s "$E2E_SERIAL" "$@"; }

require_device() {
    if [[ "$E2E_DRY_RUN" == "1" ]]; then
        log "dry run: skipping device requirement"
        return 0
    fi
    adb devices | awk -v s="$E2E_SERIAL" '$1 == s && $2 == "device" { found = 1 } END { exit !found }' \
        || die "device $E2E_SERIAL is not attached and authorised"
}

# Run a command, or only print it on a dry run.
run() {
    if [[ "$E2E_DRY_RUN" == "1" ]]; then
        printf '  $ %s\n' "$*"
    else
        "$@"
    fi
}

# Human "yes/no" for a result, used in summaries.
verdict() { [[ "$1" -eq 0 ]] && echo PASS || echo FAIL; }
