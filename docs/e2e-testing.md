# e2e suite: which scenario lives where

Epic #100. The net exists so a 1.171 regression is caught before a device gate,
and so the redesign upgrade starts from a measurable baseline instead of a
manual loop.

## Layers

| Layer | Runs where | Cost | Catches |
|---|---|---|---|
| `make check` (build + JVM unit tests) | every PR, CI | deterministic | compile errors, patch/fingerprint drift, projection-level breakage |
| `make test-e2e-static` (PR-blocking) | every PR, CI | deterministic | structural smali guarantees: gate polarity, unbounded ancestor walk, click binding, hide-on-leave, mini path, lastIndex redraw, span-overlap colouring, resume rebind |
| `scripts/e2e/*.sh` | locally / nightly, device | adb | cold-launch survival, crash-buffer / VerifyError, update-in-place install keeping the login |
| `scripts/e2e/agent-scenarios/*.sh` | on demand, device | adb + model | stages each visual check and asserts structure; an agent judges the printed brief |

The deterministic layer never needs a device or the APK snapshot, so it is a
required PR check. Anything with a stable observable (exit status, pid, logcat
tag, source structure) belongs there. Anything that needs eyes stays agent-driven.

## Scenario table (#100)

| # | Scenario | Home |
|---|---|---|
| 1 | Patch builds clean, no fingerprint drift | `make check` (CI) |
| 2 | Smali invariants (#78-#98) | `E2eStructuralInvariantsTest` (CI) |
| 3 | Chip visibility matrix (structure half) | `E2eStructuralInvariantsTest`; UI half `agent-scenarios/chip-visibility.sh` |
| 4 | Chip clickability + tap seeks (structure half) | `E2eStructuralInvariantsTest`; UI half `agent-scenarios/chip-visibility.sh` |
| 5 | Placement across rotation / surface swap | `agent-scenarios/rotation-stability.sh` |
| 6 | Resume keeps position, segments re-derived | `E2eStructuralInvariantsTest` (rebind) + `agent-scenarios/resume-state.sh` |
| 7 | Cold launch x3, zero FATAL/VerifyError | `scripts/e2e/cold-launch.sh` |
| 8 | Install keeps the login | `scripts/e2e/install-preserves-login.sh` |
| 9 | Bands colour by span overlap | `E2eStructuralInvariantsTest`; UI half `agent-scenarios/seekbar-bands.sh` |
| 10 | Ad surfaces stay hidden | `agent-scenarios/chip-visibility.sh` (feed/mini/profile legs) |
| 11 | Autoskip scope / consumed segments | device UI (manual, player state) + `resume-state.sh` for the resume leg |
| 12 | ART VerifyError class | `cold-launch.sh` (JVM cannot see it) |

Segmented scenarios (`chip-visibility`, `resume-state`, `seekbar-bands`) never
pick an arbitrary card: segments are only derived for `Артемий Лебедев`, so they
scroll to that channel's cards (`E2E_CHANNEL` overrides) and treat a clip without
an integration as a retry, not a fail.

## Adding a scenario

- Stable observable + no device: add a test to
  `patches/src/test/kotlin/app/revanced/patches/vkvideo/sponsorskip/E2eStructuralInvariantsTest.kt`.
  Bind each assertion to the call inside the owning method body (the #98 lesson),
  and use `smali()` for descriptor literals (`;;` -> `;`).
- Needs a device but is a plain pass/fail: add a script under `scripts/e2e/`,
  source `lib.sh`, expose a `E2E_DRY_RUN=1` path that prints the plan, default to
  the Samsung serial, and end with force-stop + `KEYCODE_SLEEP`.
- Needs judgement: add a script under `scripts/e2e/agent-scenarios/`, source
  `_agent-lib.sh`, assert the structure, and emit the brief with `agent_check`.
  Follow `docs/e2e-agent-playbook.md` — it is the run/judge contract.

## Conditional audit (phase 2)

`ConditionalPolarityAuditTest` snapshots every conditional in the injected smali
per method (`patches/src/test/resources/e2e/conditional-manifest.tsv`). Adding
or removing a conditional fails the test until the manifest is regenerated, so a
new branch cannot slip in untested; the same test requires every
polarity-critical method to be named in `E2eStructuralInvariantsTest`. This is
the #98/#104/#107/#108 answer — #107 shipped inverted `if-gez`/`if-ltz`
polarities that only the device caught. Mnemonic: `if-gez` jumps when the value
is **neg**ative (unplayed side), `if-ltz` when it is **z**ero-or-more (played
side) — an overlap check that swaps them paints the wrong side of the track.
Regenerate with
`E2E_MANIFEST_WRITE=1 ./gradlew :patches:test --tests '*ConditionalPolarityAuditTest*'`,
then add the matching structural assertion.

## Running the device layer

```bash
make test-e2e-static                       # same as CI
make test-e2e-agent                        # every agent scenario, plan only
scripts/e2e/cold-launch.sh                 # Samsung default
E2E_DRY_RUN=1 scripts/e2e/cold-launch.sh   # plan only
scripts/e2e/install-preserves-login.sh <dir-with-4-signed-apks>
scripts/e2e/agent-scenarios/chip-visibility.sh   # staged run, judge the brief
```

## Redesign probe kit

`scripts/e2e/redesign-probe/` inventories resource ids, classes, string anchors
and native-library shapes against a new base APK and writes a per-patch gap
report. Run it before any upgrade porting; see its README for the status rules.
`make probe APK=<base.apk>` (or `make probe` to dry-run).

The Pixel is never touched unless `E2E_SERIAL` names it.
