import type { Coordinate, RoadMode } from "../contract.js";
import { haversineMeters } from "./distance.js";

/** How much longer streets are than the straight line, where nobody has measured them. */
const DETOUR_FACTOR = 1.3;
/** Driving is the pace of a town, lights and all. */
const METERS_PER_SECOND: Readonly<Record<RoadMode, number>> = { WALK: 1.25, BICYCLE: 4.2, DRIVE: 7 };

/** Between a village and the next station roads wind more, and there is less in the way. */
const COUNTRY_DETOUR_FACTOR = 1.4;
const COUNTRY_METERS_PER_SECOND = 12;

export type Stretch = Readonly<{ distanceMeters: number; durationSeconds: number }>;

/** Good enough to put stops in order, and for nothing else. */
export function estimatedStretch(from: Coordinate, to: Coordinate, mode: RoadMode): Stretch {
  return stretchAtPace(haversineMeters(from, to) * DETOUR_FACTOR, mode);
}

/** How long a drive through the country takes; the pace of a town would make it twice as long. */
export function estimatedCountryDrive(from: Coordinate, to: Coordinate): Stretch {
  const meters = haversineMeters(from, to) * COUNTRY_DETOUR_FACTOR;
  return { distanceMeters: Math.round(meters), durationSeconds: Math.round(meters / COUNTRY_METERS_PER_SECOND) };
}

export function stretchAtPace(meters: number, mode: RoadMode): Stretch {
  return {
    distanceMeters: Math.round(meters),
    durationSeconds: Math.round(meters / METERS_PER_SECOND[mode]),
  };
}
