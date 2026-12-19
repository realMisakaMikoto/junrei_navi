import type { RouteRequest, V3Provider, V3RouteResponse } from "../contract.js";
import { ApiError } from "../errors.js";
import { haversineMeters } from "../geo/distance.js";

/** So close that a walk is planned without asking for a ride, unless the streets make it longer. */
const WALK_FIRST_STRAIGHT_METERS = 400;
const WALK_FIRST_ROUTE_METERS = 600;
/** So close that AMap often knows no ride; the walk is then fetched while the ride is looked for. */
const WALK_ALONGSIDE_STRAIGHT_METERS = 1_500;
/** The app gives up on an answer after 10 seconds, so a walk is not started later than this. */
const WALK_START_BUDGET_MILLIS = 7_000;

export type TransitRouteRequest = Extract<RouteRequest, { mode: "TRANSIT" }>;

export type WalkFallbackDependencies = Readonly<{
  provider: V3Provider;
  routeOnce: (request: RouteRequest) => Promise<V3RouteResponse>;
  clock: () => number;
}>;

type WalkOutcome = Readonly<{ route: V3RouteResponse }> | Readonly<{ failure: unknown }>;

/**
 * Plans a ride, or the walk instead where there is none, within one request. Only "no route" makes
 * a walk stand in for a ride; any other failure of the ride is reported as it is.
 */
export async function routeRideOrWalk(
  request: TransitRouteRequest,
  dependencies: WalkFallbackDependencies,
): Promise<V3RouteResponse> {
  const { provider, routeOnce, clock } = dependencies;
  const startedAt = clock();
  const walk = (): Promise<WalkOutcome> => settled(routeOnce({ mode: "WALK", locations: request.locations }));

  const straightMeters = straightLineMeters(request);
  // AMap refuses these outright; the ride is asked for first so that the refusal is what comes back.
  const isRefused = provider === "AMAP" &&
    (request.arrivalTime !== undefined || request.transitTravelModes !== undefined);

  if (!isRefused && straightMeters <= WALK_FIRST_STRAIGHT_METERS) {
    const outcome = await walk();
    if ("route" in outcome && outcome.route.distanceMeters <= WALK_FIRST_ROUTE_METERS) return served(outcome);
    return rideOr(() => routeOnce(request), async () => outcome);
  }
  if (!isRefused && provider === "AMAP" && straightMeters <= WALK_ALONGSIDE_STRAIGHT_METERS) {
    const ride = routeOnce(request);
    const outcome = walk();
    return rideOr(() => ride, () => outcome);
  }
  return rideOr(() => routeOnce(request), async (noRide) =>
    clock() - startedAt < WALK_START_BUDGET_MILLIS ? walk() : { failure: noRide });
}

async function rideOr(
  ride: () => Promise<V3RouteResponse>,
  walk: (noRide: ApiError) => Promise<WalkOutcome>,
): Promise<V3RouteResponse> {
  try {
    return await ride();
  } catch (error) {
    if (!(error instanceof ApiError) || error.code !== "NO_ROUTE") throw error;
    return served(await walk(error));
  }
}

function served(outcome: WalkOutcome): V3RouteResponse {
  if ("failure" in outcome) throw outcome.failure;
  return { ...outcome.route, servedMode: "WALK" };
}

/** A walk that fails only matters once no ride is found, so its failure is kept until then. */
function settled(route: Promise<V3RouteResponse>): Promise<WalkOutcome> {
  return route.then((value) => ({ route: value }), (failure: unknown) => ({ failure }));
}

function straightLineMeters(request: TransitRouteRequest): number {
  const [origin, destination] = request.locations;
  if (origin === undefined || destination === undefined || request.locations.length !== 2) {
    throw new ApiError("INVALID_ARGUMENT");
  }
  return haversineMeters(origin, destination);
}
