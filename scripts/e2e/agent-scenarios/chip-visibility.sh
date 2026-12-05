#!/usr/bin/env bash
# Scenario 3/4/10 (#100): chip visibility matrix.
#
# Structural half (deterministic, this script): the chip text "Пропустить: …" must
# be present on the full video page and absent on every other surface — feed,
# minimized player (mini), profile tab — and it must disappear when the page is
# left. A chip left behind on a feed card or the mini is the #97 regression class.
#
# Judgment half: an agent run confirms the chip is legible, over the video (not
# over static chrome), and gone without a ghost frame. See the brief block.
#
# Usage:
#   scripts/e2e/agent-scenarios/chip-visibility.sh                  # Samsung default
#   scripts/e2e/agent-scenarios/chip-visibility.sh --serial <sn>
#   E2E_DRY_RUN=1 scripts/e2e/agent-scenarios/chip-visibility.sh    # plan only
#
# Exit: 0 structural pass (judgment still owed), 2 structural fail, 3 skip
# (screen off/locked). NEVER unlocks the phone; force-stops and locks at the end.

set -euo pipefail
# shellcheck source=_agent-lib.sh
source "$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)/_agent-lib.sh"

agent_init chip-visibility "$@"

agent_brief_begin
agent_check feed-no-chip "feed tab, a card row under the toolbar" "no chip anywhere on the feed" "any chip text on a card, thumbnail or header"
agent_check video-page-chip "a currently playing video page" "one chip in a lower corner of the video, readable, clear of the seekbar" "no chip, chip over chrome/seekbar, or two chips"
agent_check mini-no-chip "after Back (player minimized, mini bar at the bottom)" "no chip over the mini bar or the feed" "chip on the mini bar or floating over the feed"
agent_check profile-no-chip "Profile tab" "no chip" "any chip on the profile screen"
agent_check leave-hides "Back out of the video page to the feed" "chip disappears without a ghost frame or a leftover chip" "chip stays visible / re-appears later"
agent_brief_end

if [[ "$E2E_DRY_RUN" == "1" ]]; then
    dry_step "launch app, wait for feed (recycler + card title)"
    dry_step "assert chip absent on the feed"
    dry_step "tap a feed card from the segment channel, wait for playerContainer, assert chip present"
    dry_step "screenshot the video page"
    dry_step "Back to mini, wait for miniPlayerView, assert chip absent"
    dry_step "force-stop, relaunch, open Profile tab, assert chip absent"
    dry_step "reopen a segmented video, assert chip present, Back twice, assert chip absent on the feed"
    dry_step "force-stop + KEYCODE_SLEEP"
    exit 0
fi

# 1. Feed: no chip.
open_feed
sleep 2
assert_chip "feed" absent 8
screenshot 1-feed

# 2. Video page: chip.
open_segmented_video
assert_chip "video page" present 20
screenshot 2-video-page

# 3. Mini: Back minimizes; the mini host id is the structural marker.
adb_dev shell input keyevent KEYCODE_BACK
wait_for_rid miniPlayerView 15 || log "note: miniPlayerView did not appear; judging the surface as-is"
assert_chip "mini player" absent 12
screenshot 3-mini

# 4. Profile: no chip.
launch_app
wait_for_rid recycler 30 || fatal "feed never appeared for the profile step"
sleep 2
if tap_text "Profile" || tap_text "Профиль"; then
    wait_for_rid playerContainer 3 || true
    sleep 2
    assert_chip "profile tab" absent 8
    screenshot 4-profile
else
    bad "profile tab entry not found in the feed"
fi

# 5. Leave the page: chip hides.
open_segmented_video
assert_chip "video page (re-entry)" present 20
adb_dev shell input keyevent KEYCODE_BACK
sleep 1
adb_dev shell input keyevent KEYCODE_BACK
assert_chip "after leaving the page" absent 12
screenshot 5-after-leave

agent_summary
