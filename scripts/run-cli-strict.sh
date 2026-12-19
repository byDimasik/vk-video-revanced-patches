#!/usr/bin/env bash
# Run the ReVanced CLI and FAIL when it reported a patch failure.
#
# The CLI exits 0 even when a patch throws: the failure is only a `SEVERE:` line
# on stdout/stderr, so `java -jar … patch …` looks green while the produced APK
# is missing the patch (issue #114 baseline). Every scripted patch run goes
# through here instead.
#
# Usage:
#   scripts/run-cli-strict.sh -p bundle.rvp -b -o out.apk base.apk
#   CLI_LOG=/path/log scripts/run-cli-strict.sh …      # keep the full log
#   CLI_JAR=/path/cli.jar scripts/run-cli-strict.sh …  # override the jar
#
# The `patch` subcommand and the jar are supplied here, so the arguments are the
# ones the CLI expects after `patch`.
#
# Exit: 0 only when the CLI exited 0, wrote the output APK, and printed no
# `SEVERE` line; 2 when the output APK is missing; 1 on any SEVERE line.
set -uo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
TOOLS_DIR="$(cd "$SCRIPT_DIR/.." && pwd)/tools"
CLI_JAR="${CLI_JAR:-${TOOLS_DIR}/revanced-cli-6.0.0-all.jar}"
CLI_LOG="${CLI_LOG:-$(mktemp -t cli-run.XXXXXX.log)}"

die() { printf '[cli] FAIL: %s\n' "$*" >&2; exit 1; }
log() { printf '[cli] %s\n' "$*" >&2; }

[[ -f "$CLI_JAR" ]] || die "CLI jar not found: $CLI_JAR (set CLI_JAR)"
[[ $# -gt 0 ]] || die "usage: run-cli-strict.sh <cli args after 'patch'>"

# The output path is needed for the "did it actually write anything" check.
OUT_APK=""
prev=""
for arg in "$@"; do
    [[ "$prev" == "-o" || "$prev" == "--out" ]] && OUT_APK="$arg"
    prev="$arg"
done
[[ -n "$OUT_APK" ]] || die "no -o/--out argument; the strict wrapper needs the output APK path"

log "jar=$CLI_JAR log=$CLI_LOG"
java -Xmx4g -jar "$CLI_JAR" patch "$@" 2>&1 | tee "$CLI_LOG"
java_status=${PIPESTATUS[0]}
tee_status=${PIPESTATUS[1]:-0}

if [[ "$java_status" -ne 0 ]]; then
    die "CLI exited $java_status (log: $CLI_LOG)"
fi
# A log we could not write is a log we cannot scan: the SEVERE check would read
# an empty/partial file and pass.
if [[ "$tee_status" -ne 0 ]]; then
    die "could not write the CLI log to $CLI_LOG (tee exited $tee_status)"
fi
[[ -s "$CLI_LOG" ]] || die "CLI log $CLI_LOG is empty; nothing to scan for SEVERE"

if [[ ! -s "$OUT_APK" ]]; then
    die "CLI exited 0 but wrote no output APK at $OUT_APK (log: $CLI_LOG)"
fi

# `SEVERE: …` is how a failed patch/fingerprint surfaces. Match the line start so
# a patch name containing the word cannot trip it.
# grep exits 1 for "no match" and 2 for "could not read" — only 1 means clean.
severe="$(grep -nE '(^|[[:space:]])SEVERE[: ]' "$CLI_LOG")"
grep_status=$?
if [[ "$grep_status" -gt 1 ]]; then
    die "could not scan the CLI log $CLI_LOG (grep exited $grep_status)"
fi
if [[ -n "$severe" ]]; then
    printf '[cli] SEVERE lines:\n%s\n' "$severe" >&2
    die "the CLI reported $(printf '%s\n' "$severe" | wc -l) SEVERE line(s) (log: $CLI_LOG)"
fi

log "ok: $OUT_APK (log: $CLI_LOG)"
