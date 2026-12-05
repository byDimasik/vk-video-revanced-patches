# Agent-driven visual test playbook (#100)

The agent layer covers what cannot be asserted from a dump: placement, a jump
between frames, a colour band, a reset flash. It is a thin, scripted layer: the
scenario does the deterministic staging and structure checks, and the agent only
answers the judgment questions. Everything else belongs in `make test-e2e-static`
or the plain device scripts.

## Roles

- **Driver (bash)**: force-stops, launches, taps, dumps, asserts. It decides the
  structural PASS/FAIL and exits `0` / `2` / `3`.
- **Judging agent**: runs after the driver, reads the brief, looks at the frames,
  and posts a verdict. It does not improvise navigation; if the scene is wrong it
  reports that as the finding.

The brief format (`brief-format: 1`) is shared with the redesign probe kit
(`scripts/e2e/redesign-probe/`). One parser serves both.

## Procedure

1. **Prepare the phone.** Samsung SM-G998W on USB is the default lane. Wake it and
   unlock it once: scenarios never type a PIN. When the screen is off or on a
   swipe-only keyguard the driver wakes, dismisses a screen dream and swipes
   once; a PIN lock still ends the run as SKIP. The driver holds
   `stay_on_while_plugged_in` for the run and restores it on exit. Disable
   "auto-rotate" only if the scenario does not want it (the rotation scenario
   sets and restores it itself). Never point a run at the Pixel outside the
   night window without approval.
2. **Confirm the build.** The installed build must be the branch build under
   test. A stale install makes every verdict worthless — check
   `dumpsys package com.vk.vkvideo | grep lastUpdateTime` against the APK mtime,
   or reinstall via the device-test skill.
3. **Run the scenario.** `E2E_DRY_RUN=1` first on an unfamiliar device; then for
   real. The driver leaves the app in the judged state and prints the artifact
   dir. Scenarios that need sponsor segments stage them through the segment
   channel: `open_segmented_video` scrolls the feed to a card of
   `E2E_CHANNEL` (default `Артемий Лебедев` — segments are only derived for that
   channel), opens it, and retries when a clip has no integration.
4. **Judge.** Read `<artifacts>/brief.md`, open every screenshot, answer each
   `check:` with PASS or FAIL and a one-line reason. Judge only what the brief
   asks; a structural `FAIL` line is already a verdict component.
5. **Report.** Post exactly:

   ```
   scenario <id> PASS|FAIL
   - <check id>: PASS|FAIL — <reason>
   artifacts: <dir>
   ```

   A PASS with no reason is not a verdict. If the driver exited `3`, report
   `SKIP — <printed reason>` and do not judge.
6. **Cleanup** is automatic (force-stop + lock). Leave the phone locked.

## Judgment rules

- Assert on state and relative position, never on exact pixels: "same corner as
  the portrait frame", not "x=812".
- A frame pair is required for any motion claim. A single frame cannot prove
  "no jump"; the driver captures the pair, the agent compares them.
- Colour bands: judge distinctness and legibility, not a fixed RGB value.
- If the video has no sponsor segment (no chip), the run is a SKIP, never a FAIL;
  the driver dies before judging in that case.
- A blank/launcher frame means the driver lost the app: report it, do not judge
  the checks from it.

## Adding a scenario

Copy an existing script. Keep the driver minimal: stage, assert structure, write
the brief with `agent_check` lines, `agent_summary`. Add the row to the README
table and to the scenario map in `docs/e2e-testing.md`. Any assertion that can be
a dump/selector check must be one — do not hand the agent a structural question.

## Redesign spike reuse

On the redesign branch the same loop runs against the new base: the probe kit
produces the gap report first, then these scenarios judge whether the surviving
anchors still *behave*. A scenario that cannot even stage (no chip, no seekbar)
is itself a probe finding — record it as `vanished` in the gap report instead of
retrying blindly.
