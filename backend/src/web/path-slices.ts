import type { Coordinate } from "../contract.js";
import { haversineMeters } from "../geo/distance.js";

/** What is known about one step: where it starts and how long it is. */
export type StepAnchor = Readonly<{ start?: Coordinate; distanceMeters?: number }>;

/** Google puts the start of a step exactly on a point of the path; this only allows for rounding. */
const ON_PATH_METERS = 1;
/** A start further away than this says nothing about the path, such as a platform below a street. */
const NEAR_PATH_METERS = 100;
/** No point this many degrees of latitude away is that near; it spares nearly all the exact sums. */
const NEAR_PATH_DEGREES = 0.001;

/**
 * Cuts the one shape of a whole route into the shapes of its steps. Each shape ends where the next
 * one begins, and no step begins before the one ahead of it. A path may cross itself or come back the
 * same way, so among the points at a step's start the one that fits the length of the step before it
 * is taken.
 */
export function sliceByStarts(path: readonly Coordinate[], steps: readonly StepAnchor[]): Coordinate[][] {
  if (path.length === 0) return steps.map(() => []);
  const travelled = distancesAlong(path);
  const scale = lengthScale(travelled, steps);
  const starts: number[] = [];
  steps.forEach((step, index) => {
    const previous = starts[index - 1];
    if (previous === undefined) {
      starts.push(0);
      return;
    }
    const length = steps[index - 1]?.distanceMeters;
    const expected = length === undefined ? undefined : (travelled[previous] ?? 0) + length * scale;
    starts.push(startIndex(path, travelled, previous, step.start, expected));
  });
  return starts.map((start, index) => path.slice(start, (starts[index + 1] ?? path.length - 1) + 1));
}

function startIndex(
  path: readonly Coordinate[],
  travelled: readonly number[],
  from: number,
  start: Coordinate | undefined,
  expected: number | undefined,
): number {
  const byLength = expected === undefined ? from : indexAtLength(travelled, from, expected);
  if (start === undefined) return byLength;
  let onPath: number | undefined;
  let leastMissed = Number.POSITIVE_INFINITY;
  let nearest = byLength;
  let nearestMeters = NEAR_PATH_METERS;
  for (let index = from; index < path.length; index += 1) {
    const point = path[index];
    if (point === undefined || Math.abs(point.latitude - start.latitude) > NEAR_PATH_DEGREES) continue;
    const meters = haversineMeters(point, start);
    if (meters < nearestMeters) {
      nearest = index;
      nearestMeters = meters;
    }
    // Without a length to go by, the first time the path comes past is the one that is meant.
    const missedBy = expected === undefined ? 0 : Math.abs((travelled[index] ?? 0) - expected);
    if (meters <= ON_PATH_METERS && missedBy < leastMissed) {
      onPath = index;
      leastMissed = missedBy;
    }
  }
  return onPath ?? nearest;
}

/** The point at or after `from` that is closest to `expected` metres from the start of the path. */
function indexAtLength(travelled: readonly number[], from: number, expected: number): number {
  let index = from;
  while (index + 1 < travelled.length && (travelled[index + 1] ?? 0) <= expected) index += 1;
  const before = expected - (travelled[index] ?? 0);
  const after = (travelled[index + 1] ?? Number.POSITIVE_INFINITY) - expected;
  return after < before ? index + 1 : index;
}

function distancesAlong(path: readonly Coordinate[]): number[] {
  let total = 0;
  return path.map((point, index) => {
    const previous = path[index - 1];
    if (previous !== undefined) total += haversineMeters(previous, point);
    return total;
  });
}

/** The lengths Google gives and the length of its shape differ by a few per cent. */
function lengthScale(travelled: readonly number[], steps: readonly StepAnchor[]): number {
  if (steps.some((step) => step.distanceMeters === undefined)) return 1;
  const stated = steps.reduce((total, step) => total + (step.distanceMeters ?? 0), 0);
  const drawn = travelled.at(-1) ?? 0;
  return stated > 0 && drawn > 0 ? drawn / stated : 1;
}
