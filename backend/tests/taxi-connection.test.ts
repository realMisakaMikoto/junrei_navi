import assert from "node:assert/strict";
import { test } from "node:test";
import type { Coordinate, NormalizedRoute, NormalizedRouteStep } from "../src/contract.js";
import { ApiError } from "../src/errors.js";
import { haversineMeters } from "../src/geo/distance.js";
import { decodePolyline, encodePolyline } from "../src/geo/polyline.js";
import { stationsAround } from "../src/routing/stations.js";
import { routeWithTaxi, type TaxiSearch } from "../src/routing/taxi-connection.js";
import type { Way } from "../src/routing/taxi-trip.js";
import type { TransitRouteRequest } from "../src/routing/walk-fallback.js";

// A made-up country along one line of longitude; a hundredth of a degree is about 1.1 km.
const at = (latitude: number, longitude = 135): Coordinate => ({ latitude, longitude });
const TOWN = at(35);
const TEMPLE = at(35.5);
const NEAR_STATION = at(35.4);
const FAR_STATION = at(35.7);
const NINE = Date.parse("2026-12-28T00:00:00Z");
const MINUTE = 60_000;
const CHANGE_MINUTES = 5;

type World = Readonly<{
  stations?: readonly Coordinate[];
  /** Minutes by car for a kilometre as the crow flies. */
  minutesPerKilometer?: number;
  ride?: (request: TransitRouteRequest) => NormalizedRoute | undefined;
  millisLeft?: () => number;
}>;

function way(from: Coordinate, to: Coordinate, minutesPerKilometer: number, hasShape: boolean): Way {
  const meters = haversineMeters(from, to);
  const points = Array.from({ length: 21 }, (_, index) => at(
    from.latitude + ((to.latitude - from.latitude) * index) / 20,
    from.longitude + ((to.longitude - from.longitude) * index) / 20,
  ));
  return {
    distanceMeters: Math.round(meters),
    durationSeconds: Math.round((meters / 1_000) * minutesPerKilometer * 60),
    ...(hasShape ? { encodedPolyline: encodePolyline(points) } : {}),
  };
}

const walk = (minutes: number): NormalizedRouteStep =>
  ({ travelMode: "WALK", distanceMeters: minutes * 80, durationSeconds: minutes * 60 });

/** One train that leaves ten minutes after the user gets there and takes an hour. */
function train(request: TransitRouteRequest, options: Readonly<{ from?: Coordinate; to?: Coordinate; walkBefore?: number; walkAfter?: number; minutes?: number; wait?: number }> = {}): NormalizedRoute {
  const { walkBefore = 0, walkAfter = 0, minutes = 60, wait = 10 } = options;
  const [origin, destination] = request.locations;
  const from = options.from ?? origin ?? TOWN;
  const to = options.to ?? destination ?? TEMPLE;
  const departure = request.arrivalTime === undefined
    ? Date.parse(request.departureTime ?? "") + (walkBefore + wait) * MINUTE
    : Date.parse(request.arrivalTime) - (minutes + 10) * MINUTE;
  const ride: NormalizedRouteStep = {
    travelMode: "TRANSIT",
    distanceMeters: Math.round(haversineMeters(from, to)),
    durationSeconds: minutes * 60,
    encodedPolyline: encodePolyline([from, to]),
    transit: {
      departureStop: "A",
      arrivalStop: "B",
      departureTime: new Date(departure).toISOString(),
      arrivalTime: new Date(departure + minutes * MINUTE).toISOString(),
    },
  };
  const steps = [...(walkBefore > 0 ? [walk(walkBefore)] : []), ride, ...(walkAfter > 0 ? [walk(walkAfter)] : [])];
  const total = { distanceMeters: 1, durationSeconds: 1 };
  return { ...total, legs: [{ ...total, steps }] };
}

function searchIn(world: World): Readonly<{ search: TaxiSearch; asked: TransitRouteRequest[]; driven: string[] }> {
  const asked: TransitRouteRequest[] = [];
  const driven: string[] = [];
  const { stations = [TOWN, NEAR_STATION, FAR_STATION], minutesPerKilometer = 1.5 } = world;
  const search: TaxiSearch = {
    stationsAround: (place, farthestMeters) => stations
      .filter((station) => haversineMeters(place, station) <= farthestMeters)
      .toSorted((a, b) => haversineMeters(place, a) - haversineMeters(place, b)),
    drivesFrom: async (from, places) => places.map((place) => way(from, place, minutesPerKilometer, false)),
    drive: async (from, to) => {
      driven.push(`${from.latitude}>${to.latitude}`);
      return way(from, to, minutesPerKilometer, true);
    },
    ride: async (request) => {
      asked.push(request);
      const isAtStation = (place: Coordinate | undefined) =>
        stations.some((station) => place !== undefined && haversineMeters(station, place) < 1_500);
      const route = world.ride === undefined
        ? request.locations.every(isAtStation) ? train(request) : undefined
        : world.ride(request);
      if (route === undefined) throw new ApiError("NO_ROUTE");
      return route;
    },
    now: () => new Date(NINE),
    millisLeft: world.millisLeft ?? (() => 8_000),
  };
  return { search, asked, driven };
}

const leaveAtNine = (from: Coordinate, to: Coordinate): TransitRouteRequest =>
  ({ mode: "TRANSIT", locations: [from, to], departureTime: new Date(NINE).toISOString() });

const isNoRoute = (error: unknown) => error instanceof ApiError && error.code === "NO_ROUTE";
const modesOf = (route: NormalizedRoute) => route.legs.flatMap((leg) => leg.steps.map((step) => step.travelMode));
const stepsOf = (route: NormalizedRoute) => route.legs.flatMap((leg) => leg.steps);

test("a taxi goes on from the station, and the time to change is part of it", async () => {
  const { search } = searchIn({});
  const route = await routeWithTaxi(leaveAtNine(TOWN, TEMPLE), search);
  assert.deepEqual(modesOf(route), ["TRANSIT", "DRIVE"]);
  const taxi = stepsOf(route).at(-1);
  const drive = way(NEAR_STATION, TEMPLE, 1.5, true);
  assert.equal(taxi?.durationSeconds, drive.durationSeconds + CHANGE_MINUTES * 60);
  assert.equal(taxi?.distanceMeters, drive.distanceMeters);
  assert.equal(taxi?.encodedPolyline, drive.encodedPolyline);
  // An hour on the train and the taxi, from when the train leaves.
  assert.equal(route.durationSeconds, 60 * 60 + (taxi?.durationSeconds ?? 0));
  assert.equal(route.distanceMeters, stepsOf(route).reduce((sum, step) => sum + step.distanceMeters, 0));
});

test("on the way back the taxi comes first, and the train is one that it can catch", async () => {
  const { search, asked } = searchIn({});
  const route = await routeWithTaxi(leaveAtNine(TEMPLE, TOWN), search);
  assert.deepEqual(modesOf(route), ["DRIVE", "TRANSIT"]);
  const [taxi, ride] = stepsOf(route);
  const leaves = Date.parse(ride?.transit?.departureTime ?? "") - (taxi?.durationSeconds ?? 0) * 1_000;
  assert.ok(leaves >= NINE, "the user does not have to have left already");
  assert.ok(asked.every((request) => Date.parse(request.departureTime ?? "") > NINE));
});

test("a trip between two remote places has a taxi at both ends", async () => {
  const hut = at(34.8);
  const { search } = searchIn({ stations: [at(34.9), NEAR_STATION] });
  assert.deepEqual(modesOf(await routeWithTaxi(leaveAtNine(hut, TEMPLE), search)), ["DRIVE", "TRANSIT", "DRIVE"]);
});

test("a trip that has to be there in time leaves the taxi enough of it", async () => {
  const eleven = NINE + 120 * MINUTE;
  const { search, asked } = searchIn({});
  const route = await routeWithTaxi(
    { mode: "TRANSIT", locations: [TOWN, TEMPLE], arrivalTime: new Date(eleven).toISOString() },
    search,
  );
  const [ride, taxi] = stepsOf(route);
  assert.ok(Date.parse(ride?.transit?.arrivalTime ?? "") + (taxi?.durationSeconds ?? 0) * 1_000 <= eleven);
  assert.ok(asked.every((request) => request.departureTime === undefined && Date.parse(request.arrivalTime ?? "") < eleven));
});

test("the taxi starts at the stop that the ride ends at, not where it was asked about", async () => {
  const stop = at(35.44);
  const { search } = searchIn({
    ride: (request) => request.locations[1]?.latitude === NEAR_STATION.latitude
      ? train(request, { to: stop, walkAfter: 50 })
      : undefined,
  });
  const route = await routeWithTaxi(leaveAtNine(TOWN, TEMPLE), search);
  assert.deepEqual(modesOf(route), ["TRANSIT", "DRIVE"], "the walk that the taxi replaces is gone");
  assert.equal(decodePolyline(stepsOf(route).at(-1)?.encodedPolyline ?? "")[0]?.latitude, stop.latitude);
});

test("where no station is near, a bus stop on the road will do", async () => {
  const { search, asked } = searchIn({ stations: [TOWN], ride: (request) => train(request) });
  const route = await routeWithTaxi(leaveAtNine(TOWN, TEMPLE), search);
  assert.deepEqual(modesOf(route), ["TRANSIT", "DRIVE"]);
  const latitudes = asked.map((request) => request.locations[1]?.latitude ?? 0);
  assert.ok(latitudes.length > 0 && latitudes.every((latitude) => latitude > 35.2 && latitude < 35.5), String(latitudes));
});

test("on a straight road, whose shape has no points on the way, the stop is looked for at the right place", async () => {
  const { search, asked } = searchIn({ stations: [TOWN], ride: (request) => train(request) });
  const straight: TaxiSearch = {
    ...search,
    drive: async (from, to) => ({ ...(await search.drive(from, to)), encodedPolyline: encodePolyline([from, to]) }),
  };
  assert.deepEqual(modesOf(await routeWithTaxi(leaveAtNine(TOWN, TEMPLE), straight)), ["TRANSIT", "DRIVE"]);
  // 12 and 25 of the 83 minutes that the whole way takes.
  assert.deepEqual(asked.map((request) => request.locations[1]?.latitude.toFixed(2)).sort(), ["35.35", "35.43"]);
});

test("no taxi of more than 45 minutes is taken, and none that goes nearly all the way", async () => {
  const slow = searchIn({ minutesPerKilometer: 4.2 });
  await assert.rejects(routeWithTaxi(leaveAtNine(TOWN, TEMPLE), slow.search), isNoRoute);
  const besideTheTown = searchIn({ stations: [TOWN, at(35.01)], ride: (request) => train(request, { to: at(34.9) }) });
  await assert.rejects(routeWithTaxi(leaveAtNine(TOWN, at(35.05)), besideTheTown.search), isNoRoute);
});

test("the earlier arrival wins, unless the taxi is much longer for it", async () => {
  const west = at(35.5, 134.9);
  const winnerWhere = async (minutesToTheNorth: number) => {
    const { search } = searchIn({
      stations: [TOWN, west, NEAR_STATION],
      ride: (request) => {
        const isWest = request.locations[1]?.longitude === west.longitude;
        if (!isWest && request.locations[1]?.latitude !== NEAR_STATION.latitude) return undefined;
        return train(request, { minutes: isWest ? 60 : minutesToTheNorth });
      },
    });
    const taxi = stepsOf(await routeWithTaxi(leaveAtNine(TOWN, TEMPLE), search)).at(-1);
    return decodePolyline(taxi?.encodedPolyline ?? "")[0]?.longitude === west.longitude ? "west" : "north";
  };
  assert.equal(await winnerWhere(59), "west");
  assert.equal(await winnerWhere(30), "north");
});

test("instead of a long walk to a slow line, a taxi can bring the user to a faster one", async () => {
  const mainLine = at(34.96);
  const nextStop = at(35.004);
  const village = at(34.985);
  const tripWith = async (walkBefore: number, wait = 0) => {
    const { search } = searchIn({
      stations: [at(34.995), nextStop, mainLine, NEAR_STATION],
      ride: (request) => {
        if (request.locations[1]?.latitude !== NEAR_STATION.latitude) return undefined;
        assert.notEqual(request.locations[0]?.latitude, nextStop.latitude, "the same slow train stops there, too");
        const isMainLine = request.locations[0]?.latitude === mainLine.latitude;
        return train(request, isMainLine ? { minutes: 30 } : { minutes: 90 - wait, walkBefore, wait });
      },
    });
    return modesOf(await routeWithTaxi(leaveAtNine(village, TEMPLE), search));
  };
  assert.deepEqual(await tripWith(15), ["DRIVE", "TRANSIT", "DRIVE"]);
  assert.deepEqual(await tripWith(5), ["WALK", "TRANSIT", "DRIVE"]);
  assert.deepEqual(await tripWith(5, 40), ["DRIVE", "TRANSIT", "DRIVE"], "nor does anybody wait for it for long");
});

test("the way of the taxi is looked up before it is shown, and only for the trip that is taken", async () => {
  const { search, driven } = searchIn({});
  const route = await routeWithTaxi(leaveAtNine(TOWN, TEMPLE), search);
  const alone = `${TOWN.latitude}>${TEMPLE.latitude}`;
  assert.deepEqual(driven, [alone, `${NEAR_STATION.latitude}>${TEMPLE.latitude}`]);
  assert.notEqual(stepsOf(route).at(-1)?.encodedPolyline, undefined);
  const without = searchIn({});
  const broken: TaxiSearch = { ...without.search, drive: async () => { throw new ApiError("UPSTREAM_UNAVAILABLE"); } };
  await assert.rejects(routeWithTaxi(leaveAtNine(TOWN, TEMPLE), broken), isNoRoute);
});

test("a taxi that turns out to take much longer gives way to the next trip", async () => {
  const behindTheMountain = at(35.45);
  const { search } = searchIn({ stations: [TOWN, behindTheMountain, NEAR_STATION] });
  const real = search.drive;
  const mountains: TaxiSearch = {
    ...search,
    drive: async (from, to) => {
      const way = await real(from, to);
      return from.latitude === behindTheMountain.latitude ? { ...way, durationSeconds: 40 * 60 } : way;
    },
  };
  const taxi = stepsOf(await routeWithTaxi(leaveAtNine(TOWN, TEMPLE), mountains)).at(-1);
  assert.equal(decodePolyline(taxi?.encodedPolyline ?? "")[0]?.latitude, NEAR_STATION.latitude);
});

test("the taxi goes to the stop itself, however close it is to the place that was asked about", async () => {
  // 440 m on: the walk there would be missing from a trip that ends the taxi where it was asked about.
  const stop = at(NEAR_STATION.latitude - 0.004);
  const { search } = searchIn({ ride: (request) => train(request, { from: stop, walkBefore: 6 }) });
  const [taxi, ride] = stepsOf(await routeWithTaxi(leaveAtNine(TEMPLE, TOWN), search));
  assert.equal(taxi?.travelMode, "DRIVE");
  assert.equal(decodePolyline(taxi?.encodedPolyline ?? "").at(-1)?.latitude, stop.latitude);
  assert.equal(ride?.travelMode, "TRANSIT");
});

test("a train for one stop and then a taxi nearly all the way is no trip", async () => {
  const oneStopOn = at(35.1);
  const { search, asked } = searchIn({ stations: [TOWN, oneStopOn], minutesPerKilometer: 0.8 });
  await assert.rejects(routeWithTaxi(leaveAtNine(TOWN, at(35.35)), search), isNoRoute);
  assert.ok(asked.every((request) => request.locations[1]?.latitude !== oneStopOn.latitude));
});

test("a source that lets one question down is not asked again, and what was found is used", async () => {
  let rides = 0;
  const { search, asked } = searchIn({
    ride: (request) => {
      rides += 1;
      if (rides > 1) throw new ApiError("UPSTREAM_UNAVAILABLE");
      return train(request, { walkBefore: 20 });
    },
  });
  assert.deepEqual(modesOf(await routeWithTaxi(leaveAtNine(TOWN, TEMPLE), search)), ["WALK", "TRANSIT", "DRIVE"]);
  assert.ok(asked.length <= 3, `${asked.length} rides were asked for`);
});

test("when time runs out, no more is asked and what was found is used", async () => {
  let rides = 0;
  const { search, asked } = searchIn({
    ride: (request) => {
      rides += 1;
      return train(request);
    },
    millisLeft: () => rides >= 1 ? 2_000 : 8_000,
  });
  assert.deepEqual(modesOf(await routeWithTaxi(leaveAtNine(TOWN, TEMPLE), search)), ["TRANSIT", "DRIVE"]);
  assert.ok(asked.length <= 3, `${asked.length} rides were asked for`);
  const late = searchIn({ millisLeft: () => 0 });
  await assert.rejects(routeWithTaxi(leaveAtNine(TOWN, TEMPLE), late.search), isNoRoute);
  assert.equal(late.asked.length, 0);
});

test("short ways and places at a station are not for a taxi", async () => {
  for (const [from, to] of [[TEMPLE, at(35.52)], [TOWN, NEAR_STATION]] as const) {
    const { search, asked } = searchIn({});
    await assert.rejects(routeWithTaxi(leaveAtNine(from, to), search), isNoRoute);
    assert.equal(asked.length, 0);
  }
});

test("a defect is not taken for a place without a route", async () => {
  const { search } = searchIn({});
  const broken: TaxiSearch = { ...search, ride: async () => { throw new TypeError("defect"); } };
  await assert.rejects(routeWithTaxi(leaveAtNine(TOWN, TEMPLE), broken), TypeError);
});

test("the table knows the nearest station in each direction", () => {
  const kyoto = at(34.9858, 135.7588);
  const stations = stationsAround(kyoto, 5_000);
  assert.ok(stations.length > 3 && stations.length <= 8);
  assert.ok(haversineMeters(kyoto, stations[0] ?? TOWN) < 500);
  const distances = stations.map((station) => haversineMeters(kyoto, station));
  assert.deepEqual(distances, distances.toSorted((a, b) => a - b));
  assert.ok(distances.every((meters) => meters <= 5_000));
  assert.deepEqual(stationsAround(at(30, 150), 30_000), []);
  // On a cape every station is to the south, and nobody gets off at the emergency stop below it.
  const cape = at(41.2586, 140.3425);
  const onTheCape = stationsAround(cape, 30_000);
  assert.ok(onTheCape.length > 3, String(onTheCape.length));
  assert.ok(onTheCape.every((station) => haversineMeters(cape, station) > 10_000 && station.latitude < cape.latitude));
});
