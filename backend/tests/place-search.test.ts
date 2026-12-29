import assert from "node:assert/strict";
import test from "node:test";
import { buildApp, type AppDependencies } from "../src/app.js";
import { ApiError } from "../src/errors.js";
import { wgs84ToBd09Mc } from "../src/geo/bd09.js";
import { wgs84ToGcj02 } from "../src/geo/gcj02.js";
import type { SafeLogEvent } from "../src/logging.js";
import { SqliteQuotaLedger } from "../src/quota/ledger.js";
import { TokenBucketLimiter } from "../src/rate-limit.js";
import { baiduPlaces, googlePlaces, WebPlaceSearch, type PlaceSearch } from "../src/web/place-search.js";
import { SourceFault } from "../src/web/source-guard.js";

const home = { latitude: 39.914, longitude: 116.417 };
const japan = { latitude: 35.6896, longitude: 139.6917 };
const query = "新区 2-8-1 & 见面处#4";
const headers = {
  authorization: "Bearer test-credential",
  "x-anitabi-app-version": "0.6.2",
  "x-anitabi-region-data-version": "region",
};

function record(name: string, { latitude, longitude } = japan) {
  const poi = [];
  poi[9] = [null, null, latitude, longitude];
  poi[11] = name;
  poi[39] = "测试街道 2-8-1";
  const row = [];
  row[14] = poi;
  return row;
}

const google = (rows: unknown[]) => ")]}'\n" + JSON.stringify([[query, rows]]);
const response = (body: string) => new Response(body, { headers: { "Content-Type": "application/json" } });

test("a typed address or a meeting point is searched without referring to hotels or a GPS location", async () => {
  const urls: URL[] = [];
  const client = new WebPlaceSearch({
    google: true, baidu: false, classify: () => "JAPAN",
    fetch: async (url, init) => {
      urls.push(new URL(String(url)));
      assert.deepEqual(init?.headers, { accept: "application/json" });
      assert.equal(init?.redirect, "manual");
      assert.equal(init?.credentials, "omit");
      return response(google([[], record("见面处"), record("见面处"), record("第二候选")]));
    },
  });
  const result = await client.search({ query, source: "GOOGLE" }, { device: "redacted" });
  assert.equal(urls.length, 1);
  const url = urls[0]!;
  assert.equal(url.origin + url.pathname, "https://www.google.com/search");
  assert.equal(url.searchParams.get("tbm"), "map");
  assert.equal(url.searchParams.get("q"), query);
  assert.equal(url.searchParams.size, 4);
  assert.equal(result.status, "OK");
  assert.deepEqual(result.places.map((p) => p.name), ["见面处", "第二候选"]);
  assert.deepEqual(result.places[0], { name: "见面处", address: "测试街道 2-8-1", coordinate: japan });
  await assert.rejects(client.search({ query, source: "BAIDU" }, {}), { code: "PROVIDER_DISABLED" });
});

test("an empty search, invalid records and a provider schema change are distinct", () => {
  const classify = () => "JAPAN" as const;
  assert.deepEqual(googlePlaces(google([[]]), classify), []);
  assert.throws(() => googlePlaces(")]}'\n[]", classify), SourceFault);
  assert.throws(() => googlePlaces(google([record("", japan)]), classify), SourceFault);
  const many = [record("unsafe", { latitude: -110, longitude: 10 }),
    record("redacted\u202e"), ...Array.from({ length: 16 }, (_, i) => record("place" + i))];
  assert.deepEqual(googlePlaces(google(many), classify).map((p) => p.name),
    Array.from({ length: 8 }, (_, i) => "place" + i));
});

test("places in the mainland enter the same WGS84 flow as the existing route providers", () => {
  const mainland = () => "MAINLAND_CHINA" as const;
  const point = wgs84ToBd09Mc(home);
  const message = JSON.stringify({ result: { type: 2, error: 0 }, content: [
    { name: "见面处", addr: "试验巷", x: String(point.x), y: point.y },
  ] });
  const b = baiduPlaces(message, mainland);
  const g = googlePlaces(google([record("见面处", wgs84ToGcj02(home))]), mainland);
  for (const result of [b, g]) {
    assert.equal(result.length, 1);
    assert.ok(Math.abs(result[0]!.coordinate.latitude - home.latitude) < .00003);
    assert.ok(Math.abs(result[0]!.coordinate.longitude - home.longitude) < .00003);
  }
  assert.deepEqual(baiduPlaces(message, () => "JAPAN"), []);
  assert.deepEqual(baiduPlaces(JSON.stringify({ result: { type: 2, total: 0 } }), mainland), []);
});

test("a verification page or redirect pauses that source, without a retry, tracking or an automatic switch", async () => {
  for (const source of ["BAIDU", "GOOGLE"] as const) {
    const urls: URL[] = [];
    const client = new WebPlaceSearch({
      google: true, baidu: true, classify: () => "JAPAN",
      fetch: async (url) => {
        urls.push(new URL(String(url)));
        return source === "BAIDU"
          ? Response.json({ result: { anti_session: { need_recaptcha: true } }, content: [[]] })
          : new Response(null, { status: 302, headers: { location: "https://example.org" } });
      },
    });
    for (const word of [query, "换个词"]) {
      const result = await client.search({ query: word, source }, {});
      assert.deepEqual(result, { status: "CHECK_REQUIRED", source, places: [] });
    }
    assert.equal(urls.length, 1);
    assert.equal(urls[0]!.hostname, source === "BAIDU" ? "map.baidu.com" : "www.google.com");
    assert.equal(urls[0]!.searchParams.get(source === "BAIDU" ? "wd" : "q"), query);
  }
});

test("network failure stays unavailable, never reported as an empty list", async () => {
  const client = new WebPlaceSearch({
    google: true, baidu: false, classify: () => undefined,
    fetch: async () => { throw new DOMException("unavailable", "TimeoutError"); },
  });
  await assert.rejects(client.search({ source: "GOOGLE", query }, {}), { code: "UPSTREAM_UNAVAILABLE" });
});

function api(placeSearch?: PlaceSearch) {
  const events: SafeLogEvent[] = [];
  const app = buildApp({
    auth: { verify: async (token: string) => {
      if (token !== "test-credential") throw new ApiError("UNAUTHENTICATED");
      return "uid";
    } } as AppDependencies["auth"],
    routes: {} as AppDependencies["routes"],
    quota: SqliteQuotaLedger.open(":memory:"),
    rateLimiter: new TokenBucketLimiter({ ipCapacity: 100, ipRefillPerSecond: 100, ipHmacKey: new Uint8Array(32).fill(3) }),
    logger: { write: (e) => events.push(e) },
    allowInsecureForTests: true,
    deviceKey: () => "opaque",
    v3: {
      routing: { regionDataVersion: "region" } as NonNullable<AppDependencies["v3"]>["routing"] & object,
      minimumAppVersion: "0.4.0", googleAvailable: true, amapAvailable: true,
    },
    ...(placeSearch && { placeSearch }),
  });
  const ask = (payload: object, sent: Record<string, string> = headers) =>
    app.inject({ method: "POST", url: "/v3/places/search", headers: sent, payload });
  return { app, ask, events };
}

test("an authenticated, versioned, bounded query cannot forward URLs or private details to logs", async (t) => {
  let calls = 0;
  const { app, ask, events } = api({ search: async ({ source }, caller) => {
    calls++;
    assert.equal(caller.device, "opaque");
    return { source, status: "OK", places: [] };
  } });
  t.after(() => app.close());
  const payload = { query, source: "GOOGLE" };
  assert.equal((await ask(payload, {})).statusCode, 401);
  for (const bad of [{ url: "https://example.org" }, { source: "OTHER" }, { latitude: 40 }, { query: "a".repeat(121) }]) {
    assert.equal((await ask({ ...payload, ...bad })).statusCode, 400);
  }
  const result = await ask(payload);
  assert.equal(result.statusCode, 200);
  assert.equal(result.headers["cache-control"], "no-store");
  assert.equal(calls, 1);
  const log = JSON.stringify(events);
  for (const value of [query, "test-credential", "opaque", "example.org"]) assert.ok(!log.includes(value));
});
