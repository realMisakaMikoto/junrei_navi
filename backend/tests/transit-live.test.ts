import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import test from "node:test";
import { buildApp, type AppDependencies } from "../src/app.js";
import type { TransitLiveRequest } from "../src/contract.js";
import { ApiError } from "../src/errors.js";
import type { SafeLogEvent } from "../src/logging.js";
import { SqliteQuotaLedger } from "../src/quota/ledger.js";
import { TokenBucketLimiter } from "../src/rate-limit.js";
import { CHELAILE_H5_LIMITS, ChelaileH5Client, cryptoSign } from "../src/transit-live/h5-client.js";
import { linesNamed } from "../src/transit-live/matching.js";
import { TransitLiveService } from "../src/transit-live/service.js";
import { ShortMemory } from "../src/transit-live/short-memory.js";
import type { TransitLiveProvider } from "../src/transit-live/types.js";
import { SourceGuard, type SourceLimits } from "../src/web/source-guard.js";

const SECOND = 1_000;
const MINUTE = 60 * SECOND;
const HOUR = 60 * MINUTE;
const DEVICE = { device: "device-one" };
const RIDE: TransitLiveRequest = {
  lineName: "156路",
  direction: "洋湖水街首末站",
  departureStop: "后湖路阜埠河路口",
  arrivalStop: "阳光地铁站",
  boarding: { latitude: 28.17, longitude: 112.94 },
  alighting: { latitude: 28.15, longitude: 112.93 },
};
const hasCode = (code: string) => (error: unknown) => error instanceof ApiError && error.code === code;

const fixture = (name: string): any =>
  JSON.parse(readFileSync(new URL(`./fixtures/transit-live/${name}.json`, import.meta.url), "utf8"));

/** As the source sends it: wrapped, and with a content type that is not true. */
const wrapped = (value: unknown): Response => new Response(`**YGKJ${JSON.stringify(value)}YGKJ##`, {
  headers: { "content-type": "text/html;charset=UTF-8" },
});

type Answer = (url: URL) => Response | Promise<Response>;

const CHANGSHA: Answer = (url) => {
  if (url.pathname.endsWith("localCity")) return wrapped(fixture("changsha-city"));
  if (url.pathname.endsWith("nSearch.action")) return wrapped(fixture("changsha-search"));
  return wrapped(fixture(url.searchParams.get("lineId") === "73176594256" ? "changsha-156-out" : "changsha-156-back"));
};

function setUp(answer: Answer = CHANGSHA, limits: SourceLimits = { ...CHELAILE_H5_LIMITS, startsPerSecond: 1_000 }) {
  let millis = 0;
  let current = answer;
  const calls: Array<Readonly<{ url: URL; init: RequestInit | undefined }>> = [];
  const troubles: string[] = [];
  const now = () => new Date(Date.parse("2026-12-28T01:00:00Z") + millis);
  const clock = () => millis;
  const guard = new SourceGuard({
    limits,
    clock,
    now,
    sleep: async (wait) => {
      millis += wait;
    },
    onTrouble: (trouble) => troubles.push(trouble),
  });
  const client = new ChelaileH5Client({
    guard,
    fetch: async (input, init) => {
      const url = new URL(String(input));
      calls.push({ url, init });
      return current(url);
    },
  });
  return {
    client,
    service: new TransitLiveService({ source: client, clock, now }),
    calls,
    troubles,
    asked: (endpoint: string) => calls.filter(({ url }) => url.pathname.endsWith(endpoint)).map(({ url }) => url),
    pass: (wait: number) => {
      millis += wait;
    },
    answerWith: (next: Answer) => {
      current = next;
    },
  };
}

/** The line as it was seen, with other buses or stops. */
function changsha(change: (data: any) => void): Answer {
  return (url) => {
    if (url.searchParams.get("lineId") !== "73176594256") return CHANGSHA(url);
    const detail = fixture("changsha-156-out");
    change(detail.jsonr.data);
    return wrapped(detail);
  };
}

const bus = (order: number, travels: unknown[], more: object = {}) => ({ order, rType: 0, travels, ...more });

test("the signature follows the order of the parameters and covers empty ones", () => {
  assert.equal(cryptoSign({ cityId: "040", s: "h5", key: "B20" }), "e024d91692be88bcc01472cac2cfa199");
  assert.notEqual(cryptoSign({ s: "h5", cityId: "040", key: "B20" }), cryptoSign({ cityId: "040", s: "h5", key: "B20" }));
  assert.notEqual(cryptoSign({ s: "h5", secret: "" }), cryptoSign({ s: "h5" }));
});

test("a request goes to the fixed host with the default parameters first and its signature last", async () => {
  const { client, calls } = setUp();
  assert.equal(await client.city(RIDE.boarding, { timeoutMillis: 2_500 }), "066");
  const { url, init } = calls[0]!;
  assert.equal(url.origin + url.pathname, "https://web.chelaile.net.cn/api/goocity/city/localCity");
  assert.deepEqual([...url.searchParams.keys()], [
    "s", "wxs", "sign", "h5RealData", "v", "src", "ctm_mp", "vc", "favoriteGray", "gpstype", "geo_type", "scene",
    "cityId", "localCityId", "lat", "lng", "geo_lat", "geo_lng", "cryptoSign",
  ]);
  const { cryptoSign: signature, ...signed } = Object.fromEntries(url.searchParams);
  assert.equal(signature, cryptoSign(signed));
  assert.equal(init?.redirect, "manual");
  assert.equal(init?.credentials, "omit");
  const headers = new Headers(init?.headers);
  assert.equal(headers.get("xweb_xhr"), "1");
  assert.equal(headers.get("content-type"), "text");
  assert.equal(headers.has("authorization"), false);
  assert.equal(headers.has("cookie"), false);
  assert.ok(init?.signal instanceof AbortSignal);
});

test("the provider reads a plain B20 search and compares names and numeric line numbers", async () => {
  const { client } = setUp(() => Response.json(fixture("guangzhou-b20")));
  const lines = await client.search("040", "B20", { timeoutMillis: 2_500 });
  assert.deepEqual(linesNamed(lines, " ｂ ２０路").map((l) => l.lineId), ["020-80200-0", "020-80200-1"]);
  const numbered = [{ ...lines[0]!, lineNo: "000156" }];
  assert.deepEqual(linesNamed(numbered, "156线路"), numbered);
  assert.deepEqual(linesNamed(numbered, "000156"), numbered);
  assert.deepEqual(linesNamed([{ ...lines[0]!, lineNo: "00A1" }], "A1"), []);
});

test("the official service checks both ends locally before sending a coordinate", async () => {
  const { client, calls } = setUp();
  for (const outside of [RIDE.boarding, RIDE.alighting]) {
    const service = new TransitLiveService({
      source: client,
      regions: { classify: (point) => point === outside ? "JAPAN" : "MAINLAND_CHINA" },
    });
    assert.deepEqual(await service.arrival(RIDE, DEVICE), { provider: "CHELAILE" });
  }
  assert.equal(calls.length, 0);
});

test("neither a block nor a body over 2 MiB leads to an immediate retry", async () => {
  const blocked = setUp(() => new Response(null, { status: 403 }));
  for (let attempt = 0; attempt < 2; attempt++) {
    await assert.rejects(blocked.service.arrival(RIDE, DEVICE), hasCode("UPSTREAM_UNAVAILABLE"));
  }
  assert.equal(blocked.calls.length, 1);
  const large = setUp(() => new Response(" ".repeat(2 * 1024 * 1024 + 1)));
  await assert.rejects(large.service.arrival(RIDE, DEVICE), hasCode("UPSTREAM_UNAVAILABLE"));
  assert.equal(large.calls.length, 1);
  assert.deepEqual(large.troubles, []);
});

test("a source that refuses, breaks or answers in another form is unavailable, and left alone", async () => {
  const cases: ReadonlyArray<readonly [Answer, string]> = [
    [() => new Response(null, { status: 302, headers: { location: "https://example.com" } }), "blocked"],
    [() => new Response("no", { status: 401 }), "blocked"],
    [() => new Response("no", { status: 403 }), "blocked"],
    [() => new Response("slow down", { status: 429 }), "blocked"],
    [() => new Response("<html>check</html>"), "blocked"],
    [() => new Response("not json"), "changed"],
    [() => new Response("**YGKJ{broken}YGKJ##"), "changed"],
    [() => wrapped({ jsonr: { status: "00" } }), "changed"],
    [() => wrapped({ jsonr: { status: "99", data: {} } }), "changed"],
  ];
  for (const [answer, trouble] of cases) {
    const { service, troubles } = setUp(answer);
    await assert.rejects(service.arrival(RIDE, DEVICE), hasCode("UPSTREAM_UNAVAILABLE"));
    assert.deepEqual(troubles, [trouble]);
  }
  const timeout = setUp(() => Promise.reject(new DOMException("late", "TimeoutError")));
  for (let turn = 0; turn < 3; turn += 1) {
    await assert.rejects(timeout.service.arrival(RIDE, DEVICE), hasCode("UPSTREAM_UNAVAILABLE"));
  }
  assert.deepEqual(timeout.troubles, ["paused"]);
  await assert.rejects(timeout.service.arrival(RIDE, DEVICE), hasCode("UPSTREAM_UNAVAILABLE"));
  assert.equal(timeout.calls.length, 3);
});

test("a planned ride is found by its line and stops, and gets the minutes of the next bus", async () => {
  const { service, asked } = setUp();
  assert.deepEqual(await service.arrival(RIDE, DEVICE), {
    provider: "CHELAILE",
    etaSeconds: 333,
    stopsAway: 3,
    observedAt: "2026-12-28T01:00:00.000Z",
  });
  assert.equal(asked("nSearch.action")[0]?.searchParams.get("cityId"), "066");
  // The source had chosen this very stop, so its first answer was enough.
  assert.deepEqual(asked("lineDetail.action").map((url) => url.searchParams.get("targetOrder")), ["0", "0"]);
});

test("the search gives both directions, and is repeated without the ending of the name when it finds nothing", async () => {
  const { client, service, asked } = setUp((url) =>
    url.searchParams.get("key") === "156路" ? wrapped({ jsonr: { status: "00", data: { result: { lines: [] } } } }) : CHANGSHA(url));
  const lines = await client.search("066", "156", { timeoutMillis: 2_500 });
  assert.deepEqual(lines.map(({ lineId }) => lineId), ["73176594256", "73176594257"]);
  assert.equal((await service.arrival(RIDE, DEVICE)).etaSeconds, 333);
  assert.deepEqual(asked("nSearch.action").map((url) => url.searchParams.get("key")), ["156", "156路", "156"]);
});

test("a stop the source did not choose is asked about by its number", async () => {
  const { service, asked } = setUp((url) => {
    const detail = fixture("changsha-156-out");
    if (url.searchParams.get("targetOrder") === "4") {
      detail.jsonr.data.targetOrder = 4;
      detail.jsonr.data.buses = [bus(1, [{ order: 4, travelTime: 240 }])];
      return wrapped(detail);
    }
    return CHANGSHA(url);
  });
  const answer = await service.arrival({ ...RIDE, departureStop: "坡子街" }, DEVICE);
  assert.equal(answer.etaSeconds, 240);
  assert.deepEqual(asked("lineDetail.action").map((url) => url.searchParams.get("targetOrder")), ["0", "0", "4"]);
});

test("platform numbers are normalized by width and longer line names do not match", async () => {
  const { service, asked } = setUp((url) => {
    if (url.pathname.endsWith("localCity")) return wrapped({ jsonr: { status: "00", data: { localCity: { cityId: "040" } } } });
    if (url.pathname.endsWith("nSearch.action")) return wrapped(fixture("guangzhou-search"));
    return wrapped(fixture(url.searchParams.get("lineId") === "020-01020-0" ? "guangzhou-102-out" : "guangzhou-102-back"));
  });
  const ride = { ...RIDE, lineName: "１０２路", departureStop: "农讲所 ２", arrivalStop: "人民南路②" };
  const { direction: _direction, ...undirected } = ride;
  assert.equal((await service.arrival(undirected, DEVICE)).etaSeconds, 126);
  assert.deepEqual(await service.arrival({ ...undirected, departureStop: "农讲所①" }, DEVICE), { provider: "CHELAILE" });
  assert.deepEqual(new Set(asked("lineDetail.action").map((url) => url.searchParams.get("lineId"))), new Set(["020-01020-0", "020-01020-1"]));
});

test("Shanghai 805 passes Xinbeimen twice, but only the second visit follows the boarding stop", async () => {
  const ride = {
    ...RIDE, lineName: "805路", direction: "中山东二路新开河路",
    departureStop: "九江路浙江中路", arrivalStop: "新北门",
  };
  const { service, pass } = setUp((url) => {
    if (url.pathname.endsWith("localCity")) return CHANGSHA(url);
    if (url.pathname.endsWith("nSearch.action")) {
      return wrapped({ jsonr: { status: "00", data: { result: { lines: [{ lineId: "805", name: "805", direction: 0 }] } } } });
    }
    const detail = fixture("changsha-156-out");
    Object.assign(detail.jsonr.data, {
      line: { endSn: ride.direction },
      targetOrder: 11,
      stations: [
        { order: 1, sn: ride.direction }, { order: 2, sn: "新北门" },
        { order: 11, sn: ride.departureStop }, { order: 12, sn: "九江路山东中路" },
        { order: 13, sn: "河南中路南京东路" }, { order: 14, sn: "河南中路延安东路" },
        { order: 15, sn: "新北门" }, { order: 16, sn: ride.direction },
      ],
      buses: [bus(10, [{ order: 11, travelTime: 180 }])],
    });
    return wrapped(detail);
  });
  assert.equal((await service.arrival(ride, DEVICE)).etaSeconds, 180);
  pass(30 * SECOND);
  assert.equal((await service.arrival(ride, DEVICE)).etaSeconds, 180);
});

test("a ride that is not clear gets no time and is not looked for at every poll", async () => {
  const twins: Answer = (url) => url.searchParams.has("lineId") ? wrapped(fixture("changsha-156-out")) : CHANGSHA(url);
  const cases: ReadonlyArray<readonly [Answer, Partial<TransitLiveRequest>]> = [
    [CHANGSHA, { lineName: "157路" }],
    [CHANGSHA, { departureStop: "没有这个站" }],
    [CHANGSHA, { departureStop: "坡子街站" }],
    [changsha((data) => { data.stations[12].order = 20; }), {}],
    [CHANGSHA, { arrivalStop: "没有这个站" }],
    [CHANGSHA, { departureStop: "洋湖水街首末站", arrivalStop: "洋湖水街首末站" }],
    [twins, {}],
    [changsha((data) => { data.stations.push({ order: 26, sn: RIDE.departureStop }); }), {}],
    [changsha((data) => { data.stations.push({ order: 26, sn: RIDE.arrivalStop }); }), {}],
    [(url) => url.searchParams.has("lineId") ? wrapped(fixture("line-gone")) : CHANGSHA(url), {}],
    [(url) => url.pathname.endsWith("localCity") ? wrapped({ jsonr: { status: "00", data: { localCity: { cityId: "-1" } } } }) : CHANGSHA(url), {}],
  ];
  for (const [answer, change] of cases) {
    const { service, calls, troubles, pass } = setUp(answer);
    assert.deepEqual(await service.arrival({ ...RIDE, ...change }, DEVICE), { provider: "CHELAILE" });
    const asked = calls.length;
    pass(30 * SECOND);
    assert.deepEqual(await service.arrival({ ...RIDE, ...change }, DEVICE), { provider: "CHELAILE" });
    assert.equal(calls.length, asked);
    assert.deepEqual(troubles, []);
  }
});

test("only a unique destination wins when two lines serve the same stops in order", async () => {
  const { service } = setUp((url) => {
    if (url.searchParams.get("lineId") !== "73176594257") return CHANGSHA(url);
    const other = fixture("changsha-156-out");
    other.jsonr.data.line = { endSn: "总站", destinationName: "另 一 端（东）" };
    other.jsonr.data.buses = [bus(12, [{ order: 13, travelTime: 100 }])];
    return wrapped(other);
  });
  assert.equal((await service.arrival(RIDE, DEVICE)).etaSeconds, 333);
  assert.equal((await service.arrival({ ...RIDE, direction: "另一端(东)" }, DEVICE)).etaSeconds, 100);
  assert.deepEqual(await service.arrival({ ...RIDE, direction: "中间站" }, DEVICE), { provider: "CHELAILE" });
});

test("only predictions for this stop from buses on their way count, the earliest first", async () => {
  const { service } = setUp(changsha((data) => {
    data.buses = [
      bus(2, [{ order: 13, travelTime: 900 }]),
      bus(11, [{ order: 13, travelTime: 120 }, { order: 14, travelTime: 10 }, { order: 13, travelTime: 120 }]),
      bus(12, [{ order: 13, travelTime: 0.5 }, { order: 13, travelTime: "9" }]),
      bus(12, [{ order: 13, travelTime: 1 }], { rType: "1" }),
      bus(12, [{ order: 13, travelTime: -1 }]),
      bus(12, [{ order: 13, travelTime: 5 }], { rType: 1 }),
      bus(12, [{ order: 13, travelTime: 6, rType: 1 }]),
      bus(15, []),
    ];
  }));
  const { etaSeconds, nextEtaSeconds, stopsAway } = await service.arrival(RIDE, DEVICE);
  assert.deepEqual({ etaSeconds, nextEtaSeconds, stopsAway }, { etaSeconds: 120, nextEtaSeconds: 900, stopsAway: 2 });
});

test("a matched ride with no bus is distinct from a miss in the smoke check", async () => {
  const { service } = setUp(changsha((data) => { data.buses = []; }));
  assert.deepEqual(await service.lookup(RIDE, DEVICE), { provider: "CHELAILE" });
  assert.equal(await service.lookup({ ...RIDE, departureStop: "未找到" }, DEVICE), undefined);
});

test("a line that does not run now is no fault of the source", async () => {
  const { service, troubles } = setUp(changsha((data) => { delete data.buses; }));
  assert.deepEqual(await service.arrival(RIDE, DEVICE), { provider: "CHELAILE" });
  assert.deepEqual(troubles, []);
});

test("those at one stop share an answer for ten seconds, with the time that has passed taken off", async () => {
  const { service, asked, pass } = setUp();
  await Promise.all([service.arrival(RIDE, DEVICE), service.arrival(RIDE, { device: "device-two" })]);
  assert.equal(asked("localCity").length, 1);
  assert.equal(asked("lineDetail.action").length, 2);
  pass(9 * SECOND);
  assert.equal((await service.arrival(RIDE, DEVICE)).etaSeconds, 324);
  assert.equal(asked("lineDetail.action").length, 2);
  pass(2 * SECOND);
  await Promise.all([service.arrival(RIDE, DEVICE), service.arrival(RIDE, { device: "device-two" })]);
  assert.deepEqual(asked("lineDetail.action").slice(2).map((url) => url.searchParams.get("targetOrder")), ["13"]);
  assert.equal(asked("nSearch.action").length, 1);
});

test("different rides on one line share a cold search and detail, but never another stop's predictions", async () => {
  const { service, asked } = setUp();
  const [first, second, third] = await Promise.all([
    service.arrival(RIDE, DEVICE),
    service.arrival({ ...RIDE, arrivalStop: "湖大德智园学生公寓" }, DEVICE),
    service.arrival({ ...RIDE, departureStop: "坡子街" }, DEVICE),
  ]);
  assert.equal(first.etaSeconds, 333);
  assert.deepEqual(second, first);
  assert.deepEqual(third, { provider: "CHELAILE" });
  assert.equal(asked("nSearch.action").length, 1);
  assert.deepEqual(asked("lineDetail.action").map((url) => url.searchParams.get("targetOrder")), ["0", "0", "4"]);
});

test("short memory evicts the oldest and expires on its own clock", () => {
  let now = 0;
  const cache = new ShortMemory<number>({ maxEntries: 2, ttlMillis: 30, clock: () => now });
  cache.set("a", 1);
  cache.set("b", 2);
  now = 10;
  cache.set("a", 3);
  cache.set("c", 4);
  assert.equal(cache.get("b"), undefined);
  assert.equal(cache.get("a")?.value, 3);
  now = 41;
  assert.equal(cache.get("a"), undefined);
});

test("an answer outlives a failing source for 45 seconds and no longer", async () => {
  const { service, answerWith, pass } = setUp();
  await service.arrival(RIDE, DEVICE);
  answerWith(() => new Response("broken", { status: 500 }));
  pass(45 * SECOND);
  const stale = await service.arrival(RIDE, DEVICE);
  assert.equal(stale.etaSeconds, 288);
  assert.equal(stale.observedAt, "2026-12-28T01:00:00.000Z");
  pass(SECOND);
  await assert.rejects(service.arrival(RIDE, DEVICE), hasCode("UPSTREAM_UNAVAILABLE"));
});

test("a line whose stops have changed is looked for again", async () => {
  const { service, answerWith, asked, pass } = setUp();
  await service.arrival(RIDE, DEVICE);
  answerWith(changsha((data) => {
    data.stations = [{ order: 1, sn: "新起点" }, ...data.stations.map((stop: any) => ({ ...stop, order: stop.order + 1 }))];
    data.targetOrder = 14;
    data.buses = [bus(12, [{ order: 14, travelTime: 60 }])];
  }));
  pass(11 * SECOND);
  assert.equal((await service.arrival(RIDE, DEVICE)).etaSeconds, 60);
  assert.deepEqual(asked("lineDetail.action").slice(2).map((url) => url.searchParams.get("targetOrder")), ["13", "0", "0"]);
});

test("the day's requests are limited for each device and for all, and answers from memory are free", async () => {
  const perDevice = setUp(CHANGSHA, { startsPerSecond: 1_000, daily: 100, deviceDaily: 4 });
  assert.equal((await perDevice.service.arrival(RIDE, DEVICE)).etaSeconds, 333);
  assert.equal((await perDevice.service.arrival(RIDE, DEVICE)).etaSeconds, 333);
  perDevice.pass(HOUR);
  await assert.rejects(perDevice.service.arrival(RIDE, DEVICE), hasCode("QUOTA_EXHAUSTED"));
  assert.equal((await perDevice.service.arrival(RIDE, { device: "device-two" })).etaSeconds, 333);
  const shared = setUp(CHANGSHA, { startsPerSecond: 1_000, daily: 3, deviceDaily: 100 });
  await assert.rejects(shared.service.arrival(RIDE, DEVICE), hasCode("QUOTA_EXHAUSTED"));
  assert.deepEqual(CHELAILE_H5_LIMITS, { startsPerSecond: 2, daily: 2_000, deviceDaily: 600 });
});

const HEADERS = {
  authorization: "Bearer token",
  "x-anitabi-app-version": "0.5.0",
  "x-anitabi-region-data-version": "regions",
};

function api(transitLive?: TransitLiveProvider) {
  const events: SafeLogEvent[] = [];
  const app = buildApp({
    auth: {
      verify: async (token: string) => {
        if (token !== "token") throw new ApiError("UNAUTHENTICATED");
        return "anonymous-uid";
      },
    } as AppDependencies["auth"],
    routes: {} as AppDependencies["routes"],
    quota: SqliteQuotaLedger.open(":memory:"),
    rateLimiter: new TokenBucketLimiter({ ipCapacity: 100, ipRefillPerSecond: 100, ipHmacKey: new Uint8Array(32).fill(3) }),
    logger: { write: (event) => events.push(event) },
    allowInsecureForTests: true,
    deviceKey: (uid) => `key-of-${uid}`,
    v3: {
      routing: { regionDataVersion: "regions" } as NonNullable<AppDependencies["v3"]>["routing"] & object,
      minimumAppVersion: "0.4.0",
      googleAvailable: true,
      amapAvailable: true,
    },
    ...(transitLive === undefined ? {} : { transitLive }),
  });
  const ask = (payload: object, headers: Record<string, string> = HEADERS) =>
    app.inject({ method: "POST", url: "/v3/transit/live", headers, payload });
  return { app, ask, events };
}

test("the API answers signed-in apps, tells the service the device, and logs nothing of the ride", async () => {
  const callers: unknown[] = [];
  const { service } = setUp();
  const { app, ask, events } = api({
    arrival: (request, caller) => {
      callers.push(caller);
      return service.arrival(request, caller);
    },
  });
  const answer = await ask(RIDE);
  assert.equal(answer.statusCode, 200);
  assert.deepEqual(Object.keys(answer.json()).sort(), ["etaSeconds", "observedAt", "provider", "stopsAway"]);
  assert.deepEqual(callers, [{ device: "key-of-anonymous-uid" }]);
  assert.doesNotMatch(JSON.stringify(events), /156|后湖路|28\.17/);
  const { authorization: _authorization, ...unsigned } = HEADERS;
  assert.equal((await ask(RIDE, unsigned)).statusCode, 401);
  assert.equal((await ask(RIDE, { ...HEADERS, "x-anitabi-app-version": "0.3.0" })).statusCode, 426);
  assert.equal((await ask(RIDE, { ...HEADERS, "x-anitabi-region-data-version": "old" })).statusCode, 409);
  await app.close();
});

test("the API refuses a ride that is not well described", async () => {
  const { app, ask } = api({ arrival: () => assert.fail("must not be asked") });
  const { arrivalStop: _arrivalStop, ...incomplete } = RIDE;
  for (const body of [
    incomplete,
    { ...RIDE, lineId: "hidden" },
    { ...RIDE, boarding: { ...RIDE.boarding, height: 3 } },
    { ...RIDE, direction: " " },
    { ...RIDE, lineName: "" },
    { ...RIDE, lineName: " " },
    { ...RIDE, departureStop: "站".repeat(81) },
    { ...RIDE, boarding: { latitude: 91, longitude: 0 } },
  ]) {
    const answer = await ask(body);
    assert.equal(answer.statusCode, 400);
    assert.equal(answer.json().error.code, "INVALID_ARGUMENT");
  }
  await app.close();
});

test("the API is unavailable while the source is switched off", async () => {
  const { app, ask } = api();
  const answer = await ask(RIDE);
  assert.equal(answer.statusCode, 503);
  assert.equal(answer.json().error.code, "BACKEND_UNAVAILABLE");
  await app.close();
});
