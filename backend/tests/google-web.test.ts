import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import test from "node:test";
import type { Coordinate, NormalizedRoute, RouteRequest } from "../src/contract.js";
import { ApiError } from "../src/errors.js";
import { haversineMeters, pathMeters } from "../src/geo/distance.js";
import { decodePolyline } from "../src/geo/polyline.js";
import { GoogleWebClient, type WebRoadRequest, type WebTransitRequest } from "../src/web/google.js";
import { googleManeuver } from "../src/web/google-maneuver.js";
import { googleWebJapanTransitUrl, googleWebRoadUrl } from "../src/web/google-request.js";
import { sliceByStarts } from "../src/web/path-slices.js";
import { SourceGuard } from "../src/web/source-guard.js";

// The samples are answers of 2026-12-26 for trips between public landmarks, cut down to what is read.
const TOKYO: Coordinate = { latitude: 35.681236, longitude: 139.767125 };
const PALACE: Coordinate = { latitude: 35.685175, longitude: 139.7528 };
const ASAKUSA: Coordinate = { latitude: 35.714765, longitude: 139.796655 };
const SHIBUYA: Coordinate = { latitude: 35.658034, longitude: 139.701636 };
const HIROSHIMA: Coordinate = { latitude: 34.397667, longitude: 132.475379 };
const MIYAJIMA: Coordinate = { latitude: 34.295972, longitude: 132.319822 };
const KYOTO: Coordinate = { latitude: 34.985849, longitude: 135.758767 };
const KINKAKUJI: Coordinate = { latitude: 35.03937, longitude: 135.729243 };
const SHINJUKU: Coordinate = { latitude: 35.6896, longitude: 139.7006 };
const ASAKUSA_STATION: Coordinate = { latitude: 35.7119, longitude: 139.7983 };
const TEN_IN_JAPAN = "2026-12-27T01:00:00Z";
const CALL = { timeoutMillis: 4_000 };

const sample = (name: string): string =>
  readFileSync(new URL(`./fixtures/google-web/${name}.txt`, import.meta.url), "utf8");

const jsonAnswer = (body: string, status = 200, type = "application/json; charset=UTF-8"): Response =>
  new Response(body, { status, headers: { "content-type": type } });

function clientFor(answer: Response | string | (() => Promise<Response>)) {
  const calls: { url: string; init: RequestInit | undefined }[] = [];
  const faults: string[] = [];
  const guard = new SourceGuard({ onTrouble: (trouble) => faults.push(trouble) });
  const client = new GoogleWebClient({
    guard,
    now: () => new Date(TEN_IN_JAPAN),
    fetch: async (input, init) => {
      calls.push({ url: String(input), init });
      if (typeof answer === "function") return answer();
      return typeof answer === "string" ? jsonAnswer(answer) : answer;
    },
  });
  return { client, calls, faults, guard };
}

const road = (name: string, request: WebRoadRequest): Promise<NormalizedRoute> =>
  clientFor(sample(name)).client.road(request, CALL);

const transit = (name: string, request: WebTransitRequest): Promise<NormalizedRoute> =>
  clientFor(sample(name)).client.japanTransit(request, CALL);

const shapeOf = (encoded: string | undefined): Coordinate[] => decodePolyline(encoded ?? "");

const hasCode = (code: string) => (error: unknown) => error instanceof ApiError && error.code === code;

/** Changes one position of a sample, as a new version of the page might. */
function altered(name: string, path: readonly number[], value: unknown): string {
  const text = sample(name);
  const answer = JSON.parse(text.slice(text.indexOf("\n"))) as unknown[];
  const parent = path.slice(0, -1).reduce<unknown[]>((list, index) => list[index] as unknown[], answer);
  parent[path.at(-1) ?? 0] = value;
  return `)]}'\n${JSON.stringify(answer)}`;
}

test("a road request names the places, the mode and the shape, and nothing about the user", async () => {
  const { client, calls } = clientFor(sample("walk"));
  await client.road({ mode: "WALK", locations: [TOKYO, PALACE, ASAKUSA] }, CALL);
  const [call] = calls;
  assert.equal(
    call?.url,
    "https://www.google.com/maps/preview/directions?hl=zh-CN&pb=" +
      "!1m4!3m2!3d35.681236!4d139.767125!6e2" +
      "!1m4!3m2!3d35.685175!4d139.752800!6e2" +
      "!1m4!3m2!3d35.714765!4d139.796655!6e2" +
      "!6m4!14b1!20m2!1e2!2e3",
  );
  assert.deepEqual(call.init?.headers, { accept: "application/json" });
  assert.equal(call.init?.redirect, "manual");
  assert.equal(call.init?.body, undefined);
});

test("each mode has its number, and small coordinates are written out", () => {
  const near = { latitude: 0.0000004, longitude: -0.0000014 };
  assert.match(googleWebRoadUrl("DRIVE", [TOKYO, PALACE]), /!20m2!1e0!2e3$/);
  assert.match(googleWebRoadUrl("BICYCLE", [TOKYO, PALACE]), /!20m2!1e1!2e3$/);
  assert.match(googleWebRoadUrl("WALK", [near, TOKYO]), /!3d0\.000000!4d-0\.000001!6e2/);
});

test("transit times are written as the clock in Japan shows them", () => {
  const time = new Date(TEN_IN_JAPAN);
  const wallClock = Date.parse("2026-12-27T10:00:00Z") / 1_000;
  const departing = googleWebJapanTransitUrl(TOKYO, SHIBUYA, { time, isArrival: false });
  const arriving = googleWebJapanTransitUrl(TOKYO, SHIBUYA, { time, isArrival: true });
  assert.ok(departing.endsWith(`!6m7!14b1!20m2!1e3!2e3!19m2!2e2!3j${wallClock}`));
  assert.ok(arriving.endsWith(`!6m8!14b1!20m2!1e3!2e3!19m3!1e1!2e2!3j${wallClock}`));
});

test("a walk past three places comes back in legs whose steps join up along the whole shape", async () => {
  const route = await road("walk", { mode: "WALK", locations: [TOKYO, PALACE, ASAKUSA] });
  assert.equal(route.distanceMeters, 9_746);
  assert.equal(route.durationSeconds, 8_246);
  assert.deepEqual(route.legs.map((leg) => leg.distanceMeters), [2_388, 7_358]);
  assert.deepEqual(
    route.legs.map((leg) => leg.steps.reduce((total, step) => total + step.distanceMeters, 0)),
    [2_388, 7_358],
  );
  const steps = route.legs.flatMap((leg) => leg.steps);
  assert.ok(steps.every((step) => step.travelMode === "WALK" && (step.instruction ?? "") !== ""));
  const shapes = steps.map((step) => shapeOf(step.encodedPolyline));
  shapes.slice(1).forEach((shape, index) => assert.deepEqual(shape[0], shapes[index]?.at(-1)));
  assert.deepEqual(shapes[0]?.[0], shapeOf(route.encodedPolyline)[0]);
  assert.deepEqual(shapes.at(-1)?.at(-1), shapeOf(route.encodedPolyline).at(-1));
  assert.deepEqual(shapeOf(route.legs[1]?.encodedPolyline)[0], shapeOf(route.legs[0]?.encodedPolyline).at(-1));
  steps.forEach((step, index) => {
    const drawn = pathMeters(shapes[index] ?? []);
    assert.ok(Math.abs(drawn - step.distanceMeters) < 25 + step.distanceMeters * 0.1, `step ${index}`);
  });
});

test("drives and rides carry turns in the words of the official interface", async () => {
  const drive = await road("drive", { mode: "DRIVE", locations: [TOKYO, SHIBUYA] });
  assert.equal(drive.distanceMeters, 8_599);
  assert.equal(drive.durationSeconds, 1_196);
  const turns = drive.legs.flatMap((leg) => leg.steps.map((step) => step.maneuver));
  assert.ok(turns.includes("TURN_LEFT") && turns.includes("TURN_RIGHT"));
  const ride = await road("bicycle", { mode: "BICYCLE", locations: [TOKYO, PALACE] });
  assert.equal(ride.legs.length, 1);
  assert.ok(ride.legs[0]?.steps.every((step) => step.travelMode === "BICYCLE"));
});

test("a turn is only shown where its side is told", () => {
  const cases: [string, string | undefined, string | undefined][] = [
    ["<step maneuver='TURN' meters='5'>向<turn side='LEFT'>左</turn>转</step>", "向左转", "TURN_LEFT"],
    ["<step maneuver='TURN'><turn side='RIGHT' type='SLIGHT'>右</turn></step>", undefined, "TURN_SLIGHT_RIGHT"],
    ["<step maneuver='TURN'><turn side='LEFT' type='SHARP'>左</turn></step>", undefined, "TURN_SHARP_LEFT"],
    ["<step maneuver='TURN'><turn side='LEFT' type='KEEP'>左</turn></step>", undefined, "FORK_LEFT"],
    ["<step maneuver='FORK'><turn side='RIGHT'>右</turn></step>", undefined, "FORK_RIGHT"],
    ["<step maneuver='OFF_RAMP'><turn side='RIGHT'>右</turn></step>", undefined, "RAMP_RIGHT"],
    ["<step maneuver='UTURN'><turn side='LEFT' type='UTURN'>调头</turn></step>", undefined, "UTURN_LEFT"],
    ["<step maneuver='NAME_CHANGE'>继续前行</step>", undefined, "NAME_CHANGE"],
    ["<step maneuver='UTURN'><turn type='UTURN'>调头</turn></step>", "调头", undefined],
    ["<step maneuver='OFF_RAMP'>下出口</step>", "下出口", undefined],
    ["<step maneuver='TURN'><turn side='LEFT' type='NEW'>左</turn></step>", "向左转", undefined],
    ["<step maneuver='SOMETHING_NEW'><turn side='LEFT'>左</turn></step>", "向左转", undefined],
    ["", "稍微向右转，进入県道170号", "TURN_SLIGHT_RIGHT"],
    ["", "稍向左转", "TURN_SLIGHT_LEFT"],
    ["", "继续前行，上靖国通り", "STRAIGHT"],
    ["", "在大手門（交差点）向右转", undefined],
    ["", undefined, undefined],
  ];
  cases.forEach(([markup, instruction, expected]) =>
    assert.equal(googleManeuver(markup, instruction), expected, `${markup} ${instruction}`));
});

test("a trip by train and ferry has its lines, stops, times and walks", async () => {
  const route = await transit("transit-miyajima", {
    mode: "TRANSIT",
    locations: [HIROSHIMA, MIYAJIMA],
    departureTime: TEN_IN_JAPAN,
  });
  assert.equal(route.distanceMeters, 25_094);
  assert.equal(route.durationSeconds, 3_719);
  const steps = route.legs.flatMap((leg) => leg.steps);
  const [train, ferry] = steps.filter((step) => step.travelMode === "TRANSIT");
  assert.deepEqual(train?.transit, {
    departureStop: "广岛",
    arrivalStop: "宫岛口",
    departureEntrance: "South Exit",
    arrivalExit: "出入口",
    departureTime: "2026-12-27T01:15:00Z",
    arrivalTime: "2026-12-27T01:42:00Z",
    departureTimeZone: "Asia/Tokyo",
    arrivalTimeZone: "Asia/Tokyo",
    lineName: "山阳线",
    service: "普通",
    headsign: "大野浦",
    vehicleName: "West Japan Railway Company",
    vehicleType: "RAIL",
    stopCount: 9,
  });
  assert.equal(train.durationSeconds, 1_620);
  assert.equal(ferry?.transit?.vehicleType, "FERRY");
  const boarding = shapeOf(train.encodedPolyline)[0];
  assert.ok(boarding && haversineMeters(boarding, { latitude: 34.3970504, longitude: 132.4757951 }) < 5);
  const before = steps.slice(0, steps.indexOf(train));
  assert.ok(before.every((step) => step.travelMode === "WALK"));
  assert.equal(before.reduce((total, step) => total + step.durationSeconds, 0), 170);
});

test("a subway and a bus with a transfer on foot keep their own kinds", async () => {
  const route = await transit("transit-kyoto", {
    mode: "TRANSIT",
    locations: [KYOTO, KINKAKUJI],
    departureTime: TEN_IN_JAPAN,
  });
  const rides = route.legs.flatMap((leg) => leg.steps).flatMap((step) => step.transit ?? []);
  assert.deepEqual(rides.map((ride) => [ride.vehicleType, ride.lineName]), [
    ["SUBWAY", "乌丸线"],
    ["BUS", "205 City Bus"],
  ]);
});

test("a trip can be asked for by its arrival", async () => {
  const route = await transit("transit-arrive", {
    mode: "TRANSIT",
    locations: [TOKYO, SHIBUYA],
    arrivalTime: TEN_IN_JAPAN,
  });
  const ride = route.legs[0]?.steps.find((step) => step.transit !== undefined)?.transit;
  assert.equal(ride?.arrivalTime, "2026-12-27T00:58:00Z");
});

test("a ride tells its platforms, gates, stops and what is wrong with its line", async () => {
  const route = await transit("transit-disruption", {
    mode: "TRANSIT",
    locations: [SHINJUKU, ASAKUSA_STATION],
    departureTime: "2026-12-26T23:27:00Z",
  });
  const [first, second] = route.legs.flatMap((leg) => leg.steps).flatMap((step) => step.transit ?? []);
  assert.deepEqual(
    [first?.departurePlatform, first?.arrivalPlatform, first?.lineShortName, first?.service],
    ["13", "2", "JB", "各站停车"],
  );
  assert.equal(first?.stops?.length, 9);
  assert.deepEqual(first?.stops?.[1], {
    name: "千驮谷",
    arrivalTime: "2026-12-26T23:35:00Z",
    departureTime: "2026-12-26T23:35:00Z",
    scheduledArrivalTime: "2026-12-26T23:35:00Z",
    scheduledDepartureTime: "2026-12-26T23:35:00Z",
    platform: "2",
  });
  assert.equal(first?.notices, undefined);
  assert.deepEqual([first?.departureEntrance, first?.arrivalExit], ["South Exit", undefined], "the change is inside");
  assert.deepEqual([second?.departureEntrance, second?.arrivalExit], [undefined, "A5"]);
  assert.deepEqual(second?.notices?.map((notice) => notice.title), ["京成线：暂停运营", "京成线：暂停运行"]);
  assert.deepEqual(second?.notices?.map((notice) => notice.affectsRide), [false, false]);
  const [, newest] = second?.notices ?? [];
  assert.equal(newest?.updatedAt, "2026-12-24T19:01:00Z");
  assert.match(newest?.text ?? "", /^线路: 京成线\n受影响的区间: .*\n方向: 上下行线\n原因: 脱轨事故\n/);
});

test("Google line alerts keep display order, warnings and short status without inventing ride impact", async () => {
  const longBulletin = "長文".repeat(760) + "\n終点までの運行を再開しました。";
  const notices = [
    [1, "京成线：暂停运营", "通知", "first bulletin", null, null, [1798027260]],
    [1, "京成线：暂停运行", "暂停运行", "next bulletin", null, null, [1798138860]],
    [null, "Boarding", "A", longBulletin], [null, "Service"], [null, "Platform"], [1, null, "no headline"],
  ];
  const { client } = clientFor(altered("transit-disruption", [0, 1, 0, 1, 0, 1, 3, 0, 9], notices));
  const route = await client.japanTransit({
    mode: "TRANSIT", locations: [SHINJUKU, ASAKUSA_STATION], departureTime: "2026-12-26T23:27:00Z",
  }, CALL);
  const [untouched, ride] = route.legs.flatMap((leg) => leg.steps).flatMap((step) => step.transit ?? []);
  assert.equal(untouched?.notices, undefined);
  assert.deepEqual(ride?.notices?.map((n) => n.title), notices.slice(0, 5).map((n) => n[1]));
  assert.deepEqual(ride?.notices?.slice(0, 2).map((n) => [n.presentation, n.summary, n.text, n.affectsRide]), [
    ["GOOGLE_WARNING", "通知", "first bulletin", false],
    ["GOOGLE_WARNING", "暂停运行", "next bulletin", false],
  ]);
  assert.equal(ride?.notices?.[2]?.presentation, "GOOGLE_INFO");
  assert.equal(ride?.notices?.[2]?.text, longBulletin);
});

test("Google intermediate stops keep valid positions and ignore a bad optional pair", async () => {
  for (const [lat, expected] of [[35.681, { latitude: 35.681, longitude: 139.71 }], [120, undefined]] as const) {
    const location = [0, 1, 0, 1, 0, 1, 1, 0, 6, 14, 1, 4];
    const { client } = clientFor(altered("transit-disruption", location, [null, null, lat, 139.71]));
    const answer = await client.japanTransit(
      { mode: "TRANSIT", locations: [SHINJUKU, ASAKUSA_STATION], departureTime: "2026-12-26T23:27:00Z" },
      CALL,
    );
    const first = answer.legs.flatMap((leg) => leg.steps).find((step) => step.transit !== undefined)?.transit;
    assert.equal(first?.stops?.length, 9);
    assert.equal(first?.stops?.[1]?.name, "千驮谷");
    assert.deepEqual(first?.stops?.[1]?.coordinate, expected);
  }
});

test("a late ride has the time it is expected at and the one of the timetable", async () => {
  const stopOf = [0, 1, 0, 1, 0, 1, 1, 0, 6, 13];
  const text = altered("transit-disruption", [...stopOf, 2], [1_798_329_324, "Asia/Tokyo"]);
  const { client } = clientFor(text);
  const route = await client.japanTransit(
    { mode: "TRANSIT", locations: [SHINJUKU, ASAKUSA_STATION], departureTime: "2026-12-26T23:27:00Z" },
    CALL,
  );
  const ride = route.legs[0]?.steps.find((step) => step.transit !== undefined)?.transit;
  assert.deepEqual(
    [ride?.realtime, ride?.scheduledArrivalTime, ride?.arrivalTime],
    [true, "2026-12-26T23:52:00Z", "2026-12-26T23:55:24Z"],
  );
});

test("later departures come from what else is suggested, and an odd suggestion spoils nothing", async () => {
  const request: WebTransitRequest = { mode: "TRANSIT", locations: [TOKYO, SHIBUYA], arrivalTime: TEN_IN_JAPAN };
  const text = sample("transit-arrive");
  const answer = JSON.parse(text.slice(text.indexOf("\n"))) as [[unknown, unknown[]]];
  const [chosen] = answer[0][1];
  const at = (seconds: number): unknown => {
    const copy = structuredClone(chosen) as unknown[][][][][][];
    const boarding = copy[1]?.[0]?.[1]?.[1]?.[0]?.[6] as unknown as unknown[][];
    (boarding[12] ?? [])[3] = [seconds, "Asia/Tokyo"];
    return copy;
  };
  const leaves = 1_798_331_580;
  answer[0][1] = [chosen, at(leaves + 600), at(leaves - 300), at(leaves + 240), at(leaves + 240), [null, [[[], "odd"]]]];
  const { client, faults } = clientFor(`)]}'\n${JSON.stringify(answer)}`);
  const route = await client.japanTransit(request, CALL);
  const ride = route.legs[0]?.steps.find((step) => step.transit !== undefined)?.transit;
  assert.deepEqual(ride?.laterDepartures, ["2026-12-27T00:37:00Z", "2026-12-27T00:43:00Z"]);
  assert.deepEqual(faults, []);
});

test("where a change is on the same platform, the name left out is read from the stop itself", async () => {
  const rideOf = [0, 1, 0, 1, 0, 1, 1, 0, 6];
  const namesWithout = async (position: number): Promise<unknown[]> => {
    const { client, faults } = clientFor(altered("transit-miyajima", [...rideOf, position], null));
    const route = await client.japanTransit(
      { mode: "TRANSIT", locations: [HIROSHIMA, MIYAJIMA], departureTime: TEN_IN_JAPAN },
      CALL,
    );
    const ride = route.legs[0]?.steps.find((step) => step.transit !== undefined)?.transit;
    return [ride?.departureStop, ride?.arrivalStop, ...faults];
  };
  const names = ["广岛", "宫岛口"];
  assert.deepEqual(await namesWithout(0), names);
  assert.deepEqual(await namesWithout(1), names);
});

test("the train and its kind stand beside the line when they matter", async () => {
  const headerOf = [0, 1, 0, 1, 0, 1, 1, 0, 14];
  const nameWith = async (pieces: unknown): Promise<string | undefined> => {
    const { client } = clientFor(altered("transit-miyajima", headerOf, pieces));
    const route = await client.japanTransit(
      { mode: "TRANSIT", locations: [HIROSHIMA, MIYAJIMA], departureTime: TEN_IN_JAPAN },
      CALL,
    );
    return route.legs[0]?.steps.find((step) => step.transit !== undefined)?.transit?.lineName;
  };
  const line = [5, ["东海道新干线"]];
  assert.equal(await nameWith([[5, null], line, [6, ["希望 23"]], [15, ["希望"]]]), "东海道新干线 希望 23");
  assert.equal(await nameWith([[5, ["舞女"]], [6, ["舞女 5"]], [15, ["特急"]]]), "舞女 5（特急）");
  assert.equal(await nameWith([[5, ["嵯峨野线"]], [15, ["快速"]]]), "嵯峨野线（快速）");
  assert.equal(await nameWith([[5, ["丸之内线"]], [15, ["各站停车"]]]), "丸之内线");
  assert.equal(await nameWith([[15, ["普通"]]]), "普通");
  assert.equal(await nameWith([]), undefined);
});

test("a line brings the colours of its signs, and anything else in their place is no colour", async () => {
  const headerOf = [0, 1, 0, 1, 0, 1, 1, 0, 14];
  const coloursOf = async (pieces: unknown) => {
    const { client } = clientFor(altered("transit-miyajima", headerOf, pieces));
    const route = await client.japanTransit(
      { mode: "TRANSIT", locations: [HIROSHIMA, MIYAJIMA], departureTime: TEN_IN_JAPAN },
      CALL,
    );
    const ride = route.legs[0]?.steps.find((step) => step.transit !== undefined)?.transit;
    return [ride?.lineColor, ride?.lineTextColor];
  };
  const picture = [5, null, [3, "jp2ltr/JC.png"]];
  assert.deepEqual(await coloursOf([picture, [5, ["中央线", 1, "#f25210", "#000000"]]]), ["#f25210", "#000000"]);
  assert.deepEqual(await coloursOf([picture, [5, ["中央线"]]]), [undefined, undefined]);
  assert.deepEqual(await coloursOf([picture, [5, ["中央线", 1, 12, "#000000"]]]), [undefined, undefined]);
  assert.deepEqual(await coloursOf([]), [undefined, undefined]);
});

test("no route is only said where Google understood the places and lists none", async () => {
  const request: WebRoadRequest = { mode: "WALK", locations: [TOKYO, PALACE] };
  await assert.rejects(road("no-route", request), hasCode("NO_ROUTE"));
  const { client, faults } = clientFor(altered("no-route", [0, 0, 1, 0, 0, 2], null));
  await assert.rejects(client.road(request, CALL), hasCode("UPSTREAM_UNAVAILABLE"));
  assert.deepEqual(faults, ["changed"]);
});

test("a trip on foot is not presented as one by train", async () => {
  const { client } = clientFor(altered("transit-arrive", [0, 1, 0, 1, 0, 1, 1, 0, 0], 2));
  await assert.rejects(
    client.japanTransit({ mode: "TRANSIT", locations: [TOKYO, SHIBUYA], arrivalTime: TEN_IN_JAPAN }, CALL),
    hasCode("NO_ROUTE"),
  );
});

test("trains at another time than asked mean that the time was misread", async () => {
  const { client, faults } = clientFor(sample("transit-miyajima"));
  const request: WebTransitRequest = {
    mode: "TRANSIT",
    locations: [HIROSHIMA, MIYAJIMA],
    departureTime: "2026-12-27T10:00:00Z",
  };
  await assert.rejects(client.japanTransit(request, CALL), hasCode("UPSTREAM_UNAVAILABLE"));
  assert.deepEqual(faults, ["changed"]);
});

test("an answer in another layout is refused instead of half read", async () => {
  const request: WebRoadRequest = { mode: "DRIVE", locations: [TOKYO, SHIBUYA] };
  const changes: [string, readonly number[], unknown][] = [
    ["the routes", [0, 1], "routes"],
    ["the envelope", [0], {}],
    ["the length", [0, 1, 0, 0, 2], null],
    ["the time", [0, 1, 0, 0, 3], ["20 min"]],
    ["the legs", [0, 1, 0, 1], []],
    ["the shape", [0, 7, 0], null],
    ["half of the shape", [0, 7, 0, 1], [1]],
    ["the unit of the shape", [0, 7, 0, 0, 1], 9_000_000],
    ["a point off the globe", [0, 7, 0, 0, 0], 1_900_000_000],
    ["a fraction in the shape", [0, 7, 0, 0, 1], 0.5],
    ["the steps", [0, 1, 0, 1, 0, 1], []],
  ];
  for (const [what, path, value] of changes) {
    const { client, faults } = clientFor(altered("drive", path, value));
    await assert.rejects(client.road(request, CALL), hasCode("UPSTREAM_UNAVAILABLE"), what);
    assert.deepEqual(faults, ["changed"], what);
  }
});

test("an alternative that cannot be read does not spoil the route before it", async () => {
  for (const alternative of ["odd", null, [["no length"], [[]]]]) {
    const { client, faults } = clientFor(altered("transit-kyoto", [0, 1, 1], alternative));
    const request: WebTransitRequest = {
      mode: "TRANSIT",
      locations: [KYOTO, KINKAKUJI],
      departureTime: TEN_IN_JAPAN,
    };
    const route = await client.japanTransit(request, CALL);
    assert.ok(route.legs[0]?.steps.some((step) => step.travelMode === "TRANSIT"));
    assert.deepEqual(faults, []);
  }
});

test("a check, a detour or a refusal stops the source at once", async () => {
  const answers: [string, Response][] = [
    ["a page", jsonAnswer("<html>unusual traffic</html>", 200, "text/html")],
    ["a page labelled as JSON", jsonAnswer("<html></html>")],
    ["a redirect", new Response(null, { status: 302, headers: { location: "https://www.google.com/sorry" } })],
    ["forbidden", jsonAnswer("{}", 403)],
    ["too many requests", jsonAnswer("{}", 429)],
  ];
  for (const [what, answer] of answers) {
    const { client, calls, faults } = clientFor(answer);
    const ask = (): Promise<NormalizedRoute> => client.road({ mode: "WALK", locations: [TOKYO, PALACE] }, CALL);
    await assert.rejects(ask(), hasCode("UPSTREAM_UNAVAILABLE"), what);
    assert.equal(client.available, false, what);
    await assert.rejects(ask(), hasCode("UPSTREAM_UNAVAILABLE"), what);
    assert.equal(calls.length, 1, what);
    assert.deepEqual(faults, ["blocked"], what);
  }
});

test("an outage is a failure, not a block, and a refused request is a changed layout", async () => {
  const ask = async (answer: Response | (() => Promise<Response>)): Promise<readonly string[]> => {
    const { client, faults } = clientFor(answer);
    await assert.rejects(
      client.road({ mode: "WALK", locations: [TOKYO, PALACE] }, CALL),
      hasCode("UPSTREAM_UNAVAILABLE"),
    );
    assert.equal(client.available, true);
    return faults;
  };
  assert.deepEqual(await ask(jsonAnswer("{}", 502)), []);
  assert.deepEqual(await ask(async () => { throw new TypeError("fetch failed"); }), []);
  assert.deepEqual(await ask(jsonAnswer(")]}'\n" + " ".repeat(4_194_304))), []);
  assert.deepEqual(await ask(jsonAnswer("{}", 400)), ["changed"]);
  assert.deepEqual(await ask(jsonAnswer(")]}'\n[")), ["changed"]);
});

test("requests that cannot be asked are refused before they count", async () => {
  const { client, calls } = clientFor(sample("walk"));
  const locations = [TOKYO, PALACE, ASAKUSA];
  const badTransit = { mode: "TRANSIT", locations } as Extract<RouteRequest, { mode: "TRANSIT" }>;
  await assert.rejects(client.road({ mode: "WALK", locations: [TOKYO] }, CALL), hasCode("INVALID_ARGUMENT"));
  await assert.rejects(client.japanTransit(badTransit, CALL), hasCode("INVALID_ARGUMENT"));
  assert.equal(calls.length, 0);
});

test("a path that comes back the same way is cut at the pass that fits the length", () => {
  const point = (east: number): Coordinate => ({ latitude: 35, longitude: 139 + east / 1_000 });
  const thereAndBack = [point(0), point(1), point(2), point(3), point(2), point(1)];
  const meters = haversineMeters(point(0), point(1));
  const [out, back] = sliceByStarts(thereAndBack, [
    { start: point(0), distanceMeters: meters * 4 },
    { start: point(2), distanceMeters: meters },
  ]);
  assert.equal(out?.length, 5);
  assert.equal(back?.length, 2);
});

test("a step without a place, or with one far off the path, is cut by length or left empty-handed", () => {
  const point = (east: number): Coordinate => ({ latitude: 35, longitude: 139 + east / 1_000 });
  const path = [point(0), point(1), point(2), point(3)];
  const meters = haversineMeters(point(0), point(1));
  const byLength = sliceByStarts(path, [{ distanceMeters: meters }, { distanceMeters: meters * 2 }]);
  assert.deepEqual(byLength.map((shape) => shape.length), [2, 3]);
  const farOff = sliceByStarts(path, [{}, { start: { latitude: 36, longitude: 139 } }]);
  assert.deepEqual(farOff.map((shape) => shape.length), [1, 4]);
  const besidePath = sliceByStarts(path, [{}, { start: { latitude: 35.0004, longitude: 139.002 } }]);
  assert.deepEqual(besidePath.map((shape) => shape.length), [3, 2]);
  assert.deepEqual(sliceByStarts([], [{}, {}]), [[], []]);
});
