# Redesign probe kit (#100)

First-hour, scripted triage for a new base app version. It inventories the
anchors every patch depends on and writes a **gap report**: survived, drifted,
vanished, per patch. Run it before porting so the upgrade is a list, not a hunt.

Bash only, deterministic, no device or network. Input is an APK set (base is
enough; put the arm64 split next to it for the native checks), output is
`gap-report.md` + `gap-report.json`.

## Run

```bash
scripts/e2e/redesign-probe/probe.sh --apk /path/to/new/base.apk
scripts/e2e/redesign-probe/probe.sh --dir /path/with/base-and-splits --baseline /path/old-base.apk
scripts/e2e/redesign-probe/probe.sh --dry-run            # plan only, no tools needed
```

Requires `aapt2` (`ANDROID_HOME` or PATH) and the baksmali-bearing
`tools/revanced-cli-*.jar` (`CLI_JAR` overrides). Exit 0 whenever the report is
written; drift is data.

## Reading the report

| status | meaning | action |
|---|---|---|
| survived | anchor still present at the same id/shape | port normally |
| drifted | name present, id or hash changed | update the constant; it compiles but crashes if left |
| vanished | anchor gone | new anchor strategy before porting that patch |

Drifted/vanished rows are the porting tickets. Feed the report to the
`upgrading-base-app` skill; record an unstageable agent scenario as a vanished
anchor here. A **survived** verdict only proves the anchor exists — behaviour
still needs the device scenarios.

`pinned.tsv` is the anchor table. Add a row when a patch gains a new
discriminator; change an expected value only when a port deliberately adopts the
new one, and name the version in the commit.
