import assert from "node:assert/strict";
import { test } from "node:test";
import type { Coordinate, NormalizedRoute } from "../src/contract.js";
import { ApiError } from "../src/errors.js";
import { gcj02ToWgs84, isOutsideChina, routeGcj02ToWgs84, wgs84ToGcj02 } from "../src/geo/gcj02.js";
import { decodePolyline, encodePolyline } from "../src/geo/polyline.js";

const METERS_PER_DEGREE = 111_320;

// A coarse grid across the GCJ-02 domain; none of these points is user data.
const CHINA_GRID: Coordinate[] = [];
for (let latitude = 18; latitude <= 53; latitude += 5) {
  for (let longitude = 74; longitude <= 134; longitude += 6) {
    CHINA_GRID.push({ latitude: latitude + 0.123, longitude: longitude + 0.456 });
  }
}

test("polyline round-trips at precision 5 and 6 and matches the reference encoding", () => {
  // Reference vector from the published encoded polyline algorithm description.
  const reference = [
    { latitude: 38.5, longitude: -120.2 },
    { latitude: 40.7, longitude: -120.95 },
    { latitude: 43.252, longitude: -126.453 },
  ];
  assert.equal(encodePolyline(reference, 5), "_p~iF~ps|U_ulLnnqC_mqNvxq`@");
  assert.deepEqual(decodePolyline("_p~iF~ps|U_ulLnnqC_mqNvxq`@", 5), reference);

  const precise = [
    { latitude: 35.123456, longitude: 139.654321 },
    { latitude: -33.000001, longitude: -70.999999 },
  ];
  assert.deepEqual(decodePolyline(encodePolyline(precise, 6), 6), precise);
});

test("malformed or out-of-range polylines fail as an upstream fault", () => {
  for (const encoded of ["_p~iF~ps|U_", "\u0001\u0002", "~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~"]) {
    assert.throws(() => decodePolyline(encoded, 5), (error: unknown) =>
      error instanceof ApiError && error.code === "UPSTREAM_UNAVAILABLE");
  }
  assert.throws(() => decodePolyline("", 9), ApiError);
});

test("GCJ-02 inverse round-trips within one centimetre across mainland China", () => {
  for (const wgs of CHINA_GRID) {
    const gcj = wgs84ToGcj02(wgs);
    const shiftMeters = distanceMeters(wgs, gcj);
    assert.ok(shiftMeters > 1, "inside China the forward transform must move the point");
    const back = gcj02ToWgs84(gcj);
    assert.ok(distanceMeters(back, wgs) < 0.01, `round-trip error at grid point ${CHINA_GRID.indexOf(wgs)}`);
  }
});

test("forward transform matches the published coordtransform reference vector", () => {
  const gcj = wgs84ToGcj02({ latitude: 39.915, longitude: 116.404 });
  assert.ok(Math.abs(gcj.longitude - 116.41024449916938) < 1e-9);
  assert.ok(Math.abs(gcj.latitude - 39.91640428150164) < 1e-9);
});

test("coordinates outside the GCJ-02 domain pass through unchanged", () => {
  const outside = [
    { latitude: 35.5, longitude: 139.5 },
    { latitude: 48.85, longitude: 2.35 },
    { latitude: -33.9, longitude: 151.2 },
  ];
  for (const coordinate of outside) {
    assert.equal(isOutsideChina(coordinate), true);
    assert.deepEqual(wgs84ToGcj02(coordinate), coordinate);
    assert.deepEqual(gcj02ToWgs84(coordinate), coordinate);
  }
});

test("route conversion rewrites every route, leg and step shape and keeps the rest", () => {
  const wgsPoints = [CHINA_GRID[10]!, CHINA_GRID[11]!];
  const gcjPolyline = encodePolyline(wgsPoints.map(wgs84ToGcj02));
  const route: NormalizedRoute = {
    distanceMeters: 1_234,
    durationSeconds: 567,
    encodedPolyline: gcjPolyline,
    legs: [{
      distanceMeters: 1_234,
      durationSeconds: 567,
      encodedPolyline: gcjPolyline,
      steps: [
        { travelMode: "WALK", distanceMeters: 10, durationSeconds: 8, encodedPolyline: gcjPolyline, instruction: "直行" },
        { travelMode: "WALK", distanceMeters: 0, durationSeconds: 0 },
      ],
    }],
  };
  const converted = routeGcj02ToWgs84(route);
  for (const polyline of [
    converted.encodedPolyline,
    converted.legs[0]?.encodedPolyline,
    converted.legs[0]?.steps[0]?.encodedPolyline,
  ]) {
    assert.ok(polyline !== undefined);
    decodePolyline(polyline).forEach((point, index) => {
      assert.ok(distanceMeters(point, wgsPoints[index]!) < 1.5, "converted point lies within encoding precision");
    });
  }
  assert.equal(converted.legs[0]?.steps[0]?.instruction, "直行");
  assert.equal(converted.legs[0]?.steps[1]?.encodedPolyline, undefined);
  assert.equal(route.encodedPolyline, gcjPolyline, "the input route is not mutated");
});

function distanceMeters(a: Coordinate, b: Coordinate): number {
  const latitudeMeters = (a.latitude - b.latitude) * METERS_PER_DEGREE;
  const longitudeMeters =
    (a.longitude - b.longitude) * METERS_PER_DEGREE * Math.cos((a.latitude * Math.PI) / 180);
  return Math.hypot(latitudeMeters, longitudeMeters);
}
