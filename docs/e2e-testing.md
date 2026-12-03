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
| agent device run (`device-test` skill) | on demand | model | visual placement, state across app switch, ad/autoskip behaviour |

The deterministic layer never needs a device or the APK snapshot, so it is a
required PR check. Anything with a stable observable (exit status, pid, logcat
tag, source structure) belongs there. Anything that needs eyes stays agent-driven.

## Scenario table (#100)

| # | Scenario | Home |
|---|---|---|
| 1 | Patch builds clean, no fingerprint drift | `make check` (CI) |
| 2 | Smali invariants (#78-#98) | `E2eStructuralInvariantsTest` (CI) |
| 3 | Chip visibility matrix (structure half) | `E2eStructuralInvariantsTest`; UI half device |
| 4 | Chip clickability + tap seeks (structure half) | `E2eStructuralInvariantsTest`; UI half device |
| 5 | Placement across rotation / surface swap | device UI |
| 6 | Resume keeps position, segments re-derived | `E2eStructuralInvariantsTest` (rebind) + device UI |
| 7 | Cold launch x3, zero FATAL/VerifyError | `scripts/e2e/cold-launch.sh` |
| 8 | Install keeps the login | `scripts/e2e/install-preserves-login.sh` |
| 9 | Bands colour by span overlap | `E2eStructuralInvariantsTest`; UI half device |
| 10 | Ad surfaces stay hidden | device UI |
| 11 | Autoskip scope / consumed segments | device UI |
| 12 | ART VerifyError class | `cold-launch.sh` (JVM cannot see it) |

## Adding a scenario

- Stable observable + no device: add a test to
  `patches/src/test/kotlin/app/revanced/patches/vkvideo/sponsorskip/E2eStructuralInvariantsTest.kt`.
  Bind each assertion to the call inside the owning method body (the #98 lesson),
  and use `smali()` for descriptor literals (`;;` -> `;`).
- Needs a device but is a plain pass/fail: add a script under `scripts/e2e/`,
  source `lib.sh`, expose a `E2E_DRY_RUN=1` path that prints the plan, default to
  the Samsung serial, and end with force-stop + `KEYCODE_SLEEP`.
- Needs judgement: extend the `device-test` skill checklist and the agent brief
  template.

## Running the device layer

```bash
make test-e2e-static                       # same as CI
scripts/e2e/cold-launch.sh                 # Samsung default
E2E_DRY_RUN=1 scripts/e2e/cold-launch.sh   # plan only
scripts/e2e/install-preserves-login.sh <dir-with-4-signed-apks>
```

The Pixel is never touched unless `E2E_SERIAL` names it.
