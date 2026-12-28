import assert from "node:assert/strict";
import { createHash } from "node:crypto";
import { readFileSync } from "node:fs";
import test from "node:test";
import type { RouteRequest } from "../src/contract.js";
import { ApiError } from "../src/errors.js";
import { decodePolyline } from "../src/geo/polyline.js";
import { BAIDU_WEB_LIMITS, BaiduWebClient, type BaiduTransitRequest } from "../src/web/baidu.js";
import { SourceGuard, type SourceLimits } from "../src/web/source-guard.js";

const ORIGIN = { latitude: 39.9055, longitude: 116.3912 };
const DESTINATION = { latitude: 39.9040, longitude: 116.4273 };
const CALL = { timeoutMillis: 4_000 };
const LINE_1_UID = "3e210d94b51b7a184107c1b7";
const LINE_2_UID = "9dc3b3dab4becfaea2a934b7";
const hasCode = (code: string) => (error: unknown) => error instanceof ApiError && error.code === code;

const fixture = (name: string): any =>
  JSON.parse(readFileSync(new URL(`./fixtures/baidu-web/${name}.json`, import.meta.url), "utf8"));

const jsonAnswer = (value: unknown, status = 200): Response =>
  new Response(typeof value === "string" ? value : JSON.stringify(value), {
    status,
    headers: { "content-type": "text/javascript;charset=UTF-8" },
  });

type FetchCall = Readonly<{ url: URL; init: RequestInit | undefined; at: number }>;

function createClient(
  respond: (url: URL, call: number) => Response | Promise<Response>,
  options: Readonly<{ limits?: SourceLimits }> = {},
) {
  let millis = 0;
  const calls: FetchCall[] = [];
  const troubles: string[] = [];
  const guard = new SourceGuard({
    limits: options.limits ?? { ...BAIDU_WEB_LIMITS, startsPerSecond: 1_000 },
    clock: () => millis,
    now: () => new Date("2026-12-28T00:00:00Z"),
    sleep: async (wait) => {
      millis += wait;
    },
    onTrouble: (trouble) => troubles.push(trouble),
  });
  const client = new BaiduWebClient({
    guard,
    now: () => new Date("2026-12-28T02:00:00Z"),
    fetch: async (input, init) => {
      const url = new URL(String(input));
      calls.push({ url, init, at: millis });
      return respond(url, calls.length);
    },
  });
  return { client, guard, calls, troubles };
}

const transitFixture = fixture("transit");
const bslLine1 = fixture("bsl-line1");
const bslLine2 = fixture("bsl-line2");
const blgFixture = fixture("blg");

function byTransitUrl(url: URL, bt = transitFixture, blg = blgFixture): Response {
  const qt = url.searchParams.get("qt");
  if (qt === "bt") return jsonAnswer(bt);
  if (qt === "blg") return jsonAnswer(blg);
  if (qt === "bsl") {
    const uid = url.searchParams.get("uid");
    return jsonAnswer(uid === LINE_1_UID ? bslLine1 : uid === LINE_2_UID ? bslLine2 : bslLine1);
  }
  throw new Error(`unexpected qt ${qt ?? "missing"}`);
}

const request = (extra: Partial<BaiduTransitRequest> = {}): BaiduTransitRequest => ({
  mode: "TRANSIT",
  locations: [ORIGIN, DESTINATION],
  departureTime: "2026-12-28T02:00:00Z",
  ...extra,
});

test("the city bus request carries the page fields, a Beijing departure and signed line lookups", async () => {
  const { client, calls } = createClient((url) => byTransitUrl(url));
  await client.transit(request(), CALL);
  assert.deepEqual(calls.map((call) => call.url.searchParams.get("qt")), ["bt", "bsl", "bsl"]);
  const bt = calls[0]!;
  assert.equal(bt.url.origin, "https://map.baidu.com");
  assert.equal(bt.url.searchParams.get("version"), "5");
  assert.equal(bt.url.searchParams.get("exptype"), "dep");
  assert.equal(bt.url.searchParams.get("exptime"), "2026-12-28T10:00:00");
  assert.equal(bt.url.searchParams.get("rn"), "5");
  assert.equal(bt.url.searchParams.get("pn"), "0");
  assert.equal(bt.url.searchParams.get("da_src"), "pcmappg.searchBox.button");
  assert.equal(bt.url.searchParams.get("tn"), "B_NORMAL_MAP");
  assert.equal(bt.url.searchParams.get("ie"), "utf-8");
  assert.equal(bt.url.searchParams.get("seckey"), "-1,-1");
  assert.match(bt.url.searchParams.get("sn") ?? "", /^1\$\$\$\$\d+,\d+\$\$起点\$\$0\$\$\$\$$/);
  assert.match(bt.url.searchParams.get("en") ?? "", /^1\$\$\$\$\d+,\d+\$\$终点\$\$0\$\$\$\$$/);
  assert.ok(/^\(\d+,\d+;\d+,\d+\)$/.test(bt.url.searchParams.get("b") ?? ""));
  for (const call of calls) {
    assert.equal(call.url.hostname, "map.baidu.com");
    assert.equal(call.init?.redirect, "manual");
    assert.equal(call.init?.credentials, "omit");
  }
  for (const call of calls.slice(1)) {
    const uid = call.url.searchParams.get("uid");
    const expected = createHash("md5").update(`qt=bsl&uid=${uid}`, "utf8").digest("hex");
    assert.equal(call.url.searchParams.get("gsign"), expected);
    assert.equal(call.url.searchParams.has("suid"), false);
    assert.equal(call.url.searchParams.has("euid"), false);
  }
});

test("a city transit plan keeps real ride and walk polylines, bsl stops and reconciled times", async () => {
  const { client } = createClient((url) => byTransitUrl(url));
  const route = await client.transit(request(), CALL);
  assert.equal(route.distanceMeters, 7_108);
  assert.equal(route.durationSeconds, 3_480);
  assert.equal(route.legs.length, 1);
  const steps = route.legs[0]!.steps;
  assert.deepEqual(steps.map((step) => step.travelMode), ["WALK", "TRANSIT", "WALK", "TRANSIT", "WALK"]);
  assert.deepEqual(steps.map((step) => step.distanceMeters), [2_331, 2_874, 231, 1_064, 608]);
  assert.deepEqual(steps.map((step) => step.durationSeconds), [1_992, 360, 193, 120, 515]);
  assert.equal(steps.reduce((total, step) => total + step.distanceMeters, 0), route.distanceMeters);
  assert.equal(steps.reduce((total, step) => total + step.durationSeconds, 0), 3_180);
  assert.equal(route.durationSeconds - steps.reduce((total, step) => total + step.durationSeconds, 0), 300);
  assert.ok(steps.every((step) => decodePolyline(step.encodedPolyline ?? "").length >= 2));
  assert.ok(decodePolyline(route.encodedPolyline ?? "").length > 100);

  const firstRide = steps[1]!.transit!;
  assert.deepEqual(
    {
      departureStop: firstRide.departureStop,
      arrivalStop: firstRide.arrivalStop,
      lineName: firstRide.lineName,
      lineColor: firstRide.lineColor,
      vehicleType: firstRide.vehicleType,
      stopCount: firstRide.stopCount,
      headsign: firstRide.headsign,
      firstDeparture: firstRide.firstDeparture,
      lastDeparture: firstRide.lastDeparture,
    },
    {
      departureStop: "天安门东",
      arrivalStop: "建国门",
      lineName: "地铁1号线八通线(苹果园-环球度假区)",
      lineColor: "#D3746E",
      vehicleType: "SUBWAY",
      stopCount: 3,
      headsign: "环球度假区",
      // Those of 天安门东; the line itself runs from 05:09 to 22:47 where it begins.
      firstDeparture: "05:21",
      lastDeparture: "00:05",
    },
  );
  assert.deepEqual(firstRide.stops?.map((stop) => stop.name), ["王府井", "东单"]);
  for (const stop of firstRide.stops!) {
    assert.ok(stop.coordinate && Math.abs(stop.coordinate.latitude - 39.905) < 0.03);
    assert.ok(Math.abs(stop.coordinate.longitude - 116.42) < 0.04);
    assert.equal("uid" in stop, false);
  }
  const secondRide = steps[3]!.transit!;
  assert.equal(secondRide.lineName, "地铁2号线内环(积水潭-积水潭)");
  assert.equal(secondRide.departureStop, "建国门");
  assert.equal(secondRide.arrivalStop, "北京站");
  assert.equal(secondRide.stopCount, 1);
  assert.equal(secondRide.stops, undefined);
  assert.equal(firstRide.departureEntrance, "B东北口");
  assert.equal(firstRide.arrivalExit, undefined);
  assert.equal(secondRide.departureEntrance, undefined);
  assert.equal(secondRide.arrivalExit, "C东南口");
});

test("a loop uses the matching arrival after boarding, and skips ambiguous station lists", async () => {
  const departure = transitFixture.content[0].lines[0][0].st_uid;
  const source = bslLine1.content[0].stations;
  const index = source.findIndex((s: { uid: string }) => s.uid === departure);
  assert.ok(index >= 0);
  const calls = source.slice(index, index + 4);
  const lookup = async (stations: unknown[]) => {
    const line = structuredClone(bslLine1);
    line.content[0].stations = stations;
    const { client } = createClient((url) =>
      url.searchParams.get("uid") === LINE_1_UID ? jsonAnswer(line) : byTransitUrl(url));
    return (await client.transit(request(), CALL)).legs[0]?.steps[1]?.transit;
  };
  const trip = await lookup([calls[3], calls[0], { ...calls[1], geo: "bad" }, calls[2], calls[3]]);
  assert.deepEqual(trip?.stops?.[0], { name: "王府井" });
  assert.ok(trip?.stops?.[1]?.coordinate);
  assert.equal(trip?.stops?.[1]?.name, "东单");
  assert.equal("uid" in trip.stops[1], false);
  const ambiguous = await lookup([...calls, ...calls]);
  assert.equal(ambiguous?.stops, undefined);
  assert.equal(ambiguous?.stopCount, 3);
});

test("a transfer walk names the exit of the previous ride and the entrance of the next", async () => {
  const bt = structuredClone(transitFixture);
  const stops = bt.content[0].stops[0];
  stops[0].walk.ename = " 3入口";
  Object.assign(stops[1].walk, { sname: " 2号口出", ename: " <b>A1</b>入口" });
  stops[2].walk.sname = " 5口出";
  const { client, calls } = createClient((url) => byTransitUrl(url, bt));
  const steps = (await client.transit(request(), CALL)).legs[0]!.steps;
  assert.deepEqual(
    steps.flatMap(({ transit }) => transit ? [[transit.departureEntrance, transit.arrivalExit]] : []),
    [["3号口", "2号口"], ["A1口", "5号口"]],
  );
  assert.equal(calls.length, 3);
});

test("unusable gate labels never reject the route or put an entrance on a bus", async () => {
  const bt = structuredClone(transitFixture);
  const stops = bt.content[0].stops[0];
  stops[0].walk.ename = { name: "A口" };
  stops[1].walk.sname = "出口";
  stops[1].walk.ename = "B入口";
  stops[2].walk.sname = "公园路口";
  Object.assign(bt.content[0].lines[0][1], { name: "42路", type: 0 });
  const { client } = createClient((url) => byTransitUrl(url, bt));
  const steps = (await client.transit(request(), CALL)).legs[0]!.steps;
  assert.equal(steps[3]!.transit!.vehicleType, "BUS");
  for (const { transit } of steps) {
    assert.equal(transit?.departureEntrance, undefined);
    assert.equal(transit?.arrivalExit, undefined);
  }
});

test("Baidu vehicle types use the line name without its endpoint pair", async () => {
  const cases: Array<[string, number | undefined, string]> = [
    ["12路(北门(东侧)--南门(地铁站))", 0, "BUS"],
    ["42路(公交总站-城南地铁站)", 0, "BUS"],
    ["28路（火车站—高铁站）", undefined, "BUS"],
    ["12路(东门-轮渡码头)", 0, "BUS"],
    ["地铁接驳专线(东门-西门)", 0, "BUS"],
    ["地铁接驳专线(东门-西门)", 1, "SUBWAY"],
    ["地铁公交接驳线(东门-西门)", undefined, "BUS"],
    ["机场线(东门-有轨电车站)", 1, "SUBWAY"],
    ["地铁2号线(东门-西门)", undefined, "SUBWAY"],
    ["T1（有轨电车）(东门-西门)", 1, "TRAM"],
    ["轻轨1号线(东门-西门)", 1, "LIGHT_RAIL"],
    ["城际铁路(东门-地铁站)", undefined, "TRAIN"],
    ["公交轮渡(东门-火车站)", undefined, "FERRY"],
  ];
  for (const [name, type, vehicleType] of cases) {
    const bt = structuredClone(transitFixture);
    Object.assign(bt.content[0].lines[0][0], { name, type });
    const { client } = createClient((url) =>
      url.searchParams.get("uid") === LINE_1_UID
        ? jsonAnswer({ result: bslLine1.result, content: [] })
        : byTransitUrl(url, bt));
    const route = await client.transit(request(), CALL);
    const ride = route.legs[0]!.steps[1]!.transit!;
    assert.equal(ride.lineName, name);
    assert.equal(ride.vehicleType, vehicleType, name);
  }
});

test("the bsl line name can identify a ride missing its bt name and type", async () => {
  const bt = structuredClone(transitFixture);
  for (const ride of bt.content[0].lines[0].slice(0, 2)) {
    delete ride.name;
    delete ride.type;
  }
  const bus = structuredClone(bslLine2);
  bus.content[0].name = "42路(公交总站-城南地铁站)";
  const { client } = createClient((url) =>
    url.searchParams.get("uid") === LINE_2_UID ? jsonAnswer(bus) : byTransitUrl(url, bt));
  const route = await client.transit(request(), CALL);
  assert.equal(route.legs[0]!.steps[1]!.transit!.vehicleType, "SUBWAY");
  const secondRide = route.legs[0]!.steps[3]!.transit!;
  assert.equal(secondRide.lineName, bus.content[0].name);
  assert.equal(secondRide.vehicleType, "BUS");
});

test("the hours of the line stand in where the ride has none", async () => {
  const value = structuredClone(transitFixture);
  delete value.content[0].lines[0][0].startTime;
  delete value.content[0].lines[0][0].endTime;
  const { client } = createClient((url) => byTransitUrl(url, value));
  const ride = (await client.transit(request(), CALL)).legs[0]!.steps[1]!.transit!;
  assert.deepEqual([ride.firstDeparture, ride.lastDeparture], ["05:09", "22:47"]);
});

test("a place without public transport is NO_ROUTE and never pauses the source", async () => {
  const none = { current_city: {}, result: { type: 14, error: 6 }, content: {} };
  const { client, guard, calls, troubles } = createClient(() => jsonAnswer(none));
  for (let count = 0; count < 5; count += 1) {
    await assert.rejects(client.transit(request(), CALL), hasCode("NO_ROUTE"));
  }
  assert.equal(calls.length, 5);
  assert.equal(guard.available, true);
  assert.deepEqual(troubles, []);

  const other = createClient(() => jsonAnswer({ ...none, result: { type: 14, error: 5 } }));
  await assert.rejects(other.client.transit(request(), CALL), hasCode("UPSTREAM_UNAVAILABLE"));
  assert.deepEqual(other.troubles, ["changed"], "an error of unknown meaning stays a fault");
});

test("bus plans that can no longer be read pause the source, although details still come", async () => {
  const altered = structuredClone(transitFixture);
  altered.content[0].exts[0].time = "3480";
  altered.content = altered.content.slice(0, 1);
  const { client, troubles } = createClient((url) => byTransitUrl(url, altered));
  for (let count = 0; count < 3; count += 1) {
    await assert.rejects(client.transit(request(), CALL), hasCode("UPSTREAM_UNAVAILABLE"));
  }
  assert.equal(client.available, false);
  assert.deepEqual(troubles, ["changed", "changed", "changed", "paused"]);
});

test("missing ride or walk geometry is filled by blg, and a scheme with no real line is dropped", async () => {
  const broken = structuredClone(transitFixture);
  const originalWalkGeo = broken.content[0].stops[0][0].walk.geo;
  broken.content[0].lines[0][0].geo = ".=AAAAAAAAAAAA;|.=AAAAAAAAAAAA;|-;";
  broken.content[0].stops[0][0].walk.geo = ".=AAAAAAAAAAAA;|.=AAAAAAAAAAAA;|-;";
  const blgWithWalk = structuredClone(blgFixture);
  blgWithWalk.content.walk = [{ geo: originalWalkGeo }];
  const filled = createClient((url) => byTransitUrl(url, broken, blgWithWalk));
  const route = await filled.client.transit(request(), CALL);
  assert.equal(route.distanceMeters, 7_108);
  assert.deepEqual(
    filled.calls.map((call) => call.url.searchParams.get("qt")),
    ["bt", "blg", "bsl", "bsl"],
  );
  const blg = filled.calls[1]!;
  assert.equal(blg.url.searchParams.get("blgtp"), "0");
  assert.equal(
    blg.url.searchParams.get("uids"),
    "[940aeb3c98d5a0218a2fb5de,7606e1f69a457d80f7231014,d5ae10f55515957842afe6df,43d9f31213367be6b917e7df]",
  );
  assert.ok(decodePolyline(route.legs[0]!.steps[0]!.encodedPolyline ?? "").length >= 2);

  const dropped = structuredClone(broken);
  dropped.content = [broken.content[0], structuredClone(transitFixture.content[0])];
  const nextPlan = createClient((url) => byTransitUrl(url, dropped, { result: { type: 0, error: 0 }, content: { line: [], walk: [] } }));
  const rescued = await nextPlan.client.transit(request(), CALL);
  assert.equal(rescued.distanceMeters, 7_108);
  assert.equal(nextPlan.calls[0]?.url.searchParams.get("qt"), "bt");
  assert.equal(nextPlan.calls[1]?.url.searchParams.get("qt"), "blg");
  assert.equal(nextPlan.calls[2]?.url.searchParams.get("qt"), "bsl");

  const none = createClient((url) => byTransitUrl(url, broken, { result: { type: 0, error: 0 }, content: { line: [], walk: [] } }));
  await assert.rejects(none.client.transit(request(), CALL), hasCode("UPSTREAM_UNAVAILABLE"));
  assert.deepEqual(none.calls.map((call) => call.url.searchParams.get("qt")), ["bt", "blg"]);
  assert.deepEqual(none.troubles, ["changed"]);
  assert.equal(none.client.available, true);
});

test("transit time, line distance and coordinate faults fail closed instead of being repaired", async () => {
  const cases: Array<[string, (value: any) => void]> = [
    ["impossible total time", (value) => { value.content[0].exts[0].time = 1_000; }],
    ["arrival disagrees with duration", (value) => { value.content[0].exts[0].arrive_time = "2026-12-28T10:00:10"; }],
    ["negative ride time", (value) => { value.content[0].lines[0][0].time = -1; }],
    ["NaN ride distance", (value) => { value.content[0].lines[0][0].distance = Number.NaN; }],
    ["missing ride geometry", (value) => { value.content[0].lines[0][0].geo = ".=AAAAAAAAAAAA;|.=AAAAAAAAAAAA;|-;"; }],
  ];
  for (const [what, alter] of cases) {
    const value = structuredClone(transitFixture);
    alter(value);
    const { client, calls, troubles } = createClient((url) => byTransitUrl(url, value, {
      result: { type: 0, error: 0 },
      content: { line: [], walk: [] },
    }));
    await assert.rejects(client.transit(request(), CALL), hasCode("UPSTREAM_UNAVAILABLE"), what);
    assert.equal(calls.length > 0, true, what);
    assert.equal(troubles.includes("blocked"), false, what);
  }
});

test("a cross-city transit layout is refused without pausing the source, and wishes are refused before fetch", async () => {
  const crossCity = {
    current_city: { code: 289 },
    result: { type: 48, error: 0, total: 1 },
    content: [{ "0": { data: {} }, "1": {}, "2": {} }],
  };
  const cross = createClient(() => jsonAnswer(crossCity));
  await assert.rejects(cross.client.transit(request(), CALL), hasCode("UPSTREAM_UNAVAILABLE"));
  assert.equal(cross.calls.length, 1);
  assert.deepEqual(cross.troubles, []);
  assert.equal(cross.guard.available, true);

  const { client, calls } = createClient((url) => byTransitUrl(url));
  const badRequests: RouteRequest[] = [
    { mode: "TRANSIT", locations: [ORIGIN, DESTINATION], arrivalTime: "2026-12-28T02:00:00Z" },
    { mode: "TRANSIT", locations: [ORIGIN, DESTINATION], transitRoutingPreference: "LESS_WALKING" },
    { mode: "TRANSIT", locations: [ORIGIN, DESTINATION, ORIGIN] },
    { mode: "TRANSIT", locations: [ORIGIN, { latitude: 39, longitude: 181 }] },
  ];
  for (const bad of badRequests) {
    await assert.rejects(client.transit(bad as BaiduTransitRequest, CALL), hasCode("INVALID_ARGUMENT"));
  }
  assert.equal(calls.length, 0);
});

test("every bt, blg and bsl GET counts against the source guard rate and daily quota", async () => {
  const rate = createClient((url) => byTransitUrl(url), {
    limits: { ...BAIDU_WEB_LIMITS, startsPerSecond: 1 },
  });
  const route = await rate.client.transit(request(), CALL);
  assert.equal(route.legs[0]?.steps.length, 5);
  assert.equal(rate.calls.length, 3);
  assert.deepEqual(rate.calls.map((call) => call.at), [0, 1_000, 2_000]);

  const quota = createClient((url) => byTransitUrl(url), {
    limits: { ...BAIDU_WEB_LIMITS, startsPerSecond: 1_000, daily: 3 },
  });
  await quota.client.transit(request(), CALL);
  assert.equal(quota.calls.length, 3);
  await assert.rejects(quota.client.transit(request(), CALL), hasCode("QUOTA_EXHAUSTED"));
  assert.equal(quota.calls.length, 3, "the second transit query's bt GET is refused before fetch");
});
