import type { RouteRequest, TravelMode } from "../contract.js";
import { ApiError } from "../errors.js";
import { pathMeters } from "../geo/distance.js";
import { SourceFault, type SourceFaultKind } from "./source-guard.js";

/**
 * Why Baidu had no route for a request. `not_asked` is a request that would have waited in line for
 * too long; the others that are not faults of the source say so themselves.
 */
export type BaiduMissReason = SourceFaultKind | "timeout" | "no_route" | "quota" | "paused" | "not_asked";
export type DistanceBucket = "lt_10km" | "10_99km" | "100_499km" | "500_1999km" | "gte_2000km";

/** For the log: no place and no exact distance, only what kind of trip it was. */
export type BaiduMiss = Readonly<{
  reason: BaiduMissReason;
  mode: TravelMode;
  distanceBucket: DistanceBucket;
}>;

export function baiduMiss(request: RouteRequest, reason: BaiduMissReason): BaiduMiss {
  return { reason, mode: request.mode, distanceBucket: distanceBucket(pathMeters(request.locations)) };
}

export function baiduMissReason(error: ApiError): BaiduMissReason {
  if (error.code === "NO_ROUTE") return "no_route";
  if (error.code === "QUOTA_EXHAUSTED") return "quota";
  const { cause } = error;
  if (cause === undefined) return "not_asked";
  if (!(cause instanceof SourceFault)) return "failed";
  return cause.kind === "failed" && isTimeout(cause) ? "timeout" : cause.kind;
}

export function distanceBucket(meters: number): DistanceBucket {
  if (meters < 10_000) return "lt_10km";
  if (meters < 100_000) return "10_99km";
  if (meters < 500_000) return "100_499km";
  if (meters < 2_000_000) return "500_1999km";
  return "gte_2000km";
}

function isTimeout(error: Error): boolean {
  let current: unknown = error;
  while (current instanceof Error) {
    if (current.name === "TimeoutError") return true;
    current = current.cause;
  }
  return false;
}
