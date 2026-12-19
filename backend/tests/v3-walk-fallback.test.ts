import assert from "node:assert/strict";
import { test } from "node:test";
import type { Coordinate, RouteRequest, V3Provider, V3RouteResponse } from "../src/contract.js";
import { ApiError, type ApiErrorCode } from "../src/errors.js";
import { routeRideOrWalk, type TransitRouteRequest } from "../src/routing/walk-fallback.js";

const ORIGIN: Coordinate = { latitude: 30, longitude: 110 };
const METERS_PER_DEGREE = 111_195;

type Answer = V3RouteResponse | ApiErrorCode;
type Scenario = Readonly<{
  provider?: V3Provider;
  straightMeters: number;
  ride: Answer;
  walk: Answer;
  request?: Partial<TransitRouteRequest>;
  rideMillis?: number;
}>;

test("a hop of up to 400 m is answered with the walk and no ride is looked for", async () => {
  for (const provider of ["AMAP", "TRANSITOUS", "GOOGLE"] as const) {
    const { result, asked } = await plan({ provider, straightMeters: 390, ride: ride(), walk: walk(600) });
    assert.deepEqual(asked, ["WALK"]);
    assert.deepEqual(result, { ...walk(600), servedMode: "WALK" });
  }
});

test("a short hop with a long way round still looks for a ride first", async () => {
  const found = await plan({ straightMeters: 390, ride: ride(), walk: walk(601) });
  assert.deepEqual(found.asked, ["WALK", "TRANSIT"]);
  assert.deepEqual(found.result, ride());

  const none = await plan({ straightMeters: 390, ride: "NO_ROUTE", walk: walk(601) });
  assert.deepEqual(none.asked, ["WALK", "TRANSIT"]);
  assert.deepEqual(none.result, { ...walk(601), servedMode: "WALK" });
});

test("a short hop whose walk fails takes the ride, or reports the walk's failure", async () => {
  const found = await plan({ straightMeters: 100, ride: ride(), walk: "QUOTA_EXHAUSTED" });
  assert.deepEqual(found.result, ride());
  await assert.rejects(
    plan({ straightMeters: 100, ride: "NO_ROUTE", walk: "QUOTA_EXHAUSTED" }),
    hasCode("QUOTA_EXHAUSTED"),
  );
});

test("a walk that is slow to plan does not hold up the ride", async (t) => {
  t.mock.timers.enable({ apis: ["setTimeout"] });
  const started: string[] = [];
  let finishWalk: (route: V3RouteResponse) => void = () => undefined;
  const routeWith = (answer: () => Promise<V3RouteResponse>) => routeRideOrWalk(transitRequest(300), {
    provider: "TRANSITOUS",
    clock: () => 0,
    routeOnce: (request) => {
      started.push(request.mode);
      return request.mode === "WALK" ? new Promise((resolve) => { finishWalk = resolve; }) : answer();
    },
  });

  const found = routeWith(async () => ride());
  t.mock.timers.tick(1_999);
  await Promise.resolve();
  assert.deepEqual(started, ["WALK"]);
  t.mock.timers.tick(1);
  assert.deepEqual(await found, ride());
  assert.deepEqual(started, ["WALK", "TRANSIT"]);

  const none = routeWith(async () => { throw new ApiError("NO_ROUTE"); });
  t.mock.timers.tick(2_000);
  await new Promise((resolve) => setImmediate(resolve));
  finishWalk(walk(320));
  assert.deepEqual(await none, { ...walk(320), servedMode: "WALK" });
});

test("beyond a short hop a walk is asked for only after finding no ride", async () => {
  for (const [provider, straightMeters] of [["AMAP", 410], ["TRANSITOUS", 500], ["GOOGLE", 5_000]] as const) {
    const found = await plan({ provider, straightMeters, ride: ride(), walk: walk(2_000) });
    assert.deepEqual(found.asked, ["TRANSIT"]);
    assert.deepEqual(found.result, ride());
    const none = await plan({ provider, straightMeters, ride: "NO_ROUTE", walk: walk(2_000) });
    assert.deepEqual(none.asked, ["TRANSIT", "WALK"]);
    assert.equal(none.result.servedMode, "WALK");
  }
});

test("no ride and no walk is no route", async () => {
  for (const straightMeters of [300, 1_000, 5_000]) {
    await assert.rejects(plan({ straightMeters, ride: "NO_ROUTE", walk: "NO_ROUTE" }), hasCode("NO_ROUTE"));
  }
});

test("only a missing ride is replaced by a walk", async () => {
  for (const code of ["UPSTREAM_UNAVAILABLE", "QUOTA_EXHAUSTED", "RATE_LIMITED", "INVALID_ARGUMENT"] as const) {
    for (const straightMeters of [1_000, 5_000]) {
      await assert.rejects(plan({ straightMeters, ride: code, walk: walk(1_200) }), hasCode(code));
    }
  }
});

test("a walk is not started once the app is about to stop waiting", async () => {
  const inTime = await plan({ straightMeters: 5_000, ride: "NO_ROUTE", walk: walk(6_000), rideMillis: 6_999 });
  assert.equal(inTime.result.servedMode, "WALK");
  const asked: string[] = [];
  await assert.rejects(
    plan({ straightMeters: 5_000, ride: "NO_ROUTE", walk: walk(6_000), rideMillis: 7_000 }, asked),
    hasCode("NO_ROUTE"),
  );
  assert.deepEqual(asked, ["TRANSIT"]);
});

test("what AMap transit cannot do is refused, however short the trip", async () => {
  for (const request of [{ arrivalTime: "2026-08-10T01:00:00Z" }, { transitTravelModes: ["BUS" as const] }]) {
    const asked: string[] = [];
    await assert.rejects(
      plan({ straightMeters: 100, ride: "INVALID_ARGUMENT", walk: walk(120), request }, asked),
      hasCode("INVALID_ARGUMENT"),
    );
    assert.deepEqual(asked, ["TRANSIT"]);
  }
  const japan = await plan({
    provider: "TRANSITOUS",
    straightMeters: 100,
    ride: ride(),
    walk: walk(120),
    request: { arrivalTime: "2026-08-10T01:00:00Z" },
  });
  assert.equal(japan.result.servedMode, "WALK");
});

async function plan(scenario: Scenario, asked: string[] = []): Promise<Readonly<{
  result: V3RouteResponse;
  asked: string[];
}>> {
  let now = 1_000;
  const result = await routeRideOrWalk({ ...transitRequest(scenario.straightMeters), ...scenario.request }, {
    provider: scenario.provider ?? "AMAP",
    clock: () => now,
    routeOnce: async (request: RouteRequest) => {
      asked.push(request.mode);
      if (request.mode === "TRANSIT") now += scenario.rideMillis ?? 0;
      const answer = request.mode === "WALK" ? scenario.walk : scenario.ride;
      if (typeof answer === "string") throw new ApiError(answer);
      return answer;
    },
  });
  return { result, asked };
}

function transitRequest(straightMeters: number): TransitRouteRequest {
  const destination = { ...ORIGIN, latitude: ORIGIN.latitude + straightMeters / METERS_PER_DEGREE };
  return { mode: "TRANSIT", locations: [ORIGIN, destination] };
}

function ride(): V3RouteResponse {
  return response(3_000);
}

function walk(distanceMeters: number): V3RouteResponse {
  return response(distanceMeters);
}

function response(distanceMeters: number): V3RouteResponse {
  return {
    distanceMeters,
    durationSeconds: 60,
    legs: [],
    provider: "AMAP",
    coordinateSystem: "WGS84",
    regionDataVersion: "synthetic-v1",
  };
}

function hasCode(code: string): (error: unknown) => boolean {
  return (error) => error instanceof ApiError && error.code === code;
}
