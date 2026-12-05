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

# Fatal STRUCTURAL failure: exit 2 (scenario contract, see the playbook). Unlike
# lib.sh's die (exit 1) this keeps the exit code the brief promises; the EXIT trap
# still runs cleanup, so the app is force-stopped and the screen locked.
fatal() {
    log "FAIL: $*"
    [[ -n "$BRIEF_FILE" ]] && printf 'fail: %s\n' "$*" >>"$BRIEF_FILE"
    exit 2
}

# Mandatory end block, every exit path. Best effort, original status preserved.
cleanup() {
    local rc=$?
    trap - EXIT
    # A dry run never touched the device, and its ORIG_* reads are placeholders, so
    # replaying EXTRA_CLEANUP here would push fake rotation values onto a real phone.
    if [[ "$E2E_DRY_RUN" != "1" && -n "${EXTRA_CLEANUP:-}" ]]; then
        eval "$EXTRA_CLEANUP" || true
    fi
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
    dump_ui || fatal "uiautomator dump failed"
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
        || fatal "launch failed"
}

# Feed is ready when the recycler exists and a card title is on screen. The app
# restores the last screen (often a video), so back out until the feed is there.
open_feed() {
    local attempt
    launch_app
    for attempt in 1 2 3 4; do
        if wait_until 'has_rid recycler' 10; then
            wait_until 'grep -qF "id/titleView\"" "$UI_FILE"' 20 \
                || fatal "feed has no tappable card title"
            return 0
        fi
        log "feed not up (attempt $attempt); backing out"
        adb_dev shell input keyevent KEYCODE_BACK
        sleep 2
        if wait_until 'has_rid recycler' 5; then
            wait_until 'grep -qF "id/titleView\"" "$UI_FILE"' 20 \
                || fatal "feed has no tappable card title"
            return 0
        fi
        launch_app
    done
    fatal "feed never appeared (no recycler after 4 launches)"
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
    [[ -n "$xy" ]] || fatal "no feed card title in the tappable band"
    # shellcheck disable=SC2086
    adb_dev shell input tap $xy
    wait_for_rid playerContainer 25 || fatal "tapping a feed card did not open the video page"
    wait_for_rid playerContainer 5 || true
    sleep 3
}

# Channel labels the segment-bearing cards are tagged with. The Лебедев channel
# shows as "LABELCOM" on its cards; page/older builds may use the proper name.
CHANNEL_MARKERS="${E2E_CHANNEL:-LABELCOM Артемий Лебедев}"

# Tap the title of the card owned by one of $CHANNEL_MARKERS: the channel label
# marks the card, the next titleView below it is its video.
tap_channel_card() {
    local marker cy xy
    for marker in $CHANNEL_MARKERS; do
        cy="$(grep -F "text=\"$marker" "$UI_FILE" | bounds_center | awk '{print $2; exit}')"
        [[ -n "$cy" ]] || continue
        xy="$(grep -F 'id/titleView"' "$UI_FILE" \
            | sed -nE 's/.*bounds="\[([0-9]+),([0-9]+)\]\[([0-9]+),([0-9]+)\]".*/\1 \2 \3 \4/p' \
            | awk -v top="$cy" 'NF == 4 { cy = ($2 + $4) / 2; if (cy > top && cy < top + 700) { printf "%d %d\n", ($1 + $3) / 2, cy; exit } }')"
        [[ -n "$xy" ]] || continue
        # shellcheck disable=SC2086
        adb_dev shell input tap $xy
        return 0
    done
    return 1
}

# Sponsor segments come from the video's official episodes (chapter marks) and
# only the Лебедев channel carries them, so the staging has to land on one of
# that channel's clips. Episode marks rarely start at 0, so after opening a clip
# the driver also scrubs the timeline: a chip is a mark whose category is set to
# "show button", and the scrub stops on the first one it lands in.
#
# Search is the primary route (the feed is shuffled and may not show the channel
# at all); scrolling the feed cards is the fallback.
open_segmented_video() {
    local attempt
    # Search always types "labelcom", so an explicit E2E_CHANNEL (several space-
    # separated markers, often Cyrillic that `input text` mangles) cannot be used as
    # the query. With an override the marker-filtered feed is the only route that
    # guarantees the clip belongs to the named channel; without one the search is
    # the primary route and the feed is the fallback.
    if [[ -z "${E2E_CHANNEL:-}" ]]; then
        for attempt in 1 2; do
            search_results || break
            local card
            for card in 1 2 3 4 5; do
                dump_ui || fatal "uiautomator dump failed in the search results"
                if ! tap_result_card "$card"; then break; fi
                if wait_for_rid touchable_seek_zone 20; then
                    if wait_for_chip 12 || scrub_for_chip; then return 0; fi
                    log "result $card has no chip; back to the results"
                    adb_dev shell input keyevent KEYCODE_BACK
                    sleep 3
                    dump_ui || true
                else
                    log "result $card did not open a player"
                fi
            done
        done
    fi
    feed_segmented_video
}

# Type the search term into the app search and wait for a result list.
search_results() {
    local attempt
    for attempt in 1 2 3; do
        open_feed
        adb_dev shell input tap 990 144
        sleep 3
        adb_dev shell input text "labelcom"
        sleep 2
        adb_dev shell input keyevent 66
        sleep 6
        dump_ui || return 1
        if grep -qE 'id/(title|titleView)"' "$UI_FILE"; then return 0; fi
        log "search produced no results (attempt $attempt)"
    done
    return 1
}

# Tap the nth title in the result list (n is 1-based).
tap_result_card() {
    local n="$1" xy
    xy="$(grep -E 'id/(title|titleView)"' "$UI_FILE" | sed -n "${n}p" \
        | sed -nE 's/.*bounds="\[([0-9]+),([0-9]+)\]\[([0-9]+),([0-9]+)\].*/\1 \2 \3 \4/p' \
        | awk 'NF == 4 { printf "%d %d\n", ($1 + $3) / 2, ($2 + $4) / 2 }')"
    [[ -n "$xy" ]] || return 1
    # shellcheck disable=SC2086
    adb_dev shell input tap $xy
}

# Fallback: scroll the feed for a card of the channel and open it.
feed_segmented_video() {
    local attempt swipe
    for attempt in 1 2 3; do
        open_feed
        for swipe in 1 2 3 4 5 6 7 8; do
            dump_ui || fatal "uiautomator dump failed while looking for a segmented video"
            if tap_channel_card; then
                if wait_for_rid touchable_seek_zone 20; then
                    if wait_for_chip 12 || scrub_for_chip; then return 0; fi
                    log "clip has no chip; back and continue (attempt $attempt)"
                    adb_dev shell input keyevent KEYCODE_BACK
                    sleep 2
                    dump_ui || true
                fi
            fi
            adb_dev shell input swipe 540 1700 540 800 250
            sleep 2
        done
        log "no segmented video on this feed pass (attempt $attempt)"
    done
    skip "no video with a sponsor mark found (search and feed); the channel may have no marked episode up"
}

# Scrub the player timeline in steps and stop at the first chip. The video page
# is detected by the seek zone id (the feed has none, and playerContainer also
# exists for the mini player).
scrub_for_chip() {
    local pct zone_y width x
    for pct in 12 25 40 55 70 85 95 5; do
        dump_ui || return 1
        zone_y="$(grep -F 'id/touchable_seek_zone"' "$UI_FILE" | bounds_center | awk '{print $2; exit}')"
        [[ -n "$zone_y" ]] || return 1
        width="$(adb_dev shell wm size 2>/dev/null | grep -oE '[0-9]+x[0-9]+' | cut -dx -f1 | head -1)"
        width="${width:-1080}"
        x=$(( pct * width / 100 ))
        adb_dev shell input tap "$x" "$zone_y"
        sleep 2
        dump_ui || true
        chip_present && return 0
    done
    return 1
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
        # The timeout IS the absence window: let the tick hide the chip, then poll for
        # the whole window so a ghost that returns after one snapshot is still caught.
        local deadline=$((SECONDS + timeout))
        sleep 2
        dump_ui || { bad "ui dump failed: $context"; return; }
        if chip_present; then bad "chip visible: $context"; return; fi
        while (( SECONDS < deadline )); do
            sleep 1
            dump_ui || continue
            if chip_present; then bad "chip reappeared within ${timeout}s: $context"; return; fi
        done
        ok "chip absent for ${timeout}s: $context"
    fi
}

# Capture a PNG into the artifact dir and record a structural failure when the frame
# is missing or not a PNG. `|| true` used to hide a dead screencap, leaving an empty
# file the judge would treat as a real frame.
screenshot() {
    [[ "$E2E_DRY_RUN" == "1" ]] && return 0
    local f="${ART_DIR}/$1.png" magic
    if ! adb_dev exec-out screencap -p >"$f" 2>/dev/null; then
        rm -f "$f"; bad "screenshot capture failed: $1"; return 0
    fi
    magic="$(head -c 4 "$f" 2>/dev/null | od -An -tx1 | tr -d ' \n')"
    if [[ "$magic" != "89504e47" ]]; then
        rm -f "$f"; bad "screenshot is not a PNG: $1"; return 0
    fi
    return 0
}

# Current playback position (ms) of the VK session only. A bare grep would take the
# first position in the global dump, which can belong to another media session
# (Spotify etc.) and make before/after readings incomparable.
media_position_ms() {
    adb_dev shell dumpsys media_session 2>/dev/null | awk -v pkg="$E2E_PACKAGE" '
        function flush() {
            if (buf ~ pkg && match(buf, /position=[0-9]+/)) {
                print substr(buf, RSTART + 9, RLENGTH - 9); exit
            }
        }
        /Media session record/ { flush(); buf = "" }
        { buf = buf $0 "\n" }
        END { flush() }
    '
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
    return 0
}

# ---- dry-run helpers -----------------------------------------------------

dry_step() { printf '  step: %s\n' "$*"; }
