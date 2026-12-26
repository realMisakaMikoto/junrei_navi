import type { Coordinate, RoadMode } from "../contract.js";
import { haversineMeters } from "./distance.js";

/** How much longer streets are than the straight line, where nobody has measured them. */
const DETOUR_FACTOR = 1.3;
/** Driving is the pace of a town, lights and all. */
const METERS_PER_SECOND: Readonly<Record<RoadMode, number>> = { WALK: 1.25, BICYCLE: 4.2, DRIVE: 7 };

export type Stretch = Readonly<{ distanceMeters: number; durationSeconds: number }>;

/** Good enough to put stops in order, and for nothing else. */
export function estimatedStretch(from: Coordinate, to: Coordinate, mode: RoadMode): Stretch {
  return stretchAtPace(haversineMeters(from, to) * DETOUR_FACTOR, mode);
}

export function stretchAtPace(meters: number, mode: RoadMode): Stretch {
  return {
    distanceMeters: Math.round(meters),
    durationSeconds: Math.round(meters / METERS_PER_SECOND[mode]),
  };
}
