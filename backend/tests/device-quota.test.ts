import assert from "node:assert/strict";
import { test } from "node:test";
import Database from "better-sqlite3";
import type { MatrixRequest, NormalizedRoute, RouteRequest } from "../src/contract.js";
import type { RoutesProvider } from "../src/google/routes.js";
import {
  QUOTA_LIMITS,
  SqliteQuotaLedger,
  type LedgerHealth,
  type QuotaLedger,
  type QuotaLimits,
  type QuotaReservation,
  type QuotaReservationResult,
  type UpstreamReservation,
  type UpstreamUsageLedger,
} from "../src/quota/ledger.js";
import { V2RoutingService, type AmapRoutesProvider } from "../src/routing/service.js";
import { syntheticRegionClassifier } from "./region-fixture.js";

const DEVICE_A = "a".repeat(64);
const DEVICE_B = "b".repeat(64);
const LIMITS: QuotaLimits = {
  matrix: { monthly: 1_000, deviceDaily: 100 },
  route: { monthly: 5, deviceDaily: 3 },
  navigation: { monthly: 50, deviceDaily: 10 },
};
// Synthetic region squares from region-fixture.ts.
const OTHER = [
  { latitude: 50, longitude: 10 },
  { latitude: 50.1, longitude: 10.1 },
  { latitude: 50.2, longitude: 10.2 },
];
const CHINA = [
  { latitude: 15, longitude: -55 },
  { latitude: 15.1, longitude: -54.9 },
  { latitude: 15.2, longitude: -54.8 },
];

test("configured limits replace the defaults, which stay today's", () => {
  assert.deepEqual(
    Object.fromEntries(Object.entries(QUOTA_LIMITS).map(([bucket, limit]) => [bucket, limit.monthly])),
    { matrix: 9_000, route: 9_000, navigation: 900 },
  );
  const ledger = new SqliteQuotaLedger(new Database(":memory:"), undefined, LIMITS);
  const now = new Date("2026-12-21T00:00:00Z");
  ledger.reserve({ bucket: "route", units: 5, now });
  assert.throws(() => ledger.reserve({ bucket: "route", units: 1, now }), hasCode("QUOTA_EXHAUSTED"));
  ledger.close();
});

test("each device has its own UTC day, next to the shared month", () => {
  const ledger = new SqliteQuotaLedger(new Database(":memory:"), undefined, LIMITS);
  const day = new Date("2026-12-21T23:59:59Z");
  ledger.reserve({ bucket: "route", units: 3, device: DEVICE_A, now: day });
  assert.throws(
    () => ledger.reserve({ bucket: "route", units: 1, device: DEVICE_A, now: day }),
    hasCode("QUOTA_EXHAUSTED"),
  );
  // The refused request took nothing from the month: two are left, and device B may use them.
  assert.equal(ledger.reserve({ bucket: "route", units: 1, device: DEVICE_B, now: day }).monthlyRemaining, 1);
  // The next UTC day device A starts again, but the month is what stops it now.
  const nextDay = new Date("2026-12-22T00:00:00Z");
  ledger.reserve({ bucket: "route", units: 1, device: DEVICE_A, now: nextDay });
  assert.throws(
    () => ledger.reserve({ bucket: "route", units: 1, device: DEVICE_A, now: nextDay }),
    hasCode("QUOTA_EXHAUSTED"),
  );
  // Buckets are counted apart, and a request without a device only meets the month.
  ledger.reserve({ bucket: "matrix", units: 100, device: DEVICE_A, now: day });
  ledger.reserve({ bucket: "matrix", units: 500, now: day });
  ledger.close();
});

test("a device key that is not a digest is refused", () => {
  const ledger = new SqliteQuotaLedger(new Database(":memory:"), undefined, LIMITS);
  for (const device of ["uid-in-the-clear", "A".repeat(64), "a".repeat(63)]) {
    assert.throws(() => ledger.reserve({ bucket: "route", units: 1, device }), hasCode("INVALID_ARGUMENT"));
  }
  ledger.close();
});

test("device days before yesterday are forgotten, and old UID rows are left as they are", () => {
  const database = new Database(":memory:");
  const ledger = new SqliteQuotaLedger(database, undefined, LIMITS);
  const insert = database.prepare(
    "INSERT INTO quota_usage(dimension, bucket, subject, period, used) VALUES ('uid', 'route', ?, ?, 1)",
  );
  insert.run("legacy-uid", "2026-07-31");
  insert.run(`d1:${DEVICE_B}`, "2026-12-19");
  insert.run(`d1:${DEVICE_B}`, "2026-12-20");
  ledger.reserve({ bucket: "route", units: 1, device: DEVICE_A, now: new Date("2026-12-21T08:00:00Z") });
  const rows = database
    .prepare("SELECT subject, period FROM quota_usage WHERE dimension = 'uid' ORDER BY period")
    .all();
  assert.deepEqual(rows, [
    { subject: "legacy-uid", period: "2026-07-31" },
    { subject: `d1:${DEVICE_B}`, period: "2026-12-20" },
    { subject: `d1:${DEVICE_A}`, period: "2026-12-21" },
  ]);
  ledger.close();
});

test("limits that are not positive integers keep the ledger closed", () => {
  for (const broken of [
    { ...LIMITS, matrix: { monthly: 0, deviceDaily: 1 } },
    { ...LIMITS, route: { monthly: 1, deviceDaily: 1.5 } },
  ]) {
    assert.throws(() => new SqliteQuotaLedger(new Database(":memory:"), undefined, broken), hasCode("BACKEND_UNAVAILABLE"));
  }
});

test("without the cache a server reserves n·(n−1) elements when the first point is only a start", async () => {
  const fixture = createService();
  await fixture.service.matrix({ ...matrix(OTHER), firstIsOriginOnly: true }, { device: DEVICE_A });
  await fixture.service.matrix(matrix(OTHER));
  assert.deepEqual(fixture.ledger.reservations, [
    { bucket: "matrix", units: 6, device: DEVICE_A },
    { bucket: "matrix", units: 9 },
  ]);
  assert.deepEqual(fixture.google.matrices.map((request) => request.firstIsOriginOnly), [true, undefined]);
});

test("AMap answers its full square and spends no Google quota, whatever the field says", async () => {
  const fixture = createService();
  const response = await fixture.service.matrix({ ...matrix(CHINA), firstIsOriginOnly: true });
  assert.equal(response.provider, "AMAP");
  assert.equal(response.elements.length, 9);
  assert.deepEqual(fixture.ledger.reservations, []);
  assert.equal(fixture.google.matrices.length, 0);
});

test("navigation and routes count against the device that asked", async () => {
  const fixture = createService();
  fixture.service.reserveNavigation({ origin: OTHER[0]!, destinations: [OTHER[1]!, OTHER[2]!] }, { device: DEVICE_B });
  await fixture.service.route({ mode: "WALK", locations: OTHER }, { device: DEVICE_B });
  assert.deepEqual(fixture.ledger.reservations, [
    { bucket: "navigation", units: 2, device: DEVICE_B },
    { bucket: "route", units: 1, device: DEVICE_B },
  ]);
});

function createService() {
  const ledger = new RecordingLedger();
  const google = new RecordingGoogle();
  const service = new V2RoutingService({
    regions: syntheticRegionClassifier(),
    google,
    amap: new SquareAmap(),
    googleQuota: ledger,
    upstreamQuota: ledger,
  });
  return { service, ledger, google };
}

function matrix(coordinates: MatrixRequest["coordinates"]): MatrixRequest {
  return { mode: "DRIVE", coordinates, objective: "FASTEST" };
}

function square(count: number) {
  return Array.from({ length: count * count }, (_, index) => ({
    originIndex: Math.floor(index / count),
    destinationIndex: index % count,
    status: "OK" as const,
    distanceMeters: index,
    durationSeconds: index,
  }));
}

class RecordingLedger implements QuotaLedger, UpstreamUsageLedger {
  readonly reservations: QuotaReservation[] = [];

  reserve(reservation: QuotaReservation): QuotaReservationResult {
    this.reservations.push(reservation);
    return { monthlyUsed: reservation.units, monthlyRemaining: 1_000 };
  }

  health(): LedgerHealth {
    return { healthy: true, billingEnabled: true };
  }

  reserveAmap(_reservations: readonly UpstreamReservation[]): void {}

  amapHealth() {
    return { healthy: true, configured: true, billingEnabled: true };
  }

  close(): void {}
}

class RecordingGoogle implements RoutesProvider {
  readonly matrices: MatrixRequest[] = [];

  async matrix(request: MatrixRequest) {
    this.matrices.push(request);
    return { elements: square(request.coordinates.length) };
  }

  async route(request: RouteRequest): Promise<NormalizedRoute> {
    return { distanceMeters: 1, durationSeconds: 1, legs: request.locations.slice(1).map(() => ({ distanceMeters: 1, durationSeconds: 1, steps: [] })) };
  }
}

class SquareAmap implements AmapRoutesProvider {
  async matrix(request: MatrixRequest) {
    return { elements: square(request.coordinates.length) };
  }

  async route(): Promise<NormalizedRoute> {
    return { distanceMeters: 1, durationSeconds: 1, legs: [] };
  }

  usageForMatrix(): readonly UpstreamReservation[] {
    return [{ bucket: "distance", units: 3 }];
  }

  usageForRoute(): readonly UpstreamReservation[] {
    return [{ bucket: "route", units: 1 }];
  }
}

function hasCode(code: string): (error: unknown) => boolean {
  return (error) => typeof error === "object" && error !== null && "code" in error && error.code === code;
}
