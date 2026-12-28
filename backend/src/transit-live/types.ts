import type { Coordinate, TransitLiveRequest, TransitLiveResponse } from "../contract.js";
import type { SourceCall } from "../web/source-guard.js";

/** Who asks, as the opaque key its daily number of requests is counted under. */
export type TransitLiveCaller = Readonly<{ device?: string }>;

export interface TransitLiveProvider {
  /** An answer without `etaSeconds` is a proper one: nobody knows when this bus comes. */
  arrival(request: TransitLiveRequest, caller: TransitLiveCaller): Promise<TransitLiveResponse>;
}

/** One direction of a line, as the search lists it. */
export type LiveLine = Readonly<{
  lineId: string;
  direction: string;
  name: string;
  lineNo?: string;
}>;

export type LiveStation = Readonly<{ order: number; name: string }>;

/** When a bus reaches the stop of this order on its line. */
export type LivePrediction = Readonly<{ order: number; seconds: number }>;

export type LiveBus = Readonly<{ order?: number; predictions: readonly LivePrediction[] }>;

export type LiveLineDetail = Readonly<{
  /** The stop the predictions are for. The source works them out for one stop at a time. */
  targetOrder?: number;
  /** Where the line says it goes: its last stop, and what the bus shows. */
  destinations: readonly string[];
  stations: readonly LiveStation[];
  buses: readonly LiveBus[];
}>;

export type LineDetailQuery = Readonly<{
  cityId: string;
  lineId: string;
  direction: string;
  /** 0 leaves the choice of the stop to the source, which takes the one nearest to `near`. */
  targetOrder: number;
  near: Coordinate;
}>;

export interface LiveLineSource {
  /** Undefined where the source knows no city. */
  city(near: Coordinate, call: SourceCall): Promise<string | undefined>;
  search(cityId: string, name: string, call: SourceCall): Promise<readonly LiveLine[]>;
  /** Undefined for a line that is not there any more. */
  lineDetail(query: LineDetailQuery, call: SourceCall): Promise<LiveLineDetail | undefined>;
}
