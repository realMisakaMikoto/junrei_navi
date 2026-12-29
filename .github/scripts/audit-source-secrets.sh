#!/usr/bin/env bash
set -euo pipefail

if git ls-files --error-unmatch local.properties >/dev/null 2>&1; then
  echo "local.properties must remain ignored and untracked" >&2
  exit 1
fi
if git ls-files --error-unmatch app/google-services.json >/dev/null 2>&1; then
  echo "app/google-services.json must remain ignored and untracked" >&2
  exit 1
fi
if [[ -n "$(git ls-files -- backend/own/.env backend/own/secrets backend/own/data)" ]]; then
  echo "The settings, keys and access codes of a self-hosted server must remain untracked" >&2
  exit 1
fi

secret_pattern='AIza[0-9A-Za-z_-]{35}|"private_key_id"[[:space:]]*:[[:space:]]*"[0-9a-f]{20,}"|"private_key"[[:space:]]*:[[:space:]]*"-----BEGIN|^-----BEGIN (RSA |EC |OPENSSH )?PRIVATE KEY|ANITABI_GOOGLE_SERVICES_JSON_BASE64[[:space:]]*='
map_secret_pattern="(ANITABI_BAIDU_(API_KEY|DEVICE_TEST_KEY)|ANITABI_AMAP_(ANDROID_)?API_KEY|AMAP_(WEB_)?API_KEY|AMAP_(WEB_)?KEY|AMAP_SIGNATURE_SECRET|AMAP_SECURITY_JS_CODE)[[:space:]]*[:=][[:space:]]*['\"]?[0-9A-Za-z]{16,}"
release_secret_pattern="ANITABI_V025_REGION_DATA_(URL|BEARER_TOKEN)[[:space:]]*[:=][[:space:]]*['\"]?https?://[^$<{[:space:]]+|ANITABI_V025_REGION_DATA_BEARER_TOKEN[[:space:]]*[:=][[:space:]]*['\"]?[0-9A-Za-z_.-]{16,}"
if git grep -I -q -E "$secret_pattern|$map_secret_pattern|$release_secret_pattern" -- . ':(exclude).github/scripts/audit-source-secrets.sh'; then
  echo "A tracked credential pattern was detected" >&2
  exit 1
fi

# Since v0.5.0 users can let the app ask with their own keys. Only that package may know the addresses,
# so that no other part of the app starts to ask a provider by itself.
if git grep -I -q -E 'restapi\.amap\.com|/v[345]/direction/|/v3/assistant/coordinate/convert|com\.amap\.api|api\.map\.baidu\.com/(directionlite|routematrix|geoconv)|reqflag=pcmap' -- app/src/main app/build.gradle.kts; then
  echo "Domestic route and location requests must go through the official Android SDKs" >&2
  exit 1
fi
if git grep -I -q -E 'routes\.googleapis\.com|api\.transitous\.org' \
  -- app ':(exclude)app/src/*/java/cn/anitabi/navigator/data/network/direct/*'; then
  echo "Only data/network/direct may call Google Routes or Transitous" >&2
  exit 1
fi

# Only the offline map client may contact this tile provider. Routes still use the selected service.
if git grep -I -i -F -q 'tiles.openfreemap.org' -- app/src/main \
  ':(exclude)app/src/main/java/cn/anitabi/navigator/data/offline/OpenMapTiles.kt'; then
  echo "Only data/offline/OpenMapTiles.kt may request the OpenFreeMap tile host" >&2
  exit 1
fi

echo "Tracked-source credential audit passed"
