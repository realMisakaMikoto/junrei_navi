import type { Coordinate, NormalizedRoute, NormalizedRouteStep, NormalizedTransitDetails } from "../contract.js";
import { pathMeters } from "../geo/distance.js";
import { encodePolyline } from "../geo/polyline.js";
import { withLaterDepartures } from "../transit-details.js";
import { normalizedStep, readSegmentSteps, required, type WebRoute, type WebStep } from "./google-answer.js";
import type { TransitTimeAnchor } from "./google-request.js";
import { readRide, type RideStep } from "./google-ride.js";
import { sliceByStarts } from "./path-slices.js";
import { amountAt, at, listAt } from "./positional.js";
import { SourceFault } from "./source-guard.js";

const WALK_SEGMENT = 2;
const RIDE_SEGMENT = 3;
/** Further off the asked time than this, the time in the request was not read the way it was meant. */
const TIME_TOLERANCE_SECONDS = 300;

/** What the directions say about the gates of a station; they are always asked for in Chinese. */
const ENTRANCE = /^从(.+)进站$/;
const EXIT = /^从(.+)出站$/;

type Gates = Pick<NormalizedTransitDetails, "departureEntrance" | "arrivalExit">;
type TransitPart = Readonly<{ walk: WebStep }> | Readonly<{ ride: RideStep }>;

export function normalizeTransitRoute(route: WebRoute, anchor: TransitTimeAnchor): NormalizedRoute {
  const parts = segmentsOf(route.legs).flatMap(readPart);
  if (!isOnTime(parts, anchor)) throw new SourceFault("changed");
  const shapes = sliceByStarts(route.path, parts.map((part) => ("walk" in part ? part.walk : part.ride)));
  const total = {
    distanceMeters: route.distanceMeters,
    durationSeconds: route.durationSeconds,
    encodedPolyline: encodePolyline(route.path),
  };
  const others = route.others.flatMap(ridesOf);
  const steps = parts.map((part, index) => transitStep(part, shapes[index] ?? [], others, gatesOf(parts, index)));
  return { ...total, legs: [{ ...total, steps }] };
}

/** Whether a route has a ride in it; a trip on foot is never presented as one by train. */
export function isTransitTrip(route: unknown): boolean {
  const kinds = segmentsOf(at(route, 1)).map((segment) => at(segment, 0, 0));
  return kinds.includes(RIDE_SEGMENT) &&
    kinds.every((kind) => kind === RIDE_SEGMENT || kind === WALK_SEGMENT);
}

function segmentsOf(legs: unknown): readonly unknown[] {
  return required(listAt(legs, 0, 1));
}

function readPart(segment: unknown): TransitPart[] {
  if (at(segment, 0, 0) === RIDE_SEGMENT) return [{ ride: readRide(at(segment, 0)) }];
  const steps = readSegmentSteps(segment);
  const stated = amountAt(segment, 0, 3, 0) ?? 0;
  const untold = stated - steps.reduce((total, step) => total + step.durationSeconds, 0);
  // The app works out when to set off from these times, so none of the walk may go missing.
  return steps.map((step, index) => ({
    walk: index === steps.length - 1 && untold > 0
      ? { ...step, durationSeconds: step.durationSeconds + untold }
      : step,
  }));
}

/** The rides of another suggestion. It is only looked at for more departures, so an odd one is left out. */
function ridesOf(route: unknown): NormalizedTransitDetails[] {
  try {
    return segmentsOf(at(route, 1))
      .filter((segment) => at(segment, 0, 0) === RIDE_SEGMENT)
      .map((segment) => readRide(at(segment, 0)).transit);
  } catch (error) {
    if (error instanceof SourceFault) return [];
    throw error;
  }
}

/**
 * The entrance to go in by and the exit to come out of, as the walks before and after a ride name
 * them. Google also lists a gate with the stop, but on a change that is the one of the next station.
 */
function gatesOf(parts: readonly TransitPart[], index: number): Gates {
  const departureEntrance = gateIn(walksUntilRide(parts.slice(0, index).toReversed()), ENTRANCE);
  const arrivalExit = gateIn(walksUntilRide(parts.slice(index + 1)), EXIT);
  return {
    ...(departureEntrance === undefined ? {} : { departureEntrance }),
    ...(arrivalExit === undefined ? {} : { arrivalExit }),
  };
}

function walksUntilRide(parts: readonly TransitPart[]): WebStep[] {
  const end = parts.findIndex((part) => "ride" in part);
  return parts.slice(0, end < 0 ? parts.length : end).flatMap((part) => ("walk" in part ? [part.walk] : []));
}

function gateIn(walks: readonly WebStep[], sentence: RegExp): string | undefined {
  return walks
    .flatMap((walk) => walk.instruction?.split(" · ") ?? [])
    .map((said) => sentence.exec(said)?.[1])
    .find((gate) => gate !== undefined);
}

function transitStep(
  part: TransitPart,
  shape: readonly Coordinate[],
  others: readonly NormalizedTransitDetails[],
  gates: Gates,
): NormalizedRouteStep {
  if ("walk" in part) return normalizedStep(part.walk, "WALK", shape);
  return {
    travelMode: "TRANSIT",
    distanceMeters: Math.round(pathMeters(shape)),
    durationSeconds: part.ride.durationSeconds,
    ...(shape.length === 0 ? {} : { encodedPolyline: encodePolyline(shape) }),
    transit: { ...withLaterDepartures(part.ride.transit, others), ...gates },
  };
}

function isOnTime(parts: readonly TransitPart[], anchor: TransitTimeAnchor): boolean {
  const rides = parts.flatMap((part) => ("ride" in part ? [part.ride.transit] : []));
  const last = rides.at(-1);
  // A late ride fits the time that was asked for by what the timetable says, or by when it really goes.
  const told = anchor.isArrival
    ? [last?.scheduledArrivalTime, last?.arrivalTime]
    : [rides[0]?.scheduledDepartureTime, rides[0]?.departureTime];
  const lateSeconds = told.flatMap((time) => time === undefined ? [] : (Date.parse(time) - anchor.time.getTime()) / 1_000);
  if (lateSeconds.length === 0) return true;
  return anchor.isArrival
    ? Math.min(...lateSeconds) <= TIME_TOLERANCE_SECONDS
    : Math.max(...lateSeconds) >= -TIME_TOLERANCE_SECONDS;
}
