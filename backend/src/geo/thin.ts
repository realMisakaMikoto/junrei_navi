import type { Coordinate } from "../contract.js";

const METERS_PER_DEGREE = 111_195;
const FIRST_TOLERANCE_METERS = 2;
const LAST_TOLERANCE_METERS = 256;

/**
 * The shapes as they are if they have no more than `maxPoints` together. Otherwise points that hardly
 * matter are left out, first those within 2 m of the line without them, and more only if need be.
 * Every shape keeps its ends, so shapes that met still do.
 */
export function thinShapes(
  shapes: readonly (readonly Coordinate[])[],
  maxPoints: number,
): readonly (readonly Coordinate[])[] {
  let thinned = shapes;
  for (
    let tolerance = FIRST_TOLERANCE_METERS;
    countOf(thinned) > maxPoints && tolerance <= LAST_TOLERANCE_METERS;
    tolerance *= 2
  ) {
    const meters = tolerance;
    thinned = shapes.map((shape) => thinShape(shape, meters));
  }
  return thinned;
}

/** Douglas and Peucker's way, with a list of stretches in place of recursion. */
function thinShape(shape: readonly Coordinate[], toleranceMeters: number): readonly Coordinate[] {
  if (shape.length <= 2) return shape;
  const kept = new Set([0, shape.length - 1]);
  const stretches: (readonly [number, number])[] = [[0, shape.length - 1]];
  for (let stretch = stretches.pop(); stretch !== undefined; stretch = stretches.pop()) {
    const [from, to] = stretch;
    const farthest = farthestBetween(shape, from, to);
    if (farthest === undefined || farthest.meters <= toleranceMeters) continue;
    kept.add(farthest.index);
    stretches.push([from, farthest.index], [farthest.index, to]);
  }
  return shape.filter((_, index) => kept.has(index));
}

function farthestBetween(
  shape: readonly Coordinate[],
  from: number,
  to: number,
): Readonly<{ index: number; meters: number }> | undefined {
  const start = shape[from];
  const end = shape[to];
  if (start === undefined || end === undefined || to - from < 2) return undefined;
  const narrowing = Math.cos((start.latitude * Math.PI) / 180);
  const east = (end.longitude - start.longitude) * narrowing;
  const north = end.latitude - start.latitude;
  const lengthSquared = east ** 2 + north ** 2;
  let index = from;
  let greatest = -1;
  for (let candidate = from + 1; candidate < to; candidate += 1) {
    const point = shape[candidate];
    if (point === undefined) continue;
    const x = (point.longitude - start.longitude) * narrowing;
    const y = point.latitude - start.latitude;
    const share = lengthSquared === 0 ? 0 : Math.min(1, Math.max(0, (x * east + y * north) / lengthSquared));
    const degrees = Math.hypot(x - share * east, y - share * north);
    if (degrees > greatest) [index, greatest] = [candidate, degrees];
  }
  return { index, meters: greatest * METERS_PER_DEGREE };
}

function countOf(shapes: readonly (readonly Coordinate[])[]): number {
  return shapes.reduce((total, shape) => total + shape.length, 0);
}
