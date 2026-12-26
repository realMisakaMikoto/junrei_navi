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
const REQUEST_BUDGET_MILLIS = 9_000;
const ROAD_BUDGET_MILLIS = 4_000;
/** An official interface that is silent for this long is not waited for alone: the web source needs time too. */
export const OFFICIAL_PATIENCE_MILLIS = 4_500;
/** Transitous still has to have its turn after this. Answers usually take about one second. */
const TRANSIT_BUDGET_MILLIS = 2_500;
const MIN_USEFUL_MILLIS = 1_500;

export function canBeMadeUpFor(error: unknown): boolean {
  return error instanceof ApiError && MADE_UP_FOR.has(error.code);
}

/** How long the web source may take now, or nothing when it would only answer too late. */
export function webBudgetMillis(kind: "road" | "transit", elapsedMillis: number): number | undefined {
  const left = REQUEST_BUDGET_MILLIS - elapsedMillis;
  if (left < MIN_USEFUL_MILLIS) return undefined;
  return Math.min(left, kind === "road" ? ROAD_BUDGET_MILLIS : TRANSIT_BUDGET_MILLIS);
}
