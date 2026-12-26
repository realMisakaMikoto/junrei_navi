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

function toRadians(degrees: number): number {
  return (degrees * Math.PI) / 180;
}
