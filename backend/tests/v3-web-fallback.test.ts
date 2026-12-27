import assert from "node:assert/strict";
import { test } from "node:test";
import { buildApp } from "../src/app.js";
import type { Coordinate, MatrixRequest, NormalizedRoute, RouteRequest } from "../src/contract.js";
import { ApiError, type ApiErrorCode } from "../src/errors.js";
import { encodePolyline } from "../src/geo/polyline.js";
import { TokenBucketLimiter } from "../src/rate-limit.js";
import { V2RoutingService } from "../src/routing/service.js";
import { V3RoutingService, type StandInEvent } from "../src/routing/v3.js";
import type { SourceCall } from "../src/web/source-guard.js";
import { syntheticRegionClassifier } from "./region-fixture.js";

// Synthetic region squares from region-fixture.ts.
const JAPAN = [{ latitude: 15, longitude: 45 }, { latitude: 15.1, longitude: 45.1 }];
const CHINA = [{ latitude: 15, longitude: -55 }, { latitude: 15.1, longitude: -54.9 }];
const OTHER = [{ latitude: 50, longitude: 10 }, { latitude: 50.1, longitude: 10.1 }];

type Outcome = ApiErrorCode | "ANSWER";
type Scenario = Readonly<{
  official?: Outcome;
  officialMillis?: number;
  /** The official route is only answered once this is over. */
  officialSilence?: Promise<void>;
  web?: Outcome | "PAUSED" | "OFF";
  /** What the web page says to ways by road, where that is something else. */
  road?: Outcome;
  webMillis?: number;
  transitous?: Outcome;
  /** Transitous only answers once this is over. */
  transitousSilence?: Promise<void>;
  estimatesMatrix?: boolean;
  /** Where Google has a ride to although it has none all the way; nothing is near a station without it. */
  station?: Coordinate;
}>;

const route = (distanceMeters: number): NormalizedRoute => ({ distanceMeters, durationSeconds: 60, legs: [] });
const drive = (distanceMeters: number): NormalizedRoute =>
  ({ ...route(distanceMeters), encodedPolyline: encodePolyline([STATION, JAPAN[1] ?? STATION]) });
const NOW = new Date("2026-12-28T00:00:00Z");
/** Eleven kilometres from the end of the trip. */
const STATION: Coordinate = { latitude: 15.1, longitude: 45 };
const rideTo = (station: Coordinate): NormalizedRoute => ({
  ...route(4),
  legs: [{
    ...route(4),
    steps: [{
      travelMode: "TRANSIT",
      distanceMeters: 4,
      durationSeconds: 60,
      encodedPolyline: encodePolyline([JAPAN[0] ?? station, station]),
      transit: { departureTime: "2026-12-28T00:10:00Z", arrivalTime: "2026-12-28T00:30:00Z" },
    }],
  }],
});
const OFFICIAL_METERS = 1;
const WEB_METERS = 2;
const TRANSITOUS_METERS = 3;

function answerOf<T>(outcome: Outcome, value: T): T {
  if (outcome !== "ANSWER") throw new ApiError(outcome);
  return value;
}

function routingFor(scenario: Scenario) {
  let millis = 0;
  const asked: string[] = [];
  const calls: SourceCall[] = [];
  const events: StandInEvent[] = [];
  const official = (name: string) => ({
    matrix: async (_request: MatrixRequest) => {
      asked.push(`${name} matrix`);
      return answerOf(scenario.official ?? "ANSWER", { elements: [] });
    },
    route: async (request: RouteRequest) => {
      asked.push(`${name} ${request.mode}`);
      millis += scenario.officialMillis ?? 100;
      await scenario.officialSilence;
      const isAllTheWay = request.locations[0] === JAPAN[0];
      const answer = scenario.station === undefined ? route(OFFICIAL_METERS) : drive(OFFICIAL_METERS);
      return answerOf(scenario.official ?? "ANSWER", isAllTheWay ? { ...answer, durationSeconds: 3_000 } : answer);
    },
  });
  const ledger = {
    reserve: () => ({ monthlyUsed: 1, monthlyRemaining: 1 }),
    health: () => ({ healthy: true, billingEnabled: true }),
    reserveAmap: () => undefined,
    amapHealth: () => ({ healthy: true, configured: true, billingEnabled: true }),
    close: () => undefined,
  };
  const askWeb = (mode: string) => async (request: RouteRequest, call: SourceCall) => {
    asked.push(`web ${mode}`);
    calls.push(call);
    millis += scenario.webMillis ?? 100;
    if (scenario.station !== undefined && request.locations[1] === scenario.station) return rideTo(scenario.station);
    if (mode === "road" && scenario.road !== undefined) {
      return answerOf(scenario.road, { ...drive(WEB_METERS), ...(request.locations[0] === JAPAN[0] ? { durationSeconds: 3_000 } : {}) });
    }
    return answerOf(scenario.web === "PAUSED" || scenario.web === "OFF" ? "ANSWER" : scenario.web ?? "ANSWER", route(WEB_METERS));
  };
  const routing = new V3RoutingService({
    v2: new V2RoutingService({
      regions: syntheticRegionClassifier(),
      google: official("google"),
      amap: { ...official("amap"), usageForMatrix: () => [], usageForRoute: () => [] },
      googleQuota: ledger,
      upstreamQuota: ledger,
    }),
    transitous: {
      route: async () => {
        asked.push("transitous");
        await scenario.transitousSilence;
        return answerOf(scenario.transitous ?? "ANSWER", route(TRANSITOUS_METERS));
      },
    },
    ...(scenario.web === "OFF" ? {} : {
      googleWeb: {
        available: scenario.web !== "PAUSED",
        road: askWeb("road"),
        japanTransit: askWeb("transit"),
      },
    }),
    ...(scenario.estimatesMatrix === undefined ? {} : { estimatesMatrix: scenario.estimatesMatrix }),
    onStandIn: (event) => events.push(event),
    // Places without a station of their own are what a taxi is for; the others are at one.
    stationsAround: (place, farthestMeters) => {
      if (scenario.station === undefined) return [place];
      const isAtHand = farthestMeters < 5_000;
      if (isAtHand) return place === JAPAN[1] ? [] : [place];
      return [scenario.station];
    },
    now: () => NOW,
    clock: () => millis,
  });
  return { routing, asked, calls, events, ledger, google: official("google") };
}

/** Lets everything that waits for no timer run its course. */
const settle = (): Promise<void> => new Promise((resolve) => setImmediate(resolve));

const hasCode = (code: string) => (error: unknown) => error instanceof ApiError && error.code === code;

test("while the official interface answers, the web page is never asked", async () => {
  const { routing, asked, events } = routingFor({});
  const answer = await routing.route({ mode: "WALK", locations: JAPAN });
  assert.equal(answer.distanceMeters, OFFICIAL_METERS);
  assert.deepEqual(asked, ["google WALK"]);
  assert.deepEqual(events, []);
});

test("the web page stands in for a used-up quota and for an outage, as Google", async () => {
  for (const official of ["QUOTA_EXHAUSTED", "RATE_LIMITED", "UPSTREAM_UNAVAILABLE"] as const) {
    for (const mode of ["WALK", "BICYCLE", "DRIVE"] as const) {
      for (const locations of [JAPAN, OTHER]) {
        const { routing, asked, calls, events } = routingFor({ official });
        const answer = await routing.route({ mode, locations }, { caller: { device: "opaque" } });
        assert.deepEqual(answer, {
          ...route(WEB_METERS),
          provider: "GOOGLE",
          coordinateSystem: "WGS84",
          regionDataVersion: "synthetic-v1",
        });
        assert.deepEqual(asked, [`google ${mode}`, "web road"]);
        assert.deepEqual(calls, [{ timeoutMillis: 4_000, device: "opaque" }]);
        assert.deepEqual(events, ["web_road_used"]);
      }
    }
  }
});

test("answers and stops of the official interface are left as they are", async () => {
  for (const official of ["NO_ROUTE", "INVALID_ARGUMENT", "BACKEND_UNAVAILABLE"] as const) {
    const { routing, asked } = routingFor({ official });
    await assert.rejects(routing.route({ mode: "WALK", locations: JAPAN }), hasCode(official));
    assert.deepEqual(asked, ["google WALK"]);
  }
});

test("when the web page cannot help either, the first error is the one reported", async () => {
  for (const web of ["UPSTREAM_UNAVAILABLE", "NO_ROUTE", "PAUSED", "OFF"] as const) {
    const { routing, events } = routingFor({ official: "QUOTA_EXHAUSTED", web });
    await assert.rejects(routing.route({ mode: "WALK", locations: JAPAN }), hasCode("QUOTA_EXHAUSTED"));
    assert.deepEqual(events, []);
  }
});

test("AMap's area and transit outside Japan have no web page to stand in", async () => {
  const requests: RouteRequest[] = [
    { mode: "WALK", locations: CHINA },
    { mode: "TRANSIT", locations: CHINA },
    { mode: "TRANSIT", locations: OTHER },
  ];
  for (const request of requests) {
    const { routing, asked } = routingFor({ official: "QUOTA_EXHAUSTED" });
    await assert.rejects(routing.route(request, { googleTransit: true }), hasCode("QUOTA_EXHAUSTED"));
    assert.equal(asked.some((source) => source.startsWith("web")), false);
  }
});

test("the web page only gets the time that the app still waits", async () => {
  const late = routingFor({ official: "UPSTREAM_UNAVAILABLE", officialMillis: 6_000 });
  await late.routing.route({ mode: "WALK", locations: JAPAN });
  assert.deepEqual(late.calls, [{ timeoutMillis: 3_000 }]);
  const tooLate = routingFor({ official: "UPSTREAM_UNAVAILABLE", officialMillis: 7_501 });
  await assert.rejects(tooLate.routing.route({ mode: "WALK", locations: JAPAN }), hasCode("UPSTREAM_UNAVAILABLE"));
  assert.deepEqual(tooLate.calls, []);
});

test("an official interface that stays silent does not use up the time of the web page", async (t) => {
  t.mock.timers.enable({ apis: ["setTimeout"] });
  for (const web of ["ANSWER", "UPSTREAM_UNAVAILABLE"] as const) {
    const silence = Promise.withResolvers<void>();
    const { routing, asked } = routingFor({ web, officialSilence: silence.promise });
    const answer = routing.route({ mode: "WALK", locations: JAPAN });
    await settle();
    t.mock.timers.tick(4_499);
    await settle();
    assert.deepEqual(asked, ["google WALK"]);
    t.mock.timers.tick(1);
    await settle();
    assert.deepEqual(asked, ["google WALK", "web road"]);
    silence.resolve();
    assert.equal((await answer).distanceMeters, web === "ANSWER" ? WEB_METERS : OFFICIAL_METERS);
  }
});

test("Japanese transit comes from Google only for apps that can take it", async () => {
  const request: RouteRequest = { mode: "TRANSIT", locations: JAPAN };
  const oldApp = routingFor({});
  assert.equal((await oldApp.routing.route(request)).provider, "TRANSITOUS");
  assert.deepEqual(oldApp.asked, ["transitous"]);

  const newApp = routingFor({});
  const answer = await newApp.routing.route(request, { googleTransit: true, caller: { device: "opaque" } });
  assert.equal(answer.provider, "GOOGLE");
  assert.equal(answer.attribution, undefined);
  assert.equal(answer.distanceMeters, WEB_METERS);
  assert.deepEqual(newApp.asked, ["web transit"]);
  assert.deepEqual(newApp.calls, [{ timeoutMillis: 2_500, device: "opaque" }]);
  assert.deepEqual(newApp.events, ["web_transit_used"]);
});

test("Transitous takes over whenever Google has no ride, and says so", async () => {
  for (const web of ["NO_ROUTE", "UPSTREAM_UNAVAILABLE", "QUOTA_EXHAUSTED", "PAUSED", "OFF"] as const) {
    const { routing, asked, events } = routingFor({ web });
    const answer = await routing.route({ mode: "TRANSIT", locations: JAPAN }, { googleTransit: true });
    assert.equal(answer.provider, "TRANSITOUS");
    assert.match(answer.attribution ?? "", /Transitous/);
    assert.equal(asked.at(-1), "transitous");
    assert.deepEqual(events, []);
  }
});

test("where neither source has a ride, a taxi goes on from the station", async () => {
  const { routing, asked, events, calls } = routingFor({ web: "NO_ROUTE", transitous: "NO_ROUTE", station: STATION });
  const answer = await routing.route(
    { mode: "TRANSIT", locations: JAPAN },
    { googleTransit: true, walkFallback: true, caller: { device: "opaque" } },
  );
  assert.equal(answer.provider, "GOOGLE");
  assert.equal(answer.servedMode, undefined);
  assert.deepEqual(answer.legs[0]?.steps.map((step) => step.travelMode), ["TRANSIT", "DRIVE"]);
  assert.deepEqual(events, ["taxi_used"]);
  assert.equal(asked.includes("google WALK"), false);
  assert.ok(calls.every((call) => call.device === "opaque" && call.timeoutMillis <= 2_500));
});

test("a ride that Transitous knows of is taken rather than a taxi", async () => {
  const { routing, events } = routingFor({ web: "NO_ROUTE", station: STATION });
  const answer = await routing.route({ mode: "TRANSIT", locations: JAPAN }, { googleTransit: true });
  assert.equal(answer.provider, "TRANSITOUS");
  assert.deepEqual(events, []);
});

test("a trip with a taxi waits for the ride that Transitous may still know of, but not for ever", async () => {
  const late = routingFor({ web: "NO_ROUTE", station: STATION, transitousSilence: new Promise((resolve) => setTimeout(resolve, 60)) });
  const ride = await late.routing.route({ mode: "TRANSIT", locations: JAPAN }, { googleTransit: true });
  assert.equal(ride.provider, "TRANSITOUS");
  assert.deepEqual(late.events, []);
  // Every question takes so long here that there is no time left to wait once the taxi is found.
  const never = routingFor({ web: "NO_ROUTE", station: STATION, webMillis: 2_700, officialMillis: 1_500, transitousSilence: new Promise(() => undefined) });
  const taxi = await never.routing.route({ mode: "TRANSIT", locations: JAPAN }, { googleTransit: true });
  assert.equal(taxi.provider, "GOOGLE");
  assert.deepEqual(never.events, ["taxi_used"]);
});

test("a taxi is only looked for where Google said that it has no ride, and for apps that take its answers", async () => {
  for (const [web, googleTransit] of [["UPSTREAM_UNAVAILABLE", true], ["PAUSED", true], ["NO_ROUTE", false]] as const) {
    const { routing, events } = routingFor({ web, transitous: "NO_ROUTE", station: STATION });
    await assert.rejects(routing.route({ mode: "TRANSIT", locations: JAPAN }, { googleTransit }), hasCode("NO_ROUTE"));
    assert.deepEqual(events, []);
  }
});

test("without a trip by taxi, what Transitous says is what counts", async () => {
  for (const transitous of ["NO_ROUTE", "UPSTREAM_UNAVAILABLE"] as const) {
    const { routing } = routingFor({ web: "NO_ROUTE", transitous });
    await assert.rejects(routing.route({ mode: "TRANSIT", locations: JAPAN }, { googleTransit: true }), hasCode(transitous));
  }
});

test("with the official quota used up, the way of the taxi comes from the web page", async () => {
  const { routing, asked, events } = routingFor({
    official: "QUOTA_EXHAUSTED", web: "NO_ROUTE", transitous: "NO_ROUTE", station: STATION, road: "ANSWER",
  });
  const answer = await routing.route({ mode: "TRANSIT", locations: JAPAN }, { googleTransit: true });
  assert.deepEqual(answer.legs[0]?.steps.map((step) => step.travelMode), ["TRANSIT", "DRIVE"]);
  assert.ok(asked.includes("web road"));
  assert.deepEqual(events, ["web_road_used", "web_road_used", "taxi_used"]);
});

test("wishes about walking, transfers or vehicles go to Transitous, which knows them", async () => {
  const wishes = [
    { transitRoutingPreference: "LESS_WALKING" as const },
    { transitTravelModes: ["BUS" as const] },
  ];
  for (const wish of wishes) {
    const { routing, asked } = routingFor({});
    await routing.route({ mode: "TRANSIT", locations: JAPAN, ...wish }, { googleTransit: true });
    assert.deepEqual(asked, ["transitous"]);
  }
});

test("with no ride anywhere, the walk instead may come from the web page as well", async () => {
  const { routing, asked, calls, events } = routingFor({
    official: "QUOTA_EXHAUSTED",
    transitous: "NO_ROUTE",
    webMillis: 1_000,
  });
  const web = await routing.route({ mode: "TRANSIT", locations: JAPAN }, { googleTransit: true });
  assert.equal(web.provider, "GOOGLE");
  const { routing: noRides, asked: order } = routingFor({ web: "NO_ROUTE", transitous: "NO_ROUTE" });
  const walk = await noRides.route(
    { mode: "TRANSIT", locations: JAPAN },
    { googleTransit: true, walkFallback: true },
  );
  assert.equal(walk.servedMode, "WALK");
  assert.deepEqual(order, ["web transit", "transitous", "google WALK"]);
  const walked = await routing.route({ mode: "TRANSIT", locations: JAPAN }, { walkFallback: true });
  assert.equal(walked.servedMode, "WALK");
  assert.equal(walked.distanceMeters, WEB_METERS);
  assert.deepEqual(asked, ["web transit", "transitous", "google WALK", "web road"]);
  assert.equal(calls.length, 2);
  assert.deepEqual(events, ["web_transit_used", "web_road_used"]);
});

test("a matrix that cannot be measured is estimated as a whole when that is switched on", async () => {
  for (const [coordinates, provider] of [[JAPAN, "GOOGLE"], [CHINA, "AMAP"]] as const) {
    const { routing, events } = routingFor({ official: "QUOTA_EXHAUSTED", estimatesMatrix: true });
    const paces = { WALK: 1.25, BICYCLE: 4.2, DRIVE: 7 } as const;
    for (const mode of ["WALK", "BICYCLE", "DRIVE"] as const) {
      const request: MatrixRequest = { mode, coordinates: [...coordinates], objective: "FASTEST", firstIsOriginOnly: true };
      const answer = await routing.matrix(request);
      assert.equal(answer.provider, provider);
      assert.equal(answer.coordinateSystem, "WGS84");
      assert.deepEqual(
        answer.elements.map((element) => [element.originIndex, element.destinationIndex, element.status]),
        [[0, 0, "OK"], [0, 1, "OK"], [1, 0, "OK"], [1, 1, "OK"]],
      );
      const [same, there, back] = answer.elements;
      assert.equal(same?.distanceMeters, 0);
      assert.deepEqual([there?.distanceMeters, there?.durationSeconds], [back?.distanceMeters, back?.durationSeconds]);
      const meters = there?.distanceMeters ?? 0;
      assert.ok(meters > 15_000 * 1.3 && meters < 16_000 * 1.3, String(meters));
      assert.ok(Math.abs(meters / (there?.durationSeconds ?? 0) - paces[mode]) < 0.01);
    }
    assert.deepEqual(events, ["matrix_estimated", "matrix_estimated", "matrix_estimated"]);
  }
});

test("without the switch, or for errors that are answers, a matrix fails as before", async () => {
  const request: MatrixRequest = { mode: "WALK", coordinates: JAPAN, objective: "FASTEST" };
  const off = routingFor({ official: "QUOTA_EXHAUSTED" });
  await assert.rejects(off.routing.matrix(request), hasCode("QUOTA_EXHAUSTED"));
  for (const official of ["NO_ROUTE", "INVALID_ARGUMENT", "BACKEND_UNAVAILABLE"] as const) {
    const on = routingFor({ official, estimatesMatrix: true });
    await assert.rejects(on.routing.matrix(request), hasCode(official));
    assert.deepEqual(on.events, []);
  }
});

test("over HTTP, a header says that the app takes Japanese transit from Google", async () => {
  const { routing, ledger, google } = routingFor({});
  const app = buildApp({
    auth: { verify: async () => "anonymous-uid" },
    routes: google,
    quota: ledger,
    rateLimiter: new TokenBucketLimiter({ ipCapacity: 100, ipRefillPerSecond: 100, ipHmacKey: new Uint8Array(32) }),
    logger: { write: () => undefined },
    allowInsecureForTests: true,
    v3: { routing, minimumAppVersion: "0.4.0", googleAvailable: true, amapAvailable: true },
  });
  try {
    const providers: string[] = [];
    for (const header of [undefined, "0", "true", "1"]) {
      const response = await app.inject({
        method: "POST",
        url: "/v3/route",
        payload: { mode: "TRANSIT", locations: JAPAN },
        headers: {
          authorization: "Bearer valid-token",
          "x-anitabi-app-version": "0.5.2",
          "x-anitabi-region-data-version": "synthetic-v1",
          ...(header === undefined ? {} : { "x-anitabi-google-transit": header }),
        },
      });
      assert.equal(response.statusCode, 200);
      providers.push(response.json().provider);
    }
    assert.deepEqual(providers, ["TRANSITOUS", "TRANSITOUS", "TRANSITOUS", "GOOGLE"]);
  } finally {
    await app.close();
  }
});
