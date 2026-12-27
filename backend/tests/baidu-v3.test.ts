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
import { baiduMissReason, distanceBucket, type BaiduMiss } from "../src/web/baidu-trouble.js";
import { SourceFault, SourceGuard, type SourceCall } from "../src/web/source-guard.js";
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
  baiduSilence?: Promise<void>;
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
  const misses: BaiduMiss[] = [];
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
    await scenario.baiduSilence;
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
    onBaiduMiss: (miss) => misses.push(miss),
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
    misses,
    advanceMillis: (millisToAdd: number) => {
      millis += millisToAdd;
    },
  };
}

test("Baidu answers all four opted-in modes first and AMap is never called", async () => {
  const { routing, asked, calls, events } = routingFor({});
  for (const mode of ["WALK", "BICYCLE", "DRIVE", "TRANSIT"] as const) {
    const answer = await routing.route(
      { mode, locations: CHINA },
      { baiduWeb: true, caller: { device: "opaque" } },
    );
    assert.equal(answer.provider, "BAIDU");
    assert.equal(answer.coordinateSystem, "WGS84");
    assert.equal(answer.regionDataVersion, "synthetic-v1");
    assert.equal(answer.distanceMeters, BAIDU_METERS);
  }
  assert.deepEqual(asked, ["baidu road", "baidu road", "baidu road", "baidu transit"]);
  assert.equal(asked.some((entry) => entry.startsWith("amap ")), false);
  assert.deepEqual(calls, [
    { timeoutMillis: 4_000, device: "opaque" },
    { timeoutMillis: 4_000, device: "opaque" },
    { timeoutMillis: 4_000, device: "opaque" },
    { timeoutMillis: 2_500, device: "opaque" },
  ]);
  assert.deepEqual(events, [
    "baidu_road_used",
    "baidu_road_used",
    "baidu_road_used",
    "baidu_transit_used",
  ]);
});

test("Baidu failures and NO_ROUTE fall back to AMap for all four modes", async () => {
  for (const baidu of ["UPSTREAM_UNAVAILABLE", "NO_ROUTE", "QUOTA_EXHAUSTED"] as const) {
    for (const mode of ["WALK", "BICYCLE", "DRIVE", "TRANSIT"] as const) {
      const { routing, asked, events } = routingFor({ baidu });
      const answer = await routing.route(
        { mode, locations: CHINA },
        { baiduWeb: true, caller: { device: "opaque" } },
      );
      assert.equal(answer.provider, "AMAP");
      assert.equal(answer.coordinateSystem, "WGS84");
      assert.equal(answer.regionDataVersion, "synthetic-v1");
      assert.equal(answer.distanceMeters, OFFICIAL_METERS);
      assert.deepEqual(asked, [
        `baidu ${mode === "TRANSIT" ? "transit" : "road"}`,
        `amap ${mode}`,
      ]);
      assert.deepEqual(events, []);
    }
  }
});

test("paused or unconfigured Baidu goes straight to AMap", async () => {
  for (const baidu of ["PAUSED", "OFF"] as const) {
    const { routing, asked, calls, events } = routingFor({ baidu });
    const answer = await routing.route(
      { mode: "WALK", locations: CHINA },
      { baiduWeb: true },
    );
    assert.equal(answer.provider, "AMAP");
    assert.equal(answer.distanceMeters, OFFICIAL_METERS);
    assert.deepEqual(asked, ["amap WALK"]);
    assert.deepEqual(calls, []);
    assert.deepEqual(events, []);
  }
});

test("without the opt-in header an old app stays on AMap; header 1 switches the app to Baidu", async () => {
  const oldApp = routingFor({});
  const oldAnswer = await oldApp.routing.route({ mode: "WALK", locations: CHINA });
  assert.equal(oldAnswer.provider, "AMAP");
  assert.deepEqual(oldApp.asked, ["amap WALK"]);
  assert.deepEqual(oldApp.events, []);

  const { routing, ledger, google, asked, events } = routingFor({});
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
    const providers: string[] = [];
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
      providers.push(response.json().provider);
    }
    assert.deepEqual(statuses, [200, 200, 200, 200]);
    assert.deepEqual(providers, ["AMAP", "AMAP", "AMAP", "BAIDU"]);
    assert.equal(asked.filter((entry) => entry === "amap WALK").length, 3);
    assert.equal(asked.filter((entry) => entry === "baidu road").length, 1);
    assert.deepEqual(events, ["baidu_road_used"]);
  } finally {
    await app.close();
  }

  const off = routingFor({ baidu: "OFF" });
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
    assert.equal(response.statusCode, 200);
    assert.equal(response.json().provider, "AMAP");
    assert.deepEqual(off.asked, ["amap WALK"]);
  } finally {
    await offApp.close();
  }
});

test("transit wishes skip Baidu and go directly to AMap", async () => {
  for (const wish of [
    { arrivalTime: "2026-12-28T02:00:00Z" },
    { transitTravelModes: ["BUS" as const] },
  ]) {
    const { routing, asked, events } = routingFor({});
    await assert.rejects(
      routing.route({ mode: "TRANSIT", locations: CHINA, ...wish }, { baiduWeb: true }),
      hasCode("INVALID_ARGUMENT"),
    );
    assert.deepEqual(asked, []);
    assert.deepEqual(events, []);
  }
  const preference = routingFor({});
  const answer = await preference.routing.route(
    { mode: "TRANSIT", locations: CHINA, transitRoutingPreference: "LESS_WALKING" },
    { baiduWeb: true },
  );
  assert.equal(answer.provider, "AMAP");
  assert.deepEqual(preference.asked, ["amap TRANSIT"]);
  assert.deepEqual(preference.events, []);
});

test("a silent Baidu call times out inside its web budget and falls back to AMap", async (t) => {
  t.mock.timers.enable({ apis: ["setTimeout"] });
  for (const [mode, budget] of [["WALK", 4_000], ["TRANSIT", 2_500]] as const) {
    const kind = mode === "TRANSIT" ? "transit" : "road";
    const { routing, asked, events } = routingFor({
      baidu: "ANSWER",
      baiduSilence: new Promise(() => undefined),
      baiduMillis: 0,
      officialMillis: 0,
    });
    const answer = routing.route({ mode, locations: CHINA }, { baiduWeb: true });
    await settle();
    assert.deepEqual(asked, [`baidu ${kind}`]);
    t.mock.timers.tick(budget - 1);
    await settle();
    assert.deepEqual(asked, [`baidu ${kind}`]);
    t.mock.timers.tick(1);
    await settle();
    assert.deepEqual(asked, [`baidu ${kind}`, `amap ${mode}`]);
    const result = await answer;
    assert.equal(result.provider, "AMAP");
    assert.equal(result.distanceMeters, OFFICIAL_METERS);
    assert.deepEqual(events, []);
  }
});

test("only a road trip of many places gives Baidu more time, and AMap still has its turn", async (t) => {
  t.mock.timers.enable({ apis: ["setTimeout"] });
  const places = (count: number) => Array.from({ length: count }, (_, index) => CHINA[index % 2]!);
  for (const [count, budget] of [[7, 4_000], [8, 6_500], [12, 6_500]] as const) {
    const { routing, asked, calls } = routingFor({
      baiduSilence: new Promise(() => undefined),
      baiduMillis: 0,
      officialMillis: 0,
    });
    const answer = routing.route({ mode: "WALK", locations: places(count) }, { baiduWeb: true });
    await settle();
    assert.equal(calls[0]?.timeoutMillis, budget);
    t.mock.timers.tick(budget - 1);
    await settle();
    assert.deepEqual(asked, ["baidu road"]);
    t.mock.timers.tick(1);
    assert.equal((await answer).provider, "AMAP");
  }
});

test("a very long way on foot or by bicycle gives Baidu more time, but not a drive or a short way", async () => {
  const far: Coordinate[] = [{ latitude: 15, longitude: -55 }, { latitude: 18.5, longitude: -55 }];
  for (const [mode, locations, expected] of [
    ["WALK", far, 6_500],
    ["BICYCLE", far, 6_500],
    ["DRIVE", far, 4_000],
    ["WALK", CHINA, 4_000],
  ] as const) {
    const fixture = routingFor({});
    await fixture.routing.route({ mode, locations }, { baiduWeb: true });
    assert.equal(fixture.calls[0]?.timeoutMillis, expected, mode);
  }
});

test("why Baidu had no route is told with the mode and a rough distance, and nothing about the places", async (t) => {
  const timeout = new DOMException("late", "TimeoutError");
  const upstream = (cause?: unknown) => new ApiError("UPSTREAM_UNAVAILABLE", cause === undefined ? undefined : { cause });
  for (const [error, reason] of [
    [new ApiError("NO_ROUTE"), "no_route"],
    [new ApiError("QUOTA_EXHAUSTED"), "quota"],
    [upstream(), "not_asked"],
    [upstream(new SourceFault("changed")), "changed"],
    [upstream(new SourceFault("blocked")), "blocked"],
    [upstream(new SourceFault("failed")), "failed"],
    [upstream(new SourceFault("failed", { cause: timeout })), "timeout"],
  ] as const) {
    assert.equal(baiduMissReason(error), reason);
  }

  for (const [kilometers, bucket] of [
    [9, "lt_10km"], [10, "10_99km"], [100, "100_499km"], [500, "500_1999km"], [2_000, "gte_2000km"],
  ] as const) {
    assert.equal(distanceBucket(kilometers * 1_000), bucket);
  }

  const refused = routingFor({ baidu: "NO_ROUTE" });
  await refused.routing.route({ mode: "WALK", locations: CHINA }, { baiduWeb: true });
  assert.deepEqual(refused.misses, [{ reason: "no_route", mode: "WALK", distanceBucket: "10_99km" }]);

  const paused = routingFor({ baidu: "PAUSED" });
  await paused.routing.route({ mode: "DRIVE", locations: CHINA }, { baiduWeb: true });
  assert.deepEqual(paused.misses.map(({ reason }) => reason), ["paused"]);

  for (const quiet of [routingFor({}), routingFor({ baidu: "OFF" })]) {
    await quiet.routing.route({ mode: "WALK", locations: CHINA }, { baiduWeb: true });
    assert.deepEqual(quiet.misses, []);
  }

  t.mock.timers.enable({ apis: ["setTimeout"] });
  const silent = routingFor({ baiduSilence: new Promise(() => undefined) });
  const answer = silent.routing.route({ mode: "WALK", locations: CHINA }, { baiduWeb: true });
  await settle();
  t.mock.timers.tick(4_000);
  await answer;
  assert.deepEqual(silent.misses.map(({ reason }) => reason), ["timeout"]);
});

test("AMap has 8 seconds of its own, however long Baidu took, until the app is about to give up", async (t) => {
  t.mock.timers.enable({ apis: ["setTimeout"] });
  for (const [baiduMillis, amapMillis] of [[100, 8_000], [6_500, 8_000], [12_000, 6_000]] as const) {
    const fixture = routingFor({
      baidu: "UPSTREAM_UNAVAILABLE",
      baiduMillis,
      officialMillis: 0,
      officialSilence: new Promise(() => undefined),
    });
    let failure: unknown;
    const answer = fixture.routing.route({ mode: "WALK", locations: CHINA }, { baiduWeb: true })
      .catch((error: unknown) => {
        failure = error;
      });
    await settle();
    assert.deepEqual(fixture.asked, ["baidu road", "amap WALK"]);
    t.mock.timers.tick(amapMillis - 1);
    await settle();
    assert.equal(failure, undefined, `AMap still has time after ${baiduMillis} ms of Baidu`);
    t.mock.timers.tick(1);
    await answer;
    assert.ok(failure instanceof ApiError && failure.code === "UPSTREAM_UNAVAILABLE");
  }

  const exhausted = routingFor({ baidu: "UPSTREAM_UNAVAILABLE", baiduMillis: 18_000, officialMillis: 0 });
  await assert.rejects(
    exhausted.routing.route({ mode: "WALK", locations: CHINA }, { baiduWeb: true }),
    hasCode("UPSTREAM_UNAVAILABLE"),
  );
  assert.deepEqual(exhausted.asked, ["baidu road"]);
});

test("a walk still stands in after a slow search for a ride, but only for apps that wait for it", async () => {
  const slow = { baiduTransit: "NO_ROUTE", amapTransit: "NO_ROUTE", baiduMillis: 2_500, officialMillis: 7_500 } as const;
  const patient = routingFor(slow);
  const answer = await patient.routing.route(
    { mode: "TRANSIT", locations: FAR_CHINA },
    { baiduWeb: true, walkFallback: true },
  );
  assert.equal(answer.servedMode, "WALK");
  assert.deepEqual(patient.asked, ["baidu transit", "amap TRANSIT", "baidu road"]);

  const old = routingFor(slow);
  await assert.rejects(
    old.routing.route({ mode: "TRANSIT", locations: FAR_CHINA }, { walkFallback: true }),
    hasCode("NO_ROUTE"),
  );
  assert.deepEqual(old.asked, ["amap TRANSIT"], "an app without Baidu gives up after 10 seconds");
});

test("Baidu INVALID_ARGUMENT is a request error and is not hidden by AMap", async () => {
  for (const mode of ["WALK", "TRANSIT"] as const) {
    const { routing, asked, events } = routingFor({ baidu: "INVALID_ARGUMENT" });
    await assert.rejects(
      routing.route({ mode, locations: CHINA }, { baiduWeb: true }),
      hasCode("INVALID_ARGUMENT"),
    );
    assert.deepEqual(asked, [`baidu ${mode === "TRANSIT" ? "transit" : "road"}`]);
    assert.deepEqual(events, []);
  }
});

test("walkFallback still works with Baidu first and can land on a Baidu or AMap walk", async () => {
  const baiduWalk = routingFor({
    baiduTransit: "NO_ROUTE",
    baiduRoad: "ANSWER",
    amapTransit: "NO_ROUTE",
  });
  const first = await baiduWalk.routing.route(
    { mode: "TRANSIT", locations: FAR_CHINA },
    { baiduWeb: true, walkFallback: true },
  );
  assert.equal(first.provider, "BAIDU");
  assert.equal(first.servedMode, "WALK");
  assert.equal(first.distanceMeters, BAIDU_METERS);
  assert.deepEqual(baiduWalk.asked, ["baidu transit", "amap TRANSIT", "baidu road"]);
  assert.deepEqual(baiduWalk.events, ["baidu_road_used"]);

  const amapWalk = routingFor({
    baiduTransit: "NO_ROUTE",
    baiduRoad: "NO_ROUTE",
    amapTransit: "NO_ROUTE",
  });
  const second = await amapWalk.routing.route(
    { mode: "TRANSIT", locations: FAR_CHINA },
    { baiduWeb: true, walkFallback: true },
  );
  assert.equal(second.provider, "AMAP");
  assert.equal(second.servedMode, "WALK");
  assert.equal(second.distanceMeters, OFFICIAL_METERS);
  assert.deepEqual(amapWalk.asked, [
    "baidu transit",
    "amap TRANSIT",
    "baidu road",
    "amap WALK",
  ]);
  assert.deepEqual(amapWalk.events, []);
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

  const twice = routingFor({ baidu: "ANSWER" });
  const request = { mode: "WALK" as const, locations: CHINA };
  await twice.routing.route(request, { baiduWeb: true });
  await twice.routing.route(request, { baiduWeb: true });
  assert.deepEqual(twice.asked, ["baidu road", "baidu road"]);
  assert.deepEqual(twice.events, ["baidu_road_used", "baidu_road_used"]);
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
  const fallback = routingFor({ baidu: "ANSWER" });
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
