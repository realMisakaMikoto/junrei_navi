import { ApiError, type ApiErrorCode } from "../errors.js";

/**
 * What another source can make up for. "No route" and a refused request are answers, and
 * `BACKEND_UNAVAILABLE` means that this server was told to stop, for instance by the billing switch.
 */
const MADE_UP_FOR: ReadonlySet<ApiErrorCode> = new Set([
  "QUOTA_EXHAUSTED",
  "RATE_LIMITED",
  "UPSTREAM_UNAVAILABLE",
]);

/** The app gives up after 10 seconds, so everything together has to be done before that. */
export const REQUEST_BUDGET_MILLIS = 9_000;
const ROAD_BUDGET_MILLIS = 4_000;
/**
 * Baidu is asked pair by pair, two a second, so the last of 12 places is only asked about after five
 * seconds. What is left after this is still enough for AMap to answer most of the time.
 */
const LONG_ROAD_BUDGET_MILLIS = 6_500;
/** With fewer places every pair can be asked about within the usual time. */
const LONG_ROAD_PLACES = 8;
/** An official interface that is silent for this long is not waited for alone: the web source needs time too. */
export const OFFICIAL_PATIENCE_MILLIS = 4_500;
/** Transitous still has to have its turn after this. Answers usually take about one second. */
const TRANSIT_BUDGET_MILLIS = 2_500;
const MIN_USEFUL_MILLIS = 1_500;
/** The search for a trip with a taxi asks many questions, and its answer has to be put together after them. */
const TAXI_SEARCH_MILLIS = 8_500;
/** What the last part of that search needs, in which the way of the taxi is looked up. */
const TAXI_DRIVE_MILLIS = 1_800;
/** The web source itself refuses to begin with less. */
const MIN_RIDE_MILLIS = 1_000;
/** How long to wait for the ways by car with which stations are only compared. */
export const MEASURE_PATIENCE_MILLIS = 1_500;

export function canBeMadeUpFor(error: unknown): boolean {
  return error instanceof ApiError && MADE_UP_FOR.has(error.code);
}

/** What is left for the search for a trip with a taxi. */
export function taxiMillisLeft(elapsedMillis: number): number {
  return Math.max(0, TAXI_SEARCH_MILLIS - elapsedMillis);
}

/** How long one ride may take within that search, or nothing when it would only answer too late. */
export function taxiRideMillis(elapsedMillis: number): number | undefined {
  const left = taxiMillisLeft(elapsedMillis) - TAXI_DRIVE_MILLIS;
  return left < MIN_RIDE_MILLIS ? undefined : Math.min(left, TRANSIT_BUDGET_MILLIS);
}

/** How long the web source may take now, or nothing when it would only answer too late. */
export function webBudgetMillis(kind: "road" | "transit", elapsedMillis: number): number | undefined {
  return budgetMillis(kind === "road" ? ROAD_BUDGET_MILLIS : TRANSIT_BUDGET_MILLIS, elapsedMillis);
}

/** The same for a road trip that Baidu is asked for, which needs more time for many places. */
export function baiduRoadBudgetMillis(places: number, elapsedMillis: number): number | undefined {
  return budgetMillis(places >= LONG_ROAD_PLACES ? LONG_ROAD_BUDGET_MILLIS : ROAD_BUDGET_MILLIS, elapsedMillis);
}

function budgetMillis(most: number, elapsedMillis: number): number | undefined {
  const left = REQUEST_BUDGET_MILLIS - elapsedMillis;
  return left < MIN_USEFUL_MILLIS ? undefined : Math.min(left, most);
}

/** What is left of the whole request budget for a last wait, or zero once it is spent. */
export function remainingRequestBudgetMillis(elapsedMillis: number): number {
  return Math.max(0, REQUEST_BUDGET_MILLIS - elapsedMillis);
}
