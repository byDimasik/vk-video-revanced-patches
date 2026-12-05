#!/usr/bin/env bash
# Scenario 9 (#100): seekbar bands — visual verify.
#
# The overlay draws one translucent band per sponsor segment on the seekbar; the
# structural suite pins the span-overlap maths, so this scenario only has to put a
# real, segmented video on screen and hand an agent a precise frame checklist.
# Bands are a pure visual; there is nothing deterministic to assert beyond "the
# seekbar exists and a chip (i.e. segments) is present".
#
# Usage:
#   scripts/e2e/agent-scenarios/seekbar-bands.sh                 # Samsung default
#   scripts/e2e/agent-scenarios/seekbar-bands.sh --serial <sn>
#   E2E_DRY_RUN=1 scripts/e2e/agent-scenarios/seekbar-bands.sh   # plan only
#
# Exit: 0 structural pass (judgment still owed), 2 structural fail, 3 skip.
# NEVER unlocks the phone; force-stops and locks at the end.

set -euo pipefail
# shellcheck source=_agent-lib.sh
source "$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)/_agent-lib.sh"

agent_init seekbar-bands "$@"

agent_brief_begin
agent_check band-presence "the seekbar under the player" "one band per segment (chip count), each starting and ending inside the track" "bands missing, floating outside the track, or a count that disagrees with the chips"
agent_check colour-by-category "band tints against their segment category" "distinct category colours, translucent enough to read the track through them" "one uniform tint for all categories, opaque bands, or the played/unplayed colours inverted"
agent_check overlap "two overlapping segments, if the video has them" "a longer band spans the overlap instead of two separate blocks" "two blocks double-painted, or a gap in the overlap"
agent_check progress-fill "a played-through band" "the played portion is legible over the tint (fill and band do not cancel each other)" "band invisible once played, or fill hidden"
agent_brief_end

if [[ "$E2E_DRY_RUN" == "1" ]]; then
    dry_step "launch, scroll the feed to a segment-channel card, open it, wait for a chip (segments present)"
    dry_step "wait for seek_bar_view, screenshot the seekbar"
    dry_step "scrub 30 s forward, screenshot the played-band state"
    dry_step "switch to another app and back, screenshot again (survive resize)"
    dry_step "force-stop + KEYCODE_SLEEP"
    exit 0
fi

open_segmented_video
wait_for_chip 25 || die "no chip; pick a video with sponsor segments"
wait_for_rid seek_bar_view 20 || die "page seekbar never appeared"
sleep 2
screenshot 1-bands

# Play a little so at least one band is partially played.
adb_dev shell input swipe 540 1500 540 1500 100
sleep 6
screenshot 2-played

# App switch + return: the overlay relayout path (surface swap) must re-attach.
adb_dev shell input keyevent KEYCODE_HOME
sleep 2
adb_dev shell monkey -p "$E2E_PACKAGE" -c android.intent.category.LAUNCHER 1 >/dev/null 2>&1
sleep 4
wait_for_rid seek_bar_view 20 && ok "seekbar present after app switch" \
    || bad "seekbar lost after the app switch"
screenshot 3-after-return

dump_ui
COUNT="$(chip_count)"
[[ "$COUNT" -ge 1 ]] && ok "chip count $COUNT with bands on screen" || bad "chip vanished before the band judgment"

agent_summary
