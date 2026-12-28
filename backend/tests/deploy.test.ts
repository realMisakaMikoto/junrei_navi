import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";
import { test } from "node:test";

test("the deployment egress inventory is an exact default-deny HTTPS host allowlist", () => {
  const testsDirectory = dirname(fileURLToPath(import.meta.url));
  const inventory = JSON.parse(readFileSync(
    join(testsDirectory, "..", "deploy", "egress-hosts.json"),
    "utf8",
  )) as {
    schemaVersion: number;
    defaultAction: string;
    transport: string;
    port: number;
    hosts: Array<{ hostname: string }>;
  };
  assert.equal(inventory.schemaVersion, 1);
  assert.equal(inventory.defaultAction, "deny");
  assert.equal(inventory.transport, "tcp");
  assert.equal(inventory.port, 443);
  assert.deepEqual(
    inventory.hosts.map(({ hostname }) => hostname).sort(),
    [
      "api.transitous.org",
      "map.baidu.com",
      "oauth2.googleapis.com",
      "restapi.amap.com",
      "routes.googleapis.com",
      "web.chelaile.net.cn",
      "www.google.com",
      "www.googleapis.com",
    ],
  );
});

test("reverse proxy and backup templates preserve HTTPS and the selected Compose project", () => {
  const testsDirectory = dirname(fileURLToPath(import.meta.url));
  const deployDirectory = join(testsDirectory, "..", "deploy");
  const nginx = readFileSync(join(deployDirectory, "nginx-api.conf"), "utf8");
  assert.match(nginx, /listen 443 ssl;/);
  assert.match(nginx, /return 308 https:\/\/\$host\$request_uri;/);
  assert.match(nginx, /proxy_set_header X-Forwarded-Proto https;/);
  assert.doesNotMatch(nginx, /proxy_pass http:\/\/127\.0\.0\.1:8788/);

  const backup = readFileSync(join(deployDirectory, "backup.sh"), "utf8");
  assert.match(backup, /active-compose-project/);
  assert.match(backup, /-p "\$active_project" exec -T api node dist\/admin\.js backup/);
  assert.doesNotMatch(backup, /docker compose exec -T api/);
});

test("the candidate image packages a bounded AMap real-provider smoke", () => {
  const testsDirectory = dirname(fileURLToPath(import.meta.url));
  const backendDirectory = join(testsDirectory, "..");
  const dockerfile = readFileSync(join(backendDirectory, "Dockerfile"), "utf8");
  const smoke = readFileSync(join(backendDirectory, "scripts", "amap-live-smoke.mjs"), "utf8");
  const runbook = readFileSync(join(backendDirectory, "deploy", "DEPLOY_V0.2.5.md"), "utf8");

  assert.match(dockerfile, /COPY --chown=node:node scripts \.\/scripts/);
  assert.match(smoke, /ANITABI_AMAP_API_KEY_FILE/);
  assert.match(smoke, /ANITABI_AMAP_SIGNATURE_SECRET_FILE/);
  for (const mode of ["DRIVE", "WALK", "BICYCLE", "TRANSIT"]) {
    assert.match(smoke, new RegExp(`mode: "${mode}"`));
  }
  assert.match(smoke, /MAX_LOW_DIFFERENCE_METERS = 1;/);
  assert.match(smoke, /MAX_HIGH_DIFFERENCE_METERS = 10;/);
  assert.match(smoke, /openAmapConnection/);
  assert.doesNotMatch(smoke, /console\.(?:log|error)\([^\n]*(?:apiKey|signingSecret)/);
  assert.match(runbook, /node scripts\/amap-live-smoke\.mjs/);
  assert.match(runbook, /Before switching traffic/);
});

test("the v3 runbook tries a candidate and a real Transitous trip before switching, and keeps the ledger", () => {
  const testsDirectory = dirname(fileURLToPath(import.meta.url));
  const backendDirectory = join(testsDirectory, "..");
  const smoke = readFileSync(join(backendDirectory, "scripts", "transitous-live-smoke.mjs"), "utf8");
  const runbook = readFileSync(join(backendDirectory, "deploy", "DEPLOY_V3.md"), "utf8");

  assert.match(smoke, /new TransitousClient/);
  assert.match(smoke, /process\.exitCode = 1/);
  const candidateSmoke = runbook.indexOf("node scripts/transitous-live-smoke.mjs");
  const backup = runbook.indexOf("node dist/admin.js backup");
  const switchLive = runbook.indexOf('new_stack -p "$LIVE" up -d --no-build');
  assert.ok(candidateSmoke > 0 && candidateSmoke < backup && backup < switchLive);
  assert.match(runbook, /old_stack -p "\$LIVE" up -d --no-build/);
  assert.doesNotMatch(runbook, /admin\.js restore/);
});

test("live bus arrivals are off by default in compose, and the runbook and a smoke cover them", () => {
  const testsDirectory = dirname(fileURLToPath(import.meta.url));
  const backendDirectory = join(testsDirectory, "..");
  const compose = readFileSync(join(backendDirectory, "compose.yaml"), "utf8");
  assert.match(compose, /ANITABI_TRANSIT_LIVE_ENABLED: "\$\{ANITABI_TRANSIT_LIVE_ENABLED:-0\}"/);
  const smoke = readFileSync(join(backendDirectory, "scripts", "transit-live-smoke.mjs"), "utf8");
  assert.match(smoke, /new ChelaileH5Client/);
  assert.match(smoke, /process\.exitCode = 1/);
  const runbook = readFileSync(join(backendDirectory, "deploy", "DEPLOY_V3.md"), "utf8");
  assert.match(runbook, /node scripts\/transit-live-smoke\.mjs/);
  assert.match(runbook, /ANITABI_TRANSIT_LIVE_ENABLED=0/);
});

test("compose carries the Baidu web switch and the root live smoke stays bounded and AMap-free", () => {
  const testsDirectory = dirname(fileURLToPath(import.meta.url));
  const backendDirectory = join(testsDirectory, "..");
  const compose = readFileSync(join(backendDirectory, "compose.yaml"), "utf8");
  assert.match(compose, /ANITABI_WEB_BAIDU_ENABLED: "\$\{ANITABI_WEB_BAIDU_ENABLED:-0\}"/);
  const smoke = readFileSync(join(backendDirectory, "..", "scripts", "baidu-live-smoke.mjs"), "utf8");
  assert.match(smoke, /new BaiduWebClient/);
  assert.match(smoke, /process\.exitCode = 1/);
  assert.doesNotMatch(smoke, /Amap|amap|ANITABI_AMAP/);
  for (const mode of ["WALK", "BICYCLE", "DRIVE", "TRANSIT"]) {
    assert.match(smoke, new RegExp(`"${mode}"`));
  }
});
