import assert from "node:assert/strict";
import { test, type TestContext } from "node:test";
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
  const { started, answer, finished } = slowRequest(t, 300);
  t.mock.timers.tick(1_999);
  await settle();
  assert.deepEqual(started, ["WALK"]);
  t.mock.timers.tick(1);
  await settle();
  assert.deepEqual(started, ["WALK", "TRANSIT"]);
  answer.TRANSIT(ride());
  assert.deepEqual(await finished, ride());
});

test("a slow short walk is still the answer before a ride, or after the ride failed", async (t) => {
  for (const rideAnswer of [undefined, "NO_ROUTE", "UPSTREAM_UNAVAILABLE"] as const) {
    const { answer, finished } = slowRequest(t, 300);
    t.mock.timers.tick(2_000);
    await settle();
    if (rideAnswer !== undefined) answer.TRANSIT(rideAnswer);
    await settle();
    answer.WALK(walk(320));
    assert.deepEqual(await finished, { ...walk(320), servedMode: "WALK" });
    answer.TRANSIT("UPSTREAM_UNAVAILABLE");
    await settle();
  }
});

test("a slow walk that is long or fails leaves the ride's own result", async (t) => {
  for (const walkAnswer of [walk(900), "UPSTREAM_UNAVAILABLE"] as const) {
    const found = slowRequest(t, 300);
    t.mock.timers.tick(2_000);
    await settle();
    found.answer.WALK(walkAnswer);
    await settle();
    found.answer.TRANSIT(ride());
    assert.deepEqual(await found.finished, ride());

    const failed = slowRequest(t, 300);
    t.mock.timers.tick(2_000);
    await settle();
    failed.answer.TRANSIT("QUOTA_EXHAUSTED");
    failed.answer.WALK(walkAnswer);
    await assert.rejects(failed.finished, hasCode("QUOTA_EXHAUSTED"));
  }
});

test("a late walk is not waited for longer than the app waits", async (t) => {
  const { started, answer, finished } = slowRequest(t, 5_000, 6_900);
  answer.TRANSIT("NO_ROUTE");
  await settle();
  assert.deepEqual(started, ["TRANSIT", "WALK"]);
  const refused = assert.rejects(finished, hasCode("NO_ROUTE"));
  t.mock.timers.tick(2_100);
  await refused;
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

type SlowAnswers = Record<"WALK" | "TRANSIT", (answer: Answer) => void>;

/** A request whose walk and ride are answered by hand, on a clock that only moves by hand. */
function slowRequest(t: TestContext, straightMeters: number, elapsedAfterStart = 0) {
  t.mock.timers.reset();
  t.mock.timers.enable({ apis: ["setTimeout"] });
  const started: string[] = [];
  const answer: SlowAnswers = { WALK: () => undefined, TRANSIT: () => undefined };
  let readings = 0;
  const finished = routeRideOrWalk(transitRequest(straightMeters), {
    provider: "TRANSITOUS",
    clock: () => (readings++ === 0 ? 0 : elapsedAfterStart),
    routeOnce: (request) => new Promise((resolve, reject) => {
      started.push(request.mode);
      answer[request.mode === "WALK" ? "WALK" : "TRANSIT"] = (value) =>
        typeof value === "string" ? reject(new ApiError(value)) : resolve(value);
    }),
  });
  return { started, answer, finished };
}

function settle(): Promise<void> {
  return new Promise((resolve) => setImmediate(resolve));
}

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
