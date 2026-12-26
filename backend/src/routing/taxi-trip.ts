import type { Coordinate, NormalizedRoute, NormalizedRouteStep } from "../contract.js";
import { haversineMeters } from "../geo/distance.js";
import { decodePolyline } from "../geo/polyline.js";

/** To find the taxi and to get from it to the platform, or from the platform to it. */
export const CHANGE_SECONDS = 5 * 60;

/** The way of a taxi. Without a shape its length and time are only estimates. */
export type Way = Readonly<{ distanceMeters: number; durationSeconds: number; encodedPolyline?: string }>;
/** Where one changes between a taxi and a ride, and the way of the taxi to there or from there. */
export type Spot = Readonly<{ place: Coordinate; way: Way }>;
/** Where a taxi is taken: to the first ride, from the last, or both. */
export type Taxis = Readonly<{ before?: Spot; after?: Spot }>;

/** The rides of a trip with whatever is walked around them, and the taxis that replace some of the walks. */
export type TaxiTrip = Taxis & Readonly<{ steps: readonly NormalizedRouteStep[]; rides: RideSpan }>;

/** Where and when the rides of a trip begin and end, and how long the walks before and after them take. */
export type RideSpan = Readonly<{
  first: Coordinate;
  last: Coordinate;
  /** The shape of the first ride. */
  firstLine: readonly Coordinate[];
  departsAt: number;
  arrivesAt: number;
  secondsBefore: number;
  secondsAfter: number;
}>;

/** Nothing where the route does not say when or where its rides begin and end. */
export function rideSpanOf(route: NormalizedRoute): RideSpan | undefined {
  const steps = stepsOf(route);
  const firstRide = steps.findIndex(isRide);
  const lastRide = steps.findLastIndex(isRide);
  const firstLine = shapeOf(steps[firstRide]);
  const [first] = firstLine;
  const last = shapeOf(steps[lastRide]).at(-1);
  const departsAt = Date.parse(steps[firstRide]?.transit?.departureTime ?? "");
  const arrivesAt = Date.parse(steps[lastRide]?.transit?.arrivalTime ?? "");
  if (first === undefined || last === undefined || Number.isNaN(departsAt) || Number.isNaN(arrivesAt)) return undefined;
  return {
    first,
    last,
    firstLine,
    departsAt,
    arrivesAt,
    secondsBefore: secondsOf(steps.slice(0, firstRide)),
    secondsAfter: secondsOf(steps.slice(lastRide + 1)),
  };
}

export function withTaxis(route: NormalizedRoute, rides: RideSpan, taxis: Taxis): TaxiTrip {
  const steps = stepsOf(route);
  const from = taxis.before === undefined ? 0 : steps.findIndex(isRide);
  const to = taxis.after === undefined ? steps.length : steps.findLastIndex(isRide) + 1;
  return { ...taxis, rides, steps: steps.slice(from, to) };
}

export function leavesAt({ before, rides }: TaxiTrip): number {
  return rides.departsAt - (before === undefined ? rides.secondsBefore : taxiSeconds(before)) * 1_000;
}

export function arrivesAt({ after, rides }: TaxiTrip): number {
  return rides.arrivesAt + (after === undefined ? rides.secondsAfter : taxiSeconds(after)) * 1_000;
}

/**
 * The taxi goes to the stop itself, which can be well away from the place that was asked about. Its
 * way changes with how far that is from where the taxi comes from or goes to.
 */
export function movedTo(stop: Coordinate, { place, way }: Spot, otherEnd: Coordinate): Spot {
  const share = haversineMeters(stop, otherEnd) / Math.max(1, haversineMeters(place, otherEnd));
  return {
    place: stop,
    way: {
      distanceMeters: Math.round(way.distanceMeters * share),
      durationSeconds: Math.round(way.durationSeconds * share),
    },
  };
}

export function drivenSeconds({ before, after }: Taxis): number {
  return (before?.way.durationSeconds ?? 0) + (after?.way.durationSeconds ?? 0);
}

/** The shapes stand with the steps, which is where the app reads them. */
export function routeOf(trip: TaxiTrip): NormalizedRoute {
  const steps = [
    ...(trip.before === undefined ? [] : [taxiStep(trip.before)]),
    ...trip.steps,
    ...(trip.after === undefined ? [] : [taxiStep(trip.after)]),
  ];
  const total = {
    distanceMeters: steps.reduce((sum, step) => sum + step.distanceMeters, 0),
    durationSeconds: Math.round((arrivesAt(trip) - leavesAt(trip)) / 1_000),
  };
  return { ...total, legs: [{ ...total, steps }] };
}

/** Whoever sits in a taxi needs no turns, so the whole way is one step. */
function taxiStep(spot: Spot): NormalizedRouteStep {
  const { distanceMeters, encodedPolyline } = spot.way;
  return {
    travelMode: "DRIVE",
    distanceMeters,
    durationSeconds: taxiSeconds(spot),
    ...(encodedPolyline === undefined ? {} : { encodedPolyline }),
  };
}

/**
 * The change is part of it: the app works out when to set off from when the first ride leaves and how
 * long the steps before it take, and would otherwise have the user reach the train as it leaves.
 */
export function taxiSeconds({ way }: Spot): number {
  return way.durationSeconds + CHANGE_SECONDS;
}

function stepsOf(route: NormalizedRoute): readonly NormalizedRouteStep[] {
  return route.legs.flatMap((leg) => leg.steps);
}

function isRide(step: NormalizedRouteStep): boolean {
  return step.transit !== undefined;
}

function secondsOf(steps: readonly NormalizedRouteStep[]): number {
  return steps.reduce((total, step) => total + step.durationSeconds, 0);
}

function shapeOf(step: NormalizedRouteStep | undefined): Coordinate[] {
  return step?.encodedPolyline === undefined ? [] : decodePolyline(step.encodedPolyline);
}
