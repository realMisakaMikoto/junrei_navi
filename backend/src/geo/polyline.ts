import type { Coordinate } from "../contract.js";
import { ApiError } from "../errors.js";

/** The Android client decodes every route shape at this precision. */
export const CLIENT_POLYLINE_PRECISION = 5;
/** Also the upper bound for Baidu web shapes, so internal route joins never reject a valid line. */
export const MAX_POLYLINE_POINTS = 50_000;

const MIN_PRECISION = 1;
const MAX_PRECISION = 7;
const CHARACTER_OFFSET = 63;
const CHUNK_SIZE = 0x20;

export function encodePolyline(
  points: readonly Coordinate[],
  precision: number = CLIENT_POLYLINE_PRECISION,
): string {
  const factor = precisionFactor(precision);
  let previousLatitude = 0;
  let previousLongitude = 0;
  let encoded = "";
  for (const point of points) {
    const latitude = Math.round(point.latitude * factor);
    const longitude = Math.round(point.longitude * factor);
    encoded += encodeDelta(latitude - previousLatitude);
    encoded += encodeDelta(longitude - previousLongitude);
    previousLatitude = latitude;
    previousLongitude = longitude;
  }
  return encoded;
}

/** Decodes a Google-style encoded polyline; malformed input is an upstream fault. */
export function decodePolyline(
  encoded: string,
  precision: number = CLIENT_POLYLINE_PRECISION,
): Coordinate[] {
  const factor = precisionFactor(precision);
  const points: Coordinate[] = [];
  let index = 0;
  let latitude = 0;
  let longitude = 0;
  while (index < encoded.length) {
    const latitudeDelta = decodeDelta(encoded, index);
    const longitudeDelta = decodeDelta(encoded, latitudeDelta.next);
    index = longitudeDelta.next;
    latitude += latitudeDelta.value;
    longitude += longitudeDelta.value;
    const point = { latitude: latitude / factor, longitude: longitude / factor };
    if (Math.abs(point.latitude) > 90 || Math.abs(point.longitude) > 180) {
      throw new ApiError("UPSTREAM_UNAVAILABLE");
    }
    points.push(point);
    if (points.length > MAX_POLYLINE_POINTS) throw new ApiError("UPSTREAM_UNAVAILABLE");
  }
  return points;
}

function precisionFactor(precision: number): number {
  if (!Number.isInteger(precision) || precision < MIN_PRECISION || precision > MAX_PRECISION) {
    throw new ApiError("UPSTREAM_UNAVAILABLE");
  }
  return 10 ** precision;
}

function encodeDelta(delta: number): string {
  let value = delta < 0 ? -delta * 2 - 1 : delta * 2;
  let encoded = "";
  while (value >= CHUNK_SIZE) {
    encoded += String.fromCharCode((value % CHUNK_SIZE) + CHUNK_SIZE + CHARACTER_OFFSET);
    value = Math.floor(value / CHUNK_SIZE);
  }
  return encoded + String.fromCharCode(value + CHARACTER_OFFSET);
}

function decodeDelta(encoded: string, start: number): Readonly<{ value: number; next: number }> {
  let result = 0;
  let multiplier = 1;
  let index = start;
  while (true) {
    if (index >= encoded.length) throw new ApiError("UPSTREAM_UNAVAILABLE");
    const chunk = encoded.charCodeAt(index) - CHARACTER_OFFSET;
    index += 1;
    if (chunk < 0 || chunk > 0x3f) throw new ApiError("UPSTREAM_UNAVAILABLE");
    result += (chunk % CHUNK_SIZE) * multiplier;
    multiplier *= CHUNK_SIZE;
    if (!Number.isSafeInteger(result)) throw new ApiError("UPSTREAM_UNAVAILABLE");
    if (chunk < CHUNK_SIZE) break;
  }
  const value = result % 2 === 1 ? -(result + 1) / 2 : result / 2;
  return { value, next: index };
}
