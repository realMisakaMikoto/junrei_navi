import type { Coordinate, NormalizedRoute, NormalizedRouteLeg, NormalizedRouteStep, RoadMode } from "../contract.js";
import { ApiError } from "../errors.js";
import { pathMeters } from "../geo/distance.js";
import { encodePolyline } from "../geo/polyline.js";
import { googleManeuver } from "./google-maneuver.js";
import { sliceByStarts } from "./path-slices.js";
import { amountAt, at, listAt, placeAt } from "./positional.js";
import { SourceFault } from "./source-guard.js";

/** Google puts this in front of its JSON so that a page of another site cannot run it as a script. */
const GUARD_PREFIX = ")]}'";
const COORDINATE_UNITS = 1e7;
/** Twice the points of a ride from Tokyo to Kyoto by Shinkansen, the longest shape seen in tests. */
const MAX_PATH_POINTS = 50_000;
/** The shape and the stated length of a route agree within a few per cent, unless one was misread. */
const MAX_LENGTH_RATIO = 2;
const MIN_CHECKED_METERS = 500;

/** One route as Google lists it, together with the shape that is kept apart from it. */
export type WebRoute = Readonly<{
  distanceMeters: number;
  /** The usual time, without the traffic of the moment; the official interface is asked for the same. */
  durationSeconds: number;
  path: readonly Coordinate[];
  legs: readonly unknown[];
  /** What else Google suggests, as it came. */
  others: readonly unknown[];
}>;

export type WebStep = Readonly<{
  distanceMeters: number;
  durationSeconds: number;
  start?: Coordinate;
  instruction?: string;
  maneuver?: string;
}>;

/**
 * The first route of an answer that is of the wanted kind; Google lists the one it recommends first.
 * The others are only handed on, so that nothing odd about them can spoil it. `NO_ROUTE` is only said where
 * Google understood every place and still lists none; anything that does not look like an answer to
 * the question is a `SourceFault`.
 */
export function readWebRoute(
  text: string,
  locationCount: number,
  isWanted: (route: unknown) => boolean = () => true,
): WebRoute {
  const directions = at(parseGuarded(text), 0);
  if (!Array.isArray(directions) || directions.length < 2) throw new SourceFault("changed");
  const waypoints = listAt(directions, 0);
  const isUnderstood = waypoints?.length === locationCount &&
    waypoints.every((waypoint) => placeAt(waypoint, 0, 0, 2) !== undefined);
  if (!isUnderstood) throw new SourceFault("changed");
  const routes: unknown = directions[1];
  if (routes !== null && !Array.isArray(routes)) throw new SourceFault("changed");
  const listed: readonly unknown[] = routes ?? [];
  const index = listed.findIndex(isWanted);
  if (index < 0) throw new ApiError("NO_ROUTE");
  const route = readRoute(listed[index], at(directions, 7, index), locationCount - 1);
  return { ...route, others: listed.toSpliced(index, 1) };
}

/** A route by road, with a leg for each pair of places. */
export function normalizeRoadRoute(route: WebRoute, mode: RoadMode): NormalizedRoute {
  const stepsOfLegs = route.legs.map(readRoadSteps);
  const shapes = sliceByStarts(route.path, stepsOfLegs.flat());
  let used = 0;
  const legs = route.legs.map((leg, index): NormalizedRouteLeg => {
    const steps = stepsOfLegs[index] ?? [];
    const stepShapes = shapes.slice(used, used + steps.length);
    used += steps.length;
    return {
      distanceMeters: required(amountAt(leg, 0, 2, 0)),
      durationSeconds: required(amountAt(leg, 0, 3, 0)),
      encodedPolyline: encodePolyline(joined(stepShapes)),
      steps: steps.map((step, position) => normalizedStep(step, mode, stepShapes[position] ?? [])),
    };
  });
  return {
    distanceMeters: route.distanceMeters,
    durationSeconds: route.durationSeconds,
    encodedPolyline: encodePolyline(route.path),
    legs,
  };
}

export function normalizedStep(
  step: WebStep,
  travelMode: RoadMode,
  shape: readonly Coordinate[],
): NormalizedRouteStep {
  const { distanceMeters, durationSeconds, instruction, maneuver } = step;
  return {
    travelMode,
    distanceMeters,
    durationSeconds,
    ...(shape.length === 0 ? {} : { encodedPolyline: encodePolyline(shape) }),
    ...(instruction === undefined ? {} : { instruction }),
    ...(maneuver === undefined ? {} : { maneuver }),
  };
}

/** The steps of one part of a leg. A part that is not broken down any further is its own step. */
export function readSegmentSteps(segment: unknown): WebStep[] {
  const steps = listAt(segment, 1) ?? [];
  return steps.length === 0 ? [readStep(at(segment, 0))] : steps.map((step) => readStep(at(step, 0)));
}

export function required<T>(value: T | undefined): T {
  if (value === undefined) throw new SourceFault("changed");
  return value;
}

function readRoadSteps(leg: unknown): WebStep[] {
  const steps = required(listAt(leg, 1)).flatMap(readSegmentSteps);
  if (steps.length === 0) throw new SourceFault("changed");
  return steps;
}

function readStep(value: unknown): WebStep {
  if (!Array.isArray(value)) throw new SourceFault("changed");
  const start = placeAt(value, 7, 1, 1);
  const instruction = instructionText(at(value, 14));
  const maneuver = googleManeuver(at(value, 1), instruction);
  return {
    // Parts inside a station have neither a length nor a time of their own.
    distanceMeters: amountAt(value, 2, 0) ?? 0,
    durationSeconds: amountAt(value, 3, 0) ?? 0,
    ...(start === undefined ? {} : { start }),
    ...(instruction === undefined ? {} : { instruction }),
    ...(maneuver === undefined ? {} : { maneuver }),
  };
}

/** The sentence comes in pieces, so that the page can set names and directions in bold. */
function instructionText(pieces: unknown): string | undefined {
  if (!Array.isArray(pieces)) return undefined;
  const text = pieces
    .map((piece) => at(piece, 1, 0))
    .filter((piece) => typeof piece === "string")
    .join("")
    .replace(/[\s\u0000-\u001f\u007f]+/g, " ")
    .trim();
  return text.length === 0 ? undefined : text;
}

export function parseGuarded(text: string): unknown {
  if (!text.startsWith(GUARD_PREFIX)) throw new SourceFault("blocked");
  try {
    return JSON.parse(text.slice(GUARD_PREFIX.length)) as unknown;
  } catch (error) {
    throw new SourceFault("changed", { cause: error });
  }
}

function readRoute(route: unknown, shape: unknown, legCount: number): Omit<WebRoute, "others"> {
  const legs = required(listAt(route, 1));
  if (legs.length !== legCount) throw new SourceFault("changed");
  const distanceMeters = required(amountAt(route, 0, 2, 0));
  const path = readPath(shape);
  const drawnMeters = pathMeters(path);
  const isMisread = Math.max(distanceMeters, drawnMeters) > MIN_CHECKED_METERS &&
    (drawnMeters > distanceMeters * MAX_LENGTH_RATIO || distanceMeters > drawnMeters * MAX_LENGTH_RATIO);
  if (isMisread) throw new SourceFault("changed");
  return { distanceMeters, durationSeconds: required(amountAt(route, 0, 3, 0)), path, legs };
}

/** Two lists, of latitudes and of longitudes: the first place, and then the way from each to the next. */
function readPath(shape: unknown): Coordinate[] {
  const latitudes = required(listAt(shape, 0));
  const longitudes = required(listAt(shape, 1));
  const isShape = latitudes.length === longitudes.length && latitudes.length > 0 &&
    latitudes.length <= MAX_PATH_POINTS;
  if (!isShape) throw new SourceFault("changed");
  let latitude = 0;
  let longitude = 0;
  return latitudes.map((latitudeStep, index) => {
    const longitudeStep = longitudes[index];
    if (!Number.isInteger(latitudeStep) || !Number.isInteger(longitudeStep)) throw new SourceFault("changed");
    latitude += latitudeStep as number;
    longitude += longitudeStep as number;
    const point = [null, null, latitude / COORDINATE_UNITS, longitude / COORDINATE_UNITS];
    return required(placeAt(point));
  });
}

/** Each shape ends where the next begins, so that place is left out once. */
function joined(shapes: readonly (readonly Coordinate[])[]): Coordinate[] {
  return shapes.flatMap((shape, index) => (index === 0 ? shape : shape.slice(1)));
}
