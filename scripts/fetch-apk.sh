#!/usr/bin/env bash
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
export REPO_ROOT="$(cd "${SCRIPT_DIR}/.." && pwd)"

mkdir -p "${REPO_ROOT}/.cache"

python3 - << 'EOF'
import os
import sys
import re
import urllib.request
import urllib.parse
import zipfile
import io
import hashlib
import time
import subprocess
import base64

REPO_ROOT = os.environ.get("REPO_ROOT", os.getcwd())
CACHE_DIR = os.path.join(REPO_ROOT, ".cache")
VERSION_MK = os.path.join(REPO_ROOT, "version.mk")

os.makedirs(CACHE_DIR, exist_ok=True)

# Per-candidate download budget; a mirror that cannot deliver in this window is
# skipped instead of holding the gate.
CANDIDATE_BUDGET_SECONDS = int(os.environ.get("FETCH_CANDIDATE_TIMEOUT", "240"))

API_URL = "https://api.pureapk.com/m/v3/cms/app_version?hl=en-US&package_name=com.vk.vkvideo"
HEADERS = {
    "x-sv": "29",
    "x-abis": "arm64-v8a,armeabi-v7a,armeabi",
    "x-gp": "1",
    "User-Agent": "okhttp/3.12.1"
}

def parse_version_mk(filepath):
    if not os.path.exists(filepath):
        return None, None, None
    v_name, v_code, sha256 = None, None, None
    try:
        with open(filepath, "r") as f:
            for line in f:
                line = line.strip()
                if line.startswith("TARGET_VERSION :="):
                    v_name = line.split(":=")[1].strip()
                elif line.startswith("TARGET_VERSION_CODE :="):
                    v_code = line.split(":=")[1].strip()
                elif line.startswith("TARGET_SHA256 :="):
                    sha256 = line.split(":=")[1].strip()
    except Exception:
        pass
    return v_name, v_code, sha256

def validate_apk_bytes(apk_bytes):
    if not apk_bytes or len(apk_bytes) < 1000:
        return False, "APK payload too small"
    if not zipfile.is_zipfile(io.BytesIO(apk_bytes)):
        return False, "Payload is not a valid ZIP file"
    try:
        zf = zipfile.ZipFile(io.BytesIO(apk_bytes))
        namelist = zf.namelist()
        if "AndroidManifest.xml" not in namelist:
            return False, "ZIP does not contain AndroidManifest.xml at root"
        if "classes.dex" not in namelist:
            return False, "ZIP does not contain classes.dex at root"
        return True, "Valid APK"
    except Exception as e:
        return False, f"ZIP validation error: {e}"

def get_apk_badging(apk_path):
    aapt_paths = [
        "/opt/android-sdk/build-tools/34.0.0/aapt",
        "/opt/android-sdk/build-tools/35.0.0/aapt",
        "/opt/android-sdk/build-tools/33.0.2/aapt",
        "aapt"
    ]
    aapt_bin = None
    for p in aapt_paths:
        if os.path.exists(p) or subprocess.run(["which", p], stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL).returncode == 0:
            aapt_bin = p
            break
    if not aapt_bin:
        return None, None, None
    try:
        out = subprocess.check_output([aapt_bin, "dump", "badging", apk_path], text=True, stderr=subprocess.DEVNULL)
        match = re.search(r"package:\s+name=\x27([^\x27]+)\x27\s+versionCode=\x27([^\x27]+)\x27\s+versionName=\x27([^\x27]+)\x27", out)
        if match:
            return match.group(1), match.group(3), match.group(2)
    except Exception:
        pass
    return None, None, None

def download_candidate(url, budget_seconds):
    """Download one candidate with a wall-clock budget.

    A socket timeout alone does not bound a 160 MB pull: a connection that keeps
    trickling keeps resetting it, and one candidate then stalls the whole run (seen
    in the PR-128 CI gate for 20+ minutes). Read in chunks and give up on the
    candidate at the deadline so the next mirror gets its turn.
    """
    deadline = time.monotonic() + budget_seconds
    chunks = []
    req = urllib.request.Request(url, headers=HEADERS)
    with urllib.request.urlopen(req, timeout=60) as resp:
        while True:
            if time.monotonic() > deadline:
                raise TimeoutError(f"candidate exceeded its {budget_seconds}s budget")
            chunk = resp.read(1 << 20)
            if not chunk:
                break
            chunks.append(chunk)
    return b"".join(chunks)


def parse_version_from_url(download_url):
    """Best-effort version hints carried by a pureapk download URL."""
    version_str, version_code_str = None, None
    parsed_url = urllib.parse.urlparse(download_url)
    query_params = urllib.parse.parse_qs(parsed_url.query)
    c_param = query_params.get("c", [""])[0]
    fn_param = query_params.get("_fn", [""])[0]

    if "|" in c_param:
        parts = c_param.split("|")
        b64_part = re.sub(r"[^a-zA-Z0-9+/=]", "", parts[-1])
        try:
            decoded = base64.b64decode(b64_part + "==").decode("utf-8", errors="ignore")
            vn_m = re.search(r"vn=([0-9]+\.[0-9]+(?:\.[0-9]+)?)", decoded)
            vc_m = re.search(r"vc=([0-9]+)", decoded)
            if vn_m: version_str = vn_m.group(1)
            if vc_m: version_code_str = vc_m.group(1)
        except Exception:
            pass

    if not version_str:
        fn_m = re.search(r"v([0-9]+\.[0-9]+(?:\.[0-9]+)?)", fn_param)
        if fn_m: version_str = fn_m.group(1)

    return version_str, version_code_str

# Parse API response with explicit timeout
print("Querying APKPure API for com.vk.vkvideo...")
req = urllib.request.Request(API_URL, headers=HEADERS)
try:
    with urllib.request.urlopen(req, timeout=30) as resp:
        api_data = resp.read()
except Exception as e:
    print(f"Error querying API: {e}", file=sys.stderr)
    sys.exit(1)

matches = re.findall(rb"https?://download\.pureapk\.com/b/(?:APK|XAPK)/[^\s\x27\x22\x00-\x1f\x7f-\xff]+", api_data)
if not matches:
    print("Error: Could not resolve download URL from API response", file=sys.stderr)
    sys.exit(1)

candidate_urls = [m.decode() for m in matches]

download_url = candidate_urls[0]
version_str, version_code_str = parse_version_from_url(download_url)

recorded_vname, recorded_vcode, recorded_sha256 = parse_version_mk(VERSION_MK)

if version_str:
    candidate_cache_path = os.path.join(CACHE_DIR, f"vkvideo-{version_str}.apk")
    if os.path.exists(candidate_cache_path) and os.path.getsize(candidate_cache_path) > 0:
        with open(candidate_cache_path, "rb") as f:
            cached_bytes = f.read()
        cached_sha256 = hashlib.sha256(cached_bytes).hexdigest()
        is_valid, err_msg = validate_apk_bytes(cached_bytes)

        if is_valid and recorded_sha256 and cached_sha256 == recorded_sha256:
            pkg_name, badging_vname, badging_vcode = get_apk_badging(candidate_cache_path)
            if pkg_name != "com.vk.vkvideo":
                print(f"Cached APK badging package verification failed: got '{pkg_name}', expected 'com.vk.vkvideo'. Reacquiring...", file=sys.stderr)
            else:
                v_name = badging_vname or version_str
                v_code = badging_vcode or version_code_str or recorded_vcode
                print(f"Cached APK found and verified at {candidate_cache_path}")
                print(f"SHA-256: {cached_sha256}")
                print(f"Verified idempotently against recorded checksum and package identity.")
                sys.exit(0)

successful_apk_bytes = None
obtained_vname = None
obtained_vcode = None
matched_pin = False

# The API returns several mirrors and they are not guaranteed to agree. Keep
# walking the list instead of trusting [0]: a candidate with the right package
# but the wrong version/SHA is logged and skipped, and the first candidate that
# matches the version.mk pin exactly wins. `fallback` retains the first valid
# com.vk.vkvideo candidate so the provenance/SHA error messages below can still
# name what the mirrors actually served when nothing matches.
fallback = None

# The API lists every historical build (100+). Downloading them in order wastes
# the budget on old versions, so candidates whose URL advertises the pinned
# version go first and the rest stay as a fallback.
def _prefers_pin(url):
    announced, _ = parse_version_from_url(url)
    return announced is not None and announced == recorded_vname

preferred = [url for url in candidate_urls if _prefers_pin(url)]
others = [url for url in candidate_urls if not _prefers_pin(url)]
# Pinned-version mirrors first; then only the two newest other builds. Walking all
# 127 (mostly historical) versions costs ~20 minutes for a result they cannot give:
# they are not the pin.
candidate_urls = preferred + others[:2]

for idx, url in enumerate(candidate_urls):
    print(f"Attempting download candidate {idx+1}/{len(candidate_urls)}: {url[:80]}...")
    candidate_version_str, candidate_version_code_str = parse_version_from_url(url)
    try:
        raw_payload = download_candidate(url, CANDIDATE_BUDGET_SECONDS)
    except Exception as e:
        print(f"Failed download from {url[:50]}: {e}", file=sys.stderr)
        continue

    if not zipfile.is_zipfile(io.BytesIO(raw_payload)):
        print(f"Candidate {idx+1} is not a valid ZIP file. Skipping...", file=sys.stderr)
        continue

    zf = zipfile.ZipFile(io.BytesIO(raw_payload))
    namelist = zf.namelist()

    extracted_bytes = None
    if "AndroidManifest.xml" in namelist and "classes.dex" in namelist:
        # Standalone single APK
        extracted_bytes = raw_payload
        print(f"Candidate {idx+1} is a standalone APK.")
    else:
        # XAPK archive - extract target main APK
        target_entry = None
        for name in ["com.vk.vkvideo.apk", "base.apk"]:
            if name in namelist:
                target_entry = name
                break
        if not target_entry:
            for name in namelist:
                if name.endswith(".apk") and not os.path.basename(name).startswith("config."):
                    target_entry = name
                    break
        if target_entry:
            extracted_bytes = zf.read(target_entry)
            print(f"Extracted '{target_entry}' from XAPK container.")

    if not extracted_bytes:
        continue

    is_valid, validation_err = validate_apk_bytes(extracted_bytes)
    if not is_valid:
        print(f"Candidate {idx+1} APK validation failed: {validation_err}", file=sys.stderr)
        continue

    # Verify package name via badging
    temp_apk_path = os.path.join(CACHE_DIR, f"temp_{idx}.apk")
    with open(temp_apk_path, "wb") as f:
        f.write(extracted_bytes)

    pkg_name, badging_vname, badging_vcode = get_apk_badging(temp_apk_path)
    if os.path.exists(temp_apk_path):
        os.remove(temp_apk_path)

    if not pkg_name:
        print(f"Candidate {idx+1} could not read APK badging (aapt missing or invalid manifest). Skipping...", file=sys.stderr)
        continue
    if pkg_name != "com.vk.vkvideo":
        print(f"Candidate {idx+1} package name is '{pkg_name}', expected 'com.vk.vkvideo'. Skipping...", file=sys.stderr)
        continue

    candidate_vname = badging_vname or candidate_version_str
    candidate_vcode = badging_vcode or candidate_version_code_str
    candidate_sha256 = hashlib.sha256(extracted_bytes).hexdigest()

    if recorded_vname and candidate_vname != recorded_vname:
        print(
            f"Candidate {idx+1} is version {candidate_vname}, but version.mk pins "
            f"{recorded_vname}. Skipping...",
            file=sys.stderr,
        )
        if fallback is None:
            fallback = (extracted_bytes, candidate_vname, candidate_vcode, candidate_sha256)
        continue

    if recorded_sha256 and candidate_sha256 != recorded_sha256:
        print(
            f"Candidate {idx+1} sha256 {candidate_sha256} does not match the recorded "
            f"TARGET_SHA256 {recorded_sha256}. Skipping...",
            file=sys.stderr,
        )
        if fallback is None:
            fallback = (extracted_bytes, candidate_vname, candidate_vcode, candidate_sha256)
        continue

    successful_apk_bytes = extracted_bytes
    obtained_vname = candidate_vname
    obtained_vcode = candidate_vcode
    matched_pin = True
    print(f"Candidate {idx+1} matches the version.mk pin (version {candidate_vname}, sha256 {candidate_sha256}).")
    break

if not matched_pin:
    if fallback is None:
        print("Error: Failed to obtain a valid com.vk.vkvideo APK from API download candidates", file=sys.stderr)
        sys.exit(1)
    # Nothing matched: fall through with mirror bytes so the guards below can
    # report the mismatch (and refuse to rewrite version.mk).
    successful_apk_bytes, obtained_vname, obtained_vcode, _ = fallback

if not successful_apk_bytes or not obtained_vname or not obtained_vcode:
    print("Error: Failed to obtain a valid com.vk.vkvideo APK from API download candidates", file=sys.stderr)
    sys.exit(1)

target_apk_filename = f"vkvideo-{obtained_vname}.apk"
target_apk_path = os.path.join(CACHE_DIR, target_apk_filename)
final_sha256 = hashlib.sha256(successful_apk_bytes).hexdigest()

print(f"APK badging: versionName={obtained_vname}, versionCode={obtained_vcode}")
print(f"SHA-256: {final_sha256}")

# The checked-in pin may come from a device pull, and the header records that
# provenance. Rewriting version.mk from mirror bytes is only honest if the
# version is unchanged; a version change means the operator must bump the pin
# (and the provenance header) deliberately instead of letting the mirror silently
# retarget the build.
if recorded_vname and recorded_vname != obtained_vname:
    print(
        f"Error: downloaded APK is version {obtained_vname}, but version.mk pins "
        f"{recorded_vname}; refusing to rewrite the pin from the mirror "
        f"(provenance header still says how the pinned bytes were obtained). Bump "
        f"version.mk deliberately: TARGET_VERSION := {obtained_vname}, "
        f"TARGET_VERSION_CODE := {obtained_vcode}, TARGET_SHA256 := {final_sha256}, "
        f"and update the provenance header if the new source is the mirror. "
        f"version.mk left unchanged.",
        file=sys.stderr,
    )
    sys.exit(1)

# Same version: the mirror bytes must match the recorded pin, or verification
# downstream silently changes target. FETCH_ALLOW_MISMATCH=1 (the CI patch gate)
# accepts them with a warning instead: that gate only needs a same-version base
# to patch, and pinning it to device-pull bytes would fail on every mirror build.
if recorded_sha256 and final_sha256 != recorded_sha256:
    if os.environ.get("FETCH_ALLOW_MISMATCH") == "1":
        print(
            f"Warning: sha256 {final_sha256} differs from TARGET_SHA256 (device-pull pin) "
            f"for {obtained_vname}; accepting mirror bytes (FETCH_ALLOW_MISMATCH=1)",
            file=sys.stderr,
        )
        with open(target_apk_path, "wb") as f:
            f.write(successful_apk_bytes)
        print(f"Target APK saved (unpinned bytes): {target_apk_path}")
        sys.exit(0)
    print(
        f"Error: downloaded APK sha256 {final_sha256} does not match the recorded "
        f"TARGET_SHA256 {recorded_sha256} for {obtained_vname}; keeping version.mk unchanged",
        file=sys.stderr,
    )
    sys.exit(1)

# Only a download that passed both guards may land in the cache: the e2e
# loaders resolve each APK by the filename and sha256 recorded in
# e2e/baselines.tsv (Baselines.kt locate()/all()) without falling back to the
# newest file by mtime, so a rejected candidate must not replace a good file.
with open(target_apk_path, "wb") as f:
    f.write(successful_apk_bytes)
print(f"Target APK saved: {target_apk_path}")

header = []
if os.path.exists(VERSION_MK):
    with open(VERSION_MK) as f:
        for line in f:
            if not line.startswith("#"):
                break
            header.append(line.rstrip("\n"))
if not header:
    header = ["# Auto-generated by scripts/fetch-apk.sh. Do not edit manually."]

with open(VERSION_MK, "w") as f:
    for line in header:
        f.write(line + "\n")
    f.write(f"TARGET_VERSION := {obtained_vname}\n")
    f.write(f"TARGET_VERSION_CODE := {obtained_vcode}\n")
    f.write(f"TARGET_SHA256 := {final_sha256}\n")

print(f"Successfully generated {VERSION_MK}")
EOF
