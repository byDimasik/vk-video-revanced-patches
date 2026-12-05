#!/usr/bin/env bash
# Redesign probe kit (#100 phase 2).
#
# A scripted first hour against a NEW base app version: it inventories which
# resource ids, classes, string anchors and native-library shapes our patches
# depend on still exist, and turns the answer into a per-patch gap report
# (survived / drifted / vanished). Run it BEFORE any porting: the report is the
# work list the upgrade skill consumes.
#
# Purely file-based and deterministic; no device, no network, no model. The APK
# set is the input, the report is the only output that matters.
#
# Usage:
#   scripts/e2e/redesign-probe/probe.sh --apk /path/base.apk
#   scripts/e2e/redesign-probe/probe.sh --dir /path/to/split-dir
#   scripts/e2e/redesign-probe/probe.sh --apk base.apk --baseline old-base.apk
#   scripts/e2e/redesign-probe/probe.sh --dry-run
#
#   --out DIR        report directory (default out/redesign-probe/<ts>)
#   --reference F    pinned table (default pinned.tsv next to this script)
#   --baseline APK   also inventory an old base and diff the manifest facts
#
# Exit: 0 report written (drift is data, not failure), 1 tooling/input error.
#
# The gap report is markdown for a human plus JSON for the upgrade skill:
#   <out>/gap-report.md, <out>/gap-report.json, <out>/inventory/*

set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REFERENCE="${SCRIPT_DIR}/pinned.tsv"
DRY_RUN=0
APK=""
DIR=""
BASELINE=""
OUT=""
ARM_SPLIT=""

log() { printf '[probe] %s\n' "$*" >&2; }
die() { printf '[probe] FAIL: %s\n' "$*" >&2; exit 1; }

usage() { sed -n '2,32p' "$0" | sed 's/^# \{0,1\}//'; exit 0; }

while [[ $# -gt 0 ]]; do
    case "$1" in
        --apk) APK="${2:?}"; shift 2 ;;
        --dir) DIR="${2:?}"; shift 2 ;;
        --baseline) BASELINE="${2:?}"; shift 2 ;;
        --out) OUT="${2:?}"; shift 2 ;;
        --reference) REFERENCE="${2:?}"; shift 2 ;;
        --dry-run) DRY_RUN=1; shift ;;
        -h|--help) usage ;;
        *) die "unknown argument: $1" ;;
    esac
done

# ---- tooling -------------------------------------------------------------

find_aapt2() {
    if command -v aapt2 >/dev/null 2>&1; then command -v aapt2; return; fi
    local home="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}"
    [[ -n "$home" ]] || return 1
    find "$home/build-tools" -maxdepth 2 -name aapt2 -type f 2>/dev/null | sort -V | tail -1
}

AAPT2="$(find_aapt2 || true)"
CLI_JAR="${CLI_JAR:-$(cd "$SCRIPT_DIR/../../.." && pwd)/tools/revanced-cli-6.0.0-all.jar}"

resolve_base() {
    if [[ -n "$APK" ]]; then
        [[ -f "$APK" ]] || die "no such apk: $APK"
        BASE="$APK"
        return
    fi
    [[ -n "$DIR" ]] || die "need --apk or --dir"
    BASE="$(find "$DIR" -maxdepth 1 -name '*.apk' | grep -E '/(base|hybrid-base|old-base)[^/]*\.apk$' | sort | head -1 || true)"
    [[ -n "$BASE" ]] || BASE="$(find "$DIR" -maxdepth 1 -name '*.apk' | sort | head -1 || true)"
    [[ -n "$BASE" ]] || die "no apk in $DIR"
}

find_arm_split() {
    local d="${1:-}" base
    [[ -n "$d" ]] || return 1
    base="$(basename "$BASE")"
    # Match "arm64" in the FILENAME only: with a parent dir named /tmp/arm64 every
    # apk would match and sorting could pick the base again.
    find "$d" -maxdepth 1 -name '*arm64*.apk' ! -name "$base" | sort | head -1
}

if [[ "$DRY_RUN" == "1" ]]; then
    OUT="${OUT:-out/redesign-probe/dry-run}"
    printf '[probe] dry run: plan only\n'
    printf '  tools: aapt2=%s baksmali-jar=%s\n' "${AAPT2:-<resolution failed>}" "$CLI_JAR"
    printf '  input: --apk <base.apk> or --dir <split dir>\n'
    printf '  steps:\n'
    printf '    1. dump resources -> id<->name inventory, compare the pinned table\n'
    printf '    2. baksmali every classes*.dex -> class inventory, grep string anchors\n'
    printf '    3. manifest dump -> version/activities/permissions facts (+ diff vs --baseline)\n'
    printf '    4. native split -> libvkcore/libverify presence, sha256, tamper string\n'
    printf '    5. write gap-report.md + gap-report.json (survived/drifted/vanished/unchecked per patch)\n'
    printf '  out: %s\n' "$OUT"
    exit 0
fi

[[ -n "$AAPT2" ]] || die "aapt2 not found (set ANDROID_HOME or put aapt2 on PATH)"
[[ -f "$CLI_JAR" ]] || die "baksmali jar not found: $CLI_JAR"
[[ -f "$REFERENCE" ]] || die "pinned table not found: $REFERENCE"

resolve_base
OUT="${OUT:-out/redesign-probe/$(date +%Y%m%d-%H%M%S)}"
INV="${OUT}/inventory"
mkdir -p "$OUT"
# A reused --out must not leak a previous APK's classes or libs into this report:
# a class removed from the new APK would otherwise still "survive".
rm -rf "$INV"
mkdir -p "$INV"
log "base=$BASE out=$OUT"

if [[ -z "$DIR" ]]; then
    DIR="$(cd "$(dirname "$BASE")" && pwd)"
fi
ARM_SPLIT="$(find_arm_split "$DIR" || true)"

# ---- inventories ---------------------------------------------------------

"$AAPT2" dump resources "$BASE" >"$INV/resources.txt" 2>/dev/null || die "aapt2 resource dump failed"
"$AAPT2" dump xmltree --file AndroidManifest.xml "$BASE" >"$INV/manifest.txt" 2>/dev/null \
    || die "aapt2 manifest dump failed"
"$AAPT2" dump badging "$BASE" 2>/dev/null | head -1 >"$INV/badging.txt" || true
VERSION_NAME="$(sed -nE "s/.*versionName='([^']*)'.*/\1/p" "$INV/badging.txt" | head -1)"
VERSION_CODE="$(sed -nE "s/.*versionCode='([^']*)'.*/\1/p" "$INV/badging.txt" | head -1)"

# name <TAB> id and the reverse, from `resource 0x... pkg:id/name`
sed -nE 's/^[[:space:]]*resource (0x[0-9a-f]+) [^ ]*id\/([^ ]+).*/\2\t\1/p' "$INV/resources.txt" >"$INV/rid-by-name.txt"
sed -nE 's/^[[:space:]]*resource (0x[0-9a-f]+) [^ ]*id\/([^ ]+).*/\1\t\2/p' "$INV/resources.txt" >"$INV/rid-by-id.txt"
sed -nE 's/^[[:space:]]*resource (0x[0-9a-f]+) [^ ]*layout\/([^ ]+).*/\2\t\1/p' "$INV/resources.txt" >"$INV/layout-by-name.txt"

# Manifest facts a redesign actually moves.
grep -E 'uses-permission|android:name|activity|versionName|versionCode|exported' "$INV/manifest.txt" \
    >"$INV/manifest-facts.txt" || true

# Dex: every class, plus one smali tree for string anchors.
mkdir -p "$INV/smali"
unzip -o -q -j "$BASE" 'classes*.dex' -d "$INV/dex" 2>/dev/null \
    || die "no classes*.dex in $BASE"
for dex in "$INV"/dex/*.dex; do
    java -cp "$CLI_JAR" com.android.tools.smali.baksmali.Main d "$dex" -o "$INV/smali" >/dev/null 2>&1 \
        || die "baksmali failed on $dex"
done
find "$INV/smali" -name '*.smali' | sed "s|$INV/smali/||; s|\.smali$||; s|^|L|; s|$|;|" \
    | sort >"$INV/classes.txt"

# Native: split lib inventory. LIBS_CHECKED drives unchecked-vs-vanished later.
LIBS_CHECKED=0
if [[ -n "$ARM_SPLIT" ]]; then
    LIBS_CHECKED=1
    unzip -l "$ARM_SPLIT" 'lib/*' 2>/dev/null | awk '{print $4}' | grep '^lib/' >"$INV/libs.txt" || true
    for entry in lib/arm64-v8a/libvkcore.so lib/arm64-v8a/libverify.so; do
        name="$(basename "$entry")"
        tmp="$INV/.$name.tmp"
        rm -f "$tmp"
        # Extract to a temp file and publish only on success: a failing unzip still
        # creates the redirect target, and an empty file then reads as "survived".
        if unzip -p "$ARM_SPLIT" "$entry" >"$tmp" 2>/dev/null && [[ -s "$tmp" ]]; then
            mv "$tmp" "$INV/$name"
            sha256sum "$INV/$name" | awk '{print $1}' >"$INV/$name.sha256"
            strings "$INV/$name" 2>/dev/null | grep -F 'error! verify new libraries' \
                >"$INV/$name.tamper" || true
        else
            log "note: $entry not extractable from $ARM_SPLIT"
            rm -f "$tmp" "$INV/$name" "$INV/$name.sha256" "$INV/$name.tamper"
        fi
    done
else
    log "note: no arm64 split next to the base; lib checks are skipped"
fi

# Baseline manifest diff (informational, but an explicitly named one must exist).
if [[ -n "$BASELINE" ]]; then
    [[ -f "$BASELINE" ]] || die "no such baseline apk: $BASELINE"
    "$AAPT2" dump xmltree --file AndroidManifest.xml "$BASELINE" >"$INV/manifest-baseline.txt" 2>/dev/null || true
    grep -E 'uses-permission|android:name|activity|versionName|versionCode|exported' \
        "$INV/manifest-baseline.txt" >"$INV/manifest-facts-baseline.txt" 2>/dev/null || true
    diff -u "$INV/manifest-facts-baseline.txt" "$INV/manifest-facts.txt" >"$INV/manifest.diff" 2>/dev/null || true
fi

# ---- evaluation ----------------------------------------------------------

STATUSES=0
SURVIVED=0
DRIFTED=0
VANISHED=0
UNCHECKED=0
ROWS_JSON=""
ROWS_MD=""
CURRENT_PATCH=""

json_escape() { # JSON string body, including backslashes and control chars
    local s="$1"
    s="${s//\\/\\\\}"
    s="${s//\"/\\\"}"
    s="${s//$'\n'/\\n}"
    s="${s//$'\r'/\\r}"
    s="${s//$'\t'/\\t}"
    printf '%s' "$s"
}

row() { # row <patch> <kind> <value> <status> <detail>
    local patch="$1" kind="$2" value="$3" status="$4" detail="$5"
    STATUSES=$((STATUSES + 1))
    case "$status" in
        survived) SURVIVED=$((SURVIVED + 1)) ;;
        drifted) DRIFTED=$((DRIFTED + 1)) ;;
        vanished) VANISHED=$((VANISHED + 1)) ;;
        unchecked) UNCHECKED=$((UNCHECKED + 1)) ;;
    esac
    if [[ "$patch" != "$CURRENT_PATCH" ]]; then
        ROWS_MD+=$'\n'"### ${patch}"$'\n\n'
        ROWS_MD+='| kind | anchor | status | detail |'$'\n''|---|---|---|---|'$'\n'
        CURRENT_PATCH="$patch"
    fi
    ROWS_MD+="| ${kind} | \`${value}\` | **${status}** | ${detail} |"$'\n'
    ROWS_JSON+="{\"patch\":\"$(json_escape "$patch")\",\"kind\":\"$(json_escape "$kind")\",\"value\":\"$(json_escape "$value")\",\"status\":\"${status}\",\"detail\":\"$(json_escape "$detail")\"},"
}

while IFS=$'\t' read -r patch kind value expected; do
    [[ -z "$patch" || "$patch" == \#* ]] && continue
    case "$kind" in
        rid)
            id="$(awk -F'\t' -v v="$value" '$1 == v { print $2; exit }' "$INV/rid-by-name.txt")"
            if [[ -z "$id" ]]; then
                row "$patch" rid "$value" vanished "name absent from the resource table"
            elif [[ -n "$expected" && "$id" != "$expected" ]]; then
                row "$patch" rid "$value" drifted "id moved ${expected} -> ${id}"
            else
                row "$patch" rid "$value" survived "id ${id:-present}"
            fi
            ;;
        rid-id)
            name="$(awk -F'\t' -v v="$value" '$1 == v { print $2; exit }' "$INV/rid-by-id.txt")"
            if [[ -n "$name" ]]; then
                row "$patch" rid-id "$value" survived "now named ${name}"
            else
                row "$patch" rid-id "$value" vanished "numeric id absent"
            fi
            ;;
        layout)
            id="$(awk -F'\t' -v v="$value" '$1 == v { print $2; exit }' "$INV/layout-by-name.txt")"
            if [[ -z "$id" ]]; then
                row "$patch" layout "$value" vanished "layout absent"
            elif [[ -n "$expected" && "$id" != "$expected" ]]; then
                row "$patch" layout "$value" drifted "layout id moved ${expected} -> ${id}"
            else
                row "$patch" layout "$value" survived "layout id ${id}"
            fi
            ;;
        class)
            if grep -qxF "$value" "$INV/classes.txt"; then
                row "$patch" class "$value" survived "class present"
            else
                row "$patch" class "$value" vanished "class absent from every dex"
            fi
            ;;
        string)
            if grep -rqF -- "$value" "$INV/smali"; then
                row "$patch" string "$value" survived "literal present"
            else
                row "$patch" string "$value" vanished "literal absent"
            fi
            ;;
        lib)
            entry_name="$(basename "$value")"
            if [[ "$LIBS_CHECKED" -eq 0 ]]; then
                row "$patch" lib "$value" unchecked "no arm64 split supplied; not inspected"
            elif [[ ! -f "$INV/$entry_name" ]]; then
                row "$patch" lib "$value" vanished "lib absent from the arm64 split"
            elif [[ -n "$expected" && -f "$INV/$entry_name.sha256" && "$(cat "$INV/$entry_name.sha256")" != "$expected" ]]; then
                row "$patch" lib "$value" drifted "sha256 $(cat "$INV/$entry_name.sha256") != known ${expected}"
            else
                row "$patch" lib "$value" survived "present; tamper string $( [[ -s "$INV/$entry_name.tamper" ]] && echo found || echo 'NOT found')"
            fi
            ;;
        *) row "$patch" "$kind" "$value" vanished "unknown kind" ;;
    esac
done <"$REFERENCE"

# ---- report --------------------------------------------------------------

GENERATED="$(date -u +%Y-%m-%dT%H:%M:%SZ)"
{
    printf '# Redesign gap report\n\n'
    printf -- '- base: `%s`\n' "$BASE"
    printf -- '- version: `%s` (%s)\n' "${VERSION_NAME:-unknown}" "${VERSION_CODE:-unknown}"
    printf -- '- generated: %s\n' "$GENERATED"
    printf -- '- pinned table: `%s`\n' "$REFERENCE"
    if [[ -n "$BASELINE" ]]; then
        printf -- '- baseline: `%s` (manifest diff in `inventory/manifest.diff`)\n' "$BASELINE"
    else
        printf -- '- baseline: none; manifest facts are informational only\n'
    fi
    printf '\n## Summary\n\n'
    printf -- '- anchors: %d\n- survived: %d\n- drifted: %d\n- vanished: %d\n- unchecked: %d\n' \
        "$STATUSES" "$SURVIVED" "$DRIFTED" "$VANISHED" "$UNCHECKED"
    printf '\nA **drifted** row compiles but usually crashes: the discriminator moved. A\n'
    printf '**vanished** row needs a new anchor strategy before porting that patch. Neither\n'
    printf 'is a probe failure. An **unchecked** row means its input (e.g. the arm64 split)\n'
    printf 'was not supplied, so nothing was inspected.\n'
    printf '%s' "$ROWS_MD"
    printf '\n## Next steps\n\n'
    printf '1. File one porting ticket per drifted/vanished row, grouped by patch.\n'
    printf '2. Run the agent scenarios on the target build; an unstageable scenario is a\n'
    printf '   vanished-anchor finding, record it here.\n'
    printf '3. Feed this report to the `upgrading-base-app` skill as the work list.\n'
} >"$OUT/gap-report.md"

{
    printf '{"base":"%s","versionName":"%s","versionCode":"%s","generated":"%s","summary":{"anchors":%d,"survived":%d,"drifted":%d,"vanished":%d,"unchecked":%d},"rows":[' \
        "$(json_escape "$BASE")" "$(json_escape "$VERSION_NAME")" "$(json_escape "$VERSION_CODE")" "$GENERATED" \
        "$STATUSES" "$SURVIVED" "$DRIFTED" "$VANISHED" "$UNCHECKED"
    printf '%s' "${ROWS_JSON%,}"
    printf ']}\n'
} >"$OUT/gap-report.json"

log "anchors=$STATUSES survived=$SURVIVED drifted=$DRIFTED vanished=$VANISHED unchecked=$UNCHECKED"
log "report: $OUT/gap-report.md"
printf '%s\n' "$OUT/gap-report.md"
