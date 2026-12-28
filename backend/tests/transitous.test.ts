import assert from "node:assert/strict";
import { test } from "node:test";
import type { Coordinate, RouteRequest } from "../src/contract.js";
import { ApiError } from "../src/errors.js";
import { decodePolyline, encodePolyline } from "../src/geo/polyline.js";
import { TransitousClient, TRANSITOUS_PLAN_URL } from "../src/transitous/routes.js";

const USER_AGENT = "TestBackend/1.0 (+https://example.invalid)";
const NOW = new Date("2026-12-15T01:00:00.000Z");

// Synthetic geometry and names only; no real stops, users or journeys.
const ORIGIN = { latitude: 10.001, longitude: 40.001 };
const STOP_A = { latitude: 10.002, longitude: 40.002 };
const STOP_B = { latitude: 10.05, longitude: 40.05 };
const DESTINATION = { latitude: 10.051, longitude: 40.052 };

// Rides measured against their stops joined in order.
const HOP_FROM = { latitude: 10.1, longitude: 40.1 };
const HOP_TO = { latitude: 10.1072, longitude: 40.1 };
const LOOP = [
  HOP_FROM,
  { latitude: 10.08, longitude: 40.1 },
  { latitude: 10.08, longitude: 40.128 },
  { latitude: 10.12, longitude: 40.128 },
  { latitude: 10.12, longitude: 40.1 },
  HOP_TO,
];
const LINE_STOPS = [10.2, 10.209, 10.218, 10.227, 10.236].map((latitude) => ({ latitude, longitude: 40.1 }));
const LINE_DETOUR = [
  { latitude: 10.2, longitude: 40.1 },
  { latitude: 10.2, longitude: 40.135 },
  { latitude: 10.236, longitude: 40.135 },
  { latitude: 10.236, longitude: 40.1 },
];
const HILL_FOOT = { latitude: 10.3, longitude: 40.1 };
const HILL_TOP = { latitude: 10.309, longitude: 40.1 };
const SWITCHBACKS = [
  HILL_FOOT,
  { latitude: 10.303, longitude: 40.108 },
  { latitude: 10.306, longitude: 40.092 },
  HILL_TOP,
];
const CURVE_FROM = { latitude: 10.4, longitude: 40.1 };
const CURVE_TO = { latitude: 10.43, longitude: 40.1 };
const CURVE = [CURVE_FROM, { latitude: 10.415, longitude: 40.115 }, CURVE_TO];

type TransitRequest = Extract<RouteRequest, { mode: "TRANSIT" }>;

test("plan requests carry place, time, arrive-by, mode filters and an identifying User-Agent", async () => {
  const calls: Array<{ url: URL; init: RequestInit | undefined }> = [];
  const client = new TransitousClient({
    userAgent: USER_AGENT,
    now: () => NOW,
    fetch: async (input, init) => {
      calls.push({ url: new URL(String(input)), init });
      return jsonResponse(planPayload([transitItinerary()]));
    },
  });

  await client.route(request());
  await client.route(request({
    arrivalTime: "2026-12-15T03:00:00Z",
    transitTravelModes: ["TRAIN", "BUS"],
  }));

  const [first, second] = calls;
  assert.ok(first !== undefined && second !== undefined);
  assert.equal(`${first.url.origin}${first.url.pathname}`, TRANSITOUS_PLAN_URL);
  assert.equal(first.url.searchParams.get("fromPlace"), "10.001000,40.001000");
  assert.equal(first.url.searchParams.get("toPlace"), "10.051000,40.052000");
  assert.equal(first.url.searchParams.get("time"), "2026-12-15T01:00:00Z");
  assert.equal(first.url.searchParams.has("arriveBy"), false);
  assert.equal(first.url.searchParams.has("transitModes"), false);
  assert.equal(new Headers(first.init?.headers).get("user-agent"), USER_AGENT);
  assert.equal(first.init?.redirect, "error");

  assert.equal(second.url.searchParams.get("time"), "2026-12-15T03:00:00Z");
  assert.equal(second.url.searchParams.get("arriveBy"), "true");
  assert.deepEqual(second.url.searchParams.get("transitModes")?.split(",").sort(), ["BUS", "COACH", "RAIL"]);
});

test("a client time with microseconds and an offset is sent as whole UTC seconds", async () => {
  // Transitous misreads a six-digit fraction and plans for another day.
  const times: Array<string | null> = [];
  const client = new TransitousClient({
    userAgent: USER_AGENT,
    now: () => NOW,
    fetch: async (input) => {
      times.push(new URL(String(input)).searchParams.get("time"));
      return jsonResponse(planPayload([transitItinerary()]));
    },
  });

  await client.route(request({ departureTime: "2026-12-15T10:00:12.123456+09:00" }));
  await client.route(request({ arrivalTime: "2026-12-15T13:00:59.999999+09:00" }));

  assert.deepEqual(times, ["2026-12-15T01:00:12Z", "2026-12-15T04:00:59Z"]);
});

test("an itinerary normalizes to walk and transit steps with WGS-84 precision-5 shapes", async () => {
  const client = fixedClient(planPayload([transitItinerary()]));
  const route = await client.route(request());

  assert.equal(route.durationSeconds, 1_500);
  assert.equal(route.legs.length, 1);
  const steps = route.legs[0]?.steps ?? [];
  assert.deepEqual(steps.map((step) => step.travelMode), ["WALK", "TRANSIT", "WALK"]);
  assert.equal(steps[0]?.instruction, "步行至Synthetic Stop A");
  assert.equal(steps[2]?.instruction, undefined, "the final walk ends at the destination, not a stop");

  const transit = steps[1]?.transit;
  assert.deepEqual(transit, {
    departureStop: "Synthetic Stop A",
    arrivalStop: "Synthetic Stop B",
    departureTime: "2026-12-15T01:05:00Z",
    arrivalTime: "2026-12-15T01:25:00Z",
    departureTimeZone: "Asia/Tokyo",
    arrivalTimeZone: "Asia/Tokyo",
    lineName: "Synthetic Line",
    lineShortName: "SL",
    lineColor: "#0072bc",
    lineTextColor: "#ffffff",
    headsign: "Synthetic Terminus",
    vehicleName: "Synthetic Railway",
    vehicleType: "RAIL",
    stopCount: 3,
    stops: [{ name: "Mid 1", coordinate: STOP_A }, { name: "Mid 2", coordinate: STOP_B }],
  });
  assert.ok((steps[1]?.distanceMeters ?? 0) > 6_000, "a transit leg without distance uses its shape length");

  const shape = decodePolyline(route.encodedPolyline ?? "");
  assert.deepEqual(shape[0], ORIGIN);
  assert.deepEqual(shape.at(-1), DESTINATION);
  assert.deepEqual(decodePolyline(steps[1]?.encodedPolyline ?? ""), [STOP_A, STOP_B]);
});

test("a ride that is followed has its platforms, its delay, the times of its stops and what is wrong", async () => {
  const usual = transitItinerary();
  const legs = usual.legs.map((leg, index) => index !== 1 ? leg : {
    ...leg,
    realTime: true,
    from: { ...(leg["from"] as object), scheduledDeparture: "2026-12-15T01:03:00Z", track: "4", scheduledTrack: "3" },
    to: { ...(leg["to"] as object), scheduledArrival: "2026-12-15T01:24:00Z", scheduledTrack: "1" },
    intermediateStops: [{
      ...place("Mid 1", STOP_A, "TRANSIT"),
      arrival: "2026-12-15T01:10:00Z",
      departure: "2026-12-15T01:11:00Z",
      scheduledArrival: "2026-12-15T01:09:00Z",
      track: "2",
    }, "odd"],
    alerts: [
      { headerText: "Synthetic delay", descriptionText: "First line\r\n\r\n\r\n  second   line " },
      { headerText: "Only a title", descriptionText: "Only a title" },
      { descriptionText: "no title" },
    ],
  });
  const later = transitItinerary({ id: "later", endTime: "2026-12-15T02:00:00Z" });
  const laterLegs = later.legs.map((leg, index) => index !== 1 ? leg : { ...leg, from: { ...(leg["from"] as object), departure: "2026-12-15T01:35:00Z" } });
  const route = await fixedClient(planPayload([{ ...later, legs: laterLegs }, { ...usual, legs }])).route(request());
  const ride = route.legs[0]?.steps[1]?.transit;
  assert.deepEqual(
    [ride?.realtime, ride?.departureTime, ride?.scheduledDepartureTime, ride?.scheduledArrivalTime],
    [true, "2026-12-15T01:05:00Z", "2026-12-15T01:03:00Z", "2026-12-15T01:24:00Z"],
  );
  assert.deepEqual([ride?.departurePlatform, ride?.arrivalPlatform], ["4", "1"]);
  assert.deepEqual(ride?.stops, [{
    name: "Mid 1",
    coordinate: STOP_A,
    arrivalTime: "2026-12-15T01:10:00Z",
    departureTime: "2026-12-15T01:11:00Z",
    scheduledArrivalTime: "2026-12-15T01:09:00Z",
    platform: "2",
  }]);
  assert.deepEqual(ride?.notices, [
    { title: "Synthetic delay", text: "First line\n\nsecond line" },
    { title: "Only a title" },
  ]);
  assert.deepEqual(ride?.laterDepartures, ["2026-12-15T01:35:00Z"]);
});

test("a ride whose shape it could not cover in its time is drawn and measured stop to stop", async () => {
  // Modelled on a two-minute hop between neighbouring stations about 800 m apart that came with a 13.7 km loop.
  const hop = await fixedClient(planPayload([rideItinerary([HOP_FROM, HOP_TO], LOOP, 120)])).route(request());
  const hopRide = hop.legs[0]?.steps[0];
  assert.deepEqual(decodePolyline(hopRide?.encodedPolyline ?? ""), [HOP_FROM, HOP_TO]);
  assert.deepEqual(decodePolyline(hop.encodedPolyline ?? ""), [HOP_FROM, HOP_TO]);
  assert.equal(hopRide?.distanceMeters, 801);
  assert.equal(hop.distanceMeters, 801);

  // Stops in between are joined in their order: 2.9 times as long as they are, at 100 km/h.
  const line = await fixedClient(planPayload([rideItinerary(LINE_STOPS, LINE_DETOUR, 420)])).route(request());
  const lineRide = line.legs[0]?.steps[0];
  assert.deepEqual(decodePolyline(lineRide?.encodedPolyline ?? ""), LINE_STOPS);
  assert.equal(lineRide?.distanceMeters, 4_003);
  assert.equal(lineRide?.transit?.stopCount, 4);
});

test("a long shape the ride can cover in its time, or cannot be checked, is kept", async () => {
  const loop = rideItinerary([HOP_FROM, HOP_TO], LOOP, 120);
  const loopRide = loop.legs[0];
  const curve = rideItinerary([CURVE_FROM, CURVE_TO], CURVE, 240);
  const walk = {
    mode: "WALK",
    duration: 120,
    from: place("START", HOP_FROM, "NORMAL"),
    to: place("Synthetic Stop 0", HOP_TO, "TRANSIT"),
    legGeometry: geometry(LOOP),
  };
  const kept: Array<[SyntheticItinerary, Coordinate[], number]> = [
    // Switchbacks up a hill: 3.7 times as long as its stops, at 22 km/h.
    [rideItinerary([HILL_FOOT, HILL_TOP], SWITCHBACKS, 600), SWITCHBACKS, 3_655],
    // A fast train round a curve: 1.4 times as long as its stops, at 70 km/h.
    [curve, CURVE, 4_679],
    // Loops with nothing to measure them against: a stop without a place, stops in between that are no list.
    [{ ...loop, legs: [{ ...loopRide, to: { name: "Synthetic Stop 1", vertexType: "TRANSIT" } }] }, LOOP, 14_225],
    [{ ...loop, legs: [{ ...loopRide, intermediateStops: "none" }] }, LOOP, 14_225],
    // A walk is never a ride, however fast its shape would be.
    [{ ...curve, legs: [walk, ...curve.legs] }, LOOP, 14_225],
  ];
  for (const [itinerary, shape, meters] of kept) {
    const route = await fixedClient(planPayload([itinerary])).route(request());
    const ride = route.legs[0]?.steps[0];
    assert.deepEqual(decodePolyline(ride?.encodedPolyline ?? ""), shape);
    assert.equal(ride?.distanceMeters, meters);
  }
});

test("walking-only and cancelled itineraries are never returned as transit", async () => {
  const walkOnly = fixedClient(planPayload([walkOnlyItinerary()]));
  await assert.rejects(walkOnly.route(request()), apiError("NO_ROUTE"));

  const cancelled = fixedClient(planPayload([transitItinerary({ cancelled: true })]));
  await assert.rejects(cancelled.route(request()), apiError("NO_ROUTE"));

  const empty = fixedClient(planPayload([]));
  await assert.rejects(empty.route(request()), apiError("NO_ROUTE"));
});

test("a trip with no ride in normal walking range is asked once more with longer walks", async () => {
  const { client, urls } = scriptedClient([planPayload([walkOnlyItinerary()]), planPayload([transitItinerary()])]);
  const route = await client.route(request({ arrivalTime: "2026-12-15T03:00:00Z", transitTravelModes: ["TRAIN"] }));

  assert.equal(route.durationSeconds, durationOf(transitItinerary()));
  assert.equal(urls.length, 2);
  const [first, second] = urls;
  assert.ok(first !== undefined && second !== undefined);
  assert.equal(first.searchParams.has("maxPreTransitTime"), false);
  assert.equal(second.searchParams.get("maxPreTransitTime"), "2400");
  assert.equal(second.searchParams.get("maxPostTransitTime"), "2400");
  second.searchParams.delete("maxPreTransitTime");
  second.searchParams.delete("maxPostTransitTime");
  assert.equal(second.toString(), first.toString(), "time, places and mode filters stay the same");
});

test("a trip that already has a ride is asked only once", async () => {
  const { client, urls } = scriptedClient([planPayload([transitItinerary()])]);
  await client.route(request());
  assert.equal(urls.length, 1);
});

test("places within easy walking distance are not asked again", async () => {
  const { client, urls } = scriptedClient([planPayload([])]);
  await assert.rejects(client.route(request({ locations: [ORIGIN, STOP_A] })), apiError("NO_ROUTE"));
  assert.equal(urls.length, 1);
});

test("the longer-walk query counts toward the daily ceiling and never replaces the first answer with an error", async () => {
  const limited = scriptedClient([planPayload([])], { dailyLimit: 1 });
  await assert.rejects(limited.client.route(request()), apiError("NO_ROUTE"));
  assert.equal(limited.urls.length, 1, "the second query needs a unit of its own");

  const failing = scriptedClient([planPayload([]), new Response("busy", { status: 429 })]);
  await assert.rejects(failing.client.route(request()), apiError("NO_ROUTE"));
  assert.equal(failing.urls.length, 2);

  const broken = scriptedClient([new Response("down", { status: 500 })]);
  await assert.rejects(broken.client.route(request()), apiError("UPSTREAM_UNAVAILABLE"));
  assert.equal(broken.urls.length, 1, "an upstream failure is not a missing route");
});

test("routing preferences choose between fewer transfers, less walking and earliest arrival", async () => {
  const fast = transitItinerary({ id: "fast", transfers: 2, walkSeconds: 600, endTime: "2026-12-15T01:30:00Z" });
  const direct = transitItinerary({ id: "direct", transfers: 0, walkSeconds: 900, endTime: "2026-12-15T01:50:00Z" });
  const easy = transitItinerary({ id: "easy", transfers: 1, walkSeconds: 60, endTime: "2026-12-15T01:40:00Z" });
  const payload = planPayload([direct, easy, fast]);

  const byDefault = await fixedClient(payload).route(request());
  const fewer = await fixedClient(payload).route(request({ transitRoutingPreference: "FEWER_TRANSFERS" }));
  const walking = await fixedClient(payload).route(request({ transitRoutingPreference: "LESS_WALKING" }));

  assert.equal(byDefault.durationSeconds, durationOf(fast));
  assert.equal(fewer.durationSeconds, durationOf(direct));
  assert.equal(walking.durationSeconds, durationOf(easy));
});

test("arrive-by requests prefer the latest departure", async () => {
  const early = transitItinerary({ startTime: "2026-12-15T00:30:00Z", endTime: "2026-12-15T01:20:00Z", walkSeconds: 61 });
  const late = transitItinerary({ startTime: "2026-12-15T00:50:00Z", endTime: "2026-12-15T01:25:00Z", walkSeconds: 62 });
  const route = await fixedClient(planPayload([early, late])).route(request({ arrivalTime: "2026-12-15T01:30:00Z" }));
  assert.equal(route.durationSeconds, durationOf(late));
});

test("upstream failures, oversized bodies and malformed payloads map to safe errors", async () => {
  await assert.rejects(fixedClient(new Response("busy", { status: 429 })).route(request()), apiError("RATE_LIMITED"));
  await assert.rejects(fixedClient(new Response("down", { status: 500 })).route(request()), apiError("UPSTREAM_UNAVAILABLE"));
  await assert.rejects(
    new TransitousClient({ userAgent: USER_AGENT, now: () => NOW, fetch: async () => { throw new TypeError("offline"); } })
      .route(request()),
    apiError("UPSTREAM_UNAVAILABLE"),
  );
  const tiny = new TransitousClient({
    userAgent: USER_AGENT,
    now: () => NOW,
    maxResponseBytes: 64,
    fetch: async () => jsonResponse(planPayload([transitItinerary()])),
  });
  await assert.rejects(tiny.route(request()), apiError("UPSTREAM_UNAVAILABLE"));
  await assert.rejects(fixedClient({ itineraries: "nope" }).route(request()), apiError("UPSTREAM_UNAVAILABLE"));
  const broken = transitItinerary();
  broken.legs[1] = { ...broken.legs[1], legGeometry: { points: "_p~iF~ps|U_", precision: 6 } };
  await assert.rejects(fixedClient(planPayload([broken])).route(request()), apiError("UPSTREAM_UNAVAILABLE"));
});

test("the process-local daily ceiling fails closed and resets on the next UTC day", async () => {
  let now = NOW;
  let fetches = 0;
  const client = new TransitousClient({
    userAgent: USER_AGENT,
    dailyLimit: 2,
    now: () => now,
    fetch: async () => {
      fetches += 1;
      return jsonResponse(planPayload([transitItinerary()]));
    },
  });
  await client.route(request());
  await client.route(request());
  await assert.rejects(client.route(request()), apiError("QUOTA_EXHAUSTED"));
  assert.equal(fetches, 2, "the over-limit request never reaches the upstream");
  now = new Date("2026-12-16T00:00:01.000Z");
  await client.route(request());
  assert.equal(fetches, 3);
});

test("construction requires a descriptive User-Agent", () => {
  assert.throws(() => new TransitousClient({ userAgent: "x" }), /User-Agent/);
  assert.throws(() => new TransitousClient({ userAgent: "bad\nagent value" }), /User-Agent/);
});

function request(overrides: Partial<TransitRequest> = {}): TransitRequest {
  return { mode: "TRANSIT", locations: [ORIGIN, DESTINATION], ...overrides };
}

function fixedClient(payload: unknown): TransitousClient {
  return new TransitousClient({
    userAgent: USER_AGENT,
    now: () => NOW,
    fetch: async () => (payload instanceof Response ? payload : jsonResponse(payload)),
  });
}

/** Answers each query with the next payload and records the URLs asked. */
function scriptedClient(
  payloads: readonly unknown[],
  options: { dailyLimit?: number } = {},
): { client: TransitousClient; urls: URL[] } {
  const urls: URL[] = [];
  const client = new TransitousClient({
    userAgent: USER_AGENT,
    now: () => NOW,
    ...options,
    fetch: async (input) => {
      const payload = payloads[urls.length];
      urls.push(new URL(String(input)));
      assert.ok(payload !== undefined, "unexpected extra query");
      return payload instanceof Response ? payload : jsonResponse(payload);
    },
  });
  return { client, urls };
}

function jsonResponse(payload: unknown): Response {
  return new Response(JSON.stringify(payload), { status: 200, headers: { "content-type": "application/json" } });
}

function apiError(code: string): (error: unknown) => boolean {
  return (error) => error instanceof ApiError && error.code === code;
}

function planPayload(itineraries: unknown[]): Record<string, unknown> {
  return { requestParameters: {}, debugOutput: {}, from: {}, to: {}, direct: [], itineraries };
}

function durationOf(itinerary: { duration: number }): number {
  return itinerary.duration;
}

type SyntheticItinerary = {
  id: string;
  duration: number;
  startTime: string;
  endTime: string;
  transfers: number;
  legs: Record<string, unknown>[];
};

function transitItinerary(options: {
  id?: string;
  transfers?: number;
  walkSeconds?: number;
  startTime?: string;
  endTime?: string;
  cancelled?: boolean;
} = {}): SyntheticItinerary {
  const startTime = options.startTime ?? "2026-12-15T01:00:00Z";
  const endTime = options.endTime ?? "2026-12-15T01:25:00Z";
  const walkSeconds = options.walkSeconds ?? 300;
  return {
    id: options.id ?? "synthetic",
    duration: (Date.parse(endTime) - Date.parse(startTime)) / 1_000,
    startTime,
    endTime,
    transfers: options.transfers ?? 0,
    legs: [
      {
        mode: "WALK",
        duration: walkSeconds,
        distance: 150.5,
        from: place("START", ORIGIN, "NORMAL"),
        to: place("Synthetic Stop A", STOP_A, "TRANSIT"),
        legGeometry: geometry([ORIGIN, STOP_A]),
      },
      {
        mode: "REGIONAL_RAIL",
        duration: 1_200,
        cancelled: options.cancelled ?? false,
        from: { ...place("Synthetic Stop A", STOP_A, "TRANSIT"), departure: "2026-12-15T01:05:00Z" },
        to: { ...place("Synthetic Stop B", STOP_B, "TRANSIT"), arrival: "2026-12-15T01:25:00Z" },
        routeLongName: "Synthetic Line",
        routeShortName: "SL",
        routeColor: "0072BC",
        routeTextColor: "FFFFFF",
        headsign: "Synthetic Terminus",
        agencyName: "Synthetic Railway",
        intermediateStops: [place("Mid 1", STOP_A, "TRANSIT"), place("Mid 2", STOP_B, "TRANSIT")],
        legGeometry: geometry([STOP_A, STOP_B]),
      },
      {
        mode: "WALK",
        duration: 60,
        distance: 120,
        from: place("Synthetic Stop B", STOP_B, "TRANSIT"),
        to: place("END", DESTINATION, "NORMAL"),
        legGeometry: geometry([STOP_B, DESTINATION]),
      },
    ],
  };
}

/** One ride along [stops] in [seconds], with its own [shape]. */
function rideItinerary(stops: readonly Coordinate[], shape: Coordinate[], seconds: number): SyntheticItinerary {
  const places = stops.map((stop, index) => place(`Synthetic Stop ${index}`, stop, "TRANSIT"));
  const startTime = "2026-12-15T01:00:00Z";
  return {
    id: "ride",
    duration: seconds,
    startTime,
    endTime: new Date(Date.parse(startTime) + seconds * 1_000).toISOString(),
    transfers: 0,
    legs: [{
      mode: "REGIONAL_RAIL",
      duration: seconds,
      from: places[0],
      to: places.at(-1),
      intermediateStops: places.slice(1, -1),
      routeShortName: "SL",
      legGeometry: geometry(shape),
    }],
  };
}

function walkOnlyItinerary(): SyntheticItinerary {
  return {
    id: "walk",
    duration: 3_600,
    startTime: "2026-12-15T01:00:00Z",
    endTime: "2026-12-15T02:00:00Z",
    transfers: 0,
    legs: [{
      mode: "WALK",
      duration: 3_600,
      distance: 6_000,
      from: place("START", ORIGIN, "NORMAL"),
      to: place("END", DESTINATION, "NORMAL"),
      legGeometry: geometry([ORIGIN, DESTINATION]),
    }],
  };
}

function place(name: string, coordinate: Coordinate, vertexType: string): Record<string, unknown> {
  return { name, lat: coordinate.latitude, lon: coordinate.longitude, tz: "Asia/Tokyo", vertexType };
}

function geometry(points: Coordinate[]): Record<string, unknown> {
  return { points: encodePolyline(points, 6), precision: 6, length: points.length };
}
