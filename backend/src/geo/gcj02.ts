import type {
  Coordinate,
  NormalizedRoute,
  NormalizedRouteLeg,
  NormalizedRouteStep,
} from "../contract.js";
import { CLIENT_POLYLINE_PRECISION, decodePolyline, encodePolyline } from "./polyline.js";

// Krasovsky 1940 ellipsoid parameters used by the published GCJ-02 transform.
const SEMI_MAJOR_AXIS = 6_378_245.0;
const ECCENTRICITY_SQUARED = 0.006_693_421_622_965_943_23;

// The transform is defined only for mainland China; elsewhere it is identity.
const CHINA_MIN_LONGITUDE = 72.004;
const CHINA_MAX_LONGITUDE = 137.8347;
const CHINA_MIN_LATITUDE = 0.8293;
const CHINA_MAX_LATITUDE = 55.8271;

const INVERSE_TOLERANCE_DEGREES = 1e-9;
const INVERSE_MAX_ITERATIONS = 12;

export function isOutsideChina(coordinate: Coordinate): boolean {
  return (
    coordinate.longitude < CHINA_MIN_LONGITUDE ||
    coordinate.longitude > CHINA_MAX_LONGITUDE ||
    coordinate.latitude < CHINA_MIN_LATITUDE ||
    coordinate.latitude > CHINA_MAX_LATITUDE
  );
}

export function wgs84ToGcj02(coordinate: Coordinate): Coordinate {
  if (isOutsideChina(coordinate)) return { latitude: coordinate.latitude, longitude: coordinate.longitude };
  const offset = gcjOffset(coordinate);
  return {
    latitude: coordinate.latitude + offset.latitude,
    longitude: coordinate.longitude + offset.longitude,
  };
}

/**
 * Inverts the GCJ-02 transform by fixed-point iteration. The forward offset varies
 * slowly, so a handful of iterations converges far below one centimetre.
 */
export function gcj02ToWgs84(coordinate: Coordinate): Coordinate {
  if (isOutsideChina(coordinate)) return { latitude: coordinate.latitude, longitude: coordinate.longitude };
  let latitude = coordinate.latitude;
  let longitude = coordinate.longitude;
  for (let iteration = 0; iteration < INVERSE_MAX_ITERATIONS; iteration += 1) {
    const forward = wgs84ToGcj02({ latitude, longitude });
    const latitudeError = forward.latitude - coordinate.latitude;
    const longitudeError = forward.longitude - coordinate.longitude;
    latitude -= latitudeError;
    longitude -= longitudeError;
    if (
      Math.abs(latitudeError) < INVERSE_TOLERANCE_DEGREES &&
      Math.abs(longitudeError) < INVERSE_TOLERANCE_DEGREES
    ) {
      break;
    }
  }
  return { latitude, longitude };
}

/** Returns a copy of an AMap route whose every encoded shape is in WGS-84. */
export function routeGcj02ToWgs84(route: NormalizedRoute): NormalizedRoute {
  return {
    ...withWgs84Polyline(route),
    legs: route.legs.map(legGcj02ToWgs84),
  };
}

function legGcj02ToWgs84(leg: NormalizedRouteLeg): NormalizedRouteLeg {
  return {
    ...withWgs84Polyline(leg),
    steps: leg.steps.map((step: NormalizedRouteStep) => withWgs84Polyline(step)),
  };
}

function withWgs84Polyline<T extends { encodedPolyline?: string }>(value: T): T {
  if (value.encodedPolyline === undefined) return value;
  const points = decodePolyline(value.encodedPolyline, CLIENT_POLYLINE_PRECISION).map(gcj02ToWgs84);
  return { ...value, encodedPolyline: encodePolyline(points, CLIENT_POLYLINE_PRECISION) };
}

function gcjOffset(coordinate: Coordinate): Coordinate {
  const x = coordinate.longitude - 105.0;
  const y = coordinate.latitude - 35.0;
  const latitudeRadians = (coordinate.latitude / 180.0) * Math.PI;
  const sinLatitude = Math.sin(latitudeRadians);
  const magic = 1 - ECCENTRICITY_SQUARED * sinLatitude * sinLatitude;
  const sqrtMagic = Math.sqrt(magic);
  const latitudeDelta =
    (transformLatitude(x, y) * 180.0) /
    (((SEMI_MAJOR_AXIS * (1 - ECCENTRICITY_SQUARED)) / (magic * sqrtMagic)) * Math.PI);
  const longitudeDelta =
    (transformLongitude(x, y) * 180.0) /
    ((SEMI_MAJOR_AXIS / sqrtMagic) * Math.cos(latitudeRadians) * Math.PI);
  return { latitude: latitudeDelta, longitude: longitudeDelta };
}

function transformLatitude(x: number, y: number): number {
  let result = -100.0 + 2.0 * x + 3.0 * y + 0.2 * y * y + 0.1 * x * y + 0.2 * Math.sqrt(Math.abs(x));
  result += ((20.0 * Math.sin(6.0 * x * Math.PI) + 20.0 * Math.sin(2.0 * x * Math.PI)) * 2.0) / 3.0;
  result += ((20.0 * Math.sin(y * Math.PI) + 40.0 * Math.sin((y / 3.0) * Math.PI)) * 2.0) / 3.0;
  result += ((160.0 * Math.sin((y / 12.0) * Math.PI) + 320 * Math.sin((y * Math.PI) / 30.0)) * 2.0) / 3.0;
  return result;
}

function transformLongitude(x: number, y: number): number {
  let result = 300.0 + x + 2.0 * y + 0.1 * x * x + 0.1 * x * y + 0.1 * Math.sqrt(Math.abs(x));
  result += ((20.0 * Math.sin(6.0 * x * Math.PI) + 20.0 * Math.sin(2.0 * x * Math.PI)) * 2.0) / 3.0;
  result += ((20.0 * Math.sin(x * Math.PI) + 40.0 * Math.sin((x / 3.0) * Math.PI)) * 2.0) / 3.0;
  result += ((150.0 * Math.sin((x / 12.0) * Math.PI) + 300.0 * Math.sin((x / 30.0) * Math.PI)) * 2.0) / 3.0;
  return result;
}
