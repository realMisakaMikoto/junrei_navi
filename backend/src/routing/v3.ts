import { performance } from "node:perf_hooks";
import type {
  MatrixRequest,
  NormalizedRoute,
  RouteRequest,
  V3MatrixResponse,
  V3Provider,
  V3RouteResponse,
} from "../contract.js";
import { ApiError } from "../errors.js";
import { routeGcj02ToWgs84 } from "../geo/gcj02.js";
import { TRANSITOUS_ATTRIBUTION, type TransitousRoutesProvider } from "../transitous/routes.js";
import type { GoogleWebRoutesProvider, WebRoadRequest } from "../web/google.js";
import type { SourceCall } from "../web/source-guard.js";
import { estimateMatrix } from "./matrix-estimate.js";
import type { RoutingCaller, V2RoutingService } from "./service.js";
import { routeRideOrWalk, type TransitRouteRequest } from "./walk-fallback.js";
import { canBeMadeUpFor, OFFICIAL_PATIENCE_MILLIS, webBudgetMillis } from "./web-fallback.js";
import { within } from "./within.js";

/** Told when an answer did not come from the usual source, and nothing about the request. */
export type StandInEvent = "web_road_used" | "web_transit_used" | "matrix_estimated";

export type V3RoutingDependencies = Readonly<{
  v2: V2RoutingService;
  transitous?: TransitousRoutesProvider;
  /** The interface behind the Google Maps page, which stands in for Google's official one. */
  googleWeb?: GoogleWebRoutesProvider;
  /** Whether a matrix that cannot be measured is estimated instead of refused. */
  estimatesMatrix?: boolean;
  onStandIn?: (event: StandInEvent) => void;
  clock?: () => number;
}>;

export type V3RouteOptions = Readonly<{
  /** Whether the client can take a walk as the answer to a transit request. */
  walkFallback?: boolean;
  /** Whether the client can take a trip within Japan from Google as well as from Transitous. */
  googleTransit?: boolean;
  caller?: RoutingCaller;
}>;

type RouteContext = Readonly<{ caller: RoutingCaller; googleTransit: boolean; startedAt: number }>;

/**
 * v3 keeps v2's region split and quota rules but returns only WGS-84 shapes, and plans Japanese
 * transit with Transitous, or with Google's web page for clients that say they can take it, because
 * the official Google Routes interface cannot.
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
    try {
      // A matrix carries no geometry, so only the declared coordinate system changes.
      return { ...(await this.dependencies.v2.matrix(request, caller)), coordinateSystem: "WGS84" };
    } catch (error) {
      if (this.dependencies.estimatesMatrix !== true || !canBeMadeUpFor(error)) throw error;
      this.dependencies.onStandIn?.("matrix_estimated");
      return {
        ...estimateMatrix(request),
        provider: this.dependencies.v2.providerFor(request.coordinates, request.mode),
        coordinateSystem: "WGS84",
        regionDataVersion: this.regionDataVersion,
      };
    }
  }

  async route(request: RouteRequest, options: V3RouteOptions = {}): Promise<V3RouteResponse> {
    const context: RouteContext = {
      caller: options.caller ?? {},
      googleTransit: options.googleTransit === true,
      startedAt: this.clock(),
    };
    if (request.mode !== "TRANSIT" || options.walkFallback !== true) return this.routeOnce(request, context);
    return routeRideOrWalk(request, {
      provider: this.providerFor(request),
      routeOnce: (single) => this.routeOnce(single, context),
      clock: () => this.clock(),
    });
  }

  private async routeOnce(request: RouteRequest, context: RouteContext): Promise<V3RouteResponse> {
    const provider = this.providerFor(request);
    if (provider === "TRANSITOUS") {
      if (request.mode !== "TRANSIT") throw new ApiError("INVALID_ARGUMENT");
      return (await this.webTransit(request, context)) ?? this.transitousRoute(request);
    }
    if (provider !== "GOOGLE" || request.mode === "TRANSIT" || this.dependencies.googleWeb?.available !== true) {
      return this.officialRoute(request, context.caller);
    }
    return this.officialOrWebRoad(request, context);
  }

  /** The official answer wins while it comes in time; it is also what is left when the web has none. */
  private async officialOrWebRoad(request: WebRoadRequest, context: RouteContext): Promise<V3RouteResponse> {
    const official = this.officialRoute(request, context.caller);
    try {
      const prompt = await within(official, OFFICIAL_PATIENCE_MILLIS);
      if (prompt !== undefined) return prompt;
    } catch (error) {
      if (!canBeMadeUpFor(error)) throw error;
    }
    const standIn = await this.fromWeb("road", context, (web, call) => web.road(request, call));
    return standIn ?? official;
  }

  private async transitousRoute(request: TransitRouteRequest): Promise<V3RouteResponse> {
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

  private async officialRoute(request: RouteRequest, caller: RoutingCaller): Promise<V3RouteResponse> {
    const response = await this.dependencies.v2.route(request, caller);
    const { provider, coordinateSystem: _coordinateSystem, regionDataVersion, ...route } = response;
    const shapes = provider === "AMAP" ? routeGcj02ToWgs84(route) : route;
    return { ...shapes, provider, coordinateSystem: "WGS84", regionDataVersion };
  }

  private async webTransit(
    request: TransitRouteRequest,
    context: RouteContext,
  ): Promise<V3RouteResponse | undefined> {
    // How the page is told about these wishes is not known, so Transitous, which knows them, is asked.
    const hasWishes = request.transitRoutingPreference !== undefined || request.transitTravelModes !== undefined;
    if (!context.googleTransit || hasWishes) return undefined;
    return this.fromWeb("transit", context, (web, call) => web.japanTransit(request, call));
  }

  /** Nothing when the web source is off, has no time left or fails: the other source then has its say. */
  private async fromWeb(
    kind: "road" | "transit",
    { caller, startedAt }: RouteContext,
    ask: (web: GoogleWebRoutesProvider, call: SourceCall) => Promise<NormalizedRoute>,
  ): Promise<V3RouteResponse | undefined> {
    const web = this.dependencies.googleWeb;
    const timeoutMillis = webBudgetMillis(kind, this.clock() - startedAt);
    if (web === undefined || !web.available || timeoutMillis === undefined) return undefined;
    try {
      const route = await ask(web, { timeoutMillis, ...caller });
      this.dependencies.onStandIn?.(kind === "road" ? "web_road_used" : "web_transit_used");
      return { ...route, provider: "GOOGLE", coordinateSystem: "WGS84", regionDataVersion: this.regionDataVersion };
    } catch (error) {
      if (error instanceof ApiError) return undefined;
      throw error;
    }
  }

  private clock(): number {
    return (this.dependencies.clock ?? (() => performance.now()))();
  }

  private isJapan(request: RouteRequest): boolean {
    return this.dependencies.v2.regionsFor(request.locations, request.mode).has("JAPAN");
  }
}
