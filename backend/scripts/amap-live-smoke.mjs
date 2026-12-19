import { readFileSync } from "node:fs";
import { performance } from "node:perf_hooks";
import { openAmapConnection } from "../dist/amap/connection.js";
import { AmapRoutesClient } from "../dist/amap/routes.js";
import { ApiError } from "../dist/errors.js";
import { haversineMeters } from "../dist/geo/distance.js";
import { wgs84ToGcj02 } from "../dist/geo/gcj02.js";

// AMap's conversion grows apart from the published transform with altitude: nothing at sea level,
// about 8 m at 4,500 m. Only city lookups and the shapes sent back use the published transform.
const MAX_LOW_DIFFERENCE_METERS = 1;
const MAX_HIGH_DIFFERENCE_METERS = 10;

const apiKey = readCredential(
  process.env.ANITABI_AMAP_API_KEY_FILE ?? "/run/anitabi-secrets/amap-web-key",
);
const signingSecret = readCredential(
  process.env.ANITABI_AMAP_SIGNATURE_SECRET_FILE ??
    "/run/anitabi-secrets/amap-signature-secret",
);
if (apiKey === signingSecret) fail("CREDENTIAL_REUSE");

const connection = openAmapConnection();
const client = new AmapRoutesClient({ apiKey, signingSecret, fetch: connection.fetch });
// Public places in Beijing, Shanghai, Chengdu, Guangzhou and Harbin, and one in Lhasa.
const lowFixtures = [
  { latitude: 39.9087, longitude: 116.3975 },
  { latitude: 31.2304, longitude: 121.4737 },
  { latitude: 30.6571, longitude: 104.0659 },
  { latitude: 23.1291, longitude: 113.2644 },
  { latitude: 45.8038, longitude: 126.535 },
];
const highFixture = { latitude: 29.6577, longitude: 91.1175 };
// The first and last are more than 5 km apart; each is within reach of the middle one.
const walkingMatrixFixture = [
  { latitude: 39.9087, longitude: 116.3975 },
  { latitude: 39.9251, longitude: 116.389 },
  { latitude: 39.96, longitude: 116.389 },
];
const fixtures = [
  {
    mode: "DRIVE",
    locations: [
      { latitude: 39.9087, longitude: 116.3975 },
      { latitude: 39.8822, longitude: 116.4066 },
    ],
  },
  {
    mode: "WALK",
    locations: [
      { latitude: 39.9087, longitude: 116.3975 },
      { latitude: 39.9251, longitude: 116.389 },
    ],
  },
  {
    mode: "BICYCLE",
    locations: [
      { latitude: 39.9087, longitude: 116.3975 },
      { latitude: 39.9262, longitude: 116.4173 },
    ],
  },
  {
    mode: "TRANSIT",
    locations: [
      { latitude: 39.9087, longitude: 116.3975 },
      { latitude: 39.8954, longitude: 116.3212 },
    ],
  },
];
// The same trip again: its cities are known by now and a connection is already open.
const repeatedFixture = { ...fixtures.at(-1) };

try {
  for (const fixture of fixtures) {
    const { value, milliseconds } = await timed(() => client.route(fixture));
    verifyRoute(fixture.mode, value);
    console.log(`AMap ${fixture.mode} route: OK (${milliseconds} ms)`);
    await delay(1_500);
  }
  const repeated = await timed(() => client.route(repeatedFixture));
  verifyRoute(repeatedFixture.mode, repeated.value);
  console.log(`AMap TRANSIT route again: OK (${repeated.milliseconds} ms)`);

  await delay(1_500);
  const walking = await timed(() =>
    client.matrix({ mode: "WALK", coordinates: walkingMatrixFixture, objective: "FASTEST" }));
  verifyWalkingMatrix(walking.value);
  console.log(`AMap WALK matrix: OK (${walking.milliseconds} ms)`);

  await delay(1_500);
  const differences = await conversionDifferences([...lowFixtures, highFixture]);
  const high = differences.at(-1);
  const low = Math.max(...differences.slice(0, -1));
  if (!(low <= MAX_LOW_DIFFERENCE_METERS && high <= MAX_HIGH_DIFFERENCE_METERS)) fail("CONVERSION_DIFFERS");
  console.log(`AMap coordinate conversion: OK (${low.toFixed(2)} m apart low down, ${high.toFixed(2)} m in Lhasa)`);
  console.log("AMap live provider smoke: PASS");
} catch (error) {
  if (error instanceof ApiError) fail(error.code);
  fail("UNEXPECTED_FAILURE");
} finally {
  connection.close();
}

async function timed(run) {
  const start = performance.now();
  const value = await run();
  return { value, milliseconds: Math.round(performance.now() - start) };
}

async function conversionDifferences(coordinates) {
  const official = await client.convertCoordinates(coordinates);
  return coordinates.map((coordinate, index) =>
    haversineMeters(wgs84ToGcj02(coordinate), official[index]));
}

function verifyWalkingMatrix(matrix) {
  if (matrix.elements.length !== 9) fail("INVALID_MATRIX_SIZE");
  for (const [origin, destination] of [[0, 1], [1, 2]]) {
    const element = matrix.elements.find(
      ({ originIndex, destinationIndex }) => originIndex === origin && destinationIndex === destination,
    );
    if (element === undefined || !(element.distanceMeters > 0) || !(element.durationSeconds > 0)) {
      fail("INVALID_WALKING_DISTANCE");
    }
    const straight = haversineMeters(
      wgs84ToGcj02(walkingMatrixFixture[origin]),
      wgs84ToGcj02(walkingMatrixFixture[destination]),
    );
    // The client falls back to this estimate, which here would mean AMap measured nothing.
    if (Math.abs(element.distanceMeters - straight * 1.3) <= 1) fail("WALK_NOT_MEASURED");
  }
}

function readCredential(path) {
  try {
    const bytes = readFileSync(path);
    if (bytes.byteLength === 0 || bytes.byteLength > 4_096) fail("INVALID_CREDENTIAL_FILE");
    const value = bytes.toString("utf8").trim();
    if (value.length === 0) fail("INVALID_CREDENTIAL_FILE");
    return value;
  } catch {
    fail("INVALID_CREDENTIAL_FILE");
  }
}

function verifyRoute(mode, route) {
  if (route.legs.length !== 1) fail("INVALID_LEG_COUNT");
  if (!Number.isFinite(route.distanceMeters) || route.distanceMeters <= 0) {
    fail("INVALID_DISTANCE");
  }
  if (!Number.isFinite(route.durationSeconds) || route.durationSeconds <= 0) {
    fail("INVALID_DURATION");
  }
  if (typeof route.encodedPolyline !== "string" || route.encodedPolyline.length === 0) {
    fail("MISSING_GEOMETRY");
  }
  const leg = route.legs[0];
  if (leg === undefined || leg.steps.length === 0) fail("MISSING_STEPS");
  const expectedMode = mode === "TRANSIT" ? "TRANSIT" : mode;
  if (!leg.steps.some((step) => step.travelMode === expectedMode)) {
    fail("MISSING_EXPECTED_MODE");
  }
}

function delay(milliseconds) {
  return new Promise((resolve) => setTimeout(resolve, milliseconds));
}

function fail(code) {
  console.error(`AMap live provider smoke: FAIL (${code})`);
  process.exit(1);
}
