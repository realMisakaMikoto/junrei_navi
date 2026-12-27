import assert from "node:assert/strict";
import { test } from "node:test";
import Database from "better-sqlite3";
import { buildApp } from "../src/app.js";
import { SqliteAnswerStore } from "../src/cache/answer-store.js";
import { deviceQuotaKey } from "../src/derived-keys.js";
import { ApiError } from "../src/errors.js";
import { GOOGLE_MATRIX_URL, GoogleRoutesClient, googleMatrixElementCount } from "../src/google/routes.js";
import { QUOTA_LIMITS, SqliteQuotaLedger, type QuotaLimits } from "../src/quota/ledger.js";
import { TokenBucketLimiter } from "../src/rate-limit.js";
import { CachedGoogleRoutes } from "../src/routing/google-cache.js";
import { V2RoutingService } from "../src/routing/service.js";
import { V3RoutingService } from "../src/routing/v3.js";
import { syntheticRegionClassifier } from "./region-fixture.js";

// Synthetic places in the "other" region of region-fixture.ts, so Google plans every mode.
const P0 = { latitude: 50.001, longitude: 10.001 };
const P1 = { latitude: 50.002, longitude: 10.004 };
const P2 = { latitude: 50.006, longitude: 10.003 };
const SECRET = new Uint8Array(32).fill(5);

type GoogleCall = Readonly<{ url: string; body: Record<string, unknown> }>;

test("an old app's v3 matrix is asked for and billed as the square it always was", async () => {
  for (const cached of [false, true]) {
    const fixture = createOfficialApp({ cached });
    try {
      const response = await fixture.app.inject(v3("/v3/matrix", matrixBody()));
      assert.equal(response.statusCode, 200);
      assert.deepEqual(fixture.google, [{
        url: GOOGLE_MATRIX_URL,
        body: {
          origins: [P0, P1, P2].map(waypoint),
          destinations: [P0, P1, P2].map(waypoint),
          travelMode: "WALK",
          languageCode: "zh-CN",
          units: "METRIC",
        },
      }]);
      const elements = response.json().elements as Array<{ originIndex: number; destinationIndex: number }>;
      assert.deepEqual(
        elements.map((element) => [element.originIndex, element.destinationIndex]).sort(),
        [[0, 0], [0, 1], [0, 2], [1, 0], [1, 1], [1, 2], [2, 0], [2, 1], [2, 2]],
      );
      assert.equal(fixture.used("matrix"), 9);
    } finally {
      await fixture.close();
    }
  }
});

test("with the first point only a start Google bills 6 instead of 9, and the indices stay the request's", async () => {
  assert.equal(googleMatrixElementCount({ ...matrixBody(), firstIsOriginOnly: true }), 6);
  for (const cached of [false, true]) {
    const fixture = createOfficialApp({ cached });
    try {
      const response = await fixture.app.inject(v3("/v3/matrix", { ...matrixBody(), firstIsOriginOnly: true }));
      assert.equal(response.statusCode, 200);
      assert.equal(fixture.google.length, 1);
      assert.deepEqual(fixture.google[0]?.body["origins"], [P0, P1, P2].map(waypoint));
      assert.deepEqual(fixture.google[0]?.body["destinations"], [P1, P2].map(waypoint));
      const elements = response.json().elements as Array<{ originIndex: number; destinationIndex: number; distanceMeters: number }>;
      assert.deepEqual(
        elements.map((element) => [element.originIndex, element.destinationIndex]).sort(),
        [[0, 1], [0, 2], [1, 1], [1, 2], [2, 1], [2, 2]],
      );
      const p0ToP2 = elements.find((element) => element.originIndex === 0 && element.destinationIndex === 2);
      assert.equal(p0ToP2?.distanceMeters, meters(P0, P2));
      assert.equal(fixture.used("matrix"), 6);
    } finally {
      await fixture.close();
    }
  }
});

test("v1 and v2 keep their contract and refuse the new field before quota and Google", async () => {
  const fixture = createOfficialApp({ cached: true });
  try {
    const body = { ...matrixBody(), firstIsOriginOnly: true };
    const v2 = await fixture.app.inject(v3("/v2/matrix", body, "0.2.5"));
    assert.equal(v2.statusCode, 400);
    const v1 = await fixture.app.inject({ ...v3("/v1/matrix", body), headers: authHeaders("device-a") });
    assert.equal(v1.statusCode, 400);
    const wrongType = await fixture.app.inject(v3("/v3/matrix", { ...matrixBody(), firstIsOriginOnly: "yes" }));
    assert.equal(wrongType.statusCode, 400);
    assert.equal(fixture.google.length, 0);
    assert.equal(fixture.used("matrix"), 0);
  } finally {
    await fixture.close();
  }
});

test("a walk asked by two devices is one Google call; transit is asked every time", async () => {
  const fixture = createOfficialApp({ cached: true });
  try {
    const walk = { mode: "WALK", locations: [P0, P1, P2] };
    const first = await fixture.app.inject(v3("/v3/route", walk, "0.5.0", "device-a"));
    const second = await fixture.app.inject(v3("/v3/route", walk, "0.5.0", "device-b"));
    assert.equal(first.statusCode, 200);
    assert.deepEqual(second.json(), first.json());
    assert.equal(fixture.google.length, 1);
    assert.equal(fixture.used("route"), 1);

    const transit = { mode: "TRANSIT", locations: [P0, P2] };
    await fixture.app.inject(v3("/v3/route", transit, "0.5.0", "device-a"));
    await fixture.app.inject(v3("/v3/route", transit, "0.5.0", "device-a"));
    assert.equal(fixture.google.length, 3);
    assert.equal(fixture.used("route"), 3);
  } finally {
    await fixture.close();
  }
});

test("a device past its daily cap gets the quota error while other devices go on", async () => {
  const limits: QuotaLimits = { ...QUOTA_LIMITS, route: { monthly: 100, deviceDaily: 2 } };
  const fixture = createOfficialApp({ cached: true, limits, deviceCaps: true });
  try {
    const route = (locations: object[], device: string) =>
      fixture.app.inject(v3("/v3/route", { mode: "DRIVE", locations }, "0.5.0", device));
    assert.equal((await route([P0, P1], "device-a")).statusCode, 200);
    assert.equal((await route([P1, P2], "device-a")).statusCode, 200);
    // Already answered once, so it costs nothing and is not refused.
    assert.equal((await route([P0, P1], "device-a")).statusCode, 200);

    const refused = await route([P2, P0], "device-a");
    assert.equal(refused.statusCode, 429);
    assert.equal(refused.json().error.code, "QUOTA_EXHAUSTED");
    assert.equal((await route([P2, P0], "device-b")).statusCode, 200);
    assert.equal(fixture.used("route"), 3);

    const devices = fixture.ledgerDatabase
      .prepare("SELECT subject, used FROM quota_usage WHERE dimension = 'uid' ORDER BY used DESC")
      .all() as Array<{ subject: string; used: number }>;
    assert.equal(devices.length, 2);
    assert.deepEqual(devices.map((row) => row.used), [2, 1]);
    for (const row of devices) {
      assert.match(row.subject, /^d1:[0-9a-f]{64}$/);
      assert.equal(row.subject.includes("device-"), false);
    }
  } finally {
    await fixture.close();
  }
});

test("every billable endpoint counts against the device's day exactly what it reserves", async () => {
  const fixture = createOfficialApp({ cached: false, deviceCaps: true });
  try {
    const walk = { mode: "WALK", locations: [P0, P1] };
    const requests = [
      { ...v3("/v1/matrix", matrixBody()), headers: authHeaders("device-a") },
      v3("/v2/matrix", matrixBody(), "0.2.5"),
      v3("/v3/matrix", matrixBody()),
      { ...v3("/v1/route", walk), headers: authHeaders("device-a") },
      v3("/v2/route", walk, "0.2.5"),
      v3("/v3/route", walk),
      { ...v3("/v1/navigation/reserve", { destinationCount: 3 }), headers: authHeaders("device-a") },
      v3("/v2/navigation/reserve", { origin: P0, destinations: [P1, P2] }, "0.2.5"),
    ];
    for (const request of requests) {
      const response = await fixture.app.inject(request);
      assert.equal(response.statusCode, 200, request.url);
    }
    const rows = fixture.ledgerDatabase
      .prepare("SELECT bucket, dimension, subject, used FROM quota_usage ORDER BY bucket, dimension")
      .all() as Array<{ bucket: string; dimension: string; subject: string; used: number }>;
    const used = (bucket: string, dimension: string) =>
      rows.filter((row) => row.bucket === bucket && row.dimension === dimension).map((row) => row.used);
    assert.deepEqual(used("matrix", "global"), [27]);
    assert.deepEqual(used("matrix", "uid"), [27]);
    assert.deepEqual(used("route", "global"), [3]);
    assert.deepEqual(used("route", "uid"), [3]);
    assert.deepEqual(used("navigation", "global"), [5]);
    assert.deepEqual(used("navigation", "uid"), [5]);
    assert.equal(new Set(rows.filter((row) => row.dimension === "uid").map((row) => row.subject)).size, 1);
  } finally {
    await fixture.close();
  }
});

test("comparing places by car takes one unit of the matrix for each, and none where answers are not shared", async () => {
  const shared = createOfficialApp({ cached: true });
  const alone = createOfficialApp({ cached: false });
  try {
    const drives = await shared.v2.drivesFrom(P0, [P1, P2], { device: deviceQuotaKey(SECRET)("uid-1") });
    assert.deepEqual(drives.map((drive) => [drive?.originIndex, drive?.destinationIndex, drive?.status]), [[0, 1, "OK"], [0, 2, "OK"]]);
    assert.deepEqual([shared.used("matrix"), shared.used("route"), shared.google.length], [2, 0, 1]);
    assert.deepEqual(await shared.v2.drivesFrom(P0, []), []);
    await assert.rejects(alone.v2.drivesFrom(P0, [P1]), (error) => error instanceof ApiError && error.code === "UPSTREAM_UNAVAILABLE");
    assert.equal(alone.google.length, 0);
  } finally {
    await shared.close();
    await alone.close();
  }
});

test("a device key is a keyed digest of the uid", () => {
  const key = deviceQuotaKey(SECRET);
  assert.match(key("uid-1"), /^[0-9a-f]{64}$/);
  assert.equal(key("uid-1"), key("uid-1"));
  assert.notEqual(key("uid-1"), key("uid-2"));
  assert.notEqual(deviceQuotaKey(new Uint8Array(32).fill(6))("uid-1"), key("uid-1"));
  assert.throws(() => deviceQuotaKey(new Uint8Array(16)));
});

function createOfficialApp(options: { cached: boolean; limits?: QuotaLimits; deviceCaps?: boolean }) {
  const ledgerDatabase = new Database(":memory:");
  const ledger = new SqliteQuotaLedger(ledgerDatabase, undefined, options.limits);
  const google: GoogleCall[] = [];
  const client = new GoogleRoutesClient({
    projectId: "anitabi-test",
    oauth: { getAccessToken: async () => "test-access-token" },
    fetch: async (input, init) => {
      const body = JSON.parse(init?.body as string) as Record<string, unknown>;
      google.push({ url: String(input), body });
      return Response.json(String(input) === GOOGLE_MATRIX_URL ? matrixAnswer(body) : routeAnswer(body));
    },
  });
  const store = options.cached ? new SqliteAnswerStore(new Database(":memory:"), { ttlMillis: 60_000 }) : undefined;
  const v2 = new V2RoutingService({
    regions: syntheticRegionClassifier(),
    google: client,
    googleQuota: ledger,
    upstreamQuota: ledger,
    ...(store === undefined ? {} : {
      googleCache: new CachedGoogleRoutes({ google: client, store, keySecret: SECRET }),
    }),
  });
  const app = buildApp({
    auth: {
      verify: async (token) => {
        if (!token.startsWith("token-")) throw new ApiError("UNAUTHENTICATED");
        return token.slice("token-".length);
      },
    },
    routes: client,
    quota: ledger,
    rateLimiter: new TokenBucketLimiter({ ipCapacity: 100, ipRefillPerSecond: 100, ipHmacKey: SECRET }),
    logger: { write: () => undefined },
    allowInsecureForTests: true,
    nowMillis: () => Date.parse("2026-12-21T00:00:00Z"),
    ...(options.deviceCaps === true ? { deviceKey: deviceQuotaKey(SECRET) } : {}),
    v2: {
      routing: v2,
      minimumAppVersion: "0.2.5",
      v1SunsetAt: "2099-01-01T00:00:00.000Z",
      googleAvailable: true,
      amapAvailable: false,
    },
    v3: { routing: new V3RoutingService({ v2 }), minimumAppVersion: "0.4.0", googleAvailable: true, amapAvailable: false },
  });
  return {
    app,
    v2,
    google,
    ledgerDatabase,
    used: (bucket: string): number => {
      const row = ledgerDatabase
        .prepare("SELECT sum(used) AS used FROM quota_usage WHERE dimension = 'global' AND bucket = ?")
        .get(bucket) as { used: number | null };
      return row.used ?? 0;
    },
    close: async () => {
      await app.close();
      store?.close();
    },
  };
}

function matrixAnswer(body: Record<string, unknown>): object[] {
  const places = (list: unknown) => (list as Array<{ waypoint: { location: { latLng: { latitude: number; longitude: number } } } }>)
    .map((entry) => entry.waypoint.location.latLng);
  const origins = places(body["origins"]);
  const destinations = places(body["destinations"]);
  return origins.flatMap((origin, originIndex) => destinations.map((destination, destinationIndex) => {
    const distance = meters(origin, destination);
    return {
      originIndex,
      destinationIndex,
      condition: "ROUTE_EXISTS",
      ...(distance === 0 ? {} : { distanceMeters: distance }),
      duration: `${distance}s`,
    };
  }));
}

function routeAnswer(body: Record<string, unknown>): object {
  const legCount = Array.isArray(body["intermediates"]) ? body["intermediates"].length + 1 : 1;
  const legs = Array.from({ length: legCount }, () => ({
    distanceMeters: 100,
    duration: "60s",
    steps: [{ distanceMeters: 100, staticDuration: "60s", travelMode: body["travelMode"] }],
  }));
  return { routes: [{ distanceMeters: 100 * legCount, duration: `${60 * legCount}s`, legs }] };
}

function meters(origin: { latitude: number; longitude: number }, destination: { latitude: number; longitude: number }): number {
  return Math.round(
    (Math.abs(origin.latitude - destination.latitude) + Math.abs(origin.longitude - destination.longitude)) * 100_000,
  );
}

function waypoint(coordinate: { latitude: number; longitude: number }) {
  return { waypoint: { location: { latLng: coordinate } } };
}

function matrixBody() {
  return { mode: "WALK" as const, coordinates: [P0, P1, P2], objective: "FASTEST" as const };
}

function authHeaders(device: string): Record<string, string> {
  return { authorization: `Bearer token-${device}`, "content-type": "application/json" };
}

function v3(url: string, payload: unknown, appVersion = "0.5.0", device = "device-a") {
  return {
    method: "POST" as const,
    url,
    payload: payload as object,
    headers: {
      ...authHeaders(device),
      "x-anitabi-app-version": appVersion,
      "x-anitabi-region-data-version": "synthetic-v1",
    },
  };
}
