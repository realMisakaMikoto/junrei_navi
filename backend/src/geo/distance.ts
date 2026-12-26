import type { Coordinate } from "../contract.js";

const EARTH_RADIUS_METERS = 6_371_008.8;

/** Straight-line distance over the ground between two coordinates of the same system. */
export function haversineMeters(a: Coordinate, b: Coordinate): number {
  const latitudeDelta = toRadians(b.latitude - a.latitude);
  const longitudeDelta = toRadians(b.longitude - a.longitude);
  const h =
    Math.sin(latitudeDelta / 2) ** 2 +
    Math.cos(toRadians(a.latitude)) * Math.cos(toRadians(b.latitude)) * Math.sin(longitudeDelta / 2) ** 2;
  return 2 * EARTH_RADIUS_METERS * Math.asin(Math.min(1, Math.sqrt(h)));
}

/** The length of a shape, from its first point to its last. */
export function pathMeters(points: readonly Coordinate[]): number {
  let total = 0;
  for (let index = 1; index < points.length; index += 1) {
    const previous = points[index - 1];
    const current = points[index];
    if (previous !== undefined && current !== undefined) total += haversineMeters(previous, current);
  }
  return total;
}

/** How far a place is from a shape, whose points can be far apart where it is straight. */
export function metersToPath(place: Coordinate, path: readonly Coordinate[]): number {
  const [first] = path;
  if (first === undefined) return Number.POSITIVE_INFINITY;
  return path.reduce((least, point, index) => {
    const next = path[index + 1] ?? point;
    return Math.min(least, haversineMeters(place, nearestOnSegment(place, point, next)));
  }, Number.POSITIVE_INFINITY);
}

/** On a stretch as short as one between two points of a shape, the ground is as good as flat. */
function nearestOnSegment(place: Coordinate, from: Coordinate, to: Coordinate): Coordinate {
  const narrowing = Math.cos(toRadians(place.latitude));
  const [east, north] = [(to.longitude - from.longitude) * narrowing, to.latitude - from.latitude];
  const lengthSquared = east ** 2 + north ** 2;
  if (lengthSquared === 0) return from;
  const along = ((place.longitude - from.longitude) * narrowing * east + (place.latitude - from.latitude) * north) / lengthSquared;
  const share = Math.min(1, Math.max(0, along));
  return {
    latitude: from.latitude + (to.latitude - from.latitude) * share,
    longitude: from.longitude + (to.longitude - from.longitude) * share,
  };
}

function toRadians(degrees: number): number {
  return (degrees * Math.PI) / 180;
}
