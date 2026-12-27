import type { Coordinate } from "../contract.js";
import { haversineMeters } from "../geo/distance.js";
import { JAPAN_STATIONS } from "./japan-stations.js";

const DIRECTIONS = 8;

const stations: readonly Coordinate[] = JAPAN_STATIONS.split("\n").map((line) => {
  const [latitude, longitude] = line.split(",").map(Number);
  if (latitude === undefined || longitude === undefined) throw new Error("The table of stations is broken");
  return { latitude, longitude };
});

/**
 * Up to eight stations of Japan around a place, the nearest first. The nearest of all can lie behind a
 * mountain, or on a line that leads nowhere near where the user comes from, so the nearest in each
 * direction is among them. On a cape, with stations on one side only, more of those make up the rest.
 */
export function stationsAround(place: Coordinate, farthestMeters: number): Coordinate[] {
  const near = stations
    .map((station) => ({ station, meters: haversineMeters(place, station) }))
    .filter(({ meters }) => meters <= farthestMeters)
    .sort((a, b) => a.meters - b.meters);
  const nearest = new Map(near.toReversed().map((entry) => [directionOf(place, entry.station), entry]));
  const chosen = new Set(nearest.values());
  return [...chosen, ...near.filter((entry) => !chosen.has(entry))]
    .slice(0, DIRECTIONS)
    .sort((a, b) => a.meters - b.meters)
    .map(({ station }) => station);
}

/** North is 0, and it goes on clockwise. */
function directionOf(from: Coordinate, to: Coordinate): number {
  const east = (to.longitude - from.longitude) * Math.cos((from.latitude * Math.PI) / 180);
  const turns = Math.atan2(east, to.latitude - from.latitude) / (2 * Math.PI);
  return (Math.round(turns * DIRECTIONS) + DIRECTIONS) % DIRECTIONS;
}
