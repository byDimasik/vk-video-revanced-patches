#!/usr/bin/env bash
# Unit tests for scripts/release/verify-version.sh.
set -uo pipefail

SCRIPT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)/verify-version.sh"
PASS=0
FAIL=0

# run_case <name> <expected: pass|fail> <args...>
run_case() {
  local name="$1" expected="$2"; shift 2
  local out rc
  out="$("$SCRIPT" "$@" 2>&1)"; rc=$?
  if { [ "$expected" = pass ] && [ "$rc" -eq 0 ]; } || { [ "$expected" = fail ] && [ "$rc" -ne 0 ]; }; then
    PASS=$((PASS + 1))
    echo "ok   - $name"
  else
    FAIL=$((FAIL + 1))
    echo "FAIL - $name (rc=$rc, expected $expected)"
    echo "       $out"
  fi
}

run_case_env() {
  local name="$1" expected="$2"; shift 2
  local out rc
  out="$(ALLOW_EQUAL=1 "$SCRIPT" "$@" 2>&1)"; rc=$?
  if { [ "$expected" = pass ] && [ "$rc" -eq 0 ]; } || { [ "$expected" = fail ] && [ "$rc" -ne 0 ]; }; then
    PASS=$((PASS + 1)); echo "ok   - $name"
  else
    FAIL=$((FAIL + 1)); echo "FAIL - $name (rc=$rc, expected $expected)"; echo "       $out"
  fi
}

base=(--gradle-version 1.0.0 --target-version 1.171)

run_case "first versioned release" pass \
  --tag 1.0.0+vkvideo.1.171 --bundle-version 1.0.0+vkvideo.1.171 "${base[@]}" --previous-version 0.0.1
run_case "minor bump over previous" pass \
  --tag 1.1.0+vkvideo.1.171 --bundle-version 1.1.0+vkvideo.1.171 \
  --gradle-version 1.1.0 --target-version 1.171 --previous-version 1.0.0
run_case "new app version after TARGET_VERSION move" pass \
  --tag 1.0.1+vkvideo.1.172 --bundle-version 1.0.1+vkvideo.1.172 \
  --gradle-version 1.0.1 --target-version 1.172 --previous-version 1.0.0

run_case "equal core via --allow-equal" pass \
  --tag 1.0.0+vkvideo.1.171 --bundle-version 1.0.0+vkvideo.1.171 "${base[@]}" \
  --previous-version 1.0.0 --allow-equal
run_case_env "equal core via ALLOW_EQUAL env" pass \
  --tag 1.0.0+vkvideo.1.171 --bundle-version 1.0.0+vkvideo.1.171 "${base[@]}" \
  --previous-version 1.0.0
run_case "no bump" fail \
  --tag 1.0.0+vkvideo.1.171 --bundle-version 1.0.0+vkvideo.1.171 "${base[@]}" --previous-version 1.0.0
run_case "downgrade" fail \
  --tag 0.9.0+vkvideo.1.171 --bundle-version 0.9.0+vkvideo.1.171 \
  --gradle-version 0.9.0 --target-version 1.171 --previous-version 1.0.0
run_case "bundle version != tag" fail \
  --tag 1.0.0+vkvideo.1.171 --bundle-version 1.0.0+vkvideo.1.170 "${base[@]}" --previous-version 0.0.1
run_case "gradle version mismatch" fail \
  --tag 1.0.0+vkvideo.1.171 --bundle-version 1.0.0+vkvideo.1.171 \
  --gradle-version 1.0.1 --target-version 1.171 --previous-version 0.0.1
run_case "stale app version after TARGET_VERSION move" fail \
  --tag 1.0.0+vkvideo.1.170 --bundle-version 1.0.0+vkvideo.1.170 "${base[@]}" --previous-version 0.0.1
run_case "non-semver previous release" fail \
  --tag 1.0.0+vkvideo.1.171 --bundle-version 1.0.0+vkvideo.1.171 "${base[@]}" --previous-version main
run_case "missing + build identifier" fail \
  --tag 1.0.0 --bundle-version 1.0.0 "${base[@]}" --previous-version 0.0.1
run_case "missing required argument" fail \
  --tag 1.0.0+vkvideo.1.171 --gradle-version 1.0.0 --target-version 1.171

echo
echo "passed: $PASS, failed: $FAIL"
[ "$FAIL" -eq 0 ]
