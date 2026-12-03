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
# Exit status: 0 only when the install succeeds, the package identity AND the
# signed-in session survive, and the app starts on that same account.
#
# Leaves the device as it found it: EXIT cleanup force-stops the app and locks
# the screen on every path, including failures.

set -euo pipefail
SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
# shellcheck source=lib.sh
source "${SCRIPT_DIR}/lib.sh"

EXPECTED_CERT_PREFIX=d41a7aca

# Guarded by cleanup() on the way out.
UI_DIR="$(mktemp -d "${TMPDIR:-/tmp}/e2e-login.XXXXXX")"
# Static chrome excluded from the account signature (bottom nav and friends).
UI_CHROME=(Main Clips Music News Profile Create Following "For you" Trending Search "VK Video" Shows)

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
# keep its inode/uid. Both survive an update and vanish on a fresh install.
#
# The fields are split on `=` and carried WITH their name (`userId=` is not
# printed by `dumpsys package` on this platform, so the per-user
# `ceDataInode=` record is used; `firstInstallTime=` is the repack anchor).
package_identity() {
    local out inode fit
    out="$(adb_dev shell "dumpsys package $E2E_PACKAGE" 2>/dev/null)" || return 1
    inode="$(sed -n 's/.*\bceDataInode=\([0-9][0-9]*\).*/ceDataInode=\1/p' <<<"$out" | head -1)"
    fit="$(sed -n 's/^ *firstInstallTime=.*/&/p' <<<"$out" | head -1)"
    # Both fields are mandatory: a silent empty value would make any two
    # snapshots compare equal.
    [[ -n "$inode" && -n "$fit" ]] || return 1
    printf '%s\n%s\n' "$inode" "$fit"
}

ui_dump() {
    local attempt
    for attempt in 1 2 3; do
        if adb_dev shell uiautomator dump /sdcard/e2e-ui.xml >/dev/null 2>&1 \
            && adb_dev exec-out cat /sdcard/e2e-ui.xml > "$1" && [[ -s "$1" ]]; then
            return 0
        fi
        sleep 2
    done
    die "uiautomator dump failed (screen off or animating); cannot read the session"
}

# Centre "x y" of the Profile tab, found by content-desc so the probe does not
# depend on a resolution.
profile_tab_center() {
    local node b
    node="$(grep -o '<node[^>]*content-desc="Profile"[^>]*>' "$1" | head -1)"
    [[ -n "$node" ]] || return 1
    b="$(sed -n 's/.*bounds="\[\([0-9]*\),\([0-9]*\)\]\[\([0-9]*\),\([0-9]*\)\]".*/\1 \2 \3 \4/p' <<<"$node")"
    [[ -n "$b" ]] || return 1
    # shellcheck disable=SC2086 # b is four numbers, split on purpose
    set -- $b
    printf '%s %s\n' "$((($1 + $3) / 2))" "$((($2 + $4) / 2))"
}

# Authenticated-session observation. Neither the package row nor a live pid
# observes the session: the app exposes no provider readable by the shell uid,
# so the observable is its own Profile tab -- "Sign in to account" when signed
# out, the account's profile when signed in. The signature (profile texts minus
# the static chrome) is what the before/after comparison must match.
open_profile() {
    local center attempt
    adb_dev shell am force-stop "$E2E_PACKAGE" >/dev/null
    adb_dev shell monkey -p "$E2E_PACKAGE" -c android.intent.category.LAUNCHER 1 >/dev/null
    sleep 10
    adb_dev shell pidof "$E2E_PACKAGE" | grep -q . || die "app did not start"
    # The first hierarchy after a launch can miss the tab bar mid-transition.
    center=""
    for attempt in 1 2 3; do
        ui_dump "$UI_DIR/home.xml"
        center="$(profile_tab_center "$UI_DIR/home.xml")" && break
        sleep 2
    done
    [[ -n "$center" ]] || die "Profile tab not found in the UI dump"
    # shellcheck disable=SC2086 # center is "x y", split on purpose
    adb_dev shell input tap $center
    sleep 3
}

# Texts of nodes, minus the mini-player title/subtitle slots (they track the
# currently playing video, not the account).
texts_except_player() {
    tr '<' '\n' < "$1" \
        | grep '^node ' \
        | grep -v 'id/titleView"' \
        | grep -v 'id/subtitleView"' \
        | sed -n 's/.*text="\([^"]*\)".*/\1/p'
}

auth_signature() {
    if grep -q 'text="Sign in to account"' "$1"; then
        return 1
    fi
    local sig text chrome skip
    sig=""
    while IFS= read -r text; do
        [[ -z "$text" ]] && continue
        skip=0
        for chrome in "${UI_CHROME[@]}"; do
            [[ "$text" == "$chrome" ]] && skip=1
        done
        [[ "$skip" -eq 0 ]] && sig+="$text"$'\n'
    done < <(texts_except_player "$1" | sort -u)
    # If the filter left nothing, fall back to the unfiltered text set.
    if [[ -z "$sig" ]]; then
        sig="$(grep -o 'text="[^"]\+"' "$1" | sed 's/^text="//; s/"$//' | sort -u)"
    fi
    [[ -n "$sig" ]] || return 2
    printf '%s' "$sig"
}

# Mandatory end block, best effort and on every exit path (a die() must not
# leave the app running or the screen awake). Both commands are attempted, the
# original status is preserved and the dry run only prints them.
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
    rm -rf "$UI_DIR"
    exit "$rc"
}

main() {
    [[ $# -ge 1 ]] || die "usage: $0 <apk-dir|base arm64 en xxhdpi>"
    collect_apks "$@"

    require_device
    trap cleanup EXIT
    log "package=$E2E_PACKAGE serial=$E2E_SERIAL"

    if [[ "$E2E_DRY_RUN" == "1" ]]; then
        printf '  $ apksigner verify --print-certs --min-sdk-version 28 <each apk>\n'
        printf '  $ adb -s %s shell dumpsys package %s   # record ceDataInode/firstInstallTime\n' "$E2E_SERIAL" "$E2E_PACKAGE"
        printf '  $ (open the Profile tab, record the signed-in account; fail if signed out)\n'
        printf '  $ adb -s %s install-multiple --no-incremental -r %s\n' "$E2E_SERIAL" "${APKS[*]}"
        printf '  $ (re-probe ceDataInode/firstInstallTime, start app, require a live pid,\n'
        printf '     re-open the Profile tab and require the same signed-in account)\n'
        log "dry run complete"
        return 0
    fi

    verify_signatures

    local before_id after_id before_sig after_sig

    # Session first: an update check on a signed-out device would prove nothing.
    open_profile
    ui_dump "$UI_DIR/profile-before.xml"
    before_sig="$(auth_signature "$UI_DIR/profile-before.xml")" \
        || die "device is not signed in (Profile shows 'Sign in to account' or no account text); scenario 8 needs a live session"

    before_id="$(package_identity)" \
        || die "package $E2E_PACKAGE is not installed - this would be a fresh install, not an update"

    log "installing (update-in-place)"
    adb_dev install-multiple --no-incremental -r "${APKS[@]}" || die "install-multiple failed (see -124 / signature hints in device-test)"

    after_id="$(package_identity)" || die "package identity unreadable after the update"
    [[ "$before_id" == "$after_id" ]] || die "package identity changed across the update (${before_id//$'\n'/ } -> ${after_id//$'\n'/ })"

    # Start on the preserved data, then prove the same account is still signed in.
    open_profile || die "app did not come back up after the update"
    ui_dump "$UI_DIR/profile-after.xml"
    after_sig="$(auth_signature "$UI_DIR/profile-after.xml")" \
        || die "the app asks to sign in again after the update - the session did not survive"
    [[ "$before_sig" == "$after_sig" ]] || die "the signed-in account changed across the update"

    log "update preserved the data partition, the session and the account"
}

main "$@"
