import { performance } from "node:perf_hooks";
import type { NormalizedRoute, RoadMode, RouteRequest } from "../contract.js";
import { ApiError } from "../errors.js";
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
    const deadline = performance.now() + call.timeoutMillis;
    try {
      const routes: NormalizedRoute[] = [];
      for (let index = 0; index + 1 < locations.length; index += 1) {
        const origin = locations[index];
        const destination = locations[index + 1];
        if (origin === undefined || destination === undefined) throw new ApiError("INVALID_ARGUMENT");
        const answer = await this.getJson(
          baiduWebRoadUrl(mode as RoadMode, origin, destination),
          call,
          deadline,
        );
        const route = normalizeBaiduRoad(answer, mode as RoadMode);
        routes.push(route);
      }
      return combineBaiduRoadRoutes(routes);
    } catch (error) {
      throw this.normalizationError(error);
    }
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
    const answer = await this.getJson(url, call, deadline);
    try {
      return await normalizeBaiduTransit(answer, {
        origin,
        destination,
        getJson: (next) => this.getJson(next, call, deadline),
        remainingMillis: () => Math.floor(deadline - performance.now()),
        available: () => this.options.guard.available,
      });
    } catch (error) {
      throw this.normalizationError(error);
    }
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
    });
  }

  private normalizationError(error: unknown): unknown {
    if (!(error instanceof SourceFault)) return error;
    this.options.guard.noteFault(error.kind);
    return new ApiError("UPSTREAM_UNAVAILABLE", { cause: error });
  }
}
