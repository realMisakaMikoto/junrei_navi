import type {
  Coordinate,
  NormalizedRoute,
  NormalizedRouteLeg,
  NormalizedRouteStep,
  RoadMode,
} from "../contract.js";
import { ApiError } from "../errors.js";
import {
  CLIENT_POLYLINE_PRECISION,
  decodePolyline,
  encodePolyline,
  MAX_POLYLINE_POINTS,
} from "../geo/polyline.js";
import { thinShapes } from "../geo/thin.js";
import {
  assertShapeMatchesDistance,
  mergeShapes,
  optionalShapeFromStep,
} from "./baidu-geometry.js";
import {
  baiduBikeManeuver,
  baiduDriveManeuver,
  baiduWalkManeuver,
  roadStepManeuver,
} from "./baidu-maneuver.js";
import type { BaiduEnvelope } from "./baidu-request.js";
import { SourceFault } from "./source-guard.js";

/** On foot across the country takes about 1,500 steps; more than this is a misread. */
const MAX_STEPS = 5_000;
const MAX_LEGS = 100;
const MAX_TEXT_LENGTH = 512;

type RecordValue = Readonly<Record<string, unknown>>;

const DRIVE_ANSWER_TYPE = 20;
const WALK_ANSWER_TYPE = 31;
const BICYCLE_ANSWER_TYPE = 32;

/**
 * Reads the recommended road route from a validated Baidu envelope. A shape of more than `maxPoints`
 * is thinned, as one across the country has up to 90,000.
 */
export function normalizeBaiduRoad(
  answer: BaiduEnvelope,
  mode: RoadMode,
  maxPoints: number = MAX_POLYLINE_POINTS,
): NormalizedRoute {
  const type = answer.result["type"];
  const expectedType = mode === "DRIVE" ? DRIVE_ANSWER_TYPE : mode === "BICYCLE" ? BICYCLE_ANSWER_TYPE : WALK_ANSWER_TYPE;
  // Where it is too far to walk or ride, the page offers a drive instead, or says nothing at all.
  if (mode !== "DRIVE" && type === DRIVE_ANSWER_TYPE) throw new ApiError("NO_ROUTE");
  if (type !== expectedType) throw changed();
  if (mode !== "DRIVE" && answer.content === undefined) throw new ApiError("NO_ROUTE");
  const total = optionalNumber(answer.result["total"]);
  if (total === 0) throw new ApiError("NO_ROUTE");
  const content = requiredRecord(answer.content);
  const routes = content["routes"];
  if (routes === undefined || routes === null) throw changed();
  if (!Array.isArray(routes)) throw changed();
  if (routes.length === 0) throw new ApiError("NO_ROUTE");
  const route = requiredRecord(routes[0]);
  const legs = mode === "DRIVE"
    ? driveLegs(route, content, maxPoints)
    : onFootOrBikeLegs(route, mode, maxPoints);
  return combineLegs(legs);
}

/** Joins the answers for the adjacent pairs of a multi-waypoint road request. */
export function combineBaiduRoadRoutes(routes: readonly NormalizedRoute[]): NormalizedRoute {
  if (routes.length === 0) throw new ApiError("NO_ROUTE");
  const legs = routes.flatMap((route) => route.legs);
  const shapes = routes.flatMap((route) => {
    const encoded = route.encodedPolyline;
    if (encoded === undefined || encoded.length === 0) return [];
    return [decodePolyline(encoded, CLIENT_POLYLINE_PRECISION)];
  });
  const shape = mergeShapes(shapes);
  const distanceMeters = requiredAmount(sum(routes.map((route) => route.distanceMeters)));
  const durationSeconds = requiredAmount(sum(routes.map((route) => route.durationSeconds)));
  return {
    distanceMeters,
    durationSeconds,
    ...(shape.length === 0 ? {} : { encodedPolyline: encodePolyline(shape) }),
    legs,
  };
}

function onFootOrBikeLegs(route: RecordValue, mode: RoadMode, maxPoints: number): NormalizedRouteLeg[] {
  const rawLegs = requiredArray(route["legs"]);
  if (rawLegs.length === 0 || rawLegs.length > MAX_LEGS) throw changed();
  return rawLegs.map((value) => {
    const leg = requiredRecord(value);
    const distanceMeters = requiredAmount(leg["distance"]);
    const durationSeconds = requiredAmount(leg["duration"]);
    const rawSteps = requiredArray(leg["steps"]);
    if (rawSteps.length === 0 || rawSteps.length > MAX_STEPS) throw changed();
    const read = withThinShapes(rawSteps.map((stepValue) => readSimpleStep(stepValue, mode)), maxPoints / rawLegs.length);
    const stepDistance = sum(read.map((step) => step.distanceMeters));
    if (Math.abs(stepDistance - distanceMeters) > Math.max(5, distanceMeters * 0.02) + 1e-9) {
      throw changed();
    }
    const durations = reconcileDurations(read.map((step) => step.durationSeconds), durationSeconds);
    const clientShapes = read.map((step) => quantizedShape(step.shape));
    const steps = read.map((step, index) => {
      const duration = durations[index] ?? 0;
      const maneuver = roadStepManeuver(
        index,
        read.length,
        clientShapes[index] ?? [],
        clientShapes[index + 1],
        step.maneuver,
      );
      return {
        travelMode: mode,
        distanceMeters: step.distanceMeters,
        durationSeconds: duration,
        ...(step.shape.length === 0 ? {} : { encodedPolyline: encodePolyline(step.shape) }),
        ...(step.instruction === undefined ? {} : { instruction: step.instruction }),
        ...(maneuver === undefined ? {} : { maneuver }),
      };
    });
    const shape = mergeShapes(read.map((step) => step.shape));
    assertShapeMatchesDistance(shape, distanceMeters, 500);
    return {
      distanceMeters,
      durationSeconds,
      ...(shape.length === 0 ? {} : { encodedPolyline: encodePolyline(shape) }),
      steps,
    };
  });
}

function readSimpleStep(value: unknown, mode: RoadMode): ReadStep {
  const step = requiredRecord(value);
  const distanceMeters = requiredAmount(step["distance"]);
  const durationSeconds = requiredAmount(step["duration"]);
  const shape = optionalShapeFromStep(step) ?? [];
  if (distanceMeters > 0 && shape.length < 2) throw changed();
  if (shape.length > 0) assertShapeMatchesDistance(shape, distanceMeters, 100);
  const instruction = cleanText(step["instructions"] ?? step["instruction"]);
  const maneuver = mode === "WALK"
    ? baiduWalkManeuver(step["turn_type"], instruction)
    : baiduBikeManeuver(step["turn_type"], instruction);
  return { distanceMeters, durationSeconds, shape, instruction, maneuver };
}

function driveLegs(route: RecordValue, content: RecordValue, maxPoints: number): NormalizedRouteLeg[] {
  const rawLegs = requiredArray(route["legs"]);
  const allSteps = requiredArray(content["steps"]);
  if (rawLegs.length === 0 || rawLegs.length > MAX_LEGS) throw changed();
  return rawLegs.map((value) => {
    const leg = requiredRecord(value);
    const distanceMeters = requiredAmount(leg["distance"]);
    const durationSeconds = requiredAmount(leg["duration"]);
    const stepis = requiredArray(leg["stepis"]);
    if (stepis.length === 0) throw changed();
    const rawSteps: unknown[] = [];
    for (const groupValue of stepis) {
      const group = requiredRecord(groupValue);
      const start = group["s"];
      const count = group["n"];
      if (!Number.isInteger(start) || !Number.isInteger(count) || (start as number) < 0 || (count as number) <= 0) {
        throw changed();
      }
      const from = start as number;
      const to = from + (count as number);
      if (to > allSteps.length || rawSteps.length + (count as number) > MAX_STEPS) throw changed();
      rawSteps.push(...allSteps.slice(from, to));
    }
    const read = withThinShapes(rawSteps.map(readDriveStep), maxPoints / rawLegs.length);
    const stepDistance = sum(read.map((step) => step.distanceMeters));
    if (Math.abs(stepDistance - distanceMeters) > Math.max(5, distanceMeters * 0.02) + 1e-9) {
      throw changed();
    }
    const durations = allocateDurations(durationSeconds, read.map((step) => step.distanceMeters));
    const clientShapes = read.map((step) => quantizedShape(step.shape));
    const steps: NormalizedRouteStep[] = read.map((step, index) => {
      const maneuver = roadStepManeuver(
        index,
        read.length,
        clientShapes[index] ?? [],
        clientShapes[index + 1],
        step.maneuver,
      );
      return {
        travelMode: "DRIVE",
        distanceMeters: step.distanceMeters,
        durationSeconds: durations[index] ?? 0,
        ...(step.shape.length === 0 ? {} : { encodedPolyline: encodePolyline(step.shape) }),
        ...(step.instruction === undefined ? {} : { instruction: step.instruction }),
        ...(maneuver === undefined ? {} : { maneuver }),
      };
    });
    const shape = mergeShapes(read.map((step) => step.shape));
    assertShapeMatchesDistance(shape, distanceMeters, 500);
    return {
      distanceMeters,
      durationSeconds,
      ...(shape.length === 0 ? {} : { encodedPolyline: encodePolyline(shape) }),
      steps,
    };
  });
}

function readDriveStep(value: unknown): ReadStep {
  const step = requiredRecord(value);
  const distanceMeters = requiredAmount(step["distance"]);
  const shape = optionalShapeFromStep(step) ?? [];
  if (distanceMeters > 0 && shape.length < 2) throw changed();
  if (shape.length > 0) assertShapeMatchesDistance(shape, distanceMeters, 100);
  const instruction = cleanText(
    step["instructions"] ??
      [step["start_instructions"], step["end_instructions"], step["road_name"]]
        .filter((part) => typeof part === "string" && part.trim().length > 0)
        .join("，"),
  );
  return {
    distanceMeters,
    durationSeconds: 0,
    shape,
    instruction,
    maneuver: baiduDriveManeuver(step["turn"], instruction),
  };
}

function combineLegs(legs: readonly NormalizedRouteLeg[]): NormalizedRoute {
  if (legs.length === 0) throw changed();
  const distanceMeters = sum(legs.map((leg) => leg.distanceMeters));
  const durationSeconds = sum(legs.map((leg) => leg.durationSeconds));
  const shapes = legs.flatMap((leg) => {
    const encoded = leg.encodedPolyline;
    return encoded === undefined ? [] : [decodePolyline(encoded, CLIENT_POLYLINE_PRECISION)];
  });
  const shape = mergeShapes(shapes);
  assertShapeMatchesDistance(shape, distanceMeters, 500);
  return {
    distanceMeters,
    durationSeconds,
    ...(shape.length === 0 ? {} : { encodedPolyline: encodePolyline(shape) }),
    legs: [...legs],
  };
}

type ReadStep = Readonly<{
  distanceMeters: number;
  durationSeconds: number;
  shape: readonly Coordinate[];
  instruction: string | undefined;
  maneuver: string | undefined;
}>;

function withThinShapes(steps: readonly ReadStep[], maxPoints: number): ReadStep[] {
  const shapes = thinShapes(steps.map((step) => step.shape), maxPoints);
  return steps.map((step, index) => ({ ...step, shape: shapes[index] ?? step.shape }));
}

/** The app reads the precision-5 polyline, so geometric turns are taken from that same shape. */
function quantizedShape(shape: readonly Coordinate[]): Coordinate[] {
  if (shape.length < 2) return [];
  const factor = 10 ** CLIENT_POLYLINE_PRECISION;
  return shape.map((point) => ({
    latitude: Math.round(point.latitude * factor) / factor,
    longitude: Math.round(point.longitude * factor) / factor,
  }));
}

function reconcileDurations(durations: readonly number[], total: number): number[] {
  const values = [...durations];
  if (values.length === 0) throw changed();
  const stated = sum(values);
  const gap = total - stated;
  if (Math.abs(gap) > Math.max(30, total * 0.1) + 1e-9) throw changed();
  if (gap === 0) return values;
  if (gap > 0) {
    values[values.length - 1] = (values[values.length - 1] ?? 0) + gap;
    return values;
  }
  let left = -gap;
  for (let index = values.length - 1; index >= 0 && left > 1e-9; index -= 1) {
    const available = values[index] ?? 0;
    const taken = Math.min(available, left);
    values[index] = available - taken;
    left -= taken;
  }
  if (left > 1e-6) throw changed();
  return values;
}

function allocateDurations(total: number, weights: readonly number[]): number[] {
  if (weights.length === 0) throw changed();
  if (total <= 0) return weights.map(() => 0);
  const totalWeight = sum(weights);
  const effective = totalWeight > 0 ? weights : weights.map(() => 1);
  const denominator = totalWeight > 0 ? totalWeight : effective.length;
  const raw = effective.map((weight) => (total * weight) / denominator);
  if (!Number.isInteger(total)) {
    const result = raw.slice();
    const used = sum(result.slice(0, -1));
    result[result.length - 1] = total - used;
    return result;
  }
  const result = raw.map(Math.floor);
  let remainder = total - sum(result);
  const order = raw
    .map((value, index) => ({ index, fraction: value - Math.floor(value) }))
    .toSorted((left, right) => right.fraction - left.fraction || left.index - right.index);
  for (const { index } of order) {
    if (remainder <= 0) break;
    result[index] = (result[index] ?? 0) + 1;
    remainder -= 1;
  }
  return result;
}

function cleanText(value: unknown): string | undefined {
  if (typeof value !== "string") return undefined;
  const text = value
    .replace(/<[^>]*>/g, " ")
    .replace(/&nbsp;/gi, " ")
    .replace(/\s+/g, " ")
    .trim();
  if (text.length === 0 || text.length > MAX_TEXT_LENGTH || /[\u0000-\u001f\u007f]/.test(text)) return undefined;
  return text;
}

function requiredRecord(value: unknown): RecordValue {
  if (typeof value !== "object" || value === null || Array.isArray(value)) throw changed();
  return value as RecordValue;
}

function requiredArray(value: unknown): readonly unknown[] {
  if (!Array.isArray(value)) throw changed();
  return value;
}

function requiredAmount(value: unknown): number {
  if (typeof value !== "number" || !Number.isFinite(value) || value < 0) throw changed();
  return value;
}

function optionalNumber(value: unknown): number | undefined {
  return typeof value === "number" && Number.isFinite(value) && value >= 0 ? value : undefined;
}

function sum(values: readonly number[]): number {
  const total = values.reduce((accumulator, value) => accumulator + value, 0);
  if (!Number.isFinite(total)) throw changed();
  return total;
}

function changed(cause?: unknown): SourceFault {
  return new SourceFault("changed", cause === undefined ? undefined : { cause });
}
