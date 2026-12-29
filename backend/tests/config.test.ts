import assert from "node:assert/strict";
import { mkdtempSync, rmSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { test } from "node:test";
import { loadConfig } from "../src/config.js";
import { QUOTA_LIMITS } from "../src/quota/ledger.js";

test("runtime config derives the v1 sunset exactly fourteen days after release", () => {
  const fixture = environmentFixture();
  try {
    const config = loadConfig(fixture.environment);
    assert.equal(config.minimumAppVersion, "0.2.5");
    assert.equal(config.v1SunsetAt, "2026-08-24T12:34:56.000Z");
    assert.equal(config.regionDataFile, "/synthetic/region-data.json");
    assert.equal(config.amap, undefined);
  } finally {
    fixture.close();
  }
});

test("AMap stays disabled unless every daily and monthly quota is configured", () => {
  const fixture = environmentFixture();
  try {
    fixture.environment["ANITABI_AMAP_ENABLED"] = "1";
    assert.equal(loadConfig(fixture.environment).amap, undefined);
    for (const bucket of ["CONVERSION", "GEOCODE", "DISTANCE", "ROUTE"]) {
      fixture.environment[`ANITABI_AMAP_${bucket}_DAILY_LIMIT`] = "10";
      fixture.environment[`ANITABI_AMAP_${bucket}_MONTHLY_LIMIT`] = "100";
    }
    const amap = loadConfig(fixture.environment).amap;
    assert.ok(amap);
    assert.deepEqual(amap.limits.route, { daily: 10, monthly: 100 });
    assert.equal(amap.preconnect, true);
    fixture.environment["ANITABI_AMAP_PRECONNECT"] = "0";
    assert.equal(loadConfig(fixture.environment).amap?.preconnect, false);
  } finally {
    fixture.close();
  }
});

test("invalid release time and prerelease minimum version fail closed", () => {
  const fixture = environmentFixture();
  try {
    fixture.environment["ANITABI_V025_RELEASE_AT"] = "invalid";
    assert.throws(() => loadConfig(fixture.environment), hasCode("BACKEND_UNAVAILABLE"));
    fixture.environment["ANITABI_V025_RELEASE_AT"] = "2026-08-10 12:34:56Z";
    assert.throws(() => loadConfig(fixture.environment), hasCode("BACKEND_UNAVAILABLE"));
    fixture.environment["ANITABI_V025_RELEASE_AT"] = "2026-08-10T12:34:56Z";
    fixture.environment["ANITABI_MINIMUM_APP_VERSION"] = "0.2.5-rc.1";
    assert.throws(() => loadConfig(fixture.environment), hasCode("BACKEND_UNAVAILABLE"));
  } finally {
    fixture.close();
  }
});

test("the web sources and the estimated matrix are off unless each is switched on", () => {
  const fixture = environmentFixture();
  try {
    for (const value of [undefined, "", "0", "true"]) {
      fixture.environment["ANITABI_WEB_GOOGLE_ENABLED"] = value;
      fixture.environment["ANITABI_MATRIX_ESTIMATE_ENABLED"] = value;
      assert.equal(loadConfig(fixture.environment).webGoogleEnabled, false);
      assert.equal(loadConfig(fixture.environment).matrixEstimateEnabled, false);
    }
    fixture.environment["ANITABI_WEB_GOOGLE_ENABLED"] = "1";
    assert.equal(loadConfig(fixture.environment).webGoogleEnabled, true);
    assert.equal(loadConfig(fixture.environment).matrixEstimateEnabled, false);
    fixture.environment["ANITABI_MATRIX_ESTIMATE_ENABLED"] = "1";
    assert.equal(loadConfig(fixture.environment).matrixEstimateEnabled, true);
  } finally {
    fixture.close();
  }
});

test("phone sources may be stopped independently and old proxy switches have no effect", () => {
  const fixture = environmentFixture();
  try {
    const env = fixture.environment;
    env["ANITABI_WEB_BAIDU_ENABLED"] = "1";
    env["ANITABI_TRANSIT_LIVE_ENABLED"] = "1";
    const all = { baiduPlaces: true, baiduRoutes: true, chelaile: true };
    assert.deepEqual(loadConfig(env).clientSources, all);
    env["ANITABI_CLIENT_BAIDU_PLACES"] = "0";
    assert.deepEqual(loadConfig(env).clientSources, { ...all, baiduPlaces: false });
    env["ANITABI_CLIENT_BAIDU_ROUTES"] = "0";
    env["ANITABI_CLIENT_CHELAILE"] = "0";
    env["ANITABI_CLIENT_BAIDU_PLACES"] = "1";
    assert.deepEqual(loadConfig(env).clientSources, { baiduPlaces: true, baiduRoutes: false, chelaile: false });
    assert.equal(loadConfig(env).webGoogleEnabled, false);
  } finally {
    fixture.close();
  }
});

test("Transitous is opt-in with a descriptive User-Agent and a positive daily ceiling", () => {
  const fixture = environmentFixture();
  try {
    const defaults = loadConfig(fixture.environment);
    assert.equal(defaults.transitous, undefined);
    assert.equal(defaults.v3MinimumAppVersion, "0.4.0");

    fixture.environment["ANITABI_TRANSITOUS_ENABLED"] = "1";
    const enabled = loadConfig(fixture.environment).transitous;
    assert.ok(enabled);
    assert.match(enabled.userAgent, /^AnitabiNavigatorBackend\//);
    assert.equal(enabled.dailyLimit, 2_000);

    fixture.environment["ANITABI_TRANSITOUS_DAILY_LIMIT"] = "50";
    assert.equal(loadConfig(fixture.environment).transitous?.dailyLimit, 50);
    fixture.environment["ANITABI_TRANSITOUS_DAILY_LIMIT"] = "0";
    assert.throws(() => loadConfig(fixture.environment), hasCode("BACKEND_UNAVAILABLE"));
    fixture.environment["ANITABI_TRANSITOUS_DAILY_LIMIT"] = "50";
    fixture.environment["ANITABI_TRANSITOUS_USER_AGENT"] = "x";
    assert.throws(() => loadConfig(fixture.environment), hasCode("BACKEND_UNAVAILABLE"));
    delete fixture.environment["ANITABI_TRANSITOUS_USER_AGENT"];
    fixture.environment["ANITABI_V3_MINIMUM_APP_VERSION"] = "0.4.0-beta";
    assert.throws(() => loadConfig(fixture.environment), hasCode("BACKEND_UNAVAILABLE"));
  } finally {
    fixture.close();
  }
});

test("Google caps keep today's values unless set, and a bad value stops the server", () => {
  const fixture = environmentFixture();
  try {
    const defaults = loadConfig(fixture.environment);
    assert.deepEqual(defaults.googleLimits, QUOTA_LIMITS);
    assert.equal(defaults.googleCacheDays, 30);

    fixture.environment["ANITABI_GOOGLE_MATRIX_MONTHLY_LIMIT"] = "40000";
    fixture.environment["ANITABI_GOOGLE_MATRIX_DEVICE_DAILY_LIMIT"] = "100";
    fixture.environment["ANITABI_GOOGLE_ROUTE_DEVICE_DAILY_LIMIT"] = "50";
    fixture.environment["ANITABI_GOOGLE_NAVIGATION_MONTHLY_LIMIT"] = "";
    fixture.environment["ANITABI_GOOGLE_CACHE_DAYS"] = "7";
    const raised = loadConfig(fixture.environment);
    assert.deepEqual(raised.googleLimits, {
      matrix: { monthly: 40_000, deviceDaily: 100 },
      route: { monthly: QUOTA_LIMITS.route.monthly, deviceDaily: 50 },
      navigation: QUOTA_LIMITS.navigation,
    });
    assert.equal(raised.googleCacheDays, 7);
    fixture.environment["ANITABI_GOOGLE_CACHE_DAYS"] = "0";
    assert.equal(loadConfig(fixture.environment).googleCacheDays, 0);

    for (const [name, value] of [
      ["ANITABI_GOOGLE_MATRIX_MONTHLY_LIMIT", "0"],
      ["ANITABI_GOOGLE_ROUTE_MONTHLY_LIMIT", "9k"],
      ["ANITABI_GOOGLE_MATRIX_DEVICE_DAILY_LIMIT", "-1"],
      // Below one request: every 10-place matrix or 25-destination navigation would be refused.
      ["ANITABI_GOOGLE_MATRIX_DEVICE_DAILY_LIMIT", "99"],
      ["ANITABI_GOOGLE_NAVIGATION_MONTHLY_LIMIT", "24"],
      ["ANITABI_GOOGLE_CACHE_DAYS", "31"],
      ["ANITABI_GOOGLE_CACHE_DAYS", "forever"],
    ] as const) {
      const broken = { ...fixture.environment, [name]: value };
      assert.throws(() => loadConfig(broken), hasCode("BACKEND_UNAVAILABLE"), `${name}=${value}`);
    }
  } finally {
    fixture.close();
  }
});

function environmentFixture(): {
  environment: NodeJS.ProcessEnv;
  close: () => void;
} {
  const directory = mkdtempSync(join(tmpdir(), "anitabi-config-"));
  const hmacFile = join(directory, "hmac-key");
  writeFileSync(hmacFile, Buffer.alloc(32, 7));
  return {
    environment: {
      ANITABI_FIREBASE_PROJECT_ID: "synthetic-project",
      ANITABI_GOOGLE_PROJECT_ID: "synthetic-project",
      ANITABI_IP_HMAC_KEY_FILE: hmacFile,
      ANITABI_REGION_DATA_FILE: "/synthetic/region-data.json",
      ANITABI_V025_RELEASE_AT: "2026-08-10T12:34:56Z",
    },
    close: () => rmSync(directory, { recursive: true, force: true }),
  };
}

function hasCode(code: string): (error: unknown) => boolean {
  return (error) => typeof error === "object" && error !== null && "code" in error && error.code === code;
}

test("the Android SDK release clock is opt-in, UTC-only and independent of v1", () => {
  const fixture = environmentFixture();
  try {
    const env = fixture.environment;
    assert.equal(loadConfig(env).domesticRoutesEndMillis, undefined);
    env["ANITABI_BAIDU_SDK_RELEASE_AT"] = "";
    assert.equal(loadConfig(env).domesticRoutesEndMillis, undefined);
    for (const invalid of ["yesterday", "2026-02-30T10:00:00Z", "2026-12-12T18:00:00+08:00"]) {
      env["ANITABI_BAIDU_SDK_RELEASE_AT"] = invalid;
      assert.throws(() => loadConfig(env), hasCode("BACKEND_UNAVAILABLE"));
    }
    env["ANITABI_BAIDU_SDK_RELEASE_AT"] = "2026-12-25T18:34:56.123Z";
    const end = Date.parse("2027-01-01T18:34:56.123Z");
    assert.equal(loadConfig(env, end - 1).domesticRoutesEndMillis, end);
    env["ANITABI_AMAP_ENABLED"] = "1";
    assert.equal(loadConfig(env, end).amap, undefined);
    assert.equal(loadConfig(env, end + 1).domesticRoutesEndMillis, end);
  } finally {
    fixture.close();
  }
});
