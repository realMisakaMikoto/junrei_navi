import { performance } from "node:perf_hooks";
import type {
  MatrixRequest,
  RouteRequest,
  V3MatrixResponse,
  V3Provider,
  V3RouteResponse,
} from "../contract.js";
import { ApiError } from "../errors.js";
import { routeGcj02ToWgs84 } from "../geo/gcj02.js";
import { TRANSITOUS_ATTRIBUTION, type TransitousRoutesProvider } from "../transitous/routes.js";
import type { RoutingCaller, V2RoutingService } from "./service.js";
import { routeRideOrWalk } from "./walk-fallback.js";

export type V3RoutingDependencies = Readonly<{
  v2: V2RoutingService;
  transitous?: TransitousRoutesProvider;
  clock?: () => number;
}>;

export type V3RouteOptions = Readonly<{
  /** Whether the client can take a walk as the answer to a transit request. */
  walkFallback?: boolean;
  caller?: RoutingCaller;
}>;

/**
 * v3 keeps v2's region split and quota rules but returns only WGS-84 shapes,
 * and plans Japanese transit with Transitous because Google Routes cannot.
 */
export class V3RoutingService {
  constructor(private readonly dependencies: V3RoutingDependencies) {}

  get regionDataVersion(): string {
    return this.dependencies.v2.regionDataVersion;
  }

  get amapEnabled(): boolean {
    return this.dependencies.v2.amapEnabled;
  }

  get transitousEnabled(): boolean {
    return this.dependencies.transitous !== undefined;
  }

  providerFor(request: RouteRequest): V3Provider {
    const provider = this.dependencies.v2.providerFor(request.locations, request.mode);
    if (provider === "GOOGLE" && request.mode === "TRANSIT" && this.isJapan(request)) return "TRANSITOUS";
    return provider;
  }

  async matrix(request: MatrixRequest, caller: RoutingCaller = {}): Promise<V3MatrixResponse> {
    // A matrix carries no geometry, so only the declared coordinate system changes.
    const response = await this.dependencies.v2.matrix(request, caller);
    return { ...response, coordinateSystem: "WGS84" };
  }

  async route(request: RouteRequest, options: V3RouteOptions = {}): Promise<V3RouteResponse> {
    const caller = options.caller ?? {};
    if (request.mode !== "TRANSIT" || options.walkFallback !== true) return this.routeOnce(request, caller);
    return routeRideOrWalk(request, {
      provider: this.providerFor(request),
      routeOnce: (single) => this.routeOnce(single, caller),
      clock: this.dependencies.clock ?? (() => performance.now()),
    });
  }

  private async routeOnce(request: RouteRequest, caller: RoutingCaller): Promise<V3RouteResponse> {
    if (this.providerFor(request) === "TRANSITOUS") {
      if (request.mode !== "TRANSIT") throw new ApiError("INVALID_ARGUMENT");
      const transitous = this.dependencies.transitous;
      if (transitous === undefined) throw new ApiError("BACKEND_UNAVAILABLE");
      return {
        ...(await transitous.route(request)),
        provider: "TRANSITOUS",
        coordinateSystem: "WGS84",
        regionDataVersion: this.regionDataVersion,
        attribution: TRANSITOUS_ATTRIBUTION,
      };
    }
    const response = await this.dependencies.v2.route(request, caller);
    const { provider, coordinateSystem: _coordinateSystem, regionDataVersion, ...route } = response;
    const shapes = provider === "AMAP" ? routeGcj02ToWgs84(route) : route;
    return { ...shapes, provider, coordinateSystem: "WGS84", regionDataVersion };
  }

  private isJapan(request: RouteRequest): boolean {
    return this.dependencies.v2.regionsFor(request.locations, request.mode).has("JAPAN");
  }
}
