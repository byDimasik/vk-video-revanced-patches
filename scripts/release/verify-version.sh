#!/usr/bin/env bash
# Deterministic version discipline for a versioned release.
#
# Enforces (hard fail, non-zero exit):
#   (a) tag == bundle meta version == <gradle version>+vkvideo.<version.mk TARGET_VERSION>
#   (b) bundle semver core strictly greater than the previous release's
#   (c) app version in the tag/build identifier == version.mk TARGET_VERSION
#       (always required; a mismatch after TARGET_VERSION moved is the same failure)
#
# Tag format: <core>+vkvideo.<appVersion>, e.g. 1.0.0+vkvideo.1.171
#
# Usage:
#   verify-version.sh --tag TAG --bundle-version V --gradle-version GV \
#                     --target-version TV --previous-version PV
#
# --previous-version defaults to 0.0.0 (first versioned release).
set -euo pipefail

tag="" bundle_version="" gradle_version="" target_version="" previous_version="0.0.0"

die() { echo "FAIL: $*" >&2; exit 1; }

while [ $# -gt 0 ]; do
  case "$1" in
    --tag) tag="${2:-}"; shift 2 ;;
    --bundle-version) bundle_version="${2:-}"; shift 2 ;;
    --gradle-version) gradle_version="${2:-}"; shift 2 ;;
    --target-version) target_version="${2:-}"; shift 2 ;;
    --previous-version) previous_version="${2:-}"; shift 2 ;;
    *) die "unknown argument: $1" ;;
  esac
done

[ -n "$tag" ] || die "--tag is required"
[ -n "$bundle_version" ] || die "--bundle-version is required"
[ -n "$gradle_version" ] || die "--gradle-version is required"
[ -n "$target_version" ] || die "--target-version is required"
[ -n "$previous_version" ] || die "--previous-version must not be empty"
[[ "$previous_version" =~ ^[0-9]+\.[0-9]+\.[0-9]+ ]] || die "previous version '$previous_version' is not semver"

TAG_RE='^([0-9]+)\.([0-9]+)\.([0-9]+)\+vkvideo\.([0-9A-Za-z][0-9A-Za-z._-]*)$'
[[ "$tag" =~ $TAG_RE ]] || die "tag '$tag' does not match <major>.<minor>.<patch>+vkvideo.<appVersion>"
core="${BASH_REMATCH[1]}.${BASH_REMATCH[2]}.${BASH_REMATCH[3]}"
app_version="${BASH_REMATCH[4]}"

# (a) tag == bundle meta version == gradle version + build identifier
expected="${gradle_version}+vkvideo.${target_version}"
[ "$bundle_version" = "$tag" ] || die "bundle meta version '$bundle_version' != tag '$tag'"
[ "$tag" = "$expected" ] || die "tag '$tag' != gradle version + build identifier '$expected'"

# (c) app version in tag == version.mk TARGET_VERSION
[ "$app_version" = "$target_version" ] || die "tag app version '$app_version' != version.mk TARGET_VERSION '$target_version'"

# (b) strict semver-core bump vs. the previous release
if ! python3 - "$core" "$previous_version" <<'PY'
import sys
def t(v):
    return tuple(int(x) for x in v.split(".")[:3])
cur, prev = t(sys.argv[1]), t(sys.argv[2])
sys.exit(0 if cur > prev else 1)
PY
then
  die "bundle version '$core' is not strictly greater than the previous release '$previous_version'"
fi

echo "OK: $tag (previous $previous_version)"
