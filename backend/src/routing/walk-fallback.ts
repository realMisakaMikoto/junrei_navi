import type { RouteRequest, V3Provider, V3RouteResponse } from "../contract.js";
import { ApiError } from "../errors.js";
import { haversineMeters } from "../geo/distance.js";
import { PATIENT_REQUEST_BUDGET_MILLIS, REQUEST_BUDGET_MILLIS } from "./web-fallback.js";
import { within } from "./within.js";

/** So close that a walk is planned without asking for a ride, unless the streets make it longer. */
const WALK_FIRST_STRAIGHT_METERS = 400;
const WALK_FIRST_ROUTE_METERS = 600;
/** A walk that takes longer than this to plan no longer holds up the search for a ride. */
const WALK_HEAD_START_MILLIS = 2_000;
/** The app gives up on an answer at some time, so a walk is not started with less than this left. */
const MIN_WALK_MILLIS = 2_000;

export type TransitRouteRequest = Extract<RouteRequest, { mode: "TRANSIT" }>;

export type WalkFallbackDependencies = Readonly<{
  provider: V3Provider;
  /** Whether the app is one that waits longer, as those do that ask for Baidu. */
  isPatient?: boolean;
  routeOnce: (request: RouteRequest) => Promise<V3RouteResponse>;
  clock: () => number;
}>;

type WalkOutcome = Readonly<{ route: V3RouteResponse }> | Readonly<{ failure: unknown }>;

/**
 * Plans a ride, or the walk instead where there is none, within one request. Beyond a short hop only
 * "no route" makes a walk stand in for a ride; any other failure of the ride is reported as it is.
 */
export async function routeRideOrWalk(
  request: TransitRouteRequest,
  dependencies: WalkFallbackDependencies,
): Promise<V3RouteResponse> {
  const { provider, routeOnce, clock } = dependencies;
  const startedAt = clock();
  const budgetMillis = dependencies.isPatient === true ? PATIENT_REQUEST_BUDGET_MILLIS : REQUEST_BUDGET_MILLIS;
  const ride = (): Promise<V3RouteResponse> => routeOnce(request);
  const walk = (): Promise<WalkOutcome> => settled(routeOnce({ mode: "WALK", locations: request.locations }));

  // AMap refuses these outright; the ride is asked for first so that the refusal is what comes back.
  const isRefused = provider === "AMAP" &&
    (request.arrivalTime !== undefined || request.transitTravelModes !== undefined);
  if (!isRefused && straightLineMeters(request) <= WALK_FIRST_STRAIGHT_METERS) {
    return shortWalkOrRide(walk(), ride);
  }
  return rideOr(ride, async (noRide) => {
    const left = budgetMillis - (clock() - startedAt);
    if (left <= MIN_WALK_MILLIS) return { failure: noRide };
    return (await within(walk(), left)) ?? { failure: noRide };
  });
}

/** A short walk is the answer whenever it arrives before a ride, even if the ride then fails. */
async function shortWalkOrRide(
  planned: Promise<WalkOutcome>,
  ride: () => Promise<V3RouteResponse>,
): Promise<V3RouteResponse> {
  const early = await within(planned, WALK_HEAD_START_MILLIS);
  if (early !== undefined && isShortWalk(early)) return served(early);
  const riding = rideOr(ride, () => planned);
  const shortWalk = planned.then((outcome) => isShortWalk(outcome) ? served(outcome) : riding);
  return Promise.any([shortWalk, riding]).catch(() => riding);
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

function isShortWalk(outcome: WalkOutcome): boolean {
  return "route" in outcome && outcome.route.distanceMeters <= WALK_FIRST_ROUTE_METERS;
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
