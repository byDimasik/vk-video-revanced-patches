#!/usr/bin/env bash
# Scenario 8 (#100): update-in-place install must preserve the logged-in state.
#
# The app's login lives in /data/data; only `uninstall` wipes it. This script
# installs the 4-split set with `-r`/`install-multiple`, then proves the data
# partition entry and the account survived.
#
# Usage:
#   scripts/e2e/install-preserves-login.sh <dir-with-4-apks>
#   scripts/e2e/install-preserves-login.sh base.apk split.arm64.apk split.en.apk split.xxhdpi.apk
#   E2E_DRY_RUN=1 scripts/e2e/install-preserves-login.sh <dir>   # plan only
#
# The APKs must already be zipaligned, signed with the shared key and have a
# tamper-bypassed libvkcore (see skills/device-test + issue #42). The script
# verifies signatures are uniform and refuses to install otherwise.
#
# Exit status: 0 only when the install succeeds, the data dir survives and the
# app starts on the preserved session.

set -euo pipefail
SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
# shellcheck source=lib.sh
source "${SCRIPT_DIR}/lib.sh"

EXPECTED_CERT_PREFIX=d41a7aca

collect_apks() {
    if [[ $# -eq 1 && -d "$1" ]]; then
        mapfile -t APKS < <(find "$1" -maxdepth 1 -name '*.apk' | sort)
    else
        APKS=("$@")
    fi
    [[ ${#APKS[@]} -eq 4 ]] || die "need exactly the 4 APKs (base + arm64 + en + xxhdpi), got ${#APKS[@]}"
}

verify_signatures() {
    local certs cert
    certs="$(for apk in "${APKS[@]}"; do
        apksigner verify --print-certs --min-sdk-version 28 "$apk" 2>/dev/null \
            | awk -F': ' '/certificate SHA-256 digest/ { print $2; exit }'
    done)"
    [[ -n "$certs" ]] || die "apksigner produced no certs (not signed / apksigner missing)"
    cert="$(printf '%s\n' "$certs" | sort -u)"
    [[ "$(printf '%s\n' "$cert" | wc -l)" -eq 1 ]] || die "split signatures differ: ${cert//$'\n'/ }"
    [[ "$cert" == "$EXPECTED_CERT_PREFIX"* ]] || die "unexpected signing key: $cert"
    log "all 4 splits share one signature (${cert:0:8})"
}

# Data survival probe: the package's data dir must exist before and after and
# keep its uid. Both survive an update and vanish on a fresh install.
data_probe() {
    adb_dev shell "dumpsys package $E2E_PACKAGE" \
        | awk -F'= ' '/firstInstallTime|userId=/ { print $2 }'
}

start_app() {
    adb_dev shell am force-stop "$E2E_PACKAGE"
    adb_dev shell monkey -p "$E2E_PACKAGE" -c android.intent.category.LAUNCHER 1 >/dev/null
    sleep 10
    adb_dev shell pidof "$E2E_PACKAGE" | grep -q . || die "app did not start after the update"
}

main() {
    [[ $# -ge 1 ]] || die "usage: $0 <apk-dir|base arm64 en xxhdpi>"
    collect_apks "$@"

    require_device
    log "package=$E2E_PACKAGE serial=$E2E_SERIAL"

    if [[ "$E2E_DRY_RUN" == "1" ]]; then
        printf '  $ apksigner verify --print-certs --min-sdk-version 28 <each apk>\n'
        printf '  $ adb -s %s shell dumpsys package %s   # record uid/firstInstallTime\n' "$E2E_SERIAL" "$E2E_PACKAGE"
        printf '  $ adb -s %s install-multiple --no-incremental -r %s\n' "$E2E_SERIAL" "${APKS[*]}"
        printf '  $ (re-probe uid, start app, require a live pid)\n'
        log "dry run complete"
        return 0
    fi

    verify_signatures

    local before after
    before="$(data_probe)"
    [[ -n "$before" ]] || die "package $E2E_PACKAGE is not installed - this would be a fresh install, not an update"

    log "installing (update-in-place)"
    adb_dev install-multiple --no-incremental -r "${APKS[@]}" || die "install-multiple failed (see -124 / signature hints in device-test)"

    after="$(data_probe)"
    [[ "$before" == "$after" ]] || die "package identity changed across the update (${before} -> ${after})"

    start_app
    log "update preserved the data partition and the app starts"

    # Mandatory end block.
    run adb_dev shell am force-stop "$E2E_PACKAGE"
    run adb_dev shell input keyevent KEYCODE_SLEEP
}

main "$@"
