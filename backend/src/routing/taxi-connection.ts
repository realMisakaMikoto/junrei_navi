import type { Coordinate, NormalizedRoute } from "../contract.js";
import { ApiError } from "../errors.js";
import { haversineMeters, metersToPath, pathMeters } from "../geo/distance.js";
import { estimatedCountryDrive } from "../geo/pace.js";
import { decodePolyline } from "../geo/polyline.js";
import {
  arrivesAt,
  drivenSeconds,
  leavesAt,
  movedTo,
  rideSpanOf,
  routeOf,
  taxiSeconds,
  withTaxis,
  type RideSpan,
  type Spot,
  type TaxiTrip,
  type Taxis,
  type Way,
} from "./taxi-trip.js";
import type { TransitRouteRequest } from "./walk-fallback.js";
import { within } from "./within.js";

/** Closer than this, the way is walked where nothing runs. */
const MIN_TRIP_METERS = 3_000;
/** Whoever is this close to a station walks there. */
const AT_STATION_METERS = 1_500;
const LONGEST_TAXI_SECONDS = 45 * 60;
const FARTHEST_STATION_METERS = 30_000;
/** Bus stops are in no table here, so they are looked for along the road, this far from its end. */
const ON_THE_ROAD_SECONDS = [12 * 60, 25 * 60] as const;
/** With more of the way than this in a taxi, one might as well take it all the way. */
const LARGEST_TAXI_SHARE = 0.7;
const MOST_RIDES = 8;
/** One less than the web source takes at once, so that other users still get their turn. */
const RIDES_AT_ONCE = 2;

/** What is worth saving by a taxi to a better station: a walk to the first ride, or the wait for it. */
const LONG_WALK_SECONDS = 8 * 60;
const LONG_WAIT_SECONDS = 20 * 60;
const FARTHEST_SHORTCUT_METERS = 10_000;
const LONGEST_SHORTCUT_SECONDS = 15 * 60;
/** A station this close to a line is one of its own, and a taxi there only meets the same train. */
const ON_THE_LINE_METERS = 300;
/** Which of the nearest stations is tried with which of the best ends, so that each has its turn early. */
const SHORTCUT_PAIRS = [[0, 0], [0, 1], [1, 0], [1, 1], [2, 0]] as const;

/** A minute in a taxi costs half a minute more than it takes, because it is paid by the minute. */
const TAXI_PRICE = 0.5;
/** So much too early or too late is made up for by the time to change. */
const TIME_TOLERANCE_MILLIS = 3 * 60_000;
/** The way by car alone is good to know, but not worth more of the time. */
const DIRECT_PATIENCE_MILLIS = 1_500;
/** No ride is asked for any more when less than this is left: for the first look, and for shortcuts. */
const FIRST_LOOK_KEEPS_MILLIS = 3_800;
const SHORTCUTS_KEEP_MILLIS = 2_800;
/** What one more look at the real way of a taxi needs, when there is a trip already. */
const ANOTHER_DRIVE_MILLIS = 800;
const TRIPS_TRIED = 3;

export type TaxiSearch = Readonly<{
  stationsAround: (place: Coordinate, farthestMeters: number) => readonly Coordinate[];
  /** How far each place is by car, estimated where it cannot be measured; nothing where no road leads. */
  drivesFrom: (from: Coordinate, places: readonly Coordinate[]) => Promise<ReadonlyArray<Way | undefined>>;
  /** The way by car with its shape. */
  drive: (from: Coordinate, to: Coordinate) => Promise<Way>;
  ride: (request: TransitRouteRequest) => Promise<NormalizedRoute>;
  now: () => Date;
  millisLeft: () => number;
}>;

type Quest = Readonly<{
  start: Coordinate;
  end: Coordinate;
  /** When the user wants to leave, or to be there. */
  askedAt: number;
  isArrival: boolean;
  /** How long the way by car alone takes. */
  directSeconds: number;
  search: TaxiSearch;
}>;

/**
 * Closes the gap to a place that no train or bus reaches with a taxi, as the app of Google Maps does.
 * It is meant for trips that have no ride, and says `NO_ROUTE` where a taxi does not help either.
 */
export async function routeWithTaxi(request: TransitRouteRequest, search: TaxiSearch): Promise<NormalizedRoute> {
  const [start, end] = request.locations;
  if (start === undefined || end === undefined) throw new ApiError("INVALID_ARGUMENT");
  const isFarFromStart = isFarFromStations(start, search);
  const isFarFromEnd = isFarFromStations(end, search);
  if (haversineMeters(start, end) < MIN_TRIP_METERS || (!isFarFromStart && !isFarFromEnd)) throw new ApiError("NO_ROUTE");
  const [direct, firstStations, lastStations] = await Promise.all([
    within(answered(search.drive(start, end)), DIRECT_PATIENCE_MILLIS),
    isFarFromStart ? stationSpots(start, search, FARTHEST_STATION_METERS) : [],
    isFarFromEnd ? stationSpots(end, search, FARTHEST_STATION_METERS) : [],
  ]);
  const quest: Quest = {
    start,
    end,
    askedAt: Date.parse(request.arrivalTime ?? request.departureTime ?? search.now().toISOString()),
    isArrival: request.arrivalTime !== undefined,
    directSeconds: (direct ?? estimatedCountryDrive(start, end)).durationSeconds,
    search,
  };
  const plans = plansFor(
    isFarFromStart ? inOrderOfPromise(firstStations, roadSpots(direct, "start")) : [],
    isFarFromEnd ? inOrderOfPromise(lastStations, roadSpots(direct, "end")) : [],
  );
  const { trips, isSourceWell } = await tripsFor(plans.slice(0, MOST_RIDES), quest, FIRST_LOOK_KEEPS_MILLIS);
  const shortcuts = isSourceWell && search.millisLeft() > SHORTCUTS_KEEP_MILLIS
    ? await tripsFor(await shortcutsFor(byCost(trips, quest), quest), quest, SHORTCUTS_KEEP_MILLIS)
    : { trips: [] };
  return bestToDrive(byCost([...trips, ...shortcuts.trips], quest), quest);
}

function isFarFromStations(place: Coordinate, { stationsAround }: TaxiSearch): boolean {
  return stationsAround(place, AT_STATION_METERS).length === 0;
}

/** The stations around a place, the one with the shortest drive first. The way back takes about as long. */
async function stationSpots(place: Coordinate, search: TaxiSearch, farthestMeters: number): Promise<Spot[]> {
  const stations = search.stationsAround(place, farthestMeters);
  const ways = (await answered(search.drivesFrom(place, stations))) ?? [];
  return stations
    .flatMap((station, index) => {
      const way = ways[index];
      return way === undefined ? [] : [{ place: station, way }];
    })
    .filter(({ way }) => way.durationSeconds <= LONGEST_TAXI_SECONDS)
    .toSorted((a, b) => a.way.durationSeconds - b.way.durationSeconds);
}

/** Places on the way by car, from which a bus stop cannot be far if any bus uses that road. */
function roadSpots(direct: Way | undefined, near: "start" | "end"): Spot[] {
  if (direct?.encodedPolyline === undefined) return [];
  const { durationSeconds, distanceMeters } = direct;
  const shape = shapeOrNothing(direct.encodedPolyline);
  const path = near === "end" ? shape.toReversed() : shape;
  return ON_THE_ROAD_SECONDS.flatMap((seconds) => {
    const share = seconds / durationSeconds;
    const place = share > LARGEST_TAXI_SHARE ? undefined : pointAt(path, share);
    if (place === undefined) return [];
    return [{ place, way: { durationSeconds: seconds, distanceMeters: Math.round(distanceMeters * share) } }];
  });
}

/** A way right across the country has more points than are read here. */
function shapeOrNothing(encodedPolyline: string): Coordinate[] {
  try {
    return decodePolyline(encodedPolyline);
  } catch (error) {
    if (error instanceof ApiError) return [];
    throw error;
  }
}

/** Between two points as well: on a straight road they can be far apart. */
function pointAt(path: readonly Coordinate[], share: number): Coordinate | undefined {
  let left = pathMeters(path) * share;
  for (const [index, point] of path.entries()) {
    const next = path[index + 1];
    if (next === undefined) return point;
    const meters = haversineMeters(point, next);
    if (left <= meters) return pointBetween(point, next, meters === 0 ? 0 : left / meters);
    left -= meters;
  }
  return undefined;
}

function pointBetween(a: Coordinate, b: Coordinate, share: number): Coordinate {
  return {
    latitude: a.latitude + (b.latitude - a.latitude) * share,
    longitude: a.longitude + (b.longitude - a.longitude) * share,
  };
}

/** Time may run out before every place is asked about, so the likely ones come first. */
function inOrderOfPromise(stations: readonly Spot[], onTheRoad: readonly Spot[]): Spot[] {
  const [near, far] = onTheRoad;
  return [...stations.slice(0, 1), near, ...stations.slice(1, 4), far, ...stations.slice(4)]
    .filter((spot) => spot !== undefined);
}

function plansFor(before: readonly Spot[], after: readonly Spot[]): Taxis[] {
  if (before.length === 0) return after.map((spot) => ({ after: spot }));
  if (after.length === 0) return before.map((spot) => ({ before: spot }));
  const [firstBefore, secondBefore] = before;
  const [firstAfter, secondAfter, thirdAfter] = after;
  const pairs = [
    [firstBefore, firstAfter],
    // A bus may still serve one of the two ends.
    [undefined, firstAfter],
    [firstBefore, undefined],
    [firstBefore, secondAfter],
    [secondBefore, firstAfter],
    [firstBefore, thirdAfter],
    [secondBefore, secondAfter],
  ] as const;
  return pairs
    .map(([first, last]) => ({ ...(first === undefined ? {} : { before: first }), ...(last === undefined ? {} : { after: last }) }))
    .filter((plan, index, all) => drivenSeconds(plan) > 0 && all.findIndex((other) => isSamePlan(plan, other)) === index);
}

function isSamePlan(a: Taxis, b: Taxis): boolean {
  return a.before === b.before && a.after === b.after;
}

type FoundTrips = Readonly<{ trips: readonly TaxiTrip[]; isSourceWell: boolean }>;

/**
 * A few at a time and only while there is time, so that whatever was found by then can be used. A
 * source that lets one question down is asked no more: a few such questions close it for everybody.
 */
async function tripsFor(plans: readonly Taxis[], quest: Quest, millisKept: number): Promise<FoundTrips> {
  const waiting = plans.filter((plan) => !isTooMuchDriving(plan, quest)).values();
  let isSourceWell = true;
  const work = async (): Promise<TaxiTrip[]> => {
    const trips: TaxiTrip[] = [];
    while (isSourceWell && quest.search.millisLeft() > millisKept) {
      const next = waiting.next();
      if (next.done === true) break;
      try {
        const trip = await tripWith(next.value, quest);
        if (isUsable(trip, quest)) trips.push(trip);
      } catch (error) {
        if (!(error instanceof ApiError)) throw error;
        if (error.code !== "NO_ROUTE") isSourceWell = false;
      }
    }
    return trips;
  };
  const trips = (await Promise.all(Array.from({ length: RIDES_AT_ONCE }, work))).flat();
  return { trips, isSourceWell };
}

async function tripWith(plan: Taxis, quest: Quest): Promise<TaxiTrip> {
  const { route, rides } = await rideWithSpan(plan, quest);
  return withTaxis(route, rides, {
    ...(plan.before === undefined ? {} : { before: movedTo(rides.first, plan.before, quest.start) }),
    ...(plan.after === undefined ? {} : { after: movedTo(rides.last, plan.after, quest.end) }),
  });
}

async function rideWithSpan(plan: Taxis, quest: Quest): Promise<Readonly<{ route: NormalizedRoute; rides: RideSpan }>> {
  const route = await quest.search.ride(rideRequest(plan, quest));
  const rides = rideSpanOf(route);
  if (rides === undefined) throw new ApiError("NO_ROUTE");
  return { route, rides };
}

function rideRequest({ before, after }: Taxis, { start, end, askedAt, isArrival }: Quest): TransitRouteRequest {
  const taxi = isArrival ? after : before;
  const away = taxi === undefined ? 0 : taxiSeconds(taxi) * 1_000;
  const time = new Date(isArrival ? askedAt - away : askedAt + away).toISOString();
  return {
    mode: "TRANSIT",
    locations: [before?.place ?? start, after?.place ?? end],
    ...(isArrival ? { arrivalTime: time } : { departureTime: time }),
  };
}

function isUsable(trip: TaxiTrip, quest: Quest): boolean {
  if (isTooMuchDriving(trip, quest)) return false;
  return quest.isArrival
    ? arrivesAt(trip) <= quest.askedAt + TIME_TOLERANCE_MILLIS
    : leavesAt(trip) >= quest.askedAt - TIME_TOLERANCE_MILLIS;
}

function isTooMuchDriving(taxis: Taxis, { directSeconds }: Quest): boolean {
  const isTooLong = [taxis.before, taxis.after]
    .some((spot) => spot !== undefined && spot.way.durationSeconds > LONGEST_TAXI_SECONDS);
  return isTooLong || drivenSeconds(taxis) > directSeconds * LARGEST_TAXI_SHARE;
}

function costOf(trip: TaxiTrip, { askedAt, isArrival }: Quest): number {
  const seconds = (isArrival ? askedAt - leavesAt(trip) : arrivesAt(trip) - askedAt) / 1_000;
  return seconds + drivenSeconds(trip) * TAXI_PRICE;
}

function byCost(trips: readonly TaxiTrip[], quest: Quest): TaxiTrip[] {
  return trips.toSorted((a, b) => costOf(a, quest) - costOf(b, quest));
}

/** Where the first ride is far or leaves late, a taxi can also reach a line that is faster or runs more often. */
async function shortcutsFor(trips: readonly TaxiTrip[], quest: Quest): Promise<Taxis[]> {
  const { start, search } = quest;
  const [best] = trips;
  if (best?.after === undefined || best.before !== undefined || !hasSlowStart(best, quest)) return [];
  const isOnSameLine = (station: Coordinate): boolean =>
    trips.some(({ rides }) => metersToPath(station, rides.firstLine) <= ON_THE_LINE_METERS);
  const nearby = (await stationSpots(start, search, FARTHEST_SHORTCUT_METERS))
    .filter(({ way }) => way.durationSeconds <= LONGEST_SHORTCUT_SECONDS)
    .filter(({ place }) => haversineMeters(start, place) > AT_STATION_METERS && !isOnSameLine(place));
  const ends = differentEnds(trips);
  return SHORTCUT_PAIRS.flatMap(([station, end]) => {
    const before = nearby[station];
    const after = ends[end];
    return before === undefined || after === undefined ? [] : [{ before, after }];
  });
}

function hasSlowStart(trip: TaxiTrip, { askedAt, isArrival }: Quest): boolean {
  if (trip.rides.secondsBefore >= LONG_WALK_SECONDS) return true;
  return !isArrival && leavesAt(trip) - askedAt >= LONG_WAIT_SECONDS * 1_000;
}

/** Where the taxis at the end of these trips start, each such place once. */
function differentEnds(trips: readonly TaxiTrip[]): Spot[] {
  return trips
    .flatMap(({ after }) => after ?? [])
    .filter((end, index, all) =>
      all.findIndex((other) => haversineMeters(end.place, other.place) <= AT_STATION_METERS) === index);
}

/**
 * So far the ways of the taxis are only about right. The first trip that is still the best with its
 * real ways is taken, so the others need not be looked up.
 */
async function bestToDrive(trips: readonly TaxiTrip[], quest: Quest): Promise<NormalizedRoute> {
  let best: TaxiTrip | undefined;
  for (const trip of trips.slice(0, TRIPS_TRIED)) {
    const millisLeft = quest.search.millisLeft();
    const isSettled = best !== undefined &&
      (costOf(best, quest) <= costOf(trip, quest) || millisLeft < ANOTHER_DRIVE_MILLIS);
    if (isSettled || millisLeft <= 0) break;
    const real = await within(withRealWays(trip, quest), millisLeft);
    if (real === undefined || !isUsable(real, quest)) continue;
    if (best === undefined || costOf(real, quest) < costOf(best, quest)) best = real;
  }
  if (best === undefined) throw new ApiError("NO_ROUTE");
  return routeOf(best);
}

/** The trip with the ways that the taxis really take, or nothing where one cannot be found. */
async function withRealWays(trip: TaxiTrip, { start, end, search }: Quest): Promise<TaxiTrip | undefined> {
  const [before, after] = await Promise.all([
    trip.before === undefined ? undefined : realWay(trip.before, start, trip.before.place, search),
    trip.after === undefined ? undefined : realWay(trip.after, trip.after.place, end, search),
  ]);
  if ((trip.before === undefined) !== (before === undefined)) return undefined;
  if ((trip.after === undefined) !== (after === undefined)) return undefined;
  return { ...trip, ...(before === undefined ? {} : { before }), ...(after === undefined ? {} : { after }) };
}

async function realWay(spot: Spot, from: Coordinate, to: Coordinate, search: TaxiSearch): Promise<Spot | undefined> {
  const way = await answered(search.drive(from, to));
  return way?.encodedPolyline === undefined ? undefined : { ...spot, way };
}

/** One question without an answer does not end the search. */
async function answered<T>(question: Promise<T>): Promise<T | undefined> {
  try {
    return await question;
  } catch (error) {
    if (error instanceof ApiError) return undefined;
    throw error;
  }
}
