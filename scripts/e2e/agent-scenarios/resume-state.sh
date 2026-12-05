#!/usr/bin/env bash
# Scenario 6 (#100): resume state survives a lock/unlock.
#
# Regression class: after locking and waking, playback resumes at the stored
# position but the chip re-derives from timeline zero — a "first second" reset —
# or the segments are lost entirely. The deterministic half records the media
# position before the lock and requires it to survive; the judgment half checks
# the chip text names the same segment as before and that no 0:00 label flashes.
#
# This scenario is the ONE that touches the keyguard. It still never types a PIN:
# it wakes and swipes once; if the phone is PIN-protected and stays locked, the
# run SKIPs with instructions.
#
# Usage:
#   scripts/e2e/agent-scenarios/resume-state.sh                 # Samsung default
#   scripts/e2e/agent-scenarios/resume-state.sh --serial <sn>
#   E2E_DRY_RUN=1 scripts/e2e/agent-scenarios/resume-state.sh   # plan only
#
# Exit: 0 structural pass (judgment still owed), 2 structural fail, 3 skip.
# Force-stops and locks at the end (already locked on the skip path).

set -euo pipefail
# shellcheck source=_agent-lib.sh
source "$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)/_agent-lib.sh"

agent_init resume-state "$@"

position_ms() { media_position_ms; }

chip_segment() {
    grep -oE 'text="Пропустить: [^"]*"' "$UI_FILE" | head -1
}

agent_brief_begin
agent_check same-segment "chip text before vs after the lock" "the same segment name as before (e.g. both «Спонсор»), same count of chips" "a different segment, a first-segment «0:00-ish» flash, or no chip"
agent_check no-reset-flash "transition-unlock-*.png and unlock-transition.mp4 (first 3 s after unlock)" "chip returns already correct, no brief reset then correction" "a visible reset/correction sequence"
agent_check playback-continues "player after unlock" "video resumes near where it paused; mini/full page state unchanged" "restart from the beginning, player lost, or app relauched"
agent_brief_end

if [[ "$E2E_DRY_RUN" == "1" ]]; then
    dry_step "launch, scroll the feed to a segment-channel card, open it, wait for a chip"
    dry_step "let it play ~20 s with the chip up"
    dry_step "record dumpsys media_session position + chip text, screenshot"
    dry_step "record the screen through the lock/unlock so a first-second reset is visible"
    dry_step "KEYCODE_SLEEP, wait 3 s, KEYCODE_WAKEUP + one swipe"
    dry_step "burst-screenshot the first seconds after unlock"
    dry_step "skip (exit 3) if the keyguard is still up (PIN device)"
    dry_step "require the player back, position >= before - 2 s, chip same segment"
    dry_step "force-stop + KEYCODE_SLEEP"
    exit 0
fi

open_segmented_video
wait_for_chip 25 || fatal "no chip; the video needs a sponsor segment to judge resume"
sleep 8
dump_ui
BEFORE_POS="$(position_ms || true)"
BEFORE_CHIP="$(chip_segment || true)"
[[ -n "$BEFORE_POS" ]] || fatal "media_session reports no position; cannot judge resume"
[[ -n "$BEFORE_CHIP" ]] || fatal "no chip text captured before the lock"
log "before: position=${BEFORE_POS}ms chip='${BEFORE_CHIP}'"
screenshot 1-before-lock

# A reset flash lives in the first second and a post-wake still cannot show it. Roll
# the screen through the whole transition and grab a fast still sequence as well.
adb_dev shell rm -f /sdcard/e2e-resume.mp4 >/dev/null 2>&1 || true
adb_dev shell screenrecord --time-limit 14 --bit-rate 6000000 /sdcard/e2e-resume.mp4 \
    >/dev/null 2>&1 &
REC_PID=$!

adb_dev shell input keyevent KEYCODE_SLEEP
sleep 3
adb_dev shell input keyevent KEYCODE_WAKEUP
sleep 1
adb_dev shell input swipe 540 1900 540 600 200
sleep 2

if adb_dev shell dumpsys window 2>/dev/null | grep -qE 'mDreamingLockscreen=true|mShowingLockscreen=true'; then
    skip "phone is PIN/pattern protected: wake it once by hand and rerun (state stays)"
fi

# Transition frames, one every ~0.5 s across the judgement window.
for i in 1 2 3 4 5; do
    screenshot "transition-unlock-$i"
    sleep 0.4
done
wait "$REC_PID" 2>/dev/null || true
adb_dev pull /sdcard/e2e-resume.mp4 "$ART_DIR/unlock-transition.mp4" >/dev/null 2>&1 || true

wait_for_rid playerContainer 20 || bad "player did not come back after unlock"
wait_for_chip 25 || bad "chip did not come back after unlock"
sleep 2
dump_ui
AFTER_POS="$(position_ms || true)"
AFTER_CHIP="$(chip_segment || true)"
screenshot 2-after-unlock
log "after: position=${AFTER_POS:-?}ms chip='${AFTER_CHIP:-?}'"

if [[ -n "$AFTER_POS" ]] && (( AFTER_POS + 2000 >= BEFORE_POS )); then
    ok "position survived the lock (${BEFORE_POS}ms -> ${AFTER_POS}ms)"
elif [[ -n "$AFTER_POS" ]]; then
    bad "position reset across the lock (${BEFORE_POS}ms -> ${AFTER_POS}ms)"
else
    bad "no position after unlock"
fi

if [[ -n "$AFTER_CHIP" && "$AFTER_CHIP" == "$BEFORE_CHIP" ]]; then
    ok "same segment across the lock"
elif [[ -n "$AFTER_CHIP" ]]; then
    bad "segment changed across the lock: '$BEFORE_CHIP' -> '$AFTER_CHIP'"
else
    bad "chip absent after unlock"
fi

agent_summary
