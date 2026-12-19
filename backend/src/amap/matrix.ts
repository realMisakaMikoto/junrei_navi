import type { Coordinate, NormalizedMatrixElement, RoadMode } from "../contract.js";
import { ApiError } from "../errors.js";
import { haversineMeters } from "../geo/distance.js";
import { mapWithConcurrency } from "../upstream/http.js";
import { formatCoordinatePair, optionalAmapNumber, requireRecord } from "./values.js";

export const AMAP_DISTANCE_URL = "https://restapi.amap.com/v3/distance";

const DRIVING_DISTANCE_TYPE = "1";
const WALKING_DISTANCE_TYPE = "3";
/** AMap measures walks up to 5 km only; the margin keeps a pair near the limit out of a failing call. */
const MAX_MEASURED_WALK_METERS = 4_500;
/** How much longer streets are than the straight line, where AMap gives no length. */
const DETOUR_FACTOR = 1.3;
const METERS_PER_SECOND = { WALK: 1.25, BICYCLE: 4.2 } as const;

export type AmapGetJson = (
  endpoint: string,
  parameters: Readonly<Record<string, string>>,
) => Promise<Record<string, unknown>>;

type OnFootMode = Exclude<RoadMode, "DRIVE">;
type IndexedCoordinate = Readonly<{ coordinate: Coordinate; index: number }>;
type Stretch = Readonly<{ distanceMeters: number; durationSeconds: number }>;

/** One distance call per destination, because AMap measures many origins to one destination. */
export async function drivingMatrix(
  coordinates: readonly Coordinate[],
  getJson: AmapGetJson,
  concurrency: number,
): Promise<NormalizedMatrixElement[]> {
  const indexed = withIndexes(coordinates);
  const columns = await mapWithConcurrency(indexed, concurrency, async (destination) => {
    const origins = indexed.filter(({ index }) => index !== destination.index);
    const results = await distanceColumn(origins, destination, DRIVING_DISTANCE_TYPE, getJson);
    return origins.map((origin, position) =>
      drivingElement(origin.index, destination.index, requireRecord(results[position])),
    );
  });
  return matrixOrder(coordinates.length, columns.flat());
}

/**
 * Walks and rides are only compared here to put the stops in order, so each pair is measured once
 * for both directions, and a pair AMap gives no length for gets an estimate instead of a call.
 */
export async function onFootMatrix(
  coordinates: readonly Coordinate[],
  mode: OnFootMode,
  getJson: AmapGetJson,
  concurrency: number,
): Promise<NormalizedMatrixElement[]> {
  const indexed = withIndexes(coordinates);
  const columns = await mapWithConcurrency(indexed.slice(1), concurrency, async (destination) => {
    const origins = indexed.slice(0, destination.index);
    const measured = await measuredWalks(origins, destination, getJson);
    return origins.flatMap((origin) => {
      const stretch = onFootStretch(origin, destination, mode, measured.get(origin.index));
      return [
        { originIndex: origin.index, destinationIndex: destination.index, status: "OK" as const, ...stretch },
        { originIndex: destination.index, destinationIndex: origin.index, status: "OK" as const, ...stretch },
      ];
    });
  });
  return matrixOrder(coordinates.length, columns.flat());
}

async function measuredWalks(
  origins: readonly IndexedCoordinate[],
  destination: IndexedCoordinate,
  getJson: AmapGetJson,
): Promise<ReadonlyMap<number, Record<string, unknown>>> {
  const near = origins.filter(
    ({ coordinate }) => haversineMeters(coordinate, destination.coordinate) <= MAX_MEASURED_WALK_METERS,
  );
  if (near.length === 0) return new Map();
  try {
    const results = await distanceColumn(near, destination, WALKING_DISTANCE_TYPE, getJson);
    return new Map(near.map(({ index }, position) => [index, requireRecord(results[position])]));
  } catch (error) {
    if (error instanceof ApiError && error.code === "NO_ROUTE") return new Map();
    throw error;
  }
}

function onFootStretch(
  origin: IndexedCoordinate,
  destination: IndexedCoordinate,
  mode: OnFootMode,
  measured: Record<string, unknown> | undefined,
): Stretch {
  const measuredMeters = positiveNumber(measured?.["distance"]);
  if (measuredMeters === undefined) {
    const estimatedMeters = haversineMeters(origin.coordinate, destination.coordinate) * DETOUR_FACTOR;
    return stretchAtPace(estimatedMeters, mode);
  }
  const measuredSeconds = mode === "WALK" ? positiveNumber(measured?.["duration"]) : undefined;
  return measuredSeconds === undefined
    ? stretchAtPace(measuredMeters, mode)
    : { distanceMeters: measuredMeters, durationSeconds: measuredSeconds };
}

function stretchAtPace(meters: number, mode: OnFootMode): Stretch {
  return {
    distanceMeters: Math.round(meters),
    durationSeconds: Math.round(meters / METERS_PER_SECOND[mode]),
  };
}

/** AMap reports a pair it cannot measure in several shapes; none of them is a positive number. */
function positiveNumber(value: unknown): number | undefined {
  if (typeof value !== "string" && typeof value !== "number") return undefined;
  if (typeof value === "string" && !/^\d+(?:\.\d+)?$/.test(value)) return undefined;
  const parsed = Number(value);
  return parsed > 0 && parsed <= Number.MAX_SAFE_INTEGER ? parsed : undefined;
}

function drivingElement(
  originIndex: number,
  destinationIndex: number,
  result: Record<string, unknown>,
): NormalizedMatrixElement {
  const distance = optionalAmapNumber(result["distance"]);
  const duration = optionalAmapNumber(result["duration"]);
  if (distance === undefined && duration === undefined) {
    return { originIndex, destinationIndex, status: "UNREACHABLE" };
  }
  if (distance === undefined || duration === undefined) throw new ApiError("UPSTREAM_UNAVAILABLE");
  return { originIndex, destinationIndex, status: "OK", distanceMeters: distance, durationSeconds: duration };
}

async function distanceColumn(
  origins: readonly IndexedCoordinate[],
  destination: IndexedCoordinate,
  type: string,
  getJson: AmapGetJson,
): Promise<readonly unknown[]> {
  const payload = await getJson(AMAP_DISTANCE_URL, {
    destination: formatCoordinatePair(destination.coordinate),
    origins: origins.map(({ coordinate }) => formatCoordinatePair(coordinate)).join("|"),
    type,
  });
  const results = payload["results"];
  if (!Array.isArray(results) || results.length !== origins.length) {
    throw new ApiError("UPSTREAM_UNAVAILABLE");
  }
  return results;
}

function withIndexes(coordinates: readonly Coordinate[]): IndexedCoordinate[] {
  return coordinates.map((coordinate, index) => ({ coordinate, index }));
}

function matrixOrder(
  size: number,
  measured: readonly NormalizedMatrixElement[],
): NormalizedMatrixElement[] {
  const byPair = new Map(
    measured.map((element) => [matrixKey(element.originIndex, element.destinationIndex), element]),
  );
  return Array.from({ length: size * size }, (_, position) => {
    const originIndex = Math.floor(position / size);
    const destinationIndex = position % size;
    if (originIndex === destinationIndex) {
      return { originIndex, destinationIndex, status: "OK", distanceMeters: 0, durationSeconds: 0 };
    }
    const element = byPair.get(matrixKey(originIndex, destinationIndex));
    if (element === undefined) throw new ApiError("UPSTREAM_UNAVAILABLE");
    return element;
  });
}

function matrixKey(originIndex: number, destinationIndex: number): string {
  return `${originIndex}:${destinationIndex}`;
}
