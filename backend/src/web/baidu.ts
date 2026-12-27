import { performance } from "node:perf_hooks";
import type { NormalizedRoute, RouteRequest } from "../contract.js";
import { ApiError } from "../errors.js";
import { MAX_POLYLINE_POINTS } from "../geo/polyline.js";
import { mapWithConcurrency } from "../upstream/http.js";
import { isCoordinate } from "./baidu-geometry.js";
import {
  baiduWebRoadUrl,
  baiduWebTransitUrl,
  parseBaiduEnvelope,
  requestBaiduText,
  type BaiduEnvelope,
} from "./baidu-request.js";
import { combineBaiduRoadRoutes, normalizeBaiduRoad } from "./baidu-road.js";
import { normalizeBaiduTransit } from "./baidu-transit.js";
import { SourceFault, type SourceCall, type SourceGuard, type SourceLimits } from "./source-guard.js";

/** The Baidu web source has its own courtesy budget, independent from the Google web source. */
export const BAIDU_WEB_LIMITS: SourceLimits = { startsPerSecond: 2, daily: 2_000, deviceDaily: 300 };

/** Answers can take a second, so one pair at a time would not keep up with two starts a second. */
const PAIRS_AT_ONCE = 2;

export type BaiduRoadRequest = Exclude<RouteRequest, { mode: "TRANSIT" }>;
export type BaiduTransitRequest = Extract<RouteRequest, { mode: "TRANSIT" }>;

export interface BaiduWebRoutesProvider {
  readonly available: boolean;
  road(request: BaiduRoadRequest, call: SourceCall): Promise<NormalizedRoute>;
  transit(request: BaiduTransitRequest, call: SourceCall): Promise<NormalizedRoute>;
}

export type BaiduWebClientOptions = Readonly<{
  guard: SourceGuard;
  fetch?: typeof fetch;
  now?: () => Date;
}>;

/**
 * Reads city road and transit routes from the Baidu Maps page. It is an anonymous web source,
 * never a stable contract, so it only ever stands beside the official AMap source. No account,
 * cookie, developer key or browser identity is sent, and redirects are not followed.
 */
export class BaiduWebClient implements BaiduWebRoutesProvider {
  private readonly fetchImplementation: typeof fetch;
  private readonly now: () => Date;

  constructor(private readonly options: BaiduWebClientOptions) {
    this.fetchImplementation = options.fetch ?? fetch;
    this.now = options.now ?? (() => new Date());
  }

  get available(): boolean {
    return this.options.guard.available;
  }

  async road(request: BaiduRoadRequest, call: SourceCall): Promise<NormalizedRoute> {
    const { mode, locations } = request;
    if (
      !Array.isArray(locations) ||
      locations.length < 2 ||
      locations.length > 12 ||
      !locations.every(isCoordinate)
    ) {
      throw new ApiError("INVALID_ARGUMENT");
    }
    // Every pair of places is a request of its own: a trip that cannot be finished in time is not begun.
    const pairs = locations.slice(1).map((destination, index) => [locations[index] ?? destination, destination] as const);
    this.options.guard.assertRoomFor(call, pairs.length);
    const maxPoints = Math.floor(MAX_POLYLINE_POINTS / pairs.length);
    const deadline = performance.now() + call.timeoutMillis;
    return this.judged(async () => {
      let hasFailed = false;
      const routes = await mapWithConcurrency(pairs, PAIRS_AT_ONCE, async ([origin, destination]) => {
        // The trip is lost once one pair is, so the others are not asked about any more.
        if (hasFailed) throw new ApiError("UPSTREAM_UNAVAILABLE");
        try {
          const url = baiduWebRoadUrl(mode, origin, destination);
          return normalizeBaiduRoad(await this.getJson(url, call, deadline), mode, maxPoints);
        } catch (error) {
          hasFailed = true;
          throw error;
        }
      });
      return combineBaiduRoadRoutes(routes);
    });
  }

  async transit(request: BaiduTransitRequest, call: SourceCall): Promise<NormalizedRoute> {
    const { locations } = request;
    if (
      !Array.isArray(locations) ||
      locations.length !== 2 ||
      !locations.every(isCoordinate) ||
      request.arrivalTime !== undefined ||
      request.transitRoutingPreference !== undefined ||
      request.transitTravelModes !== undefined
    ) {
      throw new ApiError("INVALID_ARGUMENT");
    }
    const origin = locations[0];
    const destination = locations[1];
    if (origin === undefined || destination === undefined) throw new ApiError("INVALID_ARGUMENT");
    const deadline = performance.now() + call.timeoutMillis;
    const url = baiduWebTransitUrl(origin, destination, request.departureTime, this.now);
    return this.judged(async () => normalizeBaiduTransit(await this.getJson(url, call, deadline), {
      origin,
      destination,
      getJson: (next) => this.getJson(next, call, deadline),
      remainingMillis: () => Math.floor(deadline - performance.now()),
      available: () => this.options.guard.available,
    }));
  }

  private async getJson(
    url: string,
    call: SourceCall,
    deadline: number,
  ): Promise<BaiduEnvelope> {
    const remaining = Math.floor(deadline - performance.now());
    if (remaining < 1) throw new ApiError("UPSTREAM_UNAVAILABLE");
    return this.options.guard.run({ ...call, timeoutMillis: remaining }, async (timeoutMillis) => {
      const text = await requestBaiduText(this.fetchImplementation, url, timeoutMillis);
      return parseBaiduEnvelope(text);
    }, { isWholeAnswer: false });
  }

  /** Only a route that could be read shows that the source is well; an envelope alone does not. */
  private async judged(plan: () => Promise<NormalizedRoute>): Promise<NormalizedRoute> {
    try {
      const route = await plan();
      this.options.guard.noteAnswer();
      return route;
    } catch (error) {
      if (error instanceof ApiError && error.code === "NO_ROUTE") this.options.guard.noteAnswer();
      if (!(error instanceof SourceFault)) throw error;
      this.options.guard.noteFault(error.kind);
      throw new ApiError("UPSTREAM_UNAVAILABLE", { cause: error });
    }
  }
}
