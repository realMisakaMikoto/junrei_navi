import assert from "node:assert/strict";
import { mkdirSync, mkdtempSync, rmSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { test } from "node:test";
import type { Coordinate, MatrixRequest, NormalizedRoute, RouteRequest } from "../src/contract.js";
import { ApiError } from "../src/errors.js";
import { decodePolyline, encodePolyline } from "../src/geo/polyline.js";
import { GoogleRoutesClient, type RoutesProvider } from "../src/google/routes.js";
import { AmapRoutesClient } from "../src/amap/routes.js";
import type { SafeLogEvent } from "../src/logging.js";
import { AccessCodeVerifier } from "../src/own/access.js";
import { buildOwnApp } from "../src/own/app.js";
import { loadOwnConfig, OWN_SERVER_AMAP_LIMITS } from "../src/own/config.js";
import { OwnRouting } from "../src/own/routing.js";
import { SqliteQuotaLedger, type UpstreamReservation } from "../src/quota/ledger.js";
import { TokenBucketLimiter } from "../src/rate-limit.js";
import type { AmapRoutesProvider } from "../src/routing/service.js";
import type { TransitousRoutesProvider } from "../src/transitous/routes.js";

const CODE = "TEST_ONLY-".repeat(4);
const FRIEND_CODE = "TEST_ONLY_friend".repeat(3);
const PLACES: Coordinate[] = [
  { latitude: 35, longitude: 139 },
  { latitude: 35.1, longitude: 139.1 },
];
/** A minute's walk apart. */
const NEARBY: Coordinate[] = [PLACES[0]!, { latitude: 35.001, longitude: 139 }];

test("an access code lets in whoever has it, and nothing else does", async () => {
  const verifier = AccessCodeVerifier.fromText(`# mine\n${CODE}\r\n\n  ${FRIEND_CODE} a friend\n`);
  await verifier.verify(CODE);
  await verifier.verify(FRIEND_CODE);
  for (const wrong of ["", CODE.slice(1), `${CODE}x`, CODE.toLowerCase(), "a friend", "# mine"]) {
    await assert.rejects(verifier.verify(wrong), { code: "UNAUTHENTICATED" });
  }
});

test("a file without a usable code stops the start and does not show what is in it", () => {
  for (const text of ["", "# nobody\n\n", "short", `${CODE}\nshort-one`, `${"a".repeat(31)}!`]) {
    assert.throws(() => AccessCodeVerifier.fromText(text), (error: Error) => {
      assert.match(error.message, /^The access code file/);
      assert.ok(!error.message.includes("short") || error.message.includes("too short"));
      return !error.message.includes(CODE);
    });
  }
});

test("only the access codes have to be there; each key switches on its own provider", () => {
  withSecrets({}, (environment) => {
    assert.throws(() => loadOwnConfig(environment), /access-codes is missing or empty/);
  });
  withSecrets({ "access-codes": CODE }, (environment) => {
    const config = loadOwnConfig(environment);
    assert.equal(config.googleApiKey, undefined);
    assert.equal(config.amapApiKey, undefined);
    assert.match(config.transitous?.userAgent ?? "", /junrei_navi/);
    assert.equal(loadOwnConfig({ ...environment, ANITABI_TRANSITOUS_ENABLED: "0" }).transitous, undefined);
  });
  withSecrets({ "access-codes": CODE, "google-api-key": " TEST_ONLY_google_key\n", "amap-web-key": "\n" }, (environment) => {
    const config = loadOwnConfig(environment);
    assert.equal(config.googleApiKey, "TEST_ONLY_google_key");
    assert.equal(config.amapApiKey, undefined);
  });
  withSecrets({ "access-codes": CODE, "amap-web-key": "TEST_ONLY two keys in one file" }, (environment) => {
    assert.throws(() => loadOwnConfig(environment), (error: Error) => error.message === "amap-web-key does not hold one key");
  });
  withSecrets({ "access-codes": CODE }, (environment) => {
    // A folder in its place cannot be read, as a file of another user cannot.
    mkdirSync(join(environment["ANITABI_OWN_SECRETS"]!, "google-api-key"));
    assert.throws(() => loadOwnConfig(environment), /google-api-key cannot be read/);
  });
  withSecrets({ "access-codes": CODE }, (environment) => {
    assert.throws(() => loadOwnConfig({ ...environment, ANITABI_PORT: "0" }), /ANITABI_PORT/);
  });
});

test("the AMap limits together stay below the free calls of a personal key", () => {
  const monthly = Object.values(OWN_SERVER_AMAP_LIMITS).reduce((sum, limit) => sum + limit.monthly, 0);
  assert.ok(monthly < 150_000);
});

test("every POST needs HTTPS, an access code and an app that knows this kind of server", async () => {
  const fixture = createOwnApp({ allowInsecureForTests: false });
  try {
    const https = { "x-forwarded-proto": "https" };
    const plain = await fixture.app.inject(ask("/v3/access", {}));
    // Not INVALID_ARGUMENT, which the app would take for a fault in the trip.
    assert.deepEqual([plain.statusCode, plain.json().error.code], [503, "BACKEND_UNAVAILABLE"]);
    const allowed = await fixture.app.inject(ask("/v3/access", {}, https));
    assert.equal(allowed.statusCode, 200);
    const stranger = await fixture.app.inject(ask("/v3/access", {}, { ...https, authorization: `Bearer ${FRIEND_CODE}` }));
    assert.equal(stranger.statusCode, 401);
    const silent = await fixture.app.inject({ method: "POST", url: "/v3/access", headers: https, payload: {} });
    assert.equal(silent.statusCode, 401);
    const old = await fixture.app.inject(ask("/v3/access", {}, { ...https, "x-anitabi-app-version": "0.4.4" }));
    assert.equal(old.statusCode, 426);
  } finally {
    await fixture.close();
  }
});

test("nobody gets around the rate limit by making up where they come from", async () => {
  const fixture = createOwnApp({ requestsAtOnce: 2 });
  try {
    const from = (address: string) => fixture.app.inject(ask("/v3/access", {}, { "x-forwarded-for": address }));
    // The last address is the one the proxy in front of the server added itself.
    assert.equal((await from("10.0.0.1, 203.0.113.9")).statusCode, 200);
    assert.equal((await from("10.0.0.2, 203.0.113.9")).statusCode, 200);
    assert.equal((await from("10.0.0.3, 203.0.113.9")).statusCode, 429);
    assert.equal((await from("10.0.0.3, 203.0.113.10")).statusCode, 200);
  } finally {
    await fixture.close();
  }
});

test("the access check tells which providers there are keys for, without region data", async () => {
  const all = createOwnApp();
  const onlyAmap = createOwnApp({ google: false, transitous: false });
  try {
    assert.deepEqual((await all.app.inject(ask("/v3/access", {}))).json(), {
      apiVersion: "3",
      providers: { google: "enabled", amap: "enabled", transitous: "enabled" },
    });
    assert.deepEqual((await onlyAmap.app.inject(ask("/v3/access", {}))).json().providers, {
      google: "disabled",
      amap: "enabled",
      transitous: "disabled",
    });
    assert.equal((await all.app.inject(ask("/v3/access", { extra: 1 }))).statusCode, 400);
  } finally {
    await all.close();
    await onlyAmap.close();
  }
});

test("the app's word decides the provider, and its region data version goes back as it came", async () => {
  const fixture = createOwnApp();
  try {
    const route = (provider: string, mode: string) =>
      fixture.app.inject(ask("/v3/route", { mode, locations: PLACES }, { "x-anitabi-provider": provider }));
    for (const [provider, mode] of [["GOOGLE", "WALK"], ["GOOGLE", "TRANSIT"], ["AMAP", "DRIVE"], ["TRANSITOUS", "TRANSIT"]] as const) {
      const answer = await route(provider, mode);
      assert.equal(answer.statusCode, 200, `${provider} ${mode}`);
      assert.equal(answer.json().provider, provider);
      assert.equal(answer.json().coordinateSystem, "WGS84");
      assert.equal(answer.json().regionDataVersion, "app-regions-7");
    }
    assert.deepEqual([fixture.calls.google, fixture.calls.amap, fixture.calls.transitous], [2, 1, 1]);

    const matrix = await fixture.app.inject(ask(
      "/v3/matrix",
      { mode: "WALK", coordinates: PLACES, objective: "FASTEST" },
      { "x-anitabi-provider": "AMAP" },
    ));
    assert.equal(matrix.json().provider, "AMAP");
    assert.equal((await route("TRANSITOUS", "WALK")).statusCode, 400);
    assert.equal((await route("OSM", "WALK")).statusCode, 400);
    const unnamed = ask("/v3/route", { mode: "WALK", locations: PLACES });
    assert.equal((await fixture.app.inject(unnamed)).statusCode, 400);
    const noVersion = ask("/v3/route", { mode: "WALK", locations: PLACES }, { "x-anitabi-provider": "GOOGLE" });
    delete noVersion.headers["x-anitabi-region-data-version"];
    assert.equal((await fixture.app.inject(noVersion)).statusCode, 400);
  } finally {
    await fixture.close();
  }
});

test("an own server of this version takes the v3 matrix field and counts n·(n−1) Google elements", async () => {
  const fixture = createOwnApp();
  try {
    const matrix = await fixture.app.inject(ask(
      "/v3/matrix",
      { mode: "WALK", coordinates: PLACES, objective: "FASTEST", firstIsOriginOnly: true },
      { "x-anitabi-provider": "GOOGLE" },
    ));
    assert.equal(matrix.statusCode, 200);
    assert.equal(fixture.calls.google, 1);
    assert.equal(fixture.matrixUsed(), PLACES.length * (PLACES.length - 1));
  } finally {
    await fixture.close();
  }
});

test("a provider without a key is refused by name and counts nothing", async () => {
  const fixture = createOwnApp({ google: false, amap: false });
  try {
    for (const provider of ["GOOGLE", "AMAP"]) {
      const answer = await fixture.app.inject(ask(
        "/v3/route",
        { mode: "WALK", locations: PLACES },
        { "x-anitabi-provider": provider },
      ));
      assert.equal(answer.statusCode, 503);
      assert.equal(answer.json().error.code, "PROVIDER_DISABLED");
    }
    // Close by, a walk would be asked for first. Without a key for walks it is left out.
    const ride = await fixture.app.inject(ask(
      "/v3/route",
      { mode: "TRANSIT", locations: NEARBY },
      { "x-anitabi-provider": "TRANSITOUS", "x-anitabi-walk-fallback": "1" },
    ));
    assert.equal(ride.json().provider, "TRANSITOUS");
    assert.equal(ride.json().servedMode, undefined);
    assert.equal(fixture.calls.google, 0);
  } finally {
    await fixture.close();
  }
});

test("where there is no ride, the walk is served as on the official server", async () => {
  const fixture = createOwnApp({ ride: false });
  try {
    const request = { mode: "TRANSIT", locations: PLACES };
    const headers = { "x-anitabi-provider": "TRANSITOUS", "x-anitabi-walk-fallback": "1" };
    const walk = await fixture.app.inject(ask("/v3/route", request, headers));
    assert.equal(walk.json().servedMode, "WALK");
    assert.equal(walk.json().provider, "GOOGLE");
    const unasked = await fixture.app.inject(ask("/v3/route", request, { "x-anitabi-provider": "TRANSITOUS" }));
    assert.equal(unasked.json().error.code, "NO_ROUTE");
  } finally {
    await fixture.close();
  }
});

test("the older interfaces and the official bookkeeping are not there", async () => {
  const fixture = createOwnApp();
  try {
    for (const url of ["/v1/route", "/v2/route", "/v2/matrix", "/v1/navigation/reserve"]) {
      assert.equal((await fixture.app.inject(ask(url, {}))).statusCode, 404, url);
    }
    for (const url of ["/v2/policy", "/v3/policy", "/v3/health"]) {
      assert.equal((await fixture.app.inject({ method: "GET", url })).statusCode, 404, url);
    }
    const health = await fixture.app.inject({ method: "GET", url: "/health" });
    assert.deepEqual([health.statusCode, health.json()], [200, { service: "ok" }]);
  } finally {
    await fixture.close();
  }
});

test("the log holds no code, place or address", async () => {
  const fixture = createOwnApp();
  try {
    await fixture.app.inject(ask("/v3/route", { mode: "WALK", locations: PLACES }, { "x-anitabi-provider": "GOOGLE" }));
    await fixture.app.inject(ask("/v3/access", {}, { authorization: "Bearer wrong" }));
    const log = JSON.stringify(fixture.log);
    assert.equal(fixture.log.length, 2);
    for (const secret of [CODE, "wrong", "139", "127.0.0.1", "GOOGLE"]) assert.ok(!log.includes(secret), secret);
  } finally {
    await fixture.close();
  }
});

test("Google and AMap take a plain API key", async () => {
  const google = new GoogleRoutesClient({
    apiKey: "TEST_ONLY_google_key",
    fetch: async (_input, init) => {
      const headers = new Headers(init?.headers);
      assert.equal(headers.get("x-goog-api-key"), "TEST_ONLY_google_key");
      assert.equal(headers.get("authorization"), null);
      assert.equal(headers.get("x-goog-user-project"), null);
      return Response.json({});
    },
  });
  await assert.rejects(google.route({ mode: "WALK", locations: PLACES }), { code: "NO_ROUTE" });
  assert.throws(() => new GoogleRoutesClient({ apiKey: "two words" }), /Google API key/);

  const asked: URL[] = [];
  const amap = new AmapRoutesClient({
    apiKey: "TEST_ONLY_amap_key",
    fetch: async (input) => {
      asked.push(new URL(String(input)));
      return Response.json({ status: "0", infocode: "10001" });
    },
  });
  await assert.rejects(amap.route({ mode: "WALK", locations: PLACES }), { code: "UPSTREAM_UNAVAILABLE" });
  assert.equal(asked[0]?.searchParams.get("key"), "TEST_ONLY_amap_key");
  assert.equal(asked[0]?.searchParams.has("sig"), false);
});

type OwnAppOptions = {
  google?: boolean;
  amap?: boolean;
  transitous?: boolean;
  ride?: boolean;
  allowInsecureForTests?: boolean;
  requestsAtOnce?: number;
};

function createOwnApp(options: OwnAppOptions = {}) {
  const calls = { google: 0, amap: 0, transitous: 0 };
  const log: SafeLogEvent[] = [];
  const quota = SqliteQuotaLedger.open(":memory:", OWN_SERVER_AMAP_LIMITS);
  let matrixUnits = 0;
  const countingQuota: typeof quota = {
    reserve: (reservation) => {
      const result = quota.reserve(reservation);
      if (reservation.bucket === "matrix") matrixUnits += reservation.units;
      return result;
    },
    health: () => quota.health(),
    close: () => quota.close(),
    reserveAmap: (reservations, now) => quota.reserveAmap(reservations, now),
    amapHealth: () => quota.amapHealth(),
  };
  const google = new FakeRoutes(() => { calls.google += 1; });
  const amap = new FakeRoutes(() => { calls.amap += 1; });
  const transitous: TransitousRoutesProvider = {
    route: async () => {
      calls.transitous += 1;
      if (options.ride === false) throw new ApiError("NO_ROUTE");
      return shapedRoute();
    },
  };
  const app = buildOwnApp({
    auth: AccessCodeVerifier.fromText(CODE),
    quota,
    rateLimiter: new TokenBucketLimiter({
      ipCapacity: options.requestsAtOnce ?? 100,
      ipRefillPerSecond: options.requestsAtOnce === undefined ? 100 : 0.001,
      ipHmacKey: new Uint8Array(32).fill(3),
    }),
    logger: { write: (event) => { log.push(event); } },
    allowInsecureForTests: options.allowInsecureForTests ?? true,
    minimumAppVersion: "0.5.0",
    routing: new OwnRouting({
      quota: countingQuota,
      ...(options.google === false ? {} : { google }),
      ...(options.amap === false ? {} : { amap }),
      ...(options.transitous === false ? {} : { transitous }),
    }),
  });
  return { app, calls, log, matrixUsed: () => matrixUnits, close: () => app.close() };
}

class FakeRoutes implements RoutesProvider, AmapRoutesProvider {
  constructor(private readonly onCall: () => void) {}

  async matrix(_request: MatrixRequest) {
    this.onCall();
    return { elements: [{ originIndex: 0, destinationIndex: 1, status: "OK" as const, distanceMeters: 1, durationSeconds: 1 }] };
  }

  async route(_request: RouteRequest): Promise<NormalizedRoute> {
    this.onCall();
    return shapedRoute();
  }

  usageForMatrix(): readonly UpstreamReservation[] {
    return [{ bucket: "distance", units: 1 }];
  }

  usageForRoute(): readonly UpstreamReservation[] {
    return [{ bucket: "route", units: 1 }];
  }
}

function shapedRoute(): NormalizedRoute {
  const encodedPolyline = encodePolyline(PLACES);
  assert.equal(decodePolyline(encodedPolyline).length, 2);
  return {
    distanceMeters: 1_000,
    durationSeconds: 600,
    encodedPolyline,
    legs: [{ distanceMeters: 1_000, durationSeconds: 600, encodedPolyline, steps: [] }],
  };
}

function ask(url: string, payload: object, headers: Record<string, string> = {}) {
  const defaults: Record<string, string> = {
    authorization: `Bearer ${CODE}`,
    "x-anitabi-app-version": "0.5.0",
    "x-anitabi-region-data-version": "app-regions-7",
  };
  return { method: "POST" as const, url, headers: { ...defaults, ...headers }, payload };
}

function withSecrets(files: Record<string, string>, check: (environment: NodeJS.ProcessEnv) => void): void {
  const directory = mkdtempSync(join(tmpdir(), "anitabi-own-"));
  try {
    for (const [name, text] of Object.entries(files)) writeFileSync(join(directory, name), text);
    check({ ANITABI_OWN_SECRETS: directory });
  } finally {
    rmSync(directory, { recursive: true, force: true });
  }
}
