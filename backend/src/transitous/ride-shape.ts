import type { Coordinate } from "../contract.js";
import { haversineMeters } from "../geo/distance.js";

/**
 * Transitous sometimes gives a ride a shape far longer than the line: in December 2026 a two-minute
 * hop between neighbouring Tokyo stations 803 m apart came with a 13.7 km loop. Broken shapes seen
 * on Japanese lines were 2.6 to 17 times the stops joined in order; the longest real ones, a fast
 * train on a curve and a mountain railway with switchbacks, about 1.5 times. The app's direct mode
 * (TransitousRideShape.kt) decides the same way.
 */
const SUSPECT_LENGTH_RATIO = 2;
/**
 * Lines that really are twice as long as their stops, such as switchbacks, spirals and hairpin
 * roads, run slower than this on average; the broken shapes would have needed 48 to 411 km/h.
 */
const WINDING_SPEED_LIMIT_METERS_PER_SECOND = 40 / 3.6;

/**
 * The stops of a ride joined in order, when its own shape is too long to be the way it went in the
 * time it took. `undefined` keeps the shape, as it does when a stop has no place.
 */
export function stopsInsteadOfShape(
  leg: Readonly<Record<string, unknown>>,
  shape: readonly Coordinate[],
  durationSeconds: number,
): Coordinate[] | undefined {
  const stops = rideStops(leg);
  if (stops === undefined) return undefined;
  const stopsMeters = pathMeters(stops);
  const shapeMeters = pathMeters(shape);
  const isFarLonger = stopsMeters > 0 && shapeMeters > stopsMeters * SUSPECT_LENGTH_RATIO;
  const isTooFast = shapeMeters > durationSeconds * WINDING_SPEED_LIMIT_METERS_PER_SECOND;
  return isFarLonger && isTooFast ? stops : undefined;
}

export function pathMeters(points: readonly Coordinate[]): number {
  let total = 0;
  for (let index = 1; index < points.length; index += 1) {
    const previous = points[index - 1];
    const current = points[index];
    if (previous !== undefined && current !== undefined) total += haversineMeters(previous, current);
  }
  return total;
}

function rideStops(leg: Readonly<Record<string, unknown>>): Coordinate[] | undefined {
  const intermediate = leg["intermediateStops"] ?? [];
  if (!Array.isArray(intermediate)) return undefined;
  const stops = [leg["from"], ...intermediate, leg["to"]].map(stopPlace);
  return stops.every((stop) => stop !== undefined) ? stops : undefined;
}

function stopPlace(value: unknown): Coordinate | undefined {
  if (typeof value !== "object" || value === null) return undefined;
  const { lat, lon } = value as Record<string, unknown>;
  if (!isDegrees(lat, 90) || !isDegrees(lon, 180)) return undefined;
  return { latitude: lat, longitude: lon };
}

function isDegrees(value: unknown, limit: number): value is number {
  return typeof value === "number" && Number.isFinite(value) && Math.abs(value) <= limit;
}
