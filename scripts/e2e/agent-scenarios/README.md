# Agent-driven device scenarios (#100 phase 2)

One script per non-deterministic check from the epic table. Each script is a
deterministic driver plus an AGENT JUDGMENT BRIEF: the driver stages the screen
and asserts structure, the brief tells a judging agent what to look at and what
PASS/FAIL mean. Read `docs/e2e-agent-playbook.md` before running one.

| Script | Epic row | Structural part | Judgment part |
|---|---|---|---|
| `chip-visibility.sh` | 3, 4, 10 | chip text present on the video page, absent on feed/mini/profile/after leaving | legibility, over-video placement, no ghost |
| `rotation-stability.sh` | 5 | chip survives both rotations and stays inside `playerContainer` | no corner jump, no slide, margins hold |
| `resume-state.sh` | 6 | media position survives a lock, same segment chip | no reset flash, playback continues |
| `seekbar-bands.sh` | 9 | seekbar present, survives an app switch | band count/colour/overlap/fill |

## Run

```bash
scripts/e2e/agent-scenarios/chip-visibility.sh                  # Samsung default
scripts/e2e/agent-scenarios/chip-visibility.sh --serial <sn>    # explicit device
E2E_DRY_RUN=1 scripts/e2e/agent-scenarios/rotation-stability.sh # plan, no device
```

Exit codes: `0` structural pass (judgment still owed), `2` structural fail,
`3` skip (screen off / locked / no spanning video). Artifacts land in
`out/e2e-agent/<scenario>/<timestamp>/` (`brief.md`, `ui.xml`, screenshots).

## Rules

- Never types a PIN: with the screen off or on a swipe-only lock the driver
  wakes and swipes once; a PIN lock leaves the run as SKIP.
- Segmented scenarios only open `Артемий Лебедев` cards (`E2E_CHANNEL` override):
  segments are derived for that channel only.
- Always force-stops `com.vk.vkvideo` and locks the screen on exit, also on fail.
- Samsung SM-G998W is the default. The Pixel is only touched via `--serial`.
- A scenario is "done" only when an agent has judged its brief and posted a
  verdict; the structural exit code alone is not a result.
