import type { Coordinate, NormalizedRouteLeg, NormalizedRouteStep, RoadMode } from "../contract.js";
import { ApiError } from "../errors.js";
import { encodePolyline, MAX_POLYLINE_POINTS } from "../geo/polyline.js";
import {
  optionalAmapNumber,
  optionalRecord,
  optionalSafeString,
  parseCoordinatePair,
  requireRecord,
  requireString,
} from "./values.js";

export type StepWithGeometry = Readonly<{
  step: NormalizedRouteStep;
  points: Coordinate[];
}>;

export type LegWithGeometry = Readonly<{
  leg: NormalizedRouteLeg;
  points: Coordinate[];
}>;

/** A step on a road or on foot; the walks of a transit answer have the same form. */
export function normalizeRoadStep(value: unknown, mode: RoadMode, nestedPolyline = false): StepWithGeometry {
  const record = requireRecord(value);
  const cost = optionalRecord(record["cost"]);
  const distanceMeters = optionalAmapNumber(record["step_distance"] ?? record["distance"]) ?? 0;
  const durationSeconds = optionalAmapNumber(cost?.["duration"] ?? record["duration"]) ?? 0;
  const points = nestedPolyline
    ? optionalTransitPolyline(record["polyline"])
    : optionalPolyline(record["polyline"]);
  const instruction = optionalSafeString(record["instruction"], 512);
  const navi = optionalRecord(record["navi"]);
  const maneuver = optionalSafeString(
    record["action"] ?? record["assistant_action"] ?? navi?.["action"] ?? navi?.["assistant_action"],
    128,
  );
  const base: NormalizedRouteStep = {
    travelMode: mode,
    distanceMeters,
    durationSeconds,
  };
  return {
    step: {
      ...withEncodedPolyline(base, points),
      ...(instruction === undefined ? {} : { instruction }),
      ...(maneuver === undefined ? {} : { maneuver }),
    },
    points,
  };
}

function optionalPolyline(value: unknown): Coordinate[] {
  if (value === undefined || value === "") return [];
  const polyline = requireString(value, 1, 512_000);
  const pairs = polyline.split(";");
  if (pairs.length > MAX_POLYLINE_POINTS) throw new ApiError("UPSTREAM_UNAVAILABLE");
  return pairs.map(parseCoordinatePair);
}

export function optionalTransitPolyline(value: unknown): Coordinate[] {
  const nested = optionalRecord(value);
  return optionalPolyline(nested === undefined ? value : nested["polyline"]);
}

export function mergeGeometry(groups: readonly (readonly Coordinate[])[]): Coordinate[] {
  const merged: Coordinate[] = [];
  for (const group of groups) {
    for (const point of group) {
      const previous = merged.at(-1);
      if (previous?.latitude === point.latitude && previous.longitude === point.longitude) continue;
      merged.push(point);
      if (merged.length > MAX_POLYLINE_POINTS) throw new ApiError("UPSTREAM_UNAVAILABLE");
    }
  }
  return merged;
}

export function withEncodedPolyline<T extends object>(base: T, points: readonly Coordinate[]): T & { encodedPolyline?: string } {
  if (points.length === 0) return base;
  return { ...base, encodedPolyline: encodePolyline(points) };
}

export function requireGeometryForNontrivialLeg(
  distanceMeters: number,
  durationSeconds: number,
  points: readonly Coordinate[],
): void {
  if ((distanceMeters > 0 || durationSeconds > 0) && points.length < 2) {
    throw new ApiError("UPSTREAM_UNAVAILABLE");
  }
}
