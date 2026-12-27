import type { Coordinate } from "../contract.js";
import { type MercatorPoint, bd09McToWgs84 } from "../geo/bd09.js";
import { pathMeters } from "../geo/distance.js";
import { MAX_POLYLINE_POINTS } from "../geo/polyline.js";
import { SourceFault } from "./source-guard.js";

const BASE64 = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/";
const RELATIVE_WRAP = 1 << 23;
const MAX_POINTS = MAX_POLYLINE_POINTS;
const MAX_LENGTH_RATIO = 2.5;
const MIN_CHECKED_METERS = 100;

/**
 * Baidu's compressed geo uses 13 characters for an absolute point (`=` + two six-digit
 * little-endian Base64 numbers) and 8 for a relative one (two four-digit numbers). Coordinates
 * are stored in centimetres and every `|`-separated part starts with `.` (point), `-` (line) or
 * `*` (area). This mirrors `decode_geo_diff` from the page's mapUtil bundle.
 */
export function decodeCompressedGeo(value: unknown): MercatorPoint[] {
  if (typeof value !== "string" || value.length === 0 || value.length > 4_000_000) {
    throw changed();
  }
  const points: MercatorPoint[] = [];
  for (const part of value.split("|")) {
    if (part.length === 0) continue;
    const decoded = decodeCompressedPart(part);
    for (let index = 0; index + 1 < decoded.length; index += 2) {
      points.push({ x: (decoded[index] ?? Number.NaN) / 100, y: (decoded[index + 1] ?? Number.NaN) / 100 });
      if (points.length > MAX_POINTS) throw changed();
    }
  }
  if (points.length === 0) throw changed();
  return points;
}

/**
 * `steps[].path` and ride `geo` begin with point parts (`.=…`) that frame the shape; only the
 * `-` line part is the route itself. Joining the framing points to the line would add a loop.
 */
export function decodeCompressedLine(value: unknown): MercatorPoint[] {
  if (typeof value !== "string" || value.length === 0 || value.length > 4_000_000) {
    throw changed();
  }
  const points: MercatorPoint[] = [];
  for (const part of value.split("|")) {
    if (!part.startsWith("-")) continue;
    const decoded = decodeCompressedPart(part);
    for (let index = 0; index + 1 < decoded.length; index += 2) {
      points.push({ x: (decoded[index] ?? Number.NaN) / 100, y: (decoded[index + 1] ?? Number.NaN) / 100 });
      if (points.length > MAX_POINTS) throw changed();
    }
  }
  if (points.length === 0) throw changed();
  return points;
}

/** Walking and cycling v6 answers put the same Mercator geometry in `steps[].spath`. */
export function decodeSpath(value: unknown): MercatorPoint[] {
  if (!Array.isArray(value) || value.length < 9) throw changed();
  if (!value.every((entry) => typeof entry === "number" && Number.isFinite(entry))) throw changed();
  const body = value.slice(5);
  if (body.length < 4 || body.length % 2 !== 0) throw changed();
  const points: MercatorPoint[] = [{ x: body[0] ?? Number.NaN, y: body[1] ?? Number.NaN }];
  let x = body[0] ?? Number.NaN;
  let y = body[1] ?? Number.NaN;
  for (let index = 2; index + 1 < body.length; index += 2) {
    x += body[index] ?? Number.NaN;
    y += body[index + 1] ?? Number.NaN;
    points.push({ x, y });
    if (points.length > MAX_POINTS) throw changed();
  }
  return points;
}

/**
 * Line details (`qt=bsl`) use the older plain form `type|bound|coordinates`: type `1` is a stop
 * point and type `2` a line whose point pairs are comma separated.
 */
export function decodeLegacyGeo(value: unknown): MercatorPoint[] {
  if (typeof value !== "string") throw changed();
  const parts = value.split("|");
  const kind = parts[0];
  if ((kind !== "1" && kind !== "2") || parts.length < 3) throw changed();
  const tokens = parts.slice(2).join("|").split(/[;,\s]+/).filter((token) => token.length > 0);
  if (tokens.length === 0 || tokens.length % 2 !== 0) throw changed();
  const points: MercatorPoint[] = [];
  for (let index = 0; index < tokens.length; index += 2) {
    const x = Number(tokens[index]);
    const y = Number(tokens[index + 1]);
    if (!Number.isFinite(x) || !Number.isFinite(y)) throw changed();
    points.push({ x, y });
    if (points.length > MAX_POINTS) throw changed();
  }
  if (kind === "1") return points.slice(0, 1);
  return points;
}

/** A usable line has at least two distinct points and is not the all-zero placeholder. */
export function usableLine(points: readonly MercatorPoint[]): points is readonly MercatorPoint[] {
  if (points.length < 2 || points.length > MAX_POINTS) return false;
  const first = points[0];
  if (first === undefined) return false;
  if (points.every((point) => Math.abs(point.x) < 1 && Math.abs(point.y) < 1)) return false;
  return points.some((point) => point.x !== first.x || point.y !== first.y);
}

export function wgs84ShapeFromMercator(points: readonly MercatorPoint[]): Coordinate[] {
  if (!usableLine(points)) throw changed();
  const coordinates: Coordinate[] = [];
  for (const point of points) {
    try {
      const coordinate = bd09McToWgs84(point);
      if (!isCoordinate(coordinate)) throw changed();
      const previous = coordinates.at(-1);
      if (previous?.latitude === coordinate.latitude && previous.longitude === coordinate.longitude) continue;
      coordinates.push(coordinate);
    } catch (error) {
      if (error instanceof SourceFault) throw error;
      throw changed(error);
    }
    if (coordinates.length > MAX_POINTS) throw changed();
  }
  if (coordinates.length < 2) throw changed();
  return coordinates;
}

export function decodeCompressedShape(value: unknown): Coordinate[] {
  return wgs84ShapeFromMercator(decodeCompressedLine(value));
}

export function decodeSpathShape(value: unknown): Coordinate[] {
  return wgs84ShapeFromMercator(decodeSpath(value));
}

export function decodeLegacyShape(value: unknown): Coordinate[] {
  return wgs84ShapeFromMercator(decodeLegacyGeo(value));
}

/** Reads a compressed point, mainly for the start/end of a bus scheme. Nothing is guessed. */
export function readCompressedPoint(value: unknown): MercatorPoint | undefined {
  try {
    const first = decodeCompressedGeo(value)[0];
    return first !== undefined && Number.isFinite(first.x) && Number.isFinite(first.y) && !(first.x === 0 && first.y === 0)
      ? first
      : undefined;
  } catch {
    return undefined;
  }
}

/** Returns a real shape from `steps[].path` or `steps[].spath`; missing or placeholder data is `undefined`. */
export function optionalShapeFromStep(step: Readonly<Record<string, unknown>>): Coordinate[] | undefined {
  try {
    if (typeof step["path"] === "string" && step["path"].length > 0) {
      return decodeCompressedShape(step["path"]);
    }
    if (Array.isArray(step["spath"])) return decodeSpathShape(step["spath"]);
  } catch (error) {
    if (error instanceof SourceFault) return undefined;
    throw error;
  }
  return undefined;
}

export function decodeOptionalLine(value: unknown): Coordinate[] | undefined {
  try {
    const shape = decodeCompressedShape(value);
    return shape.length >= 2 ? shape : undefined;
  } catch (error) {
    if (error instanceof SourceFault) return undefined;
    throw error;
  }
}

export function decodeOptionalWalk(value: unknown): Coordinate[] | undefined {
  return decodeOptionalLine(value);
}

/** A length that contradicts its drawn shape is a misread, not a route to hand on. */
export function assertShapeMatchesDistance(
  shape: readonly Coordinate[],
  statedMeters: number,
  minimumCheckedMeters = MIN_CHECKED_METERS,
): void {
  if (!Number.isFinite(statedMeters) || statedMeters < 0) throw changed();
  if (statedMeters > 0 && shape.length < 2) throw changed();
  const drawnMeters = pathMeters(shape);
  if (!Number.isFinite(drawnMeters)) throw changed();
  if (Math.max(statedMeters, drawnMeters) < minimumCheckedMeters) return;
  if (drawnMeters > statedMeters * MAX_LENGTH_RATIO || statedMeters > drawnMeters * MAX_LENGTH_RATIO) {
    throw changed();
  }
}

export function mergeShapes(shapes: readonly (readonly Coordinate[])[]): Coordinate[] {
  const merged: Coordinate[] = [];
  for (const shape of shapes) {
    for (const point of shape) {
      const previous = merged.at(-1);
      if (previous?.latitude === point.latitude && previous.longitude === point.longitude) continue;
      merged.push(point);
      if (merged.length > MAX_POINTS) throw changed();
    }
  }
  return merged;
}

export function isCoordinate(value: unknown): value is Coordinate {
  if (typeof value !== "object" || value === null) return false;
  const candidate = value as Partial<Coordinate>;
  return typeof candidate.latitude === "number" && Number.isFinite(candidate.latitude) &&
    typeof candidate.longitude === "number" && Number.isFinite(candidate.longitude) &&
    Math.abs(candidate.latitude) <= 90 && Math.abs(candidate.longitude) <= 180;
}

function decodeCompressedPart(encoded: string): number[] {
  const kind = encoded.charAt(0);
  if (kind !== "." && kind !== "-" && kind !== "*") throw changed();
  let index = 1;
  let current: number[] = [];
  const segments: number[] = [];
  while (index < encoded.length) {
    const marker = encoded.charAt(index);
    if (marker === "=") {
      if (encoded.length - index < 13) throw changed();
      const x = decodeBase64Number(encoded, index + 1, 6);
      const y = decodeBase64Number(encoded, index + 7, 6);
      current.push(x, y);
      index += 13;
    } else if (marker === ";") {
      if (current.length > 0) {
        segments.push(...current);
        current = [];
      }
      index += 1;
    } else {
      if (encoded.length - index < 8) throw changed();
      if (current.length < 2) throw changed();
      let dx = decodeBase64Number(encoded, index, 4);
      let dy = decodeBase64Number(encoded, index + 4, 4);
      if (dx > RELATIVE_WRAP) dx = RELATIVE_WRAP - dx;
      if (dy > RELATIVE_WRAP) dy = RELATIVE_WRAP - dy;
      current.push((current[current.length - 2] ?? Number.NaN) + dx, (current[current.length - 1] ?? Number.NaN) + dy);
      index += 8;
    }
    if (segments.length + current.length > MAX_POINTS * 2) throw changed();
  }
  if (current.length > 0) segments.push(...current);
  if (segments.length === 0) throw changed();
  return segments;
}

function decodeBase64Number(encoded: string, start: number, length: number): number {
  let value = 0;
  let multiplier = 1;
  for (let offset = 0; offset < length; offset += 1) {
    const digit = BASE64.indexOf(encoded.charAt(start + offset));
    if (digit < 0) throw changed();
    value += digit * multiplier;
    multiplier *= 64;
  }
  return value;
}

function changed(cause?: unknown): SourceFault {
  return new SourceFault("changed", cause === undefined ? undefined : { cause });
}
