import assert from "node:assert/strict";
import { inspect } from "node:util";
import { setTimeout as delay } from "node:timers/promises";
import { test } from "node:test";
import { CityCodeCache } from "../src/amap/city-cache.js";
import {
  AMAP_CONVERT_URL,
  AMAP_REVERSE_GEOCODE_URL,
  AMAP_TRANSIT_URL,
  AmapRoutesClient,
} from "../src/amap/routes.js";
import { AMAP_LINE_NOTICES_URL } from "../src/amap/line-notices.js";
import type { Coordinate, RouteRequest } from "../src/contract.js";

const PLACE_A = { latitude: 30.123456, longitude: 110.654321 };
const PLACE_B = { latitude: 30.2, longitude: 110.7 };
const PLACE_C = { latitude: 30.3, longitude: 110.8 };
const DAY_MILLIS = 24 * 60 * 60 * 1_000;

test("a city is remembered for a day for the same six-decimal coordinate only", () => {
  let now = 0;
  const cache = new CityCodeCache({ clock: () => now });
  cache.set(PLACE_A, "0717");
  assert.equal(cache.get({ ...PLACE_A }), "0717");
  assert.equal(cache.get({ latitude: 30.1234564, longitude: 110.6543211 }), "0717");
  assert.equal(cache.get({ ...PLACE_A, latitude: 30.123457 }), undefined);
  now = DAY_MILLIS - 1;
  assert.equal(cache.get(PLACE_A), "0717");
  now = DAY_MILLIS;
  assert.equal(cache.get(PLACE_A), undefined);
  now = 0;
  assert.equal(cache.get(PLACE_A), undefined);
});

test("a city nobody asks for again is gone once its time is up", async () => {
  const cache = new CityCodeCache({ ttlMillis: 30 });
  cache.set(PLACE_A, "1");
  await delay(15);
  cache.set(PLACE_B, "2");
  assert.equal(heldEntries(cache), 2);
  for (let waited = 0; heldEntries(cache) > 0 && waited < 2_000; waited += 5) await delay(5);
  assert.equal(heldEntries(cache), 0);
});

/** Looks inside on purpose: asking the cache would itself drop an expired entry. */
function heldEntries(cache: CityCodeCache): number {
  return (cache as unknown as { entries: ReadonlyMap<string, unknown> }).entries.size;
}

test("the cache stays within its size and lets the oldest entry go", () => {
  const cache = new CityCodeCache({ maxEntries: 2 });
  cache.set(PLACE_A, "1");
  cache.set(PLACE_B, "2");
  cache.set(PLACE_A, "3");
  cache.set(PLACE_C, "4");
  assert.equal(cache.get(PLACE_B), undefined);
  assert.equal(cache.get(PLACE_A), "3");
  assert.equal(cache.get(PLACE_C), "4");
});

test("the cache holds a keyed digest and no coordinate", () => {
  const caches = [new CityCodeCache(), new CityCodeCache()];
  const contents = caches.map((cache) => {
    cache.set(PLACE_A, "0717");
    return inspect(cache, { depth: 10, showHidden: true });
  });
  for (const content of contents) {
    assert.doesNotMatch(content, /30\.12|110\.65/);
  }
  const digests = contents.map((content) => /'([\w-]{43})'/.exec(content)?.[1]);
  assert.ok(digests[0] !== undefined && digests[1] !== undefined);
  assert.notEqual(digests[0], digests[1]);
});

test("each stretch of a trip looks up only the cities not seen yet and reserves exactly that", async () => {
  const fixture = transitClient();
  const trip = [PLACE_A, PLACE_B, PLACE_C, PLACE_A];
  const geocodes: number[] = [];
  for (let index = 0; index + 1 < trip.length; index += 1) {
    const request = transitRequest(trip[index] as Coordinate, trip[index + 1] as Coordinate);
    const reserved = units(fixture.client, request);
    const before = fixture.geocodeCalls();
    await fixture.client.route(request);
    assert.equal(fixture.geocodeCalls() - before, reserved);
    geocodes.push(reserved);
  }
  assert.deepEqual(geocodes, [2, 1, 0]);
  assert.equal(units(fixture.client, transitRequest(PLACE_A, PLACE_B), "conversion"), 1);
  assert.equal(fixture.conversionCalls(), 3);
  assert.equal(fixture.transitCalls(), 3);
});

test("a city that expires after the reservation costs no unreserved call", async () => {
  let now = 0;
  const fixture = transitClient(new CityCodeCache({ clock: () => now }));
  await fixture.client.route(transitRequest(PLACE_A, PLACE_B));
  const request = transitRequest(PLACE_A, PLACE_B);
  assert.equal(units(fixture.client, request), 0);
  now = DAY_MILLIS;
  await fixture.client.route(request);
  assert.equal(fixture.geocodeCalls(), 2);
  assert.equal(units(fixture.client, transitRequest(PLACE_A, PLACE_B)), 2);
});

test("a failed lookup is not remembered", async () => {
  const fixture = transitClient(undefined, { failFirstGeocode: true });
  await assert.rejects(fixture.client.route(transitRequest(PLACE_A, PLACE_A)));
  await fixture.client.route(transitRequest(PLACE_B, PLACE_C));
  assert.equal(fixture.transitCalls(), 1);
});

function transitRequest(from: Coordinate, to: Coordinate): RouteRequest {
  return { mode: "TRANSIT", locations: [from, to], departureTime: "2026-08-09T00:30:00Z" };
}

function units(client: AmapRoutesClient, request: RouteRequest, kind = "geocode"): number {
  return client.usageForRoute(request).find(({ bucket }) => bucket === kind)?.units ?? 0;
}

function transitClient(cityCodes?: CityCodeCache, options: { failFirstGeocode?: boolean } = {}): Readonly<{
  client: AmapRoutesClient;
  conversionCalls: () => number;
  geocodeCalls: () => number;
  transitCalls: () => number;
}> {
  let conversionCalls = 0;
  let geocodeCalls = 0;
  let transitCalls = 0;
  const client = new AmapRoutesClient({
    apiKey: "0".repeat(32),
    signingSecret: "1".repeat(32),
    requestStartsPerSecond: 1_000,
    ...(cityCodes === undefined ? {} : { cityCodes }),
    fetch: async (input) => {
      const url = new URL(String(input));
      const endpoint = `${url.origin}${url.pathname}`;
      if (endpoint === AMAP_CONVERT_URL) {
        conversionCalls += 1;
        return amapJson({ locations: (url.searchParams.get("locations") ?? "").replaceAll("|", ";") });
      }
      if (endpoint === AMAP_REVERSE_GEOCODE_URL) {
        geocodeCalls += 1;
        if (options.failFirstGeocode === true && geocodeCalls === 1) return new Response(null, { status: 503 });
        return amapJson({ regeocode: { addressComponent: { citycode: "0717", adcode: "420500" } } });
      }
      if (endpoint === AMAP_LINE_NOTICES_URL) return amapJson({ route: { transits: [] } });
      assert.equal(endpoint, AMAP_TRANSIT_URL);
      assert.equal(url.searchParams.get("city1"), "0717");
      assert.equal(url.searchParams.get("city2"), "0717");
      transitCalls += 1;
      return amapJson(rideResponse());
    },
  });
  return {
    client,
    conversionCalls: () => conversionCalls,
    geocodeCalls: () => geocodeCalls,
    transitCalls: () => transitCalls,
  };
}

function rideResponse(): Record<string, unknown> {
  const line = { name: "Line", distance: "900", polyline: { polyline: "110,30;110.01,30.01" } };
  return {
    route: {
      transits: [{ distance: "900", cost: { duration: "600" }, segments: [{ bus: { buslines: [line] } }] }],
    },
  };
}

function amapJson(body: Record<string, unknown>): Response {
  return Response.json({ status: "1", infocode: "10000", ...body });
}
