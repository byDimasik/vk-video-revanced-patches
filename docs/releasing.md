# Releasing

Versioned releases are cut from `main` with a signed-off tag. The workflow
`.github/workflows/release-tagged.yml` builds the bundle, enforces the version
discipline below, then publishes a GitHub Release with `make_latest=true`.

The rolling `main` release (`release.yml`) is separate and keeps following the
tip of `main`; it is not a versioned release.

## Versioning scheme

```
<semver core>+vkvideo.<upstream app version>
e.g. 1.0.0+vkvideo.1.171
```

- **Semver core** — our bundle version. Bump it in `patches/build.gradle.kts`
  (`version = "..."`). Patch bump for fixes, minor bump for patches/features,
  major bump for breaking changes in the bundle contract.
- **Build identifier** — `vkvideo.<TARGET_VERSION>` from `version.mk`. Never
  hardcoded; the build assembles it. `version.mk` is the single source of truth
  for the upstream app version.
- **Tag = release name = bundle meta version** (and the bundle manifest
  `Version`). Whatever ReVanced Manager reports is exactly the tag.

Why `+` is safe: Manager treats remote bundle versions as opaque strings
(`ReVancedAsset.version`), its update check is plain string equality, and the
CLI takes bundle files by path. No semver parser ever sees the tag. Verified
against `ReVanced/revanced-manager` and `ReVanced/revanced-cli` sources
(issue #109).

## Checklist

1. Confirm the target app version in `version.mk` (`TARGET_VERSION`) is the one
   being shipped. Bump it here first if the upstream app moved.
2. Bump `version` in `patches/build.gradle.kts` (semver core only).
3. Commit, open/update the PR, get CI green.
4. Ask the PM to confirm the release; only the PM merges — never self-merge.
5. After merge, tag the merge commit on `main` and push the tag:

   ```bash
   git checkout main && git pull --ff-only
   git tag 1.0.0+vkvideo.1.171
   git push origin 1.0.0+vkvideo.1.171
   ```

   Tags starting with a digit trigger the release workflow; `main` does not.
6. Watch the run. Any discipline violation hard-fails the job before a release
   is created.

## Enforced discipline

`scripts/release/verify-version.sh` (unit-tested by
`make test-release-scripts`, run in CI) hard-fails unless:

- tag == bundle meta version == `<gradle version>+vkvideo.<TARGET_VERSION>`;
- the bundle semver core is **strictly greater** than the previous release's
  (a release without a bump is a bug). Sole exception: on the very first
  versioned release the baseline is the mutable rolling `main` bundle, which
  push-CI may already have rebuilt at the new core, so equality is accepted
  there only (`--allow-equal` / `ALLOW_EQUAL=1` in the workflow);
- the app version in the tag equals `version.mk` `TARGET_VERSION` (so a
  `TARGET_VERSION` move cannot ship under a stale tag).

The workflow additionally verifies the manifest `Version` equals the bundle
meta version before publishing.

## Release assets

- `vk-video-patches.rvp` — the bundle.
- `bundle.json` — Manager update manifest: `version` (= tag), `description`,
  `created_at` (ISO-8601 **without** a trailing `Z`; Manager parses it as a
  local date-time and rejects the `Z` form), `download_url` → the `.rvp`.
  Signatures are currently optional and omitted.

The same `bundle.json` is committed to the `release` branch, giving a stable
raw URL for Manager auto-update:

```
https://raw.githubusercontent.com/byDimasik/vk-video-revanced-patches/release/bundle.json
```

## If a release is wrong

CI is the gate, but if a bad release ships: delete the GitHub Release (keep the
tag), fix, bump the semver core, and push a new tag. Never re-point a published
versioned tag. `make_latest` follows creation order, so the corrected release
becomes latest automatically.
