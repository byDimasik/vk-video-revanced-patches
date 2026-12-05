#!/usr/bin/env bash
# Scenario 5 (#100): placement survives rotation.
#
# Regression class: the chip is anchored once and then jumps on a vertical ->
# fullscreen (landscape) switch — to the screen centre, to the wrong corner, or
# off-screen — or vanishes entirely. The deterministic half asserts the chip
# still exists after the rotation and that its centre stays inside the player
# container; the judgment half is the "no jump" call an agent makes from the
# before/after frames.
#
# Usage:
#   scripts/e2e/agent-scenarios/rotation-stability.sh                 # Samsung default
#   scripts/e2e/agent-scenarios/rotation-stability.sh --serial <sn>
#   E2E_DRY_RUN=1 scripts/e2e/agent-scenarios/rotation-stability.sh   # plan only
#
# Exit: 0 structural pass (judgment still owed), 2 structural fail, 3 skip.
# NEVER unlocks the phone; restores the rotation settings, force-stops and locks.

set -euo pipefail
# shellcheck source=_agent-lib.sh
source "$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)/_agent-lib.sh"

agent_init rotation-stability "$@"

if [[ "$E2E_DRY_RUN" == "1" ]]; then
    ORIG_ACCEL=1 ORIG_ROT=0
else
    ORIG_ACCEL="$(adb_dev shell settings get system accelerometer_rotation 2>/dev/null | tr -d '\r' || true)"
    ORIG_ROT="$(adb_dev shell settings get system user_rotation 2>/dev/null | tr -d '\r' || true)"
fi
EXTRA_CLEANUP="adb_dev shell settings put system user_rotation '${ORIG_ROT:-0}' >/dev/null 2>&1; adb_dev shell settings put system accelerometer_rotation '${ORIG_ACCEL:-1}' >/dev/null 2>&1"

own_center() { grep -F "id/$1\"" "$UI_FILE" | bounds_center; }

inside() { # inside <container-rid> <cx> <cy>
    local b x1 y1 x2 y2
    b="$(grep -F "id/$1\"" "$UI_FILE" | sed -nE 's/.*bounds="\[([0-9]+),([0-9]+)\]\[([0-9]+),([0-9]+)\]".*/\1 \2 \3 \4/p' | head -1)"
    [[ -n "$b" ]] || return 1
    read -r x1 y1 x2 y2 <<<"$b"
    (( $2 >= x1 && $2 <= x2 && $3 >= y1 && $3 <= y2 ))
}

agent_brief_begin
agent_check corner-stable "portrait frame vs landscape frame, chip corner" "chip lands in the same corner region of the video in both orientations, same margin" "chip moved to another corner, the centre, or off the video"
agent_check no-slide "chip position immediately after the rotation (first 2 s)" "chip is already in place; at most a frame or two of reflow" "chip slides across the screen or flies in from elsewhere"
agent_check size-and-margin "chip size and edge margin in landscape" "comparable to portrait, still fully on screen, clear of system bars" "clipped, under a system bar, or hugging the very edge"
agent_brief_end

if [[ "$E2E_DRY_RUN" == "1" ]]; then
    dry_step "read and remember accelerometer_rotation/user_rotation"
    dry_step "launch, open a segmented video, wait for the chip"
    dry_step "assert chip inside playerContainer (portrait), screenshot"
    dry_step "lock rotation to landscape (user_rotation=1, accelerometer_rotation=0)"
    dry_step "assert chip still present and inside playerContainer, screenshot"
    dry_step "rotate back to portrait, assert chip inside playerContainer"
    dry_step "restore rotation settings, force-stop + KEYCODE_SLEEP"
    exit 0
fi

open_segmented_video
wait_for_chip 20 || die "chip never appeared; cannot judge placement"

assert_chip "portrait" present 5
dump_ui
read -r CX CY <<<"$(own_center playerContainer)"
if [[ -n "${CX:-}" ]]; then ok "playerContainer is on screen for the portrait frame"
else bad "playerContainer bounds missing"; fi
screenshot 1-portrait

adb_dev shell settings put system accelerometer_rotation 0
adb_dev shell settings put system user_rotation 1
sleep 3
assert_chip "landscape" present 15
screenshot 2-landscape

# The chip's own bounds; find it by text, then require its center inside the
# container. A missing container or a chip outside it is the jump regression.
dump_ui
CHIP_XY="$(grep -F 'text="Пропустить' "$UI_FILE" | bounds_center)"
if [[ -n "$CHIP_XY" ]]; then
    read -r CCX CCY <<<"$CHIP_XY"
    if inside playerContainer "$CCX" "$CCY"; then
        ok "landscape chip centre ($CCX,$CCY) inside playerContainer"
    else
        bad "landscape chip centre ($CCX,$CCY) escaped playerContainer"
    fi
else
    bad "chip has no bounds in the landscape dump"
fi

adb_dev shell settings put system user_rotation 0
sleep 3
assert_chip "back to portrait" present 15
dump_ui
CHIP_XY="$(grep -F 'text="Пропустить' "$UI_FILE" | bounds_center)"
if [[ -n "$CHIP_XY" ]]; then
    read -r CCX CCY <<<"$CHIP_XY"
    inside playerContainer "$CCX" "$CCY" \
        && ok "portrait chip back inside playerContainer" \
        || bad "chip outside playerContainer after rotating back"
else
    bad "chip did not return after rotating back to portrait"
fi
screenshot 3-portrait-again

agent_summary
