import assert from "node:assert/strict";
import test from "node:test";
import { buildApp } from "../src/app.js";
import type {
  Coordinate,
  MatrixRequest,
  NormalizedRoute,
  RouteRequest,
} from "../src/contract.js";
import { ApiError, type ApiErrorCode } from "../src/errors.js";
import { TokenBucketLimiter } from "../src/rate-limit.js";
import { V2RoutingService, type AmapRoutesProvider } from "../src/routing/service.js";
import { V3RoutingService, type StandInEvent } from "../src/routing/v3.js";
import { BAIDU_WEB_LIMITS, BaiduWebClient } from "../src/web/baidu.js";
import { SourceGuard, type SourceCall } from "../src/web/source-guard.js";
import { syntheticRegionClassifier } from "./region-fixture.js";

const CHINA: Coordinate[] = [
  { latitude: 15, longitude: -55 },
  { latitude: 15.1, longitude: -54.9 },
];
const FAR_CHINA: Coordinate[] = [
  { latitude: 15.123456, longitude: -55.654321 },
  { latitude: 15.1, longitude: -54.9 },
];
const NOW = new Date("2026-12-28T00:00:00Z");
const OFFICIAL_METERS = 1;
const BAIDU_METERS = 2;
const hasCode = (code: string) => (error: unknown) => error instanceof ApiError && error.code === code;
const settle = (): Promise<void> => new Promise((resolve) => setImmediate(resolve));

type Outcome = ApiErrorCode | "ANSWER";
type Scenario = Readonly<{
  official?: Outcome;
  officialMillis?: number;
  officialSilence?: Promise<void>;
  amapWalk?: Outcome;
  amapTransit?: Outcome;
  matrix?: Outcome;
  baidu?: Outcome | "PAUSED" | "OFF";
  baiduRoad?: Outcome;
  baiduTransit?: Outcome;
  baiduMillis?: number;
  estimatesMatrix?: boolean;
}>;

const route = (distanceMeters: number): NormalizedRoute => ({
  distanceMeters,
  durationSeconds: 60,
  legs: [],
});

function answerOf<T>(outcome: Outcome, value: T): T {
  if (outcome !== "ANSWER") throw new ApiError(outcome);
  return value;
}

function routingFor(scenario: Scenario) {
  let millis = 0;
  const asked: string[] = [];
  const calls: SourceCall[] = [];
  const events: StandInEvent[] = [];
  const amap = {
    matrix: async (_request: MatrixRequest) => {
      asked.push("amap matrix");
      return answerOf(scenario.matrix ?? "ANSWER", { elements: [] });
    },
    route: async (request: RouteRequest) => {
      asked.push(`amap ${request.mode}`);
      millis += scenario.officialMillis ?? 100;
      await scenario.officialSilence;
      const outcome = request.mode === "WALK" && scenario.amapWalk !== undefined
        ? scenario.amapWalk
        : request.mode === "TRANSIT" && scenario.amapTransit !== undefined
          ? scenario.amapTransit
          : scenario.official ?? "ANSWER";
      return answerOf(outcome, route(OFFICIAL_METERS));
    },
    usageForMatrix: () => [],
    usageForRoute: () => [],
  };
  const ledger = {
    reserve: () => ({ monthlyUsed: 1, monthlyRemaining: 1 }),
    health: () => ({ healthy: true, billingEnabled: true }),
    reserveAmap: () => undefined,
    amapHealth: () => ({ healthy: true, configured: true, billingEnabled: true }),
    close: () => undefined,
  };
  const google = {
    matrix: async () => {
      asked.push("google matrix");
      return { elements: [] };
    },
    route: async (request: RouteRequest) => {
      asked.push(`google ${request.mode}`);
      return route(OFFICIAL_METERS);
    },
  };
  const askBaidu = (kind: "road" | "transit") => async (_request: RouteRequest, call: SourceCall) => {
    asked.push(`baidu ${kind}`);
    calls.push(call);
    millis += scenario.baiduMillis ?? 100;
    const outcome = kind === "road"
      ? scenario.baiduRoad ?? (scenario.baidu === "PAUSED" || scenario.baidu === "OFF" ? "ANSWER" : scenario.baidu ?? "ANSWER")
      : scenario.baiduTransit ?? (scenario.baidu === "PAUSED" || scenario.baidu === "OFF" ? "ANSWER" : scenario.baidu ?? "ANSWER");
    return answerOf(outcome, route(BAIDU_METERS));
  };
  const v2 = new V2RoutingService({
    regions: syntheticRegionClassifier(),
    google: google as never,
    amap: amap as AmapRoutesProvider,
    googleQuota: ledger,
    upstreamQuota: ledger,
  });
  const v3 = new V3RoutingService({
    v2,
    ...(scenario.baidu === "OFF"
      ? {}
      : {
          baiduWeb: {
            get available() {
              return scenario.baidu !== "PAUSED";
            },
            road: askBaidu("road"),
            transit: askBaidu("transit"),
          },
        }),
    ...(scenario.estimatesMatrix === undefined ? {} : { estimatesMatrix: scenario.estimatesMatrix }),
    onStandIn: (event) => events.push(event),
    clock: () => millis,
    now: () => NOW,
  });
  return {
    routing: v3,
    v2,
    ledger,
    google,
    asked,
    calls,
    events,
    advanceMillis: (millisToAdd: number) => {
      millis += millisToAdd;
    },
  };
}

test("while AMap answers in time, Baidu is never called and the answer stays AMAP", async () => {
  const { routing, asked, events } = routingFor({});
  for (const mode of ["WALK", "BICYCLE", "DRIVE", "TRANSIT"] as const) {
    const answer = await routing.route({ mode, locations: CHINA }, { baiduWeb: true, caller: { device: "opaque" } });
    assert.equal(answer.provider, "AMAP");
    assert.equal(answer.distanceMeters, OFFICIAL_METERS);
    assert.equal(answer.coordinateSystem, "WGS84");
  }
  assert.deepEqual(asked, ["amap WALK", "amap BICYCLE", "amap DRIVE", "amap TRANSIT"]);
  assert.deepEqual(events, []);
});

test("AMap quota, rate limit and outage fall back to Baidu for all four modes", async () => {
  for (const official of ["QUOTA_EXHAUSTED", "RATE_LIMITED", "UPSTREAM_UNAVAILABLE"] as const) {
    for (const mode of ["WALK", "BICYCLE", "DRIVE", "TRANSIT"] as const) {
      const { routing, asked, calls, events } = routingFor({ official });
      const answer = await routing.route(
        { mode, locations: CHINA },
        { baiduWeb: true, caller: { device: "opaque" } },
      );
      assert.equal(answer.provider, "BAIDU");
      assert.equal(answer.coordinateSystem, "WGS84");
      assert.equal(answer.regionDataVersion, "synthetic-v1");
      assert.equal(answer.distanceMeters, BAIDU_METERS);
      assert.deepEqual(asked, [`amap ${mode}`, `baidu ${mode === "TRANSIT" ? "transit" : "road"}`]);
      assert.deepEqual(calls, [{
        timeoutMillis: mode === "TRANSIT" ? 2_500 : 4_000,
        device: "opaque",
      }]);
      assert.deepEqual(events, [mode === "TRANSIT" ? "baidu_transit_used" : "baidu_road_used"]);
    }
  }
});

test("AMap answers, refusals and the billing switch never call Baidu", async () => {
  for (const official of ["NO_ROUTE", "INVALID_ARGUMENT", "BACKEND_UNAVAILABLE"] as const) {
    for (const mode of ["WALK", "TRANSIT"] as const) {
      const { routing, asked, events } = routingFor({ official });
      await assert.rejects(
        routing.route({ mode, locations: CHINA }, { baiduWeb: true }),
        hasCode(official),
      );
      assert.deepEqual(asked, [`amap ${mode}`]);
      assert.deepEqual(events, []);
    }
  }
});

test("when Baidu fails, the original AMap error is the one reported", async () => {
  for (const baidu of ["UPSTREAM_UNAVAILABLE", "NO_ROUTE", "QUOTA_EXHAUSTED"] as const) {
    const { routing, asked, events } = routingFor({ official: "QUOTA_EXHAUSTED", baidu });
    await assert.rejects(
      routing.route({ mode: "WALK", locations: CHINA }, { baiduWeb: true }),
      hasCode("QUOTA_EXHAUSTED"),
    );
    assert.deepEqual(asked, ["amap WALK", "baidu road"]);
    assert.deepEqual(events, []);
  }
  for (const baidu of ["PAUSED", "OFF"] as const) {
    const { routing, asked, events } = routingFor({ official: "QUOTA_EXHAUSTED", baidu });
    await assert.rejects(
      routing.route({ mode: "WALK", locations: CHINA }, { baiduWeb: true }),
      hasCode("QUOTA_EXHAUSTED"),
    );
    assert.deepEqual(asked, ["amap WALK"]);
    assert.deepEqual(events, []);
  }
});

test("only an explicit app opt-in gets BAIDU; old apps and a switched-off server stay unchanged", async () => {
  const directOld = routingFor({ official: "QUOTA_EXHAUSTED" });
  await assert.rejects(
    directOld.routing.route({ mode: "WALK", locations: CHINA }),
    hasCode("QUOTA_EXHAUSTED"),
  );
  assert.deepEqual(directOld.asked, ["amap WALK"]);
  const directOff = routingFor({ official: "QUOTA_EXHAUSTED", baidu: "OFF" });
  await assert.rejects(
    directOff.routing.route({ mode: "WALK", locations: CHINA }, { baiduWeb: true }),
    hasCode("QUOTA_EXHAUSTED"),
  );
  assert.deepEqual(directOff.asked, ["amap WALK"]);

  const { routing, ledger, google, asked, events } = routingFor({ official: "QUOTA_EXHAUSTED" });
  const app = buildApp({
    auth: { verify: async () => "anonymous-uid" },
    routes: google as never,
    quota: ledger,
    rateLimiter: new TokenBucketLimiter({
      ipCapacity: 100,
      ipRefillPerSecond: 100,
      ipHmacKey: new Uint8Array(32).fill(3),
    }),
    logger: { write: () => undefined },
    allowInsecureForTests: true,
    v3: { routing, minimumAppVersion: "0.4.0", googleAvailable: true, amapAvailable: true },
  });
  try {
    const statuses: number[] = [];
    const providers: Array<string | undefined> = [];
    for (const header of [undefined, "0", "true", "1"]) {
      const response = await app.inject({
        method: "POST",
        url: "/v3/route",
        payload: { mode: "WALK", locations: CHINA },
        headers: {
          authorization: "Bearer valid-token",
          "x-anitabi-app-version": "0.4.0",
          "x-anitabi-region-data-version": "synthetic-v1",
          ...(header === undefined ? {} : { "x-anitabi-baidu": header }),
        },
      });
      statuses.push(response.statusCode);
      providers.push(response.json().provider ?? response.json().error?.code);
    }
    assert.deepEqual(statuses, [429, 429, 429, 200]);
    assert.deepEqual(providers, ["QUOTA_EXHAUSTED", "QUOTA_EXHAUSTED", "QUOTA_EXHAUSTED", "BAIDU"]);
    assert.equal(asked.filter((entry) => entry === "baidu road").length, 1);
    assert.deepEqual(events, ["baidu_road_used"]);
  } finally {
    await app.close();
  }

  const off = routingFor({ official: "QUOTA_EXHAUSTED", baidu: "OFF" });
  const offApp = buildApp({
    auth: { verify: async () => "anonymous-uid" },
    routes: off.google as never,
    quota: off.ledger,
    rateLimiter: new TokenBucketLimiter({
      ipCapacity: 100,
      ipRefillPerSecond: 100,
      ipHmacKey: new Uint8Array(32).fill(3),
    }),
    logger: { write: () => undefined },
    allowInsecureForTests: true,
    v3: { routing: off.routing, minimumAppVersion: "0.4.0", googleAvailable: true, amapAvailable: true },
  });
  try {
    const response = await offApp.inject({
      method: "POST",
      url: "/v3/route",
      payload: { mode: "WALK", locations: CHINA },
      headers: {
        authorization: "Bearer valid-token",
        "x-anitabi-app-version": "0.4.0",
        "x-anitabi-region-data-version": "synthetic-v1",
        "x-anitabi-baidu": "1",
      },
    });
    assert.equal(response.statusCode, 429);
    assert.equal(response.json().error.code, "QUOTA_EXHAUSTED");
    assert.deepEqual(off.asked, ["amap WALK"]);
  } finally {
    await offApp.close();
  }
});

test("Baidu is only asked after 4.5 seconds of official silence, and otherwise gets the remaining budget", async (t) => {
  t.mock.timers.enable({ apis: ["setTimeout"] });
  for (const baidu of ["ANSWER", "UPSTREAM_UNAVAILABLE"] as const) {
    const silence = Promise.withResolvers<void>();
    const { routing, asked } = routingFor({ baidu, officialSilence: silence.promise });
    const answer = routing.route({ mode: "WALK", locations: CHINA }, { baiduWeb: true });
    await settle();
    t.mock.timers.tick(4_499);
    await settle();
    assert.deepEqual(asked, ["amap WALK"]);
    t.mock.timers.tick(1);
    await settle();
    assert.deepEqual(asked, ["amap WALK", "baidu road"]);
    silence.resolve();
    const result = await answer;
    assert.equal(result.distanceMeters, baidu === "ANSWER" ? BAIDU_METERS : OFFICIAL_METERS);
    assert.equal(result.provider, baidu === "ANSWER" ? "BAIDU" : "AMAP");
  }

  const late = routingFor({ official: "UPSTREAM_UNAVAILABLE", officialMillis: 6_000 });
  await late.routing.route({ mode: "WALK", locations: CHINA }, { baiduWeb: true });
  assert.deepEqual(late.calls, [{ timeoutMillis: 3_000 }]);
  const tooLate = routingFor({ official: "UPSTREAM_UNAVAILABLE", officialMillis: 7_501 });
  await assert.rejects(
    tooLate.routing.route({ mode: "WALK", locations: CHINA }, { baiduWeb: true }),
    hasCode("UPSTREAM_UNAVAILABLE"),
  );
  assert.deepEqual(tooLate.calls, []);
});

test("when Baidu fails and AMap never answers, the request ends inside the 9 second budget", async (t) => {
  t.mock.timers.enable({ apis: ["setTimeout"] });
  const fixture = routingFor({
    official: "UPSTREAM_UNAVAILABLE",
    baidu: "UPSTREAM_UNAVAILABLE",
    officialMillis: 0,
    baiduMillis: 0,
    officialSilence: new Promise(() => undefined),
  });
  let settled = false;
  let failure: unknown;
  const answer = fixture.routing.route({ mode: "WALK", locations: CHINA }, { baiduWeb: true })
    .catch((error: unknown) => {
      failure = error;
    })
    .finally(() => {
      settled = true;
    });
  await settle();
  t.mock.timers.tick(4_500);
  fixture.advanceMillis(4_500);
  await settle();
  assert.deepEqual(fixture.asked, ["amap WALK", "baidu road"]);
  assert.equal(settled, false);
  t.mock.timers.tick(4_499);
  fixture.advanceMillis(4_499);
  await settle();
  assert.equal(settled, false, "the last wait is capped by the remaining request budget");
  t.mock.timers.tick(1);
  fixture.advanceMillis(1);
  await answer;
  assert.equal(settled, true);
  assert.ok(failure instanceof ApiError && failure.code === "UPSTREAM_UNAVAILABLE");
});

test("a configured Baidu source never changes the legacy v3 policy or health shape", async () => {
  const fixture = routingFor({});
  const app = buildApp({
    auth: { verify: async () => "anonymous-uid" },
    routes: fixture.google as never,
    quota: fixture.ledger,
    rateLimiter: new TokenBucketLimiter({
      ipCapacity: 100,
      ipRefillPerSecond: 100,
      ipHmacKey: new Uint8Array(32).fill(3),
    }),
    logger: { write: () => undefined },
    allowInsecureForTests: true,
    v3: { routing: fixture.routing, minimumAppVersion: "0.4.0", googleAvailable: true, amapAvailable: true },
  });
  try {
    const policy = await app.inject({ method: "GET", url: "/v3/policy" });
    assert.deepEqual(policy.json().providers, {
      google: "enabled",
      amap: "enabled",
      transitous: "disabled",
    });
    const health = await app.inject({ method: "GET", url: "/v3/health" });
    assert.deepEqual(
      Object.keys(health.json()).sort(),
      ["amap", "database", "google", "regionData", "transitous"],
    );
  } finally {
    await app.close();
  }
});

test("transit wishes stay with AMap semantics and are never sent to Baidu", async () => {
  for (const wish of [
    { arrivalTime: "2026-12-28T02:00:00Z" },
    { transitTravelModes: ["BUS" as const] },
  ]) {
    const { routing, asked, events } = routingFor({ official: "QUOTA_EXHAUSTED" });
    await assert.rejects(
      routing.route({ mode: "TRANSIT", locations: CHINA, ...wish }, { baiduWeb: true }),
      hasCode("INVALID_ARGUMENT"),
    );
    assert.deepEqual(asked, []);
    assert.deepEqual(events, []);
  }
  const preference = routingFor({ official: "QUOTA_EXHAUSTED" });
  await assert.rejects(
    preference.routing.route(
      { mode: "TRANSIT", locations: CHINA, transitRoutingPreference: "LESS_WALKING" },
      { baiduWeb: true },
    ),
    hasCode("QUOTA_EXHAUSTED"),
  );
  assert.deepEqual(preference.asked, ["amap TRANSIT"]);
  assert.deepEqual(preference.events, []);
});

test("a no-ride transit can use the existing walk fallback and land on a Baidu walk", async () => {
  const { routing, asked, events } = routingFor({
    amapTransit: "NO_ROUTE",
    amapWalk: "QUOTA_EXHAUSTED",
  });
  const answer = await routing.route(
    { mode: "TRANSIT", locations: FAR_CHINA },
    { baiduWeb: true, walkFallback: true },
  );
  assert.equal(answer.provider, "BAIDU");
  assert.equal(answer.servedMode, "WALK");
  assert.equal(answer.distanceMeters, BAIDU_METERS);
  assert.deepEqual(asked, ["amap TRANSIT", "amap WALK", "baidu road"]);
  assert.deepEqual(events, ["baidu_road_used"]);
});

test("Baidu is neither a matrix source nor cached between route requests", async () => {
  const matrix = routingFor({ matrix: "QUOTA_EXHAUSTED" });
  await assert.rejects(
    matrix.routing.matrix({ mode: "DRIVE", coordinates: CHINA, objective: "FASTEST" }),
    hasCode("QUOTA_EXHAUSTED"),
  );
  assert.deepEqual(matrix.asked, ["amap matrix"]);
  assert.deepEqual(matrix.events, []);
  const estimated = routingFor({ matrix: "QUOTA_EXHAUSTED", estimatesMatrix: true });
  const answer = await estimated.routing.matrix({ mode: "DRIVE", coordinates: CHINA, objective: "FASTEST" });
  assert.equal(answer.provider, "AMAP");
  assert.deepEqual(estimated.asked, ["amap matrix"]);
  assert.deepEqual(estimated.events, ["matrix_estimated"]);

  const twice = routingFor({ official: "QUOTA_EXHAUSTED", baidu: "ANSWER" });
  const request = { mode: "WALK" as const, locations: CHINA };
  await twice.routing.route(request, { baiduWeb: true });
  await twice.routing.route(request, { baiduWeb: true });
  assert.deepEqual(twice.asked, ["amap WALK", "baidu road", "amap WALK", "baidu road"]);
  assert.deepEqual(twice.events, ["baidu_road_used", "baidu_road_used"]);
});

test("stand-in and guard logs contain source status events and no coordinates", async () => {
  const logs: string[] = [];
  let millis = 0;
  const guard = new SourceGuard({
    limits: { ...BAIDU_WEB_LIMITS, startsPerSecond: 1_000 },
    clock: () => millis,
    now: () => NOW,
    sleep: async (wait) => {
      millis += wait;
    },
    onTrouble: (trouble) => logs.push(`baidu_web_${trouble}`),
  });
  const client = new BaiduWebClient({
    guard,
    now: () => NOW,
    fetch: async () => new Response("<html>百度安全验证</html>", {
      status: 200,
      headers: { "content-type": "text/html" },
    }),
  });
  await assert.rejects(
    client.road({ mode: "WALK", locations: FAR_CHINA }, { timeoutMillis: 4_000 }),
    hasCode("UPSTREAM_UNAVAILABLE"),
  );
  const fallback = routingFor({ official: "QUOTA_EXHAUSTED", baidu: "ANSWER" });
  await fallback.routing.route(
    { mode: "WALK", locations: FAR_CHINA },
    { baiduWeb: true },
  );
  logs.push(...fallback.events);
  assert.deepEqual(logs, ["baidu_web_blocked", "baidu_road_used"]);
  const serialized = JSON.stringify(logs);
  for (const coordinate of ["15.123456", "-55.654321", "15.1", "-54.9"]) {
    assert.equal(serialized.includes(coordinate), false, coordinate);
  }
});
