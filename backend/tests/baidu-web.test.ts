import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import test from "node:test";
import type { RouteRequest } from "../src/contract.js";
import { ApiError } from "../src/errors.js";
import { decodePolyline } from "../src/geo/polyline.js";
import { BAIDU_WEB_LIMITS, BaiduWebClient, type BaiduRoadRequest } from "../src/web/baidu.js";
import { requestBaiduText } from "../src/web/baidu-request.js";
import { SourceGuard, type SourceLimits } from "../src/web/source-guard.js";

const ORIGIN = { latitude: 39.9055, longitude: 116.3912 };
const DESTINATION = { latitude: 39.9040, longitude: 116.4273 };
const MIDDLE = { latitude: 39.905, longitude: 116.410 };
const CALL = { timeoutMillis: 4_000 };
const MINUTE = 60_000;
const HOUR = 60 * MINUTE;
const hasCode = (code: string) => (error: unknown) => error instanceof ApiError && error.code === code;

const fixture = (name: string): any =>
  JSON.parse(readFileSync(new URL(`./fixtures/baidu-web/${name}.json`, import.meta.url), "utf8"));

const jsonAnswer = (
  value: unknown,
  status = 200,
  type = "text/javascript;charset=UTF-8",
): Response => new Response(typeof value === "string" ? value : JSON.stringify(value), {
  status,
  headers: { "content-type": type },
});

type FetchCall = Readonly<{ url: URL; init: RequestInit | undefined; at: number }>;

function createClient(
  answer: (url: URL, call: number) => Response | Promise<Response>,
  options: Readonly<{ limits?: SourceLimits; now?: Date }> = {},
) {
  let millis = 0;
  let date = "2026-12-28T00:00:00Z";
  const troubles: string[] = [];
  const calls: FetchCall[] = [];
  const guard = new SourceGuard({
    limits: options.limits ?? { ...BAIDU_WEB_LIMITS, startsPerSecond: 1_000 },
    clock: () => millis,
    now: () => new Date(date),
    sleep: async (wait) => {
      millis += wait;
    },
    onTrouble: (trouble) => troubles.push(trouble),
  });
  const client = new BaiduWebClient({
    guard,
    now: () => options.now ?? new Date("2026-12-28T02:00:00Z"),
    fetch: async (input, init) => {
      const url = new URL(String(input));
      calls.push({ url, init, at: millis });
      return answer(url, calls.length);
    },
  });
  return {
    client,
    guard,
    calls,
    troubles,
    advance: (wait: number) => {
      millis += wait;
    },
    setDate: (value: string) => {
      date = value;
    },
  };
}

const walkFixture = fixture("walk");
const cycleFixture = fixture("cycle");
const driveFixture = fixture("drive");

function byMode(url: URL): Response {
  const qt = url.searchParams.get("qt");
  if (qt === "walk") return jsonAnswer(walkFixture);
  if (qt === "cycle") return jsonAnswer(cycleFixture);
  if (qt === "nav") return jsonAnswer(driveFixture);
  throw new Error(`unexpected qt ${qt ?? "missing"}`);
}

test("road URLs stay on the fixed host with secKey, encoded placeholders and no credentials", async () => {
  const { client, calls } = createClient(byMode);
  await client.road({ mode: "WALK", locations: [ORIGIN, DESTINATION] }, CALL);
  await client.road({ mode: "BICYCLE", locations: [ORIGIN, DESTINATION] }, CALL);
  await client.road({ mode: "DRIVE", locations: [ORIGIN, DESTINATION] }, CALL);
  assert.equal(calls.length, 3);
  const [walk, cycle, drive] = calls;
  for (const call of calls) {
    assert.equal(call.url.origin, "https://map.baidu.com");
    assert.equal(call.url.pathname, "/");
    assert.ok(call.url.searchParams.get("seckey") === "-1,-1");
    assert.equal(call.url.searchParams.get("newmap"), "1");
    assert.equal(call.url.searchParams.get("from"), "webmap");
    assert.ok(call.url.searchParams.get("sn")?.includes("$$起点$$") || call.url.search.includes("%E8%B5%B7%E7%82%B9"));
    assert.ok(call.url.search.includes("seckey=-1,-1"));
    assert.equal(call.init?.method, "GET");
    assert.equal(call.init?.redirect, "manual");
    assert.equal(call.init?.credentials, "omit");
    assert.equal(call.init?.body, undefined);
    assert.deepEqual(call.init?.headers, { accept: "application/json" });
    const raw = JSON.stringify(call.init?.headers);
    assert.equal(/authorization|cookie|ak=/i.test(call.url.href + raw), false);
  }
  assert.equal(walk?.url.searchParams.get("qt"), "walk");
  assert.equal(walk?.url.searchParams.get("version"), "6");
  assert.equal(walk?.url.searchParams.get("spath_type"), "1");
  assert.equal(walk?.url.searchParams.get("run"), "0");
  assert.equal(cycle?.url.searchParams.get("qt"), "cycle");
  assert.equal(cycle?.url.searchParams.get("version"), "6");
  assert.equal(cycle?.url.searchParams.get("vehicle"), "0");
  assert.equal(drive?.url.searchParams.get("qt"), "nav");
  assert.equal(drive?.url.searchParams.get("version"), "4");
  assert.equal(drive?.url.searchParams.get("navtp"), "0");
  assert.equal(drive?.url.searchParams.get("route_traffic"), "1");
  assert.equal(drive?.url.searchParams.get("sn"), "1$$$$12958154,4825670$$起点$$$$$$");
  await assert.rejects(requestBaiduText(fetch, "https://api.map.baidu.com/reverse_geocoding", 1_000), /fixed host/);
});

test("a walk, bicycle and drive normalize with real shapes, clean text and total-consistent steps", async () => {
  const { client } = createClient(byMode);
  const walk = await client.road({ mode: "WALK", locations: [ORIGIN, DESTINATION] }, CALL);
  assert.equal(walk.distanceMeters, 5_076);
  assert.equal(walk.durationSeconds, 4_581);
  assert.equal(walk.legs.length, 1);
  assert.equal(walk.legs[0]?.steps.length, 28);
  assert.ok(walk.legs[0]!.steps.every((step) => step.travelMode === "WALK"));
  assert.deepEqual(
    walk.legs[0]!.steps.slice(0, 4).map((step) => step.maneuver),
    ["TURN_LEFT", "TURN_RIGHT", "TURN_SLIGHT_LEFT", "TURN_SLIGHT_RIGHT"],
  );
  assert.equal(decodePolyline(walk.encodedPolyline ?? "").length, 229);
  assert.deepEqual([...new Set(walk.legs[0]!.steps.map((step) => step.travelMode))], ["WALK"]);
  assert.equal(
    walk.legs[0]!.steps.reduce((total, step) => total + step.distanceMeters, 0),
    walk.distanceMeters,
  );
  assert.equal(
    walk.legs[0]!.steps.reduce((total, step) => total + step.durationSeconds, 0),
    walk.durationSeconds,
  );
  assert.ok(walk.legs[0]!.steps.every((step) => !(step.instruction ?? "").includes("<b>")));

  const cycle = await client.road({ mode: "BICYCLE", locations: [ORIGIN, DESTINATION] }, CALL);
  assert.equal(cycle.distanceMeters, 6_402);
  assert.equal(cycle.durationSeconds, 2_254);
  assert.equal(cycle.legs[0]?.steps.length, 20);
  assert.ok(cycle.legs[0]!.steps.every((step) => step.travelMode === "BICYCLE"));
  assert.equal(
    cycle.legs[0]!.steps.reduce((total, step) => total + step.durationSeconds, 0),
    cycle.durationSeconds,
  );
  assert.ok(decodePolyline(cycle.encodedPolyline ?? "").length > 200);

  const drive = await client.road({ mode: "DRIVE", locations: [ORIGIN, DESTINATION] }, CALL);
  assert.equal(drive.distanceMeters, 5_435);
  assert.equal(drive.durationSeconds, 1_391);
  assert.equal(drive.legs[0]?.steps.length, 18);
  assert.ok(drive.legs[0]!.steps.every((step) => step.travelMode === "DRIVE"));
  assert.deepEqual(
    drive.legs[0]!.steps.slice(0, 5).map((step) => step.maneuver),
    ["TURN_LEFT", "TURN_LEFT", "STRAIGHT", "STRAIGHT", "TURN_LEFT"],
  );
  assert.ok(drive.legs[0]!.steps.every((step) => step.durationSeconds > 0));
  assert.equal(
    drive.legs[0]!.steps.reduce((total, step) => total + step.durationSeconds, 0),
    drive.durationSeconds,
  );
  assert.equal(
    drive.legs[0]!.steps.reduce((total, step) => total + step.distanceMeters, 0),
    drive.distanceMeters,
  );
  assert.ok(drive.legs[0]!.steps.every((step) => decodePolyline(step.encodedPolyline ?? "").length >= 2));
});

test("several road places are asked pair by pair and their legs are joined", async () => {
  const { client, calls } = createClient(byMode);
  const route = await client.road(
    { mode: "WALK", locations: [ORIGIN, MIDDLE, DESTINATION] },
    CALL,
  );
  assert.equal(calls.length, 2);
  assert.deepEqual(calls.map((call) => call.url.searchParams.get("qt")), ["walk", "walk"]);
  assert.equal(route.legs.length, 2);
  assert.equal(route.distanceMeters, 10_152);
  assert.equal(route.durationSeconds, 9_162);
  assert.ok(decodePolyline(route.encodedPolyline ?? "").length > 200);

  const { client: invalid, calls: invalidCalls } = createClient(byMode);
  const badRequests: RouteRequest[] = [
    { mode: "WALK", locations: [ORIGIN] },
    { mode: "DRIVE", locations: [ORIGIN, { latitude: 91, longitude: 116 }] },
  ];
  for (const request of badRequests) {
    await assert.rejects(invalid.road(request as BaiduRoadRequest, CALL), hasCode("INVALID_ARGUMENT"));
  }
  assert.equal(invalidCalls.length, 0);
});

test("a cross-city road trip stays on the same anonymous source", async () => {
  const { client, calls } = createClient(byMode);
  const shanghai = { latitude: 31.2304, longitude: 121.4737 };
  const route = await client.road({ mode: "DRIVE", locations: [ORIGIN, shanghai] }, CALL);
  assert.equal(route.distanceMeters, 5_435);
  assert.equal(calls.length, 1);
  assert.equal(calls[0]?.url.searchParams.get("qt"), "nav");
  assert.equal(calls[0]?.url.searchParams.get("seckey"), "-1,-1");
});

test("every real road GET counts against the guard rate and daily/device quotas", async () => {
  const request = { mode: "WALK" as const, locations: [ORIGIN, MIDDLE, DESTINATION] };
  const rate = createClient(byMode, {
    limits: { ...BAIDU_WEB_LIMITS, startsPerSecond: 1 },
  });
  const route = await rate.client.road(request, CALL);
  assert.equal(route.legs.length, 2);
  assert.equal(rate.calls.length, 2);
  assert.equal(rate.calls.at(-1)?.at, 1_000, "one start per second across GETs");

  const quota = createClient(byMode, {
    limits: { ...BAIDU_WEB_LIMITS, startsPerSecond: 1_000, daily: 2 },
  });
  await quota.client.road(request, CALL);
  assert.equal(quota.calls.length, 2);
  await assert.rejects(quota.client.road(request, CALL), hasCode("QUOTA_EXHAUSTED"));
  assert.equal(quota.calls.length, 2, "the next real GET is refused before fetch");

  const device = createClient(byMode, {
    limits: { ...BAIDU_WEB_LIMITS, startsPerSecond: 1_000, deviceDaily: 3 },
  });
  await device.client.road(request, { ...CALL, device: "device-a" });
  await assert.rejects(
    device.client.road(request, { ...CALL, device: "device-a" }),
    hasCode("QUOTA_EXHAUSTED"),
  );
  assert.equal(device.calls.length, 2, "every GET counts, and a trip that cannot be finished is not begun");
});

test("two pairs are asked about at once, their legs stay in order, and a lost one ends the trip", async () => {
  const answers = [Promise.withResolvers<Response>(), Promise.withResolvers<Response>()];
  const { client, calls } = createClient((_url, call) => answers[call - 1]?.promise ?? jsonAnswer(walkFixture));
  const settle = (): Promise<void> => new Promise((resolve) => setTimeout(resolve, 5));
  const request = { mode: "WALK" as const, locations: [ORIGIN, MIDDLE, DESTINATION, ORIGIN] };
  const planned = client.road(request, CALL);
  await settle();
  assert.equal(calls.length, 2);
  const longer = structuredClone(walkFixture);
  longer.content.routes[0].legs[0].duration += 10;
  answers[1]?.resolve(jsonAnswer(walkFixture));
  await settle();
  answers[0]?.resolve(jsonAnswer(longer));
  const route = await planned;
  assert.deepEqual(route.legs.map((leg) => leg.durationSeconds), [4_591, 4_581, 4_581]);

  const silent = Promise.withResolvers<Response>();
  const lost = createClient((_url, call) => call === 1 ? jsonAnswer("{}", 502) : silent.promise);
  await assert.rejects(lost.client.road(request, CALL), hasCode("UPSTREAM_UNAVAILABLE"));
  silent.resolve(jsonAnswer(walkFixture));
  await settle();
  assert.equal(lost.calls.length, 2, "the third pair is not asked about");
});

test("a trip with too many places for its time is refused before anything is asked", async () => {
  const places = (count: number) => Array.from({ length: count }, (_, index) => index % 2 === 0 ? ORIGIN : DESTINATION);
  for (const count of [8, 12]) {
    const { client, calls, guard, troubles } = createClient(byMode, { limits: BAIDU_WEB_LIMITS });
    await assert.rejects(
      client.road({ mode: "WALK", locations: places(count) }, CALL),
      hasCode("UPSTREAM_UNAVAILABLE"),
    );
    assert.equal(calls.length, 0);
    assert.equal(guard.available, true);
    assert.deepEqual(troubles, []);
  }
  const { client, calls } = createClient(byMode, { limits: BAIDU_WEB_LIMITS });
  const route = await client.road({ mode: "WALK", locations: places(7) }, CALL);
  assert.equal(route.legs.length, 6);
  assert.equal(calls.length, 6);

  const longest = createClient(byMode, { limits: BAIDU_WEB_LIMITS });
  const all = await longest.client.road({ mode: "WALK", locations: places(12) }, { timeoutMillis: 6_500 });
  assert.equal(all.legs.length, 11);
  assert.equal(longest.calls.at(-1)?.at, 5_000, "two a second, however long the trip");
});

test("routes that can no longer be read pause the source, although their envelope is fine", async () => {
  const altered = structuredClone(walkFixture);
  altered.content.routes[0].legs[0].distance = "5076";
  let isChanged = true;
  const { client, calls, troubles } = createClient(() => jsonAnswer(isChanged ? altered : walkFixture));
  const request = { mode: "WALK" as const, locations: [ORIGIN, DESTINATION] };
  const ask = () => client.road(request, CALL);
  await assert.rejects(ask(), hasCode("UPSTREAM_UNAVAILABLE"));
  await assert.rejects(ask(), hasCode("UPSTREAM_UNAVAILABLE"));
  isChanged = false;
  await ask();
  isChanged = true;
  await assert.rejects(ask(), hasCode("UPSTREAM_UNAVAILABLE"));
  await assert.rejects(ask(), hasCode("UPSTREAM_UNAVAILABLE"));
  assert.equal(client.available, true, "a good route in between starts the count over");
  await assert.rejects(ask(), hasCode("UPSTREAM_UNAVAILABLE"));
  assert.equal(client.available, false);
  assert.deepEqual(troubles, ["changed", "changed", "changed", "changed", "changed", "paused"]);
  await assert.rejects(ask(), hasCode("UPSTREAM_UNAVAILABLE"));
  assert.equal(calls.length, 6, "nothing is asked during the pause");
});

test("a concurrent block stops the next internal GET before it is sent", async () => {
  const started = Promise.withResolvers<void>();
  const release = Promise.withResolvers<void>();
  const fixture = createClient(async (_url, call) => {
    if (call <= 2) {
      if (call === 2) started.resolve();
      await release.promise;
      return jsonAnswer(walkFixture);
    }
    if (call === 3) return jsonAnswer("<html>百度安全验证</html>", 200, "text/html");
    return jsonAnswer(walkFixture);
  }, { limits: { ...BAIDU_WEB_LIMITS, startsPerSecond: 1_000 } });
  const request = { mode: "WALK" as const, locations: [ORIGIN, MIDDLE, DESTINATION, ORIGIN] };
  const first = fixture.client.road(request, CALL);
  await started.promise;
  await assert.rejects(
    fixture.client.road({ mode: "WALK", locations: [ORIGIN, DESTINATION] }, CALL),
    hasCode("UPSTREAM_UNAVAILABLE"),
  );
  assert.equal(fixture.client.available, false);
  assert.equal(fixture.calls.length, 3);
  release.resolve();
  await assert.rejects(first, hasCode("UPSTREAM_UNAVAILABLE"));
  assert.equal(fixture.calls.length, 3, "the first request's third GET never went out");
});

test("a distance mismatch, NaN or invalid coordinate drops the road route instead of keeping a half answer", async () => {
  const cases: Array<[string, (value: any) => void]> = [
    ["distance mismatch", (value) => { value.content.routes[0].legs[0].steps[0].distance = 50_000; }],
    ["NaN distance", (value) => { value.content.routes[0].legs[0].steps[0].distance = Number.NaN; }],
    ["invalid coordinate", (value) => { value.content.routes[0].legs[0].steps[0].spath[5] = 1e18; }],
    ["placeholder geometry", (value) => { value.content.routes[0].legs[0].steps[0].spath = [0, 0, 0, 0, 2, 0, 0, 0, 0]; }],
  ];
  for (const [what, alter] of cases) {
    const value = structuredClone(walkFixture);
    alter(value);
    const fixture = createClient(() => jsonAnswer(value));
    await assert.rejects(
      fixture.client.road({ mode: "WALK", locations: [ORIGIN, DESTINATION] }, CALL),
      hasCode("UPSTREAM_UNAVAILABLE"),
      what,
    );
    assert.deepEqual(fixture.troubles, ["changed"], what);
    assert.equal(fixture.calls.length, 1, what);
  }
});

test("an empty route list is NO_ROUTE, while 606 type 11 and verification pages stop the source", async () => {
  const empty = structuredClone(walkFixture);
  empty.result.total = 0;
  empty.content.routes = [];
  const noRoute = createClient(() => jsonAnswer(empty));
  await assert.rejects(noRoute.client.road({ mode: "WALK", locations: [ORIGIN, DESTINATION] }, CALL), hasCode("NO_ROUTE"));
  assert.equal(noRoute.guard.available, true);
  assert.deepEqual(noRoute.troubles, []);

  const sixOhSix = '{"current_city":{},"hot_city":[],"result":{"count":0,"current_null":1,"type":11,"error":0}}';
  for (const body of [sixOhSix, "<html><body>百度安全验证</body></html>"]) {
    const blocked = createClient(() => jsonAnswer(body, 200, body.startsWith("<") ? "text/html" : undefined));
    await assert.rejects(
      blocked.client.road({ mode: "WALK", locations: [ORIGIN, DESTINATION] }, CALL),
      hasCode("UPSTREAM_UNAVAILABLE"),
    );
    assert.equal(blocked.guard.available, false);
    assert.deepEqual(blocked.troubles, ["blocked"]);
    assert.equal(blocked.calls.length, 1);
    await assert.rejects(
      blocked.client.road({ mode: "WALK", locations: [ORIGIN, DESTINATION] }, CALL),
      hasCode("UPSTREAM_UNAVAILABLE"),
    );
    assert.equal(blocked.calls.length, 1);
  }

  const htmlAsScript = createClient(() => jsonAnswer("<html>验证码</html>", 200, "text/javascript;charset=UTF-8"));
  await assert.rejects(
    htmlAsScript.client.road({ mode: "WALK", locations: [ORIGIN, DESTINATION] }, CALL),
    hasCode("UPSTREAM_UNAVAILABLE"),
  );
  assert.equal(htmlAsScript.guard.available, false);
  assert.deepEqual(htmlAsScript.troubles, ["blocked"]);
});

/** A walk of `count` steps, each as in the page's `spath`, of `points` points about 30 m apart. */
function longWalk(count: number, points: number): unknown {
  const steps = Array.from({ length: count }, (_, index) => {
    const x = 12_958_066 + index * (points - 1) * 30;
    const deltas = Array.from({ length: points - 1 }, (_unused, at) => [30, at % 2 === 0 ? 1 : -1]).flat();
    const end = x + (points - 1) * 30;
    return {
      distance: (points - 1) * 23,
      duration: (points - 1) * 20,
      instructions: "直行",
      spath: [x, 4_825_989, end, 4_825_990, 2, x, 4_825_989, ...deltas],
      turn_type: 1,
      type: 5,
    };
  });
  const total = (key: "distance" | "duration") => steps.reduce((sum, step) => sum + step[key], 0);
  return {
    result: { type: 31, error: 0, total: 1 },
    content: { routes: [{ legs: [{ distance: total("distance"), duration: total("duration"), steps }] }] },
  };
}

test("a walk across the country is read, and its shape is thinned to what the app can take", async () => {
  const { client, troubles } = createClient(() => jsonAnswer(longWalk(1_457, 56)));
  const walk = await client.road({ mode: "WALK", locations: [ORIGIN, DESTINATION] }, CALL);
  assert.equal(walk.legs[0]?.steps.length, 1_457);
  assert.equal(walk.distanceMeters, 1_457 * 55 * 23);
  assert.ok(decodePolyline(walk.encodedPolyline ?? "").length <= 50_000);
  assert.ok(walk.legs[0]!.steps.every((step) => decodePolyline(step.encodedPolyline ?? "").length >= 2));
  assert.deepEqual(troubles, []);

  const several = await client.road({ mode: "WALK", locations: [ORIGIN, MIDDLE, DESTINATION] }, CALL);
  assert.equal(several.legs.length, 2);
  assert.ok(decodePolyline(several.encodedPolyline ?? "").length <= 50_000, "all pairs share the limit");

  const misread = createClient(() => jsonAnswer(longWalk(5_001, 2)));
  await assert.rejects(misread.client.road({ mode: "WALK", locations: [ORIGIN, DESTINATION] }, CALL), hasCode("UPSTREAM_UNAVAILABLE"));
  assert.deepEqual(misread.troubles, ["changed"]);
});

test("too far to walk is NO_ROUTE and does not pause the source", async () => {
  const nothing = { result: { type: 31, error: 0 }, statistic: null };
  for (const [mode, answer] of [["WALK", driveFixture], ["BICYCLE", driveFixture], ["WALK", nothing]] as const) {
    const { client, guard, troubles } = createClient(() => jsonAnswer(answer));
    for (let attempt = 0; attempt < 4; attempt += 1) {
      await assert.rejects(client.road({ mode, locations: [ORIGIN, DESTINATION] }, CALL), hasCode("NO_ROUTE"));
    }
    assert.equal(guard.available, true);
    assert.deepEqual(troubles, []);
  }
  const drive = createClient(() => jsonAnswer(walkFixture));
  await assert.rejects(drive.client.road({ mode: "DRIVE", locations: [ORIGIN, DESTINATION] }, CALL), hasCode("UPSTREAM_UNAVAILABLE"));
  assert.deepEqual(drive.troubles, ["changed"]);
});

test("a changed layout, bad content type, redirect, refusal and outage map to the right faults", async () => {
  const answers: Array<readonly [string, Response | (() => Promise<Response>), string[]]> = [
    ["malformed JSON", jsonAnswer("[", 200), ["changed"]],
    ["wrong result type", jsonAnswer({ ...walkFixture, result: { ...walkFixture.result, type: 32 } }), ["changed"]],
    ["HTML content type", jsonAnswer(walkFixture, 200, "text/html"), ["blocked"]],
    ["redirect", new Response(null, { status: 302, headers: { location: "https://map.baidu.com/verify" } }), ["blocked"]],
    ["forbidden", jsonAnswer("{}", 403), ["blocked"]],
    ["too many requests", jsonAnswer("{}", 429), ["blocked"]],
    ["server error", jsonAnswer("{}", 502), []],
    ["bad request", jsonAnswer("{}", 400), ["changed"]],
    ["network failure", async () => { throw new TypeError("fetch failed"); }, []],
  ];
  for (const [what, answer, troubles] of answers) {
    const fixture = createClient(async () => typeof answer === "function" ? answer() : answer);
    await assert.rejects(
      fixture.client.road({ mode: "WALK", locations: [ORIGIN, DESTINATION] }, CALL),
      hasCode("UPSTREAM_UNAVAILABLE"),
      what,
    );
    assert.deepEqual(fixture.troubles, troubles, what);
    assert.equal(fixture.guard.available, !troubles.includes("blocked"), what);
  }
});

test("the Baidu guard has its own budget, pauses for a block and backs off to a day", async () => {
  assert.deepEqual(BAIDU_WEB_LIMITS, { startsPerSecond: 2, daily: 2_000, deviceDaily: 300 });
  let blocked = true;
  const fixture = createClient(
    (url) => blocked ? jsonAnswer("<html>百度安全验证</html>", 200, "text/html") : byMode(url),
    { limits: BAIDU_WEB_LIMITS },
  );
  const other = createClient(byMode);
  const request = { mode: "WALK" as const, locations: [ORIGIN, DESTINATION] };
  await assert.rejects(fixture.client.road(request, CALL), hasCode("UPSTREAM_UNAVAILABLE"));
  assert.equal(fixture.client.available, false);
  assert.equal(other.client.available, true);
  assert.equal((await other.client.road(request, CALL)).distanceMeters, 5_076);

  let pause = 30 * MINUTE;
  for (let round = 0; round < 8; round += 1) {
    if (round > 0) {
      await assert.rejects(fixture.client.road(request, CALL), hasCode("UPSTREAM_UNAVAILABLE"));
    }
    fixture.advance(pause - 1);
    assert.equal(fixture.client.available, false, `before end of round ${round}`);
    fixture.advance(1);
    assert.equal(fixture.client.available, true, `after end of round ${round}`);
    pause = Math.min(pause * 2, 24 * HOUR);
  }
  blocked = false;
  fixture.advance(1_000);
  assert.equal((await fixture.client.road(request, CALL)).distanceMeters, 5_076);
  blocked = true;
  await assert.rejects(fixture.client.road(request, CALL), hasCode("UPSTREAM_UNAVAILABLE"));
  fixture.advance(30 * MINUTE);
  assert.equal(fixture.client.available, true, "an answer resets the pause to half an hour");
});

test("a device day and a shared day are counted separately for the Baidu source", async () => {
  const fixture = createClient(byMode, {
    limits: { ...BAIDU_WEB_LIMITS, startsPerSecond: 1_000, daily: 2, deviceDaily: 1 },
  });
  const request = { mode: "WALK" as const, locations: [ORIGIN, DESTINATION] };
  await fixture.client.road(request, { ...CALL, device: "device-a" });
  await assert.rejects(
    fixture.client.road(request, { ...CALL, device: "device-a" }),
    hasCode("QUOTA_EXHAUSTED"),
  );
  await fixture.client.road(request, { ...CALL, device: "device-b" });
  await assert.rejects(fixture.client.road(request, { ...CALL, device: "device-c" }), hasCode("QUOTA_EXHAUSTED"));
  fixture.setDate("2026-12-29T00:00:00Z");
  assert.equal((await fixture.client.road(request, { ...CALL, device: "device-a" })).distanceMeters, 5_076);
});
