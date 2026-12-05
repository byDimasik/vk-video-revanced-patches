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
agent_check band-presence "the seekbar under the player" "one band per segment of the video, each starting and ending inside the track" "bands missing, floating outside the track, or a band count that disagrees with the video's segments"
agent_check colour-by-category "band tints against their segment category" "distinct category colours, translucent enough to read the track through them" "one uniform tint for all categories, opaque bands, or the played/unplayed colours inverted"
agent_check overlap "two overlapping segments, if the video has them" "a longer band spans the overlap instead of two separate blocks" "two blocks double-painted, or a gap in the overlap"
agent_check progress-fill "a played-through band" "the played portion is legible over the tint (fill and band do not cancel each other)" "band invisible once played, or fill hidden"
agent_brief_end

if [[ "$E2E_DRY_RUN" == "1" ]]; then
    dry_step "launch, scroll the feed to a segment-channel card, open it, wait for a chip (segments present)"
    dry_step "wait for seek_bar_view, screenshot the seekbar"
    dry_step "scrub forward ~30% (the position must advance), screenshot the played-band state"
    dry_step "switch to another app and back, screenshot again (survive resize)"
    dry_step "force-stop + KEYCODE_SLEEP"
    exit 0
fi

open_segmented_video
wait_for_chip 25 || fatal "no chip; pick a video with sponsor segments"
wait_for_rid seek_bar_view 20 || fatal "page seekbar never appeared"
sleep 2
screenshot 1-bands

# Scrub forward so at least one band is partially played, and prove the position
# actually moved: a paused/no-op touch would otherwise leave 2-played identical to
# 1-bands while the brief still asks for a played-through band.
P0="$(media_position_ms || true)"
zone_y="$(grep -F 'id/touchable_seek_zone"' "$UI_FILE" | bounds_center | awk '{print $2; exit}' || true)"
width="$(adb_dev shell wm size 2>/dev/null | grep -oE '[0-9]+x[0-9]+' | cut -dx -f1 | head -1 || true)"
width="${width:-1080}"
if [[ -n "$zone_y" ]]; then
    adb_dev shell input tap $(( width * 35 / 100 )) "$zone_y"
    sleep 3
    P1="$(media_position_ms || true)"
    if [[ -n "$P0" && -n "$P1" ]] && (( P1 > P0 )); then
        ok "position advanced for the played-band frame (${P0} -> ${P1} ms)"
    else
        bad "position did not advance for the played-band frame (${P0:-?} -> ${P1:-?} ms)"
    fi
else
    bad "seek zone not found for the played-band scrub"
fi
sleep 2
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
[[ "$COUNT" -ge 1 ]] && ok "segments still staged ($COUNT chip(s)) for the band judgment" || bad "chip vanished before the band judgment"

agent_summary
