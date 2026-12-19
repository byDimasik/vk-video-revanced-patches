---
name: upgrading-base-app
description: Use when a new VK Video base-app version must be supported — pull the new APK set, re-run patches, fix fingerprint drift, defeat the native tamper check, and validate on a real device before committing.
---

# Upgrading the Base App Version

## Overview

Steps to move the patch target to a newer VK Video release. The upgrade is only "done" after a
patched build survives cold relaunches on a real device. Key rule: **never ship a build that was
not cold-launch tested via adb**.

## When to Use

- A new VK Video version is installed on a connected device (USB or tailnet adb) and must become
  the new patch target.
- Patches fail to match fingerprints after an app update.

## Phase 0.5 — baseline (MANDATORY, before any fix)

Every 2.0 phase that "knew" what was wrong from the spike was wrong about something; the
baseline stage corrected it twice. Nothing gets edited, relaxed or re-pointed until this
exists, and a spike finding is only a *hypothesis* to check here — re-verify it, never
inherit it.

Record, in the issue:

1. **Probe report.** `make probe APK=<new base>` (plus `--baseline <old base>`), full
   survived/drifted/vanished table. It is the work list and its rows are the only anchors
   that may be re-pointed.
2. **CLI SEVERE inventory.** Build the bundle and patch the stock base with
   `./scripts/run-cli-strict.sh` (`make patch BASE=…`), collect every `SEVERE:` line. Each
   one is a fingerprint that must be re-anchored — the CLI still exits 0 without them.
3. **Test-failure map.** `make test-audit` and `VKVIDEO_E2E=1 make test-e2e` against the new
   base: which audit rows, which reference sweeps, which real-APK tests fail. Structural
   failures name the register/type/opcode class of the bug before any device time is spent.
4. **Delta against the previous upgrade's findings.** Say explicitly which predicted drift
   actually happened and which did not; a prediction that came true for the wrong reason is
   still a wrong prediction and costs the next upgrade.

The baseline must be repeated after any base re-pull — a new sha invalidates it.

## Pipeline

1. **Acquire the full split set** from a device that has the new version:
   ```
   adb shell pm path com.vk.vkvideo          # list base + split_config.* apks
   adb pull <each path>
   ```
   Prefer a device pull over mirrors: apkpure serves base-only (no arm64 libs) unless signed URLs,
   RuStore/apkcombo endpoints rot. The base alone is NOT installable on 64-bit-only phones.

2. **Run the ReVanced CLI through the strict wrapper** (from repo root):
   ```
   make patch BASE=<base.apk>                    # builds the bundle, then patches
   ./scripts/run-cli-strict.sh -p <bundle.rvp> -b -o out/patched-<ver>.apk <base.apk>
   ```
   - The CLI exits 0 while printing `SEVERE:` for a failed patch, so a raw
     `java -jar … patch` looks green on a broken build. The wrapper tees the log, fails on
     any `SEVERE` line, and fails when no output APK was written — always use it.
   - Flag is `-p`, not `--patches`; `-b` bypasses signature verification of the input APK.
   - RAM: `-Xmx4g` peaked at ~3 GB with zero swap use on 1.170 and 1.171 — the host now has an
     8 GB swapfile. Only add swap if `free` shows none AND the run swaps.
   - Any `SEVERE: ... failed` line = a fingerprint that no longer matches. Fix and re-run.

3. **Fix fingerprint drift**: strings anchors survive renames best. Baksmali the dexes that contain
   the anchor strings (the CLI jar embeds baksmali:
   `java -cp tools/revanced-cli-6.0.0-all.jar com.android.tools.smali.baksmali.Main disassemble ...`)
   and compare method shapes between old and new versions. Loosen over-specified fingerprints
   (drop params/strings that moved) but keep at least one unique stable string anchor.
   Rebuild the bundle: `ANDROID_HOME=~/android ./gradlew rvp`, then copy to `tools/`.

   Observed drift classes (1.170 → 1.171) and the resolution each needs — do not just retype the
   new names, they move again:
   - **Obfuscated type names in injected smali.** Templates hardcode types they borrow from the
     app. `remapAppTypes` resolves each method ref by owner, name, arity and the most identical
     parameter types, and follows owners that moved with their package; a ref without a unique
     best match stays unchanged. Keep the ref shapes exact so the scoring has anchors.
   - **Whole obfuscated packages moved.** 1.171 renamed every `p72` class to `v72`; the
     template's `r$a` ctor argument `p72/q` survived as a `NoSuchMethodError` because no
     owner in the moved set was matched directly. `remapAppTypes` now matches an absent
     package to the existing package carrying the same referenced simple names, then
     resolves signatures against the new owners.
   - **Interface methods renamed in place.** 1.171 renamed `VideoFile.P0()` to `O0()` (82 app
     callers moved with it, the 3-caller namesake `n()` stayed). When the name is gone, the
     ref is matched by arity, return type and parameter shape, and ties break by call-site
     count, which the rename preserves.
   - **Class-presence tests are not enough.** A stale ctor argument or a renamed interface
     method compiles, injects and passes an existence check while crashing with
     `NoSuchMethodError` on device. `assertInjectedReferencesResolve()` walks every
     instruction of every injected class and requires each app reference to resolve by exact
     signature — keep it in the real-APK tests.
   - **Interfaces that exist only as a role.** `Lp73/a` became an unrelated validator; the
     autoplay interface is found from the two implementations the app always ships
     (`com/vk/libvideo/autoplay/VideoAutoPlay` and its empty stub) and their shared methods.
   - **Twin methods differing only by a branch.** Two `(J)V` seeks exist; the wanted one jumps
     with a `goto`, the other returns early. Pick by that, never by name.
   - **Builders whose setters return another class.** Resolve `(Context)` ctor + title setter +
     items setter on the same return type + terminal `Dialog` factory, and prefer the delegating
     pair over a self-returning one.
   - **Resource ids** move every version: re-read them from `aapt2 dump resources` and interpolate
     the constants (`SEEK_BAR_*`) instead of baking ids into smali.
   - **Drawable families** come in outer (`instance-of`, `const-class`) and inner variants plus a
     reflected interval class — update all three sites or the overlay silently refuses the new
     classes while every test still passes.

4. **Build the distributable as a MERGED-APK split set** (do NOT ship the CLI's apktool-rebuilt
   resources — they corrupt: spurious `@null` refs, wrong XML resource-id refs):
   - `base` = original base.apk entries + CLI-patched dexes (ALL of them — the CLI may rebuild
     into more dexes than the original had; iterate the CLI zip for `classes*.dex`, not the
     original) + CLI `AndroidManifest.xml` + CLI-patched target layouts (top shelf).
   - `split_config.arm64_v8a / en / xxhdpi` = original splits as-is.
   - Install with `adb install-multiple`. The split set must share one signature — re-sign each.

5. **Permission clashes on re-sign**: if another VK app (e.g. com.vk.im) installed later owns
   shared permissions (`com.vkontakte.android.permission.APP_REDIRECT`, `ACCESS_DATA`,
   `MAPS_RECEIVE`, `C2D_MESSAGE`), our re-signed build fails with
   `INSTALL_FAILED_DUPLICATE_PERMISSION` — even the unpatched app would. Fix: delete the
   `<permission>` **declarations** (keep `uses-permission`) from the patched manifest. Decode with
   `apktool d`, edit, `apktool b`, extract the rebuilt `AndroidManifest.xml` back into the merged
   base (never rebuild resources via apktool). Beware: an empty `${N}` in `sed -i "${N}d"` deletes
   the WHOLE file.

6. **Native tamper check (1.170+)**: the lib has been byte-identical across 1.170/1.171 —
   compare `sha256` with the last verified split first; if it matches, reuse the known patched
   copy instead of re-deriving. Otherwise: `libvkcore.so` verifies the APK and calls `_exit(1)` on
   mismatch (log tag: "error! verify new libraries in application!"). Symptom: process "exited
   cleanly (1)" seconds after launch, no Java crash. Fix: patch the check helper to a bare `ret`
   (find the function referencing the message string in .rodata, NOP-free single-instruction patch
   at its entry), repack into the arm64 split, re-sign. Re-check this per new version — the check
   may change.

7. **Sign**: `zipalign -f 4` then
   `apksigner sign --ks <keystore> --ks-pass pass:... --ks-key-alias <alias> --min-sdk-version 28`.
   Verify with `apksigner verify --min-sdk-version 28` (default verify may fail on old-API digest
   checks — pass the flag).

7b. **Logged-out reachability differs by version.** 1.171 gates the whole Profile tab behind a
   "Sign in to account" placeholder, so the profile-menu ReVanced row (and the settings screen
   behind it) is unreachable on a freshly uninstalled device. Check the same tab on a stock control
   build before calling a missing menu item a patch regression.

8. **Device validation (required)**: uninstall stock, `adb install-multiple`, cold-launch
   `MainActivity` ≥3 times, each time: `pidof` non-empty after ~20 s, `logcat -b crash` free of
   new fatals, `uiautomator dump` shows the feed. Only then install to the user's phone.

9. **Repo updates**:
   - Update `version.mk` (TARGET_VERSION / TARGET_VERSION_CODE / TARGET_SHA256 of the new base
     APK) — CI and `scripts/fetch-apk.sh` read it; a stale value makes verification fail.
   - **Register the new baseline** in `patches/src/test/resources/e2e/baselines.tsv`: add the
     version with the new APK's sha256, mark it `primary` and demote the old primary to
     `compat` (keep at most one compat entry; drop the one before it). Add its version-specific
     pins (resource ids, ctor shape, drawable family, getter/surface field) to `BaselinePins`
     and run `VKVIDEO_E2E=1 make test-e2e` against **both** baselines before the PR — a test
     suite that only ever sees the old bytes proves nothing about the new base.
     The APK files themselves stay untracked in `.cache/`; the table is what is reviewed.
   - Update any version-pinned docs; fingerprints with comment notes about old versions stay as
     history.
   - Bump nothing else: patch compat is package-level, not version-level.

## Anchor rules (which anchors survive a redesign)

Pick anchors by stability, not by convenience. In decreasing order of safety:

1. **Resource names** (`id/seek_bar`, `layout/catalog_video_topshelf`) — re-read the ids
   from `aapt2 dump resources` every version and interpolate them; the name is the anchor,
   the number never is.
2. **String constants** the app keeps for logs/analytics (`error! verify new libraries…`,
   segment labels) — obfuscation does not touch them. Grep the dexes, never guess.
3. **Unobfuscated field/method names** on app classes (`VideoFile`, `setProgressDrawable`,
   `VKTopBar`) and column names in `res/values`.
4. **Shape-only anchors** — parameter/register count, return type, call-site count,
   interface membership, first opcode. Use when every name is obfuscated; always combine
   two independent shape facts so a re-purposed namesake cannot match.
5. **Obfuscated method names and getters** (`K()`, `h`, `m$a`) — last resort. They move
   every release *and* get re-purposed in place: 2.0 moved the `VideoFile` user-id getter
   and turned the old name into an `int` getter, which is exactly the class of bug a name
   anchor cannot see. If a template must name one, pin its shape in a test so the rename
   fails the build instead of shipping a `NoSuchMethodError`.

Never resolve a bare simple name across packages without the package group (the remap and
the extension audit both do this): `c` exists in dozens of packages.

## Pitfalls

- CLI `--patches` doesn't exist; use `-p`. CLI arg order: `patch -p <bundle> -b -o <out> <apk>`.
- Java-written zips lack `META-INF/MANIFEST.MF` — sign with `--v1-signing-enabled false` or accept
  default v1+v2; both verified working.
- `ANDROID_HOME` must be set for `./gradlew rvp` or the bundle gets no `classes.dex`.
- /tmp is a per-user-quota tmpfs: `df` can show free space while writes still fail. Move big
  artifacts to /home (ext4).
- Pixel 8 Pro is 64-bit-only: armeabi-v7a-only libs → `INSTALL_FAILED_NO_MATCHING_ABIS`.

## Device verification (beyond the directed flow)

Directed flows prove the happy path and nothing else. A tick handler passed every directed
skip test and crashed real browsing within minutes because a field it read had been
re-purposed. For any dex-rewriting patch, on top of the device-test checklist:

- **Real-use periodic scenarios.** Exercise the changed callbacks while the app is in the
  states users leave it in: browse the feed with the mini-player up, lock and unlock and
  resume, rotate, open and close the player, rebind the holder across items. Prove the
  callback ran (`logcat | grep -c <tag>`), not just that the screen looked fine.
- **Timed capture, not `logcat -d`.** Clear the buffer, then capture live to a project-dir
  file for the whole scenario: rotation drops a spammy tag out of the main buffer in under
  a minute, so an absence in a `-d` sweep proves nothing.
- **A/B two devices, identical input.** When the owner reports a bug, or when a diagnosis
  could be device-level, replay the *same* video id and the *same* flow on the Samsung with
  the same build. Identical behaviour = data/flow cause; different = device-level cause
  (ART version, density, UI shell). Quote both captures.
- **Stricter verifier.** A dex patch that passes Samsung can still VerifyError on the Pixel
  (newer ART); both phones for dex work, and zero `VerifyError` lines is the pass bar.
- **Standard post-install sweep.** The nightly script records `lastInstallCrashDelta` and
  `lastInstallVerifyErrors`; read them before trusting an install, and treat a non-zero
  value as a failed gate even when the launcher looked fine.

## 1.171 findings (Dec 2026) — read before the next upgrade

The 1.171 upgrade (issue #74, findings comment) validated this skill under fire. What the
battle taught, beyond the drift classes above:

- **Start with `make probe` against the new base (epic #100's redesign probe kit).** It
  inventories resource ids, dex anchors, manifest, and libvkcore vs the pinned tables and
  emits a survived/drifted/vanished report per patch. Run it BEFORE touching any patch code —
  it converts the upgrade into a measured gap list.
- **Smali branch polarity is the recurring bug class.** Four consecutive PRs (#98, #104, #107,
  #108) each shipped 4–5 inverted-branch majors. The systemic fix is in place: every
  conditional in the injected smali is pinned by `ConditionalPolarityAuditTest` against
  `e2e/conditional-manifest.tsv` — extend that manifest when you add branches. Mnemonic trap:
  `if-gez` is `IF_GEZ` (branches when ≥ 0) — the mnemonics read opposite to intuition, which
  produced wrong fix directions twice. Trace every new branch with a truth table before
  committing.
- **The PR-blocking suite catches real bugs on day one** — trust it over review vibes. If CI
  fails after a merge to main, suspect the test pinned an old shape (see the #102→#108
  redraw-invariant evolution: tests must accept strictly-stronger designs, not just the
  shape that existed when they were written).
- **Deterministic beats agent-driven for infrastructure.** Provider waves killed every
  agent-driven nightly and turn during the cycle; the bash nightly script ran flawlessly
  every day. New automation should be bash-first with model judgment only at anomaly gates.
- **Post-outage resume protocol**: after provider/Gateway interruptions, FIRST sweep GitHub
  state for silently-completed gates (a gate-ready PR sat unmerged 36h once), then resume
  from committed state. Commit after every verified step — disk state is the only
  interruption-proof memory.
- **Stale-position class (player race)**: on resume/seek/autoskip the controller reports a
  transient wrong position (≈0 before the seek lands). The settle gate (#107/#108) arms on
  any backward jump >1.5 s and suppresses rendering until the position verifiably advances.
  Any new position consumer must consult it, and must read the RAW position before the
  stale-fallback.
- **Release discipline** (epic #109): versioned releases are tag = release name = bundle meta
  = `X.Y.Z+vkvideo.<appVersion>`; `verify-version.sh` hard-fails without a strict semver bump
  (legacy rolling-baseline equality allowed only for the first versioned release); every
  release sets latest; bundle.json (`created_at` WITHOUT trailing Z) ships on the `release`
  branch. Checklist: docs/releasing.md.
- **Device-gate order that worked**: uninstall → install-multiple → 3× cold launch → crash
  buffer → feature matrix (Samsung default; Pixel only in the night window, screen locked).
  Close out race-proof: force-stop → KEYCODE_SLEEP → re-verify pid empty (monkey/launcher
  intents can respawn the app and re-wake the screen).

## 2.0 findings (Dec 2026) — read before the next upgrade

The 2.0 redesign (issue #114) broke anchors by *identity*, not just by name:

- **Resolve the empty-autoplay stub by shape, never by class name.** The stub's name
  (`autoplay/e`) was re-used for an unrelated `Function1` while `EmptyAutoPlay.kt` moved to
  `y`. The reliable signal is structural: find the controller interface as the one interface
  of the real player that declares both the `(VideoFile)V` handoff and `release()V`, then
  require exactly one *other* implementer whose two bodies are bare (≤2 registers, only
  store/return). The real player always keeps wider frames there.
- **A narrowed items setter may move off the `(Context)`-constructible class.** In 2.0 the
  narrowed `J([CharSequence;I;preference/c$a;)` lives on `c02/e$a`, which has only a 4-arg
  ctor; `h02/i$a` overrides it and does have `(Context)`. The resolver's rule — only a setter
  declared on a `(Context)`-constructible class is usable — keeps picking the constructible
  subclass. Pin the narrowed listener type, its host and its index field in the real-APK test
  so a silent fallback to the plain bridge fails the suite.
- **`VideoFile` became an interface; `VideoFileOld` is the class.** Compile/inject against the
  interface. The `UserId` getter is now `Q0()`; `P0()` was re-purposed to `int` — the exact
  case the remap return-type guard exists for.
- **Pin `version.mk` in the upgrade PR.** The description/linked-issues pre-merge checks
  require the 2.0 pin and a pasted `make test-e2e` transcript in the PR body; `make check`
  must pass locally.
