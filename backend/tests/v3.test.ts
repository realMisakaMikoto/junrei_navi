import assert from "node:assert/strict";
import { test } from "node:test";
import { buildApp } from "../src/app.js";
import type { Coordinate, MatrixRequest, NormalizedRoute, RouteRequest } from "../src/contract.js";
import { ApiError } from "../src/errors.js";
import { wgs84ToGcj02 } from "../src/geo/gcj02.js";
import { decodePolyline, encodePolyline } from "../src/geo/polyline.js";
import type { RoutesProvider } from "../src/google/routes.js";
import type {
  LedgerHealth,
  QuotaLedger,
  QuotaReservation,
  QuotaReservationResult,
  UpstreamReservation,
  UpstreamUsageLedger,
} from "../src/quota/ledger.js";
import { TokenBucketLimiter } from "../src/rate-limit.js";
import { V2RoutingService, type AmapRoutesProvider } from "../src/routing/service.js";
import { V3RoutingService } from "../src/routing/v3.js";
import type { TransitousRoutesProvider } from "../src/transitous/routes.js";
import { syntheticRegionClassifier } from "./region-fixture.js";

// Synthetic region squares from region-fixture.ts.
const JAPAN_A = { latitude: 15, longitude: 45 };
const JAPAN_B = { latitude: 15.1, longitude: 45.1 };
const CHINA_A = { latitude: 15, longitude: -55 };
const CHINA_B = { latitude: 15.1, longitude: -54.9 };
const OTHER_A = { latitude: 50, longitude: 10 };
const OTHER_B = { latitude: 50.1, longitude: 10.1 };
// Shape points inside the real GCJ-02 domain so the conversion is observable.
const SHAPE_WGS: Coordinate[] = [
  { latitude: 30.123, longitude: 110.456 },
  { latitude: 30.223, longitude: 110.556 },
];

test("v3 policy and health are public and report the Transitous provider", async () => {
  const fixture = createV3App();
  try {
    const policy = await fixture.app.inject({ method: "GET", url: "/v3/policy" });
    assert.equal(policy.statusCode, 200);
    assert.deepEqual(policy.json(), {
      apiVersion: "3",
      clientSources: { baiduPlaces: false, baiduRoutes: true, chelaile: false },
      regionDataVersion: "synthetic-v1",
      minimumAppVersion: "0.4.0",
      providers: { google: "enabled", amap: "enabled", transitous: "enabled" },
    });
    const health = await fixture.app.inject({ method: "GET", url: "/v3/health" });
    assert.equal(health.statusCode, 200);
    assert.equal(health.json().transitous, "ok");

    const withoutTransitous = createV3App({ transitous: false });
    try {
      const disabled = await withoutTransitous.app.inject({ method: "GET", url: "/v3/policy" });
      assert.equal(disabled.json().providers.transitous, "disabled");
      const unhealthy = await withoutTransitous.app.inject({ method: "GET", url: "/v3/health" });
      assert.equal(unhealthy.statusCode, 503);
    } finally {
      await withoutTransitous.app.close();
    }
  } finally {
    await fixture.app.close();
  }
});

test("the old opt-in header is ignored and the retired arrival endpoint is absent", async (t) => {
  const fixture = createV3App();
  t.after(() => fixture.app.close());
  const request = v3Request("/v3/route", { mode: "WALK", locations: [CHINA_A, CHINA_B] });
  request.headers["x-anitabi-baidu"] = "1";
  const route = await fixture.app.inject(request);
  assert.equal(route.statusCode, 200);
  assert.equal(route.json().provider, "AMAP");
  assert.equal(route.json().coordinateSystem, "WGS84");
  const removed = await fixture.app.inject(v3Request("/v3/transit/live", {}));
  assert.equal(removed.statusCode, 404);
});

test("v3 POSTs require auth, the v3 minimum app version and the current region data", async () => {
  const fixture = createV3App();
  try {
    const payload = { mode: "DRIVE", locations: [OTHER_A, OTHER_B] };
    const anonymous = await fixture.app.inject({ method: "POST", url: "/v3/route", payload });
    assert.equal(anonymous.statusCode, 401);

    const oldClient = await fixture.app.inject(v3Request("/v3/route", payload, "0.3.1"));
    assert.equal(oldClient.statusCode, 426);
    assert.equal(oldClient.json().error.code, "CLIENT_UPGRADE_REQUIRED");

    const staleRegions = await fixture.app.inject(v3Request("/v3/route", payload, "0.4.0", "old"));
    assert.equal(staleRegions.statusCode, 409);

    const current = await fixture.app.inject(v3Request("/v3/route", payload));
    assert.equal(current.statusCode, 200);
    assert.equal(fixture.google.routeCalls, 1);
  } finally {
    await fixture.app.close();
  }
});

test("the official server works out the provider itself, whatever an app says", async () => {
  const fixture = createV3App();
  try {
    const request = v3Request("/v3/route", { mode: "WALK", locations: [JAPAN_A, JAPAN_B] });
    const answer = await fixture.app.inject({
      ...request,
      headers: { ...request.headers, "x-anitabi-provider": "AMAP" },
    });
    assert.equal(answer.statusCode, 200);
    assert.equal(answer.json().provider, "GOOGLE");
    const access = await fixture.app.inject(v3Request("/v3/access", {}));
    assert.equal(access.statusCode, 404);
  } finally {
    await fixture.app.close();
  }
});

test("Japanese transit goes to Transitous without spending Google quota", async () => {
  const fixture = createV3App();
  try {
    const transit = await fixture.app.inject(v3Request("/v3/route", {
      mode: "TRANSIT",
      locations: [JAPAN_A, JAPAN_B],
      departureTime: "2026-08-10T01:00:00Z",
    }));
    assert.equal(transit.statusCode, 200);
    const body = transit.json();
    assert.equal(body.provider, "TRANSITOUS");
    assert.equal(body.coordinateSystem, "WGS84");
    assert.match(body.attribution, /Transitous/);
    assert.equal(fixture.transitous.calls, 1);
    assert.equal(fixture.google.routeCalls, 0);
    assert.equal(fixture.ledger.reservations.length, 0);

    const drive = await fixture.app.inject(v3Request("/v3/route", { mode: "DRIVE", locations: [JAPAN_A, JAPAN_B] }));
    assert.equal(drive.json().provider, "GOOGLE");
    assert.equal(fixture.google.routeCalls, 1);
  } finally {
    await fixture.app.close();
  }
});

test("non-Japanese transit stays on Google, and v2 Japanese transit is unchanged", async () => {
  const fixture = createV3App();
  try {
    const v3 = await fixture.app.inject(v3Request("/v3/route", { mode: "TRANSIT", locations: [OTHER_A, OTHER_B] }));
    assert.equal(v3.json().provider, "GOOGLE");
    const v2 = await fixture.app.inject({
      ...v3Request("/v2/route", { mode: "TRANSIT", locations: [JAPAN_A, JAPAN_B] }, "0.2.5"),
    });
    assert.equal(v2.statusCode, 200);
    assert.equal(v2.json().provider, "GOOGLE");
    assert.equal(fixture.transitous.calls, 0);
    assert.equal(fixture.google.routeCalls, 2);
  } finally {
    await fixture.app.close();
  }
});

test("AMap routes come back in WGS-84 on v3 and stay GCJ-02 on v2", async () => {
  const fixture = createV3App();
  try {
    const payload = { mode: "WALK", locations: [CHINA_A, CHINA_B] };
    const v3 = await fixture.app.inject(v3Request("/v3/route", payload));
    assert.equal(v3.statusCode, 200);
    const body = v3.json();
    assert.equal(body.provider, "AMAP");
    assert.equal(body.coordinateSystem, "WGS84");
    decodePolyline(body.legs[0].steps[0].encodedPolyline).forEach((point, index) => {
      const expected = SHAPE_WGS[index]!;
      assert.ok(Math.abs(point.latitude - expected.latitude) < 2e-5);
      assert.ok(Math.abs(point.longitude - expected.longitude) < 2e-5);
    });

    const v2 = await fixture.app.inject(v3Request("/v2/route", payload, "0.2.5"));
    assert.equal(v2.json().coordinateSystem, "GCJ02");
    assert.equal(v2.json().encodedPolyline, gcjPolyline());

    const matrix = await fixture.app.inject(v3Request("/v3/matrix", {
      mode: "DRIVE",
      coordinates: [CHINA_A, CHINA_B],
      objective: "FASTEST",
    }));
    assert.equal(matrix.json().provider, "AMAP");
    assert.equal(matrix.json().coordinateSystem, "WGS84");
  } finally {
    await fixture.app.close();
  }
});

test("Japanese transit fails closed when Transitous is not configured", async () => {
  const fixture = createV3App({ transitous: false });
  try {
    const response = await fixture.app.inject(v3Request("/v3/route", { mode: "TRANSIT", locations: [JAPAN_A, JAPAN_B] }));
    assert.equal(response.statusCode, 503);
    assert.equal(response.json().error.code, "BACKEND_UNAVAILABLE");
    assert.equal(fixture.google.routeCalls, 0, "Google never silently replaces Japanese transit");
  } finally {
    await fixture.app.close();
  }
});

test("v3 rejects transit with more than one origin-destination pair before any provider", async () => {
  const fixture = createV3App();
  try {
    const response = await fixture.app.inject(v3Request("/v3/route", {
      mode: "TRANSIT",
      locations: [JAPAN_A, JAPAN_B, JAPAN_A],
    }));
    assert.equal(response.statusCode, 400);
    assert.equal(fixture.transitous.calls, 0);
  } finally {
    await fixture.app.close();
  }
});

test("a transit request is answered with a walk only when the app asks for that", async () => {
  const fixture = createV3App({ transitousHasRide: false });
  try {
    const payload = { mode: "TRANSIT", locations: [JAPAN_A, JAPAN_B] };
    for (const header of [undefined, "0", "true"]) {
      const response = await fixture.app.inject(withWalkFallback(v3Request("/v3/route", payload), header));
      assert.equal(response.statusCode, 404);
      assert.equal(response.json().error.code, "NO_ROUTE");
    }
    assert.equal(fixture.google.routeCalls, 0);

    const response = await fixture.app.inject(withWalkFallback(v3Request("/v3/route", payload), "1"));
    assert.equal(response.statusCode, 200);
    const body = response.json();
    assert.equal(body.servedMode, "WALK");
    assert.equal(body.provider, "GOOGLE");
    assert.equal(body.coordinateSystem, "WGS84");
    assert.equal(body.attribution, undefined);
    assert.deepEqual(fixture.google.routeModes, ["WALK"]);
    assert.deepEqual(fixture.ledger.reservations, [{ bucket: "route", units: 1 }]);
  } finally {
    await fixture.app.close();
  }
});

test("a short AMap hop comes back as a WGS-84 walk from AMap", async () => {
  const fixture = createV3App();
  try {
    const next = { ...CHINA_A, latitude: CHINA_A.latitude + 0.002 };
    const response = await fixture.app.inject(
      withWalkFallback(v3Request("/v3/route", { mode: "TRANSIT", locations: [CHINA_A, next] }), "1"),
    );
    const body = response.json();
    assert.equal(body.servedMode, "WALK");
    assert.equal(body.provider, "AMAP");
    const first = decodePolyline(body.encodedPolyline)[0]!;
    assert.ok(Math.abs(first.latitude - SHAPE_WGS[0]!.latitude) < 2e-5);
  } finally {
    await fixture.app.close();
  }
});

test("the walk header leaves rides, other modes and v2 as they are", async () => {
  const fixture = createV3App();
  try {
    const ride = await fixture.app.inject(
      withWalkFallback(v3Request("/v3/route", { mode: "TRANSIT", locations: [JAPAN_A, JAPAN_B] }), "1"),
    );
    assert.equal(ride.json().provider, "TRANSITOUS");
    assert.equal("servedMode" in ride.json(), false);
    const drive = await fixture.app.inject(
      withWalkFallback(v3Request("/v3/route", { mode: "DRIVE", locations: [JAPAN_A, JAPAN_B] }), "1"),
    );
    assert.equal("servedMode" in drive.json(), false);
    const v2 = await fixture.app.inject(
      withWalkFallback(v3Request("/v2/route", { mode: "TRANSIT", locations: [OTHER_A, OTHER_B] }, "0.2.5"), "1"),
    );
    assert.equal("servedMode" in v2.json(), false);
  } finally {
    await fixture.app.close();
  }
});

function withWalkFallback(
  request: ReturnType<typeof v3Request>,
  value: string | undefined,
): ReturnType<typeof v3Request> {
  if (value === undefined) return request;
  return { ...request, headers: { ...request.headers, "x-anitabi-walk-fallback": value } };
}

function v3Request(
  url: string,
  payload: unknown,
  appVersion = "0.4.0",
  regionVersion = "synthetic-v1",
): { method: "POST"; url: string; payload: unknown; headers: Record<string, string> } {
  return {
    method: "POST",
    url,
    payload,
    headers: {
      authorization: "Bearer valid-token",
      "content-type": "application/json",
      "x-anitabi-app-version": appVersion,
      "x-anitabi-region-data-version": regionVersion,
    },
  };
}

function gcjPolyline(): string {
  return encodePolyline(SHAPE_WGS.map(wgs84ToGcj02));
}

function shapedRoute(polyline: string): NormalizedRoute {
  return {
    distanceMeters: 100,
    durationSeconds: 60,
    encodedPolyline: polyline,
    legs: [{
      distanceMeters: 100,
      durationSeconds: 60,
      encodedPolyline: polyline,
      steps: [{ travelMode: "WALK", distanceMeters: 100, durationSeconds: 60, encodedPolyline: polyline }],
    }],
  };
}

class FakeLedger implements QuotaLedger, UpstreamUsageLedger {
  readonly reservations: QuotaReservation[] = [];

  reserve(reservation: QuotaReservation): QuotaReservationResult {
    this.reservations.push(reservation);
    return { monthlyUsed: reservation.units, monthlyRemaining: 100 };
  }

  health(): LedgerHealth {
    return { healthy: true, billingEnabled: true };
  }

  amapReservations = 0;
  reserveAmap(_reservations: readonly UpstreamReservation[]): void { this.amapReservations++; }

  amapHealth() {
    return { healthy: true, configured: true, billingEnabled: true };
  }

  close(): void {}
}

class FakeGoogle implements RoutesProvider {
  readonly routeModes: string[] = [];

  get routeCalls(): number {
    return this.routeModes.length;
  }

  async matrix(_request: MatrixRequest) {
    return { elements: [] };
  }

  async route(request: RouteRequest): Promise<NormalizedRoute> {
    this.routeModes.push(request.mode);
    return { distanceMeters: 1, durationSeconds: 1, legs: [] };
  }
}

class FakeAmap implements AmapRoutesProvider {
  calls = 0;
  async matrix(_request: MatrixRequest) {
    this.calls++;
    return { elements: [] };
  }

  async route(_request: RouteRequest): Promise<NormalizedRoute> {
    this.calls++;
    return shapedRoute(gcjPolyline());
  }

  usageForMatrix(): readonly UpstreamReservation[] {
    return [{ bucket: "distance", units: 1 }];
  }

  usageForRoute(): readonly UpstreamReservation[] {
    return [{ bucket: "route", units: 1 }];
  }
}

class FakeTransitous implements TransitousRoutesProvider {
  calls = 0;

  constructor(private readonly hasRide: boolean) {}

  async route(): Promise<NormalizedRoute> {
    this.calls += 1;
    if (!this.hasRide) throw new ApiError("NO_ROUTE");
    return {
      distanceMeters: 5_000,
      durationSeconds: 900,
      legs: [{
        distanceMeters: 5_000,
        durationSeconds: 900,
        steps: [{
          travelMode: "TRANSIT",
          distanceMeters: 5_000,
          durationSeconds: 900,
          transit: { lineName: "Synthetic Line", vehicleType: "RAIL", stopCount: 2 },
        }],
      }],
    };
  }
}

function createV3App(options: {
  transitous?: boolean;
  transitousHasRide?: boolean;
  nowMillis?: () => number;
  domesticRoutesEndMillis?: number;
  amap?: boolean;
} = {}) {
  const amap = new FakeAmap();
  const ledger = new FakeLedger();
  const google = new FakeGoogle();
  const transitous = new FakeTransitous(options.transitousHasRide ?? true);
  const v2Routing = new V2RoutingService({
    regions: syntheticRegionClassifier(),
    google,
    ...(options.amap === false ? {} : { amap }),
    googleQuota: ledger,
    upstreamQuota: ledger,
  });
  const v3Routing = new V3RoutingService({
    v2: v2Routing,
    ...(options.transitous === false ? {} : { transitous }),
  });
  const app = buildApp({
    auth: { verify: async () => "anonymous-uid" },
    routes: google,
    quota: ledger,
    rateLimiter: new TokenBucketLimiter({
      ipCapacity: 100,
      ipRefillPerSecond: 100,
      ipHmacKey: new Uint8Array(32).fill(3),
    }),
    logger: { write: () => undefined },
    allowInsecureForTests: true,
    nowMillis: options.nowMillis ?? (() => Date.parse("2026-08-10T00:00:00Z")),
    ...(options.domesticRoutesEndMillis === undefined ? {} : { domesticRoutesEndMillis: options.domesticRoutesEndMillis }),
    v2: {
      routing: v2Routing,
      minimumAppVersion: "0.2.5",
      v1SunsetAt: "2026-08-20T00:00:00.000Z",
      googleAvailable: true,
      amapAvailable: options.amap !== false,
    },
    v3: {
      routing: v3Routing,
      clientSources: { baiduPlaces: false, baiduRoutes: true, chelaile: false },
      minimumAppVersion: "0.4.0",
      googleAvailable: true,
      amapAvailable: options.amap !== false,
    },
  });
  return { app, ledger, google, transitous, amap };
}

test("all five official domestic endpoints stop at the deadline before quota, upstream or walk fallback", async () => {
  const end = Date.parse("2026-08-10T00:00:00Z");
  let now = end - 1;
  const options = { domesticRoutesEndMillis: end, nowMillis: () => now };
  const fixture = createV3App(options);
  const route = { mode: "WALK", locations: [CHINA_A, CHINA_B] };
  const matrix = { mode: "WALK", coordinates: [CHINA_A, CHINA_B], objective: "FASTEST" };
  const requests = [
    v3Request("/v2/route", route, "0.2.5"),
    v3Request("/v2/matrix", matrix, "0.2.5"),
    v3Request("/v2/navigation/reserve", { origin: CHINA_A, destinations: [CHINA_B] }, "0.2.5"),
    withWalkFallback(v3Request("/v3/route", { ...route, mode: "TRANSIT" }), "1"),
    v3Request("/v3/matrix", matrix),
  ];
  try {
    for (const request of requests) {
      const result = await fixture.app.inject(request);
      assert.equal(result.statusCode, 200, request.url + " " + result.body);
    }
    const counts = [fixture.ledger.amapReservations, fixture.amap.calls];
    assert.ok(counts.every((count) => count > 0));
    const before = (await fixture.app.inject({ method: "GET", url: "/v3/policy" })).json();
    assert.equal(before.providers.amap, "enabled");
    assert.equal(before.clientSources.baiduRoutes, true);
    for (now of [end, end + 1, end + 24 * 60 * 60 * 1000]) {
      for (const request of requests) {
        const result = await fixture.app.inject(request);
        assert.equal(result.statusCode, 426, request.url);
        assert.equal(result.json().error.code, "CLIENT_UPGRADE_REQUIRED");
      }
    }
    assert.deepEqual([fixture.ledger.amapReservations, fixture.amap.calls], counts);
    assert.equal(fixture.ledger.reservations.length, 0);
    assert.equal(fixture.google.routeCalls, 0);
    const mixed = await fixture.app.inject(v3Request("/v3/route", { mode: "WALK", locations: [CHINA_A, OTHER_A] }));
    assert.equal(mixed.json().error.code, "MIXED_MAP_PROVIDERS");
    const policy = (await fixture.app.inject({ method: "GET", url: "/v3/policy" })).json();
    assert.deepEqual(policy.providers, { ...before.providers, amap: "disabled" });
    assert.deepEqual(policy.clientSources, { ...before.clientSources, baiduRoutes: false });
    assert.equal(policy.minimumAppVersion, before.minimumAppVersion);
  } finally {
    await fixture.app.close();
  }

  // After a restart even a server without AMap secrets keeps all other services healthy.
  const restarted = createV3App({ ...options, amap: false });
  try {
    for (const request of requests) assert.equal((await restarted.app.inject(request)).statusCode, 426);
    for (const version of ["v2", "v3"]) {
      const health = await restarted.app.inject({ method: "GET", url: "/" + version + "/health" });
      assert.equal(health.statusCode, 200);
      assert.equal(health.json().amap, "retired");
      const policy = await restarted.app.inject({ method: "GET", url: "/" + version + "/policy" });
      assert.equal(policy.json().providers.amap, "disabled");
      const road = await restarted.app.inject(v3Request("/" + version + "/route", { mode: "WALK", locations: [OTHER_A, OTHER_B] }));
      assert.equal(road.json().provider, "GOOGLE");
    }
    const rail = await restarted.app.inject(v3Request("/v3/route", { mode: "TRANSIT", locations: [JAPAN_A, JAPAN_B] }));
    assert.equal(rail.json().provider, "TRANSITOUS");
    assert.equal(restarted.ledger.amapReservations, 0);
    assert.equal(restarted.amap.calls, 0);
  } finally {
    await restarted.app.close();
  }
});

test("the clock never hides a missing provider during transition or a broken overseas provider afterwards", async () => {
  const end = 123456789;
  const options = { domesticRoutesEndMillis: end, amap: false };
  for (const now of [end - 1, end]) {
    const fixture = createV3App({ ...options, nowMillis: () => now, transitous: now < end });
    try {
      const health = await fixture.app.inject({ method: "GET", url: "/v3/health" });
      assert.equal(health.statusCode, 503);
      assert.equal(health.json().amap, now === end ? "retired" : "unavailable");
      assert.equal(health.json().transitous, now === end ? "unavailable" : "ok");
    } finally {
      await fixture.app.close();
    }
  }
});
