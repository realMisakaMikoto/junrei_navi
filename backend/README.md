# 巡礼手帳 API 后端

The v0.2.5 backend is a single Node.js 24 LTS / Fastify process backed by SQLite WAL. It accepts only Firebase Anonymous ID tokens for POST requests, independently classifies WGS-84 coordinates from approved versioned region data, chooses Google or AMap server-side, and reserves quota before every billable operation.

## Endpoints

- `GET /v2/policy`: unauthenticated bootstrap metadata: API/region-data versions, minimum app version, v1 sunset, and provider status. It fails closed while region data is unavailable.
- `GET /v2/health`: only `ok` / `unavailable` status for database, region data, Google, and AMap.
- `POST /v2/matrix`: 2-10 WGS-84 road coordinates. The backend chooses the provider and returns `provider`, `coordinateSystem`, and `regionDataVersion`.
- `POST /v2/route`: 2-12 WGS-84 road locations or exactly two transit locations, with the same provider metadata. AMap `ARRIVE_BY` and transport-mode filters are rejected rather than silently ignored.
- `POST /v2/navigation/reserve`: one WGS-84 origin and 1-25 destinations. Google regions reserve Navigation SDK destinations; AMap regions return the external AMap execution strategy without consuming Google quota.
- `GET /v3/policy`, `GET /v3/health`, `POST /v3/matrix`, `POST /v3/route`: the API for app v0.4 and later, served beside v2 by the same process. Routes always come back in WGS-84, Japanese transit comes from Transitous, and the minimum app version is `ANITABI_V3_MINIMUM_APP_VERSION`. `transitous` in the health body means it is switched on, not that it was reached; `scripts/transitous-live-smoke.mjs` checks that.
- `POST /v3/route` with the header `X-Anitabi-Walk-Fallback: 1` may answer a `TRANSIT` request with a walk. The response then also has `servedMode: "WALK"`, and `provider` is the walk's provider: AMap in the AMap region, Google elsewhere, Japan included. Within 400 m in a straight line the walk is planned first and returned if it is at most 600 m long; if it is not ready within 2 seconds, the ride is looked for as well and whichever arrives first is returned. Otherwise a walk is returned only when there is no ride (`NO_ROUTE`); any other failure is reported as it is. Because the app waits 10 seconds, such a walk is not started later than 7 seconds into the request nor waited for beyond 9, so `NO_ROUTE` does not prove that there is no walk and a client should still ask for one. Each route asked for is reserved on its own as usual. Without the header nothing changes. It is a header because the request body rejects unknown fields, which would break newer apps on an older server.
- `POST /v3/route` with the header `X-Anitabi-Google-Transit: 1` says that the app takes a trip within Japan from `GOOGLE` as well as from `TRANSITOUS`. It only has an effect with the web source below switched on; `provider` always names the one that answered.
- `POST /v1/matrix`, `/v1/route`, and `/v1/navigation/reserve`: compatibility endpoints. Before sunset, matrix/route reject every AMap-region coordinate with `426 CLIENT_UPGRADE_REQUIRED`; after sunset every v1 POST returns 426. The legacy coordinate-free navigation reservation remains unchanged until sunset.
- `GET /v1/health`: legacy service/database health.

POST bodies are capped at 16 KiB and must arrive through HTTPS with Firebase auth. Every v2 POST also requires `X-Anitabi-App-Version` (stable `major.minor.patch`, at least the configured minimum) and `X-Anitabi-Region-Data-Version` (exact match). Clients never select a provider. Mixed providers, unresolved boundaries, and mixed Japanese/non-Japanese Google transit fail before quota or upstream calls.

Google and AMap upstream URLs, timeouts, concurrency, response-size limits, field selection, response normalization, and safe error mapping are fixed in source. The AMap client starts at most three calls in any rolling one-second window, matching the verified personal-developer QPS allowance, and has at most four under way. A call AMap still refuses for too many requests in a second (infocodes 10019, 10020, 10021) is made once more after 1.1 seconds. AMap closes its connection after every answer, so a few are opened ahead of time while routes are being planned; a call whose spare connection turns out to have been dropped is sent again on a new one. That repeat is neither reserved nor counted as a start, because AMap has normally not read the first. Every point a route or distance is asked for is converted to GCJ-02 by AMap itself, in one call per request. This process uses the published transform only to look up the city of a transit endpoint, which runs beside that call, and to turn shapes back into WGS-84. The two agree within a metre at low altitude and grow apart with height, up to about 8 m on the Tibetan Plateau; `scripts/amap-live-smoke.mjs` checks that. Walking and bicycle matrices only put stops in order, so they use AMap's walking distances, measured once per pair, and an estimate from the straight line where AMap gives none (always beyond 4.5 km). The city of a transit endpoint is remembered in memory for 24 hours, at most 10,000 of them, under a keyed digest of the coordinate.

AMap closes every connection after one answer. For 10 seconds after a call the client therefore keeps up to four verified TLS connections ready, each for at most 20 seconds, and sends nothing on them until a request needs one. `ANITABI_AMAP_PRECONNECT=0` turns this off. AMap semicolon-delimited GCJ-02 geometry is validated and re-encoded using the common precision-5 encoded-polyline format; raw upstream geometry is never returned.

## Region data

No production geometry is committed. `/run/region-data/territories.json` must be an approved GeoJSON-derived document containing a version, HTTPS source and license metadata, approval authority/identifier/time, approval flag, SHA-256 checksum, and all required territory features. The loader validates metadata, checksum, coordinate bounds, ring closure/area, holes, total byte/vertex limits, and treats polygon boundaries or overlapping classifications as unresolved. Missing, unapproved, malformed, or mismatched data keeps policy and routing closed while `/v2/health` remains available.

## Quotas

Reservations use `BEGIN IMMEDIATE` SQLite transactions and UTC month boundaries:

| Bucket | Monthly global | Per device per UTC day |
| --- | ---: | ---: |
| Matrix Essentials | 9,000 elements | 2,000 elements |
| Compute Routes Essentials | 9,000 requests | 500 requests |
| Navigation Request | 900 destinations | 100 destinations |

These are defaults. `ANITABI_GOOGLE_<MATRIX|ROUTE|NAVIGATION>_MONTHLY_LIMIT` and `..._DEVICE_DAILY_LIMIT` override them; unset or empty keeps the default, and anything but a whole number of at least one request (100 matrix elements, 1 route, 25 navigation destinations) stops startup. Set a budget alert and per-day quotas in Google Cloud before raising a monthly cap past the free tier: [`docs/GOOGLE_QUOTA_BILLING.md`](../docs/GOOGLE_QUOTA_BILLING.md).

A device is a verified Firebase Anonymous UID. Its usage is kept in the `uid` rows of `quota_usage` under `d1:` and an HMAC of the UID (a key derived from the IP HMAC key), never the UID itself, and rows older than yesterday are deleted once a day. A reservation checks the monthly cap first, then the device's day; either one exceeded returns `429 QUOTA_EXHAUSTED`. An answer from the cache below costs nothing and counts against neither. Requests without a principal (none in production) only count against the monthly cap. UID rows from older ledgers, under other subjects, stay inert. The in-process anti-abuse limiter uses only an HMAC of the request IP, with a capacity of 60 requests and a refill rate of 5 requests per second. It evicts digests after 15 idle minutes and retains at most 10,000 least-recently-used digests.

A v3 matrix body may carry `firstIsOriginOnly: true`: the caller never needs travel times back to the first place. Google is then asked with that place as an origin only, n·(n−1) elements instead of n², and the answer has no elements with destination index 0. Without the field nothing changes. AMap ignores it; the own server accepts it.

Google WALK, BICYCLE and DRIVE answers (whole routes, and matrix elements one pair at a time) are kept for `ANITABI_GOOGLE_CACHE_DAYS` (default 30, at most 30, `0` switches it off) in `google-answer-cache.sqlite`, a SQLite file of its own beside the ledger, shared by every caller. Keeping it apart leaves the ledger's backups, startup integrity check and health independent of it. Keys are HMACs of exactly what is sent to Google (fields asked for, mode settings and coordinates) under a key derived from the IP HMAC key; no coordinate is stored as a key, and the caller is not recorded. Only elements Google reports as reachable are kept. A matrix with some pairs cached asks Google for the missing pairs only, as one rectangle of origins × destinations or, when that costs fewer elements, whole missing rows or columns plus a rectangle for the rest, and reserves exactly what it asks. If one of those requests fails, what the others brought back is still kept. A request answered entirely from the cache reserves nothing, so it is served even while billing is switched off or the ledger is unavailable; Google is not asked. Transit and AMap are never cached. Expired rows, and the rows closest to expiry past 20,000 routes or 500,000 matrix elements, are deleted at startup and every hour, with `secure_delete` on. If the cache fails, the process stops using it until restart, logs `google_cache_unavailable` once and asks Google directly. Backups copy only the ledger, so they never hold cached answers.

## Google's web page as a second source

Two switches, both off by default and only for the official server's v3 API. With both off, nothing below happens.

`ANITABI_WEB_GOOGLE_ENABLED=1` lets the server read routes from the interface behind the Google Maps page (`www.google.com/maps/preview/directions`, sources in `src/web/`). It is not a published interface: it may change or be closed at any time, so it always stands beside another source.

- WALK, BICYCLE and DRIVE in Google's area still go to Google Routes first. Only `QUOTA_EXHAUSTED`, `RATE_LIMITED` and `UPSTREAM_UNAVAILABLE` make the server ask the web page, or no answer within 4.5 seconds; it gets at most 4 seconds and the whole request 9. If it cannot help, whatever Google Routes comes to is returned. `NO_ROUTE`, refused requests and `BACKEND_UNAVAILABLE` (a disabled billing flag, a broken ledger) are never made up for.
- Japanese transit, for apps that send `X-Anitabi-Google-Transit: 1`, goes to the web page first for at most 2.5 seconds and to Transitous when that brings no ride. Requests with a routing preference or a choice of vehicles go straight to Transitous.
- Requests carry no key, cookie or account and do not claim to come from a browser. A redirect, a 403 or 429, or anything but the expected JSON counts as being blocked: the source is then left alone for 30 minutes, and twice as long each further time, up to a day. No check is ever solved or worked around. Three failures in a row pause it for 5 minutes.
- At most 3 requests at a time, 2 starts a second, 2,000 a day for everybody and 200 a day per device, counted in memory. They do not touch the Google ledger, and their answers are not cached.
- The place names, train names and instructions are Google's Chinese ones. Times are the usual ones without traffic, as from Google Routes.

`ANITABI_MATRIX_ESTIMATE_ENABLED=1` answers a matrix that cannot be measured, for the same three errors, with estimates from straight lines, in AMap's area too. The app only uses a matrix to put stops in order, and the web page has no matrix. A matrix is either measured or estimated as a whole.

The log names what happened without saying anything about the request: `web_road_used`, `web_transit_used`, `matrix_estimated`, `google_web_blocked`, `google_web_changed`, `google_web_paused`. `node scripts/web-live-smoke.mjs` asks the web page for a few trips between public landmarks and checks that it can still be read.

## Reservations and restores

Reservations are deliberately not refunded after an upstream failure. Database errors and a disabled billing flag fail closed. Restores always disable billing until an operator compares the restored ledger with Google and AMap usage and runs the explicit audited-enable command. Every running API process holds a unique marker beside SQLite, so blue/green peers can coexist while any live or stale marker prevents an offline restore. Restore first verifies a temporary copy, then quarantines the prior database and its WAL/SHM sidecars as one recoverable set; it must never run through `docker compose exec` against a live API container.

AMap uses a separate STRICT `upstream_usage` table without changing the legacy `quota_usage` constraints. Coordinate conversion, reverse geocoding, distance, and route calls each have independently configured daily and monthly limits. All calls for one route or matrix are reserved atomically before its first upstream request and are not refunded (a transit request with the walk header may reserve two routes, one after the other): a transit route reserves a reverse geocode only for endpoints whose city is not remembered, a walking or bicycle matrix one distance call fewer than it has places, and neither the single repeat after a per-second refusal nor the one on a new connection is counted. Every route and matrix also reserves one conversion, so the conversion limit caps how many of them AMap can serve. Missing any AMap limit disables AMap.

## A user's own server

`own/` runs the same v3 routing for a user of the app and the people they share it with. [`docs/SELF_HOST.md`](../docs/SELF_HOST.md) is the guide for them. It is another entry point (`dist/own/index.js`, sources in `src/own/`); nothing in it changes the official server. What is different:

- POSTs need an access code from `secrets/access-codes` instead of a Firebase token. There is one code per line with an optional name behind it. Codes are compared as SHA-256 digests in constant time. The app sends no official sign-in to such a server.
- There is no region data. The app names the provider it worked out in `X-Anitabi-Provider` (`GOOGLE`, `AMAP` or `TRANSITOUS`), and `X-Anitabi-Region-Data-Version` goes back as it came. The official server takes no notice of the first header.
- Google and AMap are asked with plain API keys from `secrets/google-api-key` and `secrets/amap-web-key`. Each is optional. A provider without a key is refused with `503 PROVIDER_DISABLED`, a code the official server never sends, before anything is counted.
- `POST /v3/access` with the body `{}` goes through the same checks as a route and answers `{"apiVersion":"3","providers":{...}}`. The app's test button uses it. `GET /health` is for the container. The v1 and v2 paths, `/v3/policy` and `/v3/health` are not there.
- The Google monthly limits are the defaults above, with no per-device cap and no answer cache. AMap gets 1,200 calls a day and 36,000 a month for each kind, Transitous 500 a day.

`own/compose.yaml` publishes the API on loopback only. Its `caddy` profile adds HTTPS with automatic certificates; `setup.sh` switches it on unless the user has a reverse proxy.

## Local verification

```text
npm ci
npm test
docker build -t anitabi-api:0.2.5 .
```

Tests use generated keys and simulated Google responses. No Google credential is needed.

## VPS layout

- Application: `/opt/anitabi-api`
- Data and seven-day backups: `/var/lib/anitabi-api`
- Read-only secrets: `/etc/anitabi-api/secrets`

The Compose file publishes the container only on host `127.0.0.1:8787` by default. Set the non-secret `ANITABI_HOST_PORT` variable when needed. The container remains non-root, drops all capabilities, uses a read-only root filesystem, and mounts only data, read-only secrets, and read-only region data. `deploy/Caddyfile.api` and `deploy/nginx-api.conf` are additive TLS virtual hosts; use only the one matching the inventoried reverse proxy. The Nginx template expects the named Let's Encrypt certificate paths to exist and redirects port 80 rather than forwarding plaintext POST requests.

Install `deploy/anitabi-api-backup.service` and `deploy/anitabi-api-backup.timer` as a pair to run the existing integrity-checked backup script daily with a randomized delay. The script resolves the current blue/green Compose project from `/etc/anitabi-api/active-compose-project`; that file must be a root-owned, non-symlink regular file, must not be group/world writable, and must contain exactly one validated project name plus a newline.

To put v3 on the running v2 instance, follow [`deploy/DEPLOY_V3.md`](deploy/DEPLOY_V3.md). Use [`deploy/DEPLOY_V0.2.5.md`](deploy/DEPLOY_V0.2.5.md) for the candidate switch and non-ledger rollback procedure. [`deploy/egress-hosts.json`](deploy/egress-hosts.json) is the explicit runtime host inventory; [`deploy/EGRESS_POLICY.md`](deploy/EGRESS_POLICY.md) defines the required host-specific enforcement evidence and makes clear that Compose itself is not an egress firewall.

Do not place credentials or licensed geometry in `.env`, Git, images, or logs. Keep the Google service account, HMAC key, AMap Web key, and AMap signing secret as distinct owner-only files. `ANITABI_V025_RELEASE_AT` is the exact UTC release instant; the service derives the v1 sunset as exactly 14 days later. The base `compose.yaml` deliberately has no AMap secret bind mounts, so it can boot health-only with AMap disabled when those host files do not exist. Production AMap startup must explicitly add `-f compose.amap.yaml`; that override enables AMap and requires both owner-only secret files. AMap is usable only when both files are readable and every daily/monthly limit is set. Production release additionally remains blocked on the required provider permissions, licensed/reviewed region data, actual console quotas, and network-level egress controls.
