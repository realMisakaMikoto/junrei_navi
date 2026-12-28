#!/usr/bin/env bash
set -euo pipefail

if [[ ($# -ne 1 && $# -ne 2 && $# -ne 4) || ! -f "$1" ]]; then
  echo "Usage: audit-apk.sh <apk> [expected-region-data-sha256] [--discovery-measurement <source-sha>]" >&2
  exit 2
fi

apk="$1"
expected_region_sha256="${2:-}"
measurement_source_sha=""
if [[ $# -eq 4 ]]; then
  if [[ "$3" != --discovery-measurement || ! "$4" =~ ^[0-9a-f]{40}$ || ! "$2" =~ ^[0-9a-f]{64}$ ]]; then
    echo "Discovery measurement requires its exact mode, source SHA, and protected region SHA-256" >&2
    exit 2
  fi
  measurement_source_sha="$4"
fi
audit_dir="$(mktemp -d)"
trap 'rm -rf "$audit_dir"' EXIT

if [[ -n "$expected_region_sha256" && ! "$expected_region_sha256" =~ ^[0-9a-f]{64}$ ]]; then
  echo "Expected region-data SHA-256 must be 64 lowercase hexadecimal characters" >&2
  exit 2
fi

if command -v unzip >/dev/null 2>&1; then
  unzip -qq -o "$apk" -d "$audit_dir"
elif command -v python3 >/dev/null 2>&1; then
  python3 -m zipfile -e "$apk" "$audit_dir"
else
  echo "APK audit requires unzip or Python 3" >&2
  exit 2
fi

# Google, AMap and Transitous may be asked for routes directly, but only with keys the user types in
# (data/network/direct). No key of the project's for them, and none of their map, navigation and
# search SDKs, ever ships. The AMap location SDK does ship (com/amap/api/location, com/amap/api/fence,
# com/amap/location, com/autonavi/aps, com/loc).
forbidden_pattern='api\.openrouteservice\.org|api\.heigit\.org|organicmaps|com/google/android/libraries/navigation|com/amap/api/(maps|mapcore|navi|services|trace|offlineservice|col)|com/autonavi/(amap|ae|base|mapcore)|"type":"service_account"|"private_key":|ANITABI_STORE_PASSWORD|ANITABI_KEY_PASSWORD|GOOGLE_SERVICE_ACCOUNT_JSON|AMAP_WEB_API_KEY|AMAP_WEB_KEY|AMAP_SIGNATURE_SECRET|AMAP_SECURITY_JS_CODE|BEGIN (RSA |EC |OPENSSH )?PRIVATE KEY'
if LC_ALL=C grep -a -E -r -q -- "$forbidden_pattern" "$audit_dir"; then
  echo "Forbidden endpoint, map SDK, server credential, or private-key marker found in APK" >&2
  LC_ALL=C grep -a -E -r -l -- "$forbidden_pattern" "$audit_dir" | sed -n '1,20p' >&2
  exit 1
fi

# Offline areas use only the fixed HTTPS origin and planet lookup in OpenMapTiles.kt.
# Reject this host in assets, unrelated paths and other schemes, including the old style URLs.
if LC_ALL=C grep -a -i -F -r -q 'tiles.openfreemap.org' "$audit_dir"; then
  script_dir="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
  python_command=python3
  case "$OSTYPE" in cygwin*|msys*) python_command=python ;; esac
  "$python_command" "$script_dir/audit-offline-tiles.py" "$apk"
fi

required_pattern='api\.anitabi\.afunnypersonlol0\.site'
required_description='Anitabi HTTPS backend'
if [[ -n "$measurement_source_sha" ]]; then
  if [[ "${OS:-}" == Windows_NT && -n "${ANDROID_HOME:-}" && -f "$ANDROID_HOME/cmdline-tools/latest/bin/apkanalyzer.bat" ]]; then
    apkanalyzer="$ANDROID_HOME/cmdline-tools/latest/bin/apkanalyzer.bat"
  elif [[ -n "${ANDROID_HOME:-}" && -x "$ANDROID_HOME/cmdline-tools/latest/bin/apkanalyzer" ]]; then
    apkanalyzer="$ANDROID_HOME/cmdline-tools/latest/bin/apkanalyzer"
  elif command -v apkanalyzer >/dev/null 2>&1; then
    apkanalyzer="$(command -v apkanalyzer)"
  else
    echo "Discovery measurement audit requires the Android SDK manifest inspector" >&2
    exit 2
  fi
  script_dir="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)"
  python3 "$script_dir/audit-discovery-build.py" --apk "$apk" --mode measurement \
    --apkanalyzer "$apkanalyzer" --source-sha "$measurement_source_sha" \
    --output "$audit_dir/discovery-measurement-role.json"
  required_pattern='https://localhost:18443/fixture/'
  required_description='Discovery measurement HTTPS fixture'
fi
if ! LC_ALL=C grep -a -E -r -q -- "$required_pattern" "$audit_dir"; then
  echo "The fixed $required_description endpoint is missing from the APK" >&2
  exit 1
fi

if find "$audit_dir" -type f \( -iname '*.jks' -o -iname '*.keystore' -o -iname '*.p12' -o -iname '*.pem' -o -iname '*.key' \) -print -quit | grep -q .; then
  echo "A key or keystore file was packaged in the APK" >&2
  exit 1
fi

if [[ -n "$expected_region_sha256" ]]; then
  region_asset="$audit_dir/assets/approved_regions/territory_regions_v1.json"
  if [[ ! -f "$region_asset" ]]; then
    echo "The approved production region asset is missing from the APK" >&2
    exit 1
  fi
  actual_region_sha256="$(sha256sum "$region_asset" | cut -d ' ' -f 1)"
  if [[ "$actual_region_sha256" != "$expected_region_sha256" ]]; then
    echo "The packaged region asset does not match the protected SHA-256" >&2
    exit 1
  fi
fi

echo "APK content audit passed"
