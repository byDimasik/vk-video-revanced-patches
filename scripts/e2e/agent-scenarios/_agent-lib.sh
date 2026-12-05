#!/usr/bin/env bash
# Shared plumbing for the agent-judgment device scenarios (#100 phase 2).
#
# A scenario has two halves, and neither half is optional:
#
#   1. DRIVER (the helpers below): launch, adb input events, uiautomator dumps and
#      STRUCTURAL assertions. Everything here is deterministic; a scenario exits
#      non-zero when a structural assertion fails.
#   2. AGENT JUDGMENT BRIEF (agent_brief_begin / agent_check): a precise, machine-
#      consumable block saying what to look at on screen and what pass/fail mean.
#      An agent run consumes the brief plus the captured artifacts; it never has to
#      guess. The block format is deliberately the same one the redesign probe kit
#      reuses, so one agent brief parser serves both.
#
# Hard rules baked into this file (device-test skill):
#   * NEVER unlock the phone. Scenarios assume the screen is already awake and
#     unlocked and exit 3 (SKIP) instead of typing a PIN.
#   * ALWAYS force-stop the app and lock the screen on exit, success or failure.
#   * Samsung SM-G998W is the default lane. A second attached phone is only ever
#     touched through an explicit --serial / E2E_SERIAL.
#
# Usage inside a scenario:
#   source "$(dirname "$0")/_agent-lib.sh"
#   agent_init chip-visibility "$@"
#   ... driver ...
#   agent_summary
set -euo pipefail

SCENARIO_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
# shellcheck source=../lib.sh
source "${SCENARIO_DIR}/../lib.sh"

SCENARIO=""
OUT_ROOT="${E2E_AGENT_OUT:-out/e2e-agent}"
ART_DIR=""
UI_FILE=""
BRIEF_FILE=""
FAILURES=0
CHECKS=0

agent_init() {
    SCENARIO="${1:?scenario name required}"
    shift
    while [[ $# -gt 0 ]]; do
        case "$1" in
            --serial) E2E_SERIAL="${2:?--serial needs a value}"; shift 2 ;;
            --out) OUT_ROOT="${2:?--out needs a value}"; shift 2 ;;
            --dry-run) E2E_DRY_RUN=1; shift ;;
            -h|--help) sed -n '2,40p' "$0" | sed 's/^# \{0,1\}//'; exit 0 ;;
            *) die "unknown argument: $1" ;;
        esac
    done

    ART_DIR="${OUT_ROOT}/${SCENARIO}/$(date +%Y%m%d-%H%M%S)"
    mkdir -p "$ART_DIR"
    UI_FILE="${ART_DIR}/ui.xml"
    BRIEF_FILE="${ART_DIR}/brief.md"
    trap cleanup EXIT
    log "scenario=$SCENARIO serial=$E2E_SERIAL artifacts=$ART_DIR dry_run=$E2E_DRY_RUN"
    [[ "$E2E_DRY_RUN" == "1" ]] || require_device
    if [[ "$E2E_DRY_RUN" != "1" ]]; then
        # The screen must stay on for the whole run; the idle screendream steals
        # focus otherwise. The original setting is restored by cleanup.
        STAY_ON_ORIG="$(adb_dev shell settings get global stay_on_while_plugged_in 2>/dev/null | tr -d '\r' || true)"
        [[ "$STAY_ON_ORIG" =~ ^[0-9]+$ ]] || STAY_ON_ORIG=0
        adb_dev shell svc power stayon true >/dev/null 2>&1 || true
        require_unlocked
    fi
}

# The screen must be on AND past the keyguard. Both checks are read-only.
require_unlocked() {
    local power window
    # A screen dream (Photos etc.) is not a lock: wake and dismiss it once.
    if adb_dev shell dumpsys window 2>/dev/null | grep -q 'DreamActivity'; then
        adb_dev shell input keyevent KEYCODE_WAKEUP
        adb_dev shell input swipe 540 2000 540 600 200
        sleep 2
    fi
    power="$(adb_dev shell dumpsys power 2>/dev/null || true)"
    if grep -q 'Display Power: state=OFF' <<<"$power"; then
        skip "screen is off: wake the phone and unlock it, then rerun (no PIN is typed)"
    fi
    window="$(adb_dev shell dumpsys window 2>/dev/null || true)"
    if grep -qE 'mDreamingLockscreen=true|mShowingLockscreen=true|mCurrentFocus=.*[Kk]eyguard' <<<"$window"; then
        # One swipe first (swipe-only lock); a PIN lock stays and the run skips.
        adb_dev shell input keyevent KEYCODE_WAKEUP
        adb_dev shell input swipe 540 2000 540 600 200
        sleep 2
        window="$(adb_dev shell dumpsys window 2>/dev/null || true)"
        if grep -qE 'mDreamingLockscreen=true|mShowingLockscreen=true|mCurrentFocus=.*[Kk]eyguard' <<<"$window"; then
            skip "screen is locked: unlock the phone once, then rerun (scenarios never enter a PIN)"
        fi
    fi
}

# SKIP is not a failure: exit 3 so the runner can tell "needs a human" from a bug.
skip() {
    log "SKIP: $*"
    [[ -n "$BRIEF_FILE" ]] && printf 'skip: %s\n' "$*" >>"$BRIEF_FILE"
    exit 3
}

# Mandatory end block, every exit path. Best effort, original status preserved.
cleanup() {
    local rc=$?
    trap - EXIT
    [[ -n "${EXTRA_CLEANUP:-}" ]] && eval "$EXTRA_CLEANUP" || true
    if [[ -n "${STAY_ON_ORIG:-}" ]]; then
        adb_dev shell settings put global stay_on_while_plugged_in "$STAY_ON_ORIG" >/dev/null 2>&1 || true
    fi
    if [[ "$E2E_DRY_RUN" == "1" ]]; then
        printf '  $ adb -s %s shell am force-stop %s\n' "$E2E_SERIAL" "$E2E_PACKAGE"
        printf '  $ adb -s %s shell input keyevent KEYCODE_SLEEP\n' "$E2E_SERIAL"
    else
        adb_dev shell am force-stop "$E2E_PACKAGE" >/dev/null 2>&1 || true
        adb_dev shell input keyevent KEYCODE_SLEEP >/dev/null 2>&1 || true
    fi
    exit "$rc"
}

# ---- ui automation -------------------------------------------------------

dump_ui() {
    local attempt
    for attempt in 1 2 3; do
        if adb_dev shell uiautomator dump /sdcard/e2e-agent-ui.xml >/dev/null 2>&1; then
            adb_dev exec-out cat /sdcard/e2e-agent-ui.xml >"$UI_FILE" 2>/dev/null || continue
            # uiautomator emits one line; split so grep/awk work per node.
            sed -i 's/></>\n</g' "$UI_FILE"
            return 0
        fi
        sleep 1
    done
    return 1
}

bounds_center() {
    sed -nE 's/.*bounds="\[([0-9]+),([0-9]+)\]\[([0-9]+),([0-9]+)\]".*/\1 \2 \3 \4/p' \
        | awk 'NF == 4 { printf "%d %d\n", ($1 + $3) / 2, ($2 + $4) / 2; exit }'
}

# center of the first node whose resource id ends in /<name>
rid_center() { grep -F "id/$1\"" "$UI_FILE" | bounds_center; }

# center of the first node whose text equals <text>
text_center() { grep -F "text=\"$1\"" "$UI_FILE" | bounds_center; }

chip_present() { grep -qF 'text="Пропустить' "$UI_FILE"; }

# The chip is a TextView, never inside a WebView; count avoids re-dump races.
chip_count() { grep -cF 'text="Пропустить' "$UI_FILE" || true; }

has_rid() { grep -qF "id/$1\"" "$UI_FILE"; }

tap_text() {
    local xy
    dump_ui || die "uiautomator dump failed"
    xy="$(text_center "$1")"
    [[ -n "$xy" ]] || return 1
    # shellcheck disable=SC2086
    adb_dev shell input tap $xy
}

# ---- waiting -------------------------------------------------------------

# wait_for <predicate-cmd> <timeout-seconds> [empty-dumps-tolerated]
wait_until() {
    local predicate="$1" timeout="$2" tick
    for ((tick = 0; tick < timeout; tick++)); do
        if dump_ui && eval "$predicate"; then return 0; fi
        sleep 1
    done
    return 1
}

wait_for_rid() { wait_until "has_rid $1" "${2:-15}"; }
wait_for_chip() { wait_until chip_present "${1:-20}"; }

# ---- app navigation ------------------------------------------------------

launch_app() {
    adb_dev shell am force-stop "$E2E_PACKAGE"
    adb_dev logcat -c >/dev/null 2>&1 || true
    adb_dev shell monkey -p "$E2E_PACKAGE" -c android.intent.category.LAUNCHER 1 >/dev/null 2>&1 \
        || die "launch failed"
}

# Feed is ready when the recycler exists and a card title is on screen. The app
# restores the last screen (often a video), so back out until the feed is there.
open_feed() {
    local attempt
    launch_app
    for attempt in 1 2 3 4; do
        if wait_until 'has_rid recycler' 10; then
            wait_until 'grep -qF "id/titleView\"" "$UI_FILE"' 20 \
                || die "feed has no tappable card title"
            return 0
        fi
        log "feed not up (attempt $attempt); backing out"
        adb_dev shell input keyevent KEYCODE_BACK
        sleep 2
        if wait_until 'has_rid recycler' 5; then
            wait_until 'grep -qF "id/titleView\"" "$UI_FILE"' 20 \
                || die "feed has no tappable card title"
            return 0
        fi
        launch_app
    done
    die "feed never appeared (no recycler after 4 launches)"
}

# Tap the highest card title that sits below the toolbar but above the bottom nav.
open_video() {
    local xy attempt
    open_feed
    for attempt in 1 2 3; do
        xy="$(grep -F 'id/titleView"' "$UI_FILE" \
            | sed -nE 's/.*bounds="\[([0-9]+),([0-9]+)\]\[([0-9]+),([0-9]+)\]".*/\1 \2 \3 \4/p' \
            | awk 'NF == 4 { cy = ($2 + $4) / 2; if (cy > 300 && cy < 2250) { printf "%d %d\n", ($1 + $3) / 2, cy; exit } }')"
        [[ -n "$xy" ]] && break
        dump_ui || true
        sleep 1
    done
    [[ -n "$xy" ]] || die "no feed card title in the tappable band"
    # shellcheck disable=SC2086
    adb_dev shell input tap $xy
    wait_for_rid playerContainer 25 || die "tapping a feed card did not open the video page"
    wait_for_rid playerContainer 5 || true
    sleep 3
}

CHANNEL_MARKER="${E2E_CHANNEL:-Артемий Лебедев}"

# Tap the title of the card owned by <channel>: the channel label marks the card,
# the next titleView below it is its video.
tap_channel_card() {
    local cy xy
    cy="$(grep -F "text=\"$1\"" "$UI_FILE" | bounds_center | awk '{print $2; exit}')"
    [[ -n "$cy" ]] || return 1
    xy="$(grep -F 'id/titleView"' "$UI_FILE" \
        | sed -nE 's/.*bounds="\[([0-9]+),([0-9]+)\]\[([0-9]+),([0-9]+)\]".*/\1 \2 \3 \4/p' \
        | awk -v top="$cy" 'NF == 4 { cy = ($2 + $4) / 2; if (cy > top && cy < top + 700) { printf "%d %d\n", ($1 + $3) / 2, cy; exit } }')"
    [[ -n "$xy" ]] || return 1
    # shellcheck disable=SC2086
    adb_dev shell input tap $xy
}

# Sponsor segments are only derived for the Лебедев channel, so the scenario has
# to reach one of its cards, not any feed card. Scroll until its card is up, open
# it, and retry inside the channel when a clip has no integration.
open_segmented_video() {
    local attempt swipe
    for attempt in 1 2 3 4; do
        open_feed
        for swipe in 1 2 3 4 5 6; do
            dump_ui || die "uiautomator dump failed while looking for a segmented video"
            if tap_channel_card "$CHANNEL_MARKER"; then break; fi
            adb_dev shell input swipe 540 1700 540 800 250
            sleep 2
        done
        wait_for_rid playerContainer 25 || { log "card did not open (attempt $attempt)"; continue; }
        if wait_for_chip 12; then return 0; fi
        log "opened a clip without a segment; back and retry"
        adb_dev shell input keyevent KEYCODE_BACK
        sleep 2
    done
    die "no segmented ${CHANNEL_MARKER} video after 4 attempts"
}

# ---- assertions / brief --------------------------------------------------

ok() { CHECKS=$((CHECKS + 1)); printf 'PASS %s\n' "$*" | tee -a "$BRIEF_FILE"; }

bad() {
    CHECKS=$((CHECKS + 1)); FAILURES=$((FAILURES + 1))
    printf 'FAIL %s\n' "$*" | tee -a "$BRIEF_FILE"
}

# assert_chip <context> <present|absent> [timeout]
assert_chip() {
    local context="$1" expected="$2" timeout="${3:-12}"
    if [[ "$E2E_DRY_RUN" == "1" ]]; then
        printf '  assert chip %s in %s (timeout %ss)\n' "$expected" "$context" "$timeout"
        return 0
    fi
    if [[ "$expected" == "present" ]]; then
        if wait_for_chip "$timeout"; then ok "chip present: $context"
        else bad "chip missing: $context"; fi
    else
        # Give the tick a moment to hide an existing chip, then hold the absence.
        sleep 2
        dump_ui || { bad "ui dump failed: $context"; return; }
        if chip_present; then bad "chip visible: $context"; else ok "chip absent: $context"; fi
    fi
}

screenshot() {
    [[ "$E2E_DRY_RUN" == "1" ]] && return 0
    adb_dev exec-out screencap -p >"${ART_DIR}/$1.png" 2>/dev/null || true
}

agent_brief_begin() {
    {
        printf '=== AGENT JUDGMENT BRIEF ===\n'
        printf 'scenario: %s\n' "$SCENARIO"
        printf 'device: %s\n' "$E2E_SERIAL"
        printf 'artifacts: %s\n' "$ART_DIR"
        printf 'brief-format: 1\n'
        printf 'checks:\n'
    } | tee "$BRIEF_FILE"
}

# agent_check <id> <look-at> <pass means> <fail means>
agent_check() {
    {
        printf '  - id: %s\n' "$1"
        printf '    look: %s\n' "$2"
        printf '    pass: %s\n' "$3"
        printf '    fail: %s\n' "$4"
    } | tee -a "$BRIEF_FILE"
}

agent_brief_end() {
    {
        printf 'verdict: PASS only when every check above passes and no structural FAIL is listed.\n'
        printf 'report: write "scenario <id> PASS|FAIL — <one line per check>" plus artifact paths.\n'
        printf '=== END BRIEF ===\n'
    } | tee -a "$BRIEF_FILE"
}

agent_summary() {
    log "structural checks=$CHECKS failures=$FAILURES artifacts=$ART_DIR"
    [[ "$FAILURES" -eq 0 ]] || exit 2
}

# ---- dry-run helpers -----------------------------------------------------

dry_step() { printf '  step: %s\n' "$*"; }
