import { performance } from "node:perf_hooks";
import type {
  Coordinate,
  MatrixRequest,
  NormalizedMatrixElement,
  NormalizedRoute,
  RouteRequest,
  V3MatrixResponse,
  V3Provider,
  V3RouteResponse,
} from "../contract.js";
import { ApiError } from "../errors.js";
import { routeGcj02ToWgs84 } from "../geo/gcj02.js";
import { estimatedCountryDrive } from "../geo/pace.js";
import { TRANSITOUS_ATTRIBUTION, type TransitousRoutesProvider } from "../transitous/routes.js";
import type {
  BaiduRoadRequest,
  BaiduTransitRequest,
  BaiduWebRoutesProvider,
} from "../web/baidu.js";
import type { GoogleWebRoutesProvider, WebRoadRequest } from "../web/google.js";
import type { SourceCall } from "../web/source-guard.js";
import { estimateMatrix } from "./matrix-estimate.js";
import type { RoutingCaller, V2RoutingService } from "./service.js";
import { stationsAround } from "./stations.js";
import { routeWithTaxi } from "./taxi-connection.js";
import type { Way } from "./taxi-trip.js";
import { routeRideOrWalk, type TransitRouteRequest } from "./walk-fallback.js";
import {
  amapStandInMillis,
  baiduBudgetMillis,
  canBeMadeUpFor,
  MEASURE_PATIENCE_MILLIS,
  OFFICIAL_PATIENCE_MILLIS,
  taxiMillisLeft,
  taxiRideMillis,
  webBudgetMillis,
} from "./web-fallback.js";
import { baiduMiss, baiduMissReason, type BaiduMiss, type BaiduMissReason } from "../web/baidu-trouble.js";
import { within } from "./within.js";

/** Told when an answer did not come from the usual source, and nothing about the request. */
export type StandInEvent =
  | "web_road_used"
  | "web_transit_used"
  | "baidu_road_used"
  | "baidu_transit_used"
  | "matrix_estimated"
  | "taxi_used";

export type V3RoutingDependencies = Readonly<{
  v2: V2RoutingService;
  transitous?: TransitousRoutesProvider;
  /** The interface behind the Google Maps page, which stands in for Google's official one. */
  googleWeb?: GoogleWebRoutesProvider;
  /** The Baidu Maps page, which only stands in for AMap on the official server in v3. */
  baiduWeb?: BaiduWebRoutesProvider;
  /** Whether a matrix that cannot be measured is estimated instead of refused. */
  estimatesMatrix?: boolean;
  onStandIn?: (event: StandInEvent) => void;
  /** Told why AMap has to answer in place of Baidu. */
  onBaiduMiss?: (miss: BaiduMiss) => void;
  /** Where one can change to a taxi; the stations of Japan unless a test has its own. */
  stationsAround?: typeof stationsAround;
  now?: () => Date;
  clock?: () => number;
}>;

export type V3RouteOptions = Readonly<{
  /** Whether the client can take a walk as the answer to a transit request. */
  walkFallback?: boolean;
  /** Whether the client can take a trip within Japan from Google as well as from Transitous. */
  googleTransit?: boolean;
  /** Whether the client explicitly accepts BAIDU as a road or transit provider. */
  baiduWeb?: boolean;
  caller?: RoutingCaller;
}>;

type RouteContext = Readonly<{
  caller: RoutingCaller;
  googleTransit: boolean;
  baiduWeb: boolean;
  startedAt: number;
}>;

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
      baiduWeb: options.baiduWeb === true,
      startedAt: this.clock(),
    };
    if (request.mode !== "TRANSIT" || options.walkFallback !== true) return this.routeOnce(request, context);
    const provider = this.providerFor(request);
    return routeRideOrWalk(request, {
      provider,
      isPatient: provider === "AMAP" && context.baiduWeb,
      routeOnce: (single) => this.routeOnce(single, context),
      clock: () => this.clock(),
    });
  }

  private async routeOnce(request: RouteRequest, context: RouteContext): Promise<V3RouteResponse> {
    const provider = this.providerFor(request);
    if (provider === "TRANSITOUS") {
      if (request.mode !== "TRANSIT") throw new ApiError("INVALID_ARGUMENT");
      return this.japaneseRide(request, context);
    }
    if (
      provider === "AMAP" &&
      context.baiduWeb &&
      this.dependencies.baiduWeb !== undefined
    ) {
      return this.baiduOrOfficial(request, context);
    }
    if (provider !== "GOOGLE" || request.mode === "TRANSIT" || this.dependencies.googleWeb?.available !== true) {
      return this.officialRoute(request, context.caller);
    }
    return this.officialOrWebRoad(request, context);
  }

  private async japaneseRide(request: TransitRouteRequest, context: RouteContext): Promise<V3RouteResponse> {
    const web = await this.webTransit(request, context);
    if (web === "NO_RIDE") return this.otherRideOrTaxi(request, context);
    return web ?? this.transitousRoute(request);
  }

  /** Google knows of no ride. Transitous may, and meanwhile a trip with a taxi is looked for. */
  private async otherRideOrTaxi(request: TransitRouteRequest, context: RouteContext): Promise<V3RouteResponse> {
    let isRideFound = false;
    const ride = this.transitousRoute(request).then((route) => {
      isRideFound = true;
      return route;
    });
    const trip = this.rideAndTaxi(request, context, () => !isRideFound)
      .then((taxiTrip) => this.rideInsteadOf(taxiTrip, ride, context));
    try {
      return await Promise.any([ride, trip]);
    } catch (error) {
      const failures: unknown[] = error instanceof AggregateError ? error.errors : [error];
      const defect = failures.find((failure) => !(failure instanceof ApiError));
      if (defect !== undefined) throw defect;
      return ride;
    }
  }

  /** Nobody pays for a taxi because the source that knows of a ride was the slower one. */
  private async rideInsteadOf(
    taxiTrip: V3RouteResponse,
    ride: Promise<V3RouteResponse>,
    context: RouteContext,
  ): Promise<V3RouteResponse> {
    try {
      const found = await within(ride, taxiMillisLeft(this.elapsed(context)));
      if (found !== undefined) return found;
    } catch (error) {
      if (!(error instanceof ApiError)) throw error;
    }
    this.dependencies.onStandIn?.("taxi_used");
    return taxiTrip;
  }

  private async rideAndTaxi(
    request: TransitRouteRequest,
    context: RouteContext,
    isWanted: () => boolean,
  ): Promise<V3RouteResponse> {
    const millisLeft = (): number => isWanted() ? taxiMillisLeft(this.elapsed(context)) : 0;
    const search = routeWithTaxi(request, {
      stationsAround: this.dependencies.stationsAround ?? stationsAround,
      drivesFrom: (from, places) => this.measuredDrives(from, places, context),
      drive: (from, to) => this.routeOnce({ mode: "DRIVE", locations: [from, to] }, context),
      ride: (ride) => this.rideForTaxi(ride, context),
      now: this.dependencies.now ?? (() => new Date()),
      millisLeft,
    });
    const route = await within(search, millisLeft());
    if (route === undefined) throw new ApiError("NO_ROUTE");
    return this.asGoogle(route);
  }

  /** Good enough to choose a station by, so estimates do where nothing can be measured in time. */
  private async measuredDrives(
    from: Coordinate,
    places: readonly Coordinate[],
    { caller }: RouteContext,
  ): Promise<Array<Way | undefined>> {
    try {
      const measured = await within(this.dependencies.v2.drivesFrom(from, places, caller), MEASURE_PATIENCE_MILLIS);
      if (measured !== undefined) return measured.map(wayOf);
    } catch (error) {
      if (!canBeMadeUpFor(error)) throw error;
    }
    return places.map((place) => estimatedCountryDrive(from, place));
  }

  private async rideForTaxi(request: TransitRouteRequest, context: RouteContext): Promise<NormalizedRoute> {
    const web = this.dependencies.googleWeb;
    const timeoutMillis = taxiRideMillis(this.elapsed(context));
    if (web === undefined || timeoutMillis === undefined) throw new ApiError("UPSTREAM_UNAVAILABLE");
    return web.japanTransit(request, { timeoutMillis, ...context.caller });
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

  /** Baidu is tried first for opted-in mainland routes; AMap then has time of its own. */
  private async baiduOrOfficial(request: RouteRequest, context: RouteContext): Promise<V3RouteResponse> {
    const standIn = await this.fromBaidu(request, context);
    if (standIn !== undefined) return standIn;
    const left = amapStandInMillis(this.elapsed(context));
    if (left <= 0) throw new ApiError("UPSTREAM_UNAVAILABLE");
    const official = this.officialRoute(request, context.caller);
    const answer = await within(official, left);
    if (answer !== undefined) return answer;
    throw new ApiError("UPSTREAM_UNAVAILABLE");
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
  ): Promise<V3RouteResponse | "NO_RIDE" | undefined> {
    // How the page is told about these wishes is not known, so Transitous, which knows them, is asked.
    const hasWishes = request.transitRoutingPreference !== undefined || request.transitTravelModes !== undefined;
    if (!context.googleTransit || hasWishes) return undefined;
    let hasNoRide = false;
    const ride = await this.fromWeb("transit", context, async (web, call) => {
      try {
        return await web.japanTransit(request, call);
      } catch (error) {
        hasNoRide = error instanceof ApiError && error.code === "NO_ROUTE";
        throw error;
      }
    });
    return ride ?? (hasNoRide ? "NO_RIDE" : undefined);
  }

  /** Nothing when the web source is off, has no time left or fails: the other source then has its say. */
  private async fromWeb(
    kind: "road" | "transit",
    context: RouteContext,
    ask: (web: GoogleWebRoutesProvider, call: SourceCall) => Promise<NormalizedRoute>,
  ): Promise<V3RouteResponse | undefined> {
    const web = this.dependencies.googleWeb;
    const timeoutMillis = webBudgetMillis(kind, this.elapsed(context));
    if (web === undefined || !web.available || timeoutMillis === undefined) return undefined;
    try {
      const route = await ask(web, { timeoutMillis, ...context.caller });
      this.dependencies.onStandIn?.(kind === "road" ? "web_road_used" : "web_transit_used");
      return this.asGoogle(route);
    } catch (error) {
      if (error instanceof ApiError) return undefined;
      throw error;
    }
  }

  /** Nothing when Baidu is off, has no budget, or fails: AMap then has its turn. */
  private async fromBaidu(
    request: RouteRequest,
    context: RouteContext,
  ): Promise<V3RouteResponse | undefined> {
    const web = this.dependencies.baiduWeb;
    if (web === undefined) return undefined;
    const missed = (reason: BaiduMissReason): undefined => {
      this.dependencies.onBaiduMiss?.(baiduMiss(request, reason));
      return undefined;
    };
    if (!web.available) return missed("paused");
    // A transit wish the page cannot express is not silently dropped or sent to Baidu.
    if (
      request.mode === "TRANSIT" &&
      (request.arrivalTime !== undefined ||
        request.transitRoutingPreference !== undefined ||
        request.transitTravelModes !== undefined)
    ) {
      return undefined;
    }
    const kind = request.mode === "TRANSIT" ? "transit" : "road";
    const timeoutMillis = baiduBudgetMillis(request, this.elapsed(context));
    if (timeoutMillis === undefined) return undefined;
    try {
      const call = { timeoutMillis, ...context.caller };
      const planned = request.mode === "TRANSIT"
        ? web.transit(request as BaiduTransitRequest, call)
        : web.road(request as BaiduRoadRequest, call);
      const route = await within(planned, timeoutMillis);
      if (route === undefined) return missed("timeout");
      this.dependencies.onStandIn?.(kind === "transit" ? "baidu_transit_used" : "baidu_road_used");
      return {
        ...route,
        provider: "BAIDU",
        coordinateSystem: "WGS84",
        regionDataVersion: this.regionDataVersion,
      };
    } catch (error) {
      if (error instanceof ApiError) {
        if (error.code === "INVALID_ARGUMENT") throw error;
        return missed(baiduMissReason(error));
      }
      throw error;
    }
  }

  private asGoogle(route: NormalizedRoute): V3RouteResponse {
    return { ...route, provider: "GOOGLE", coordinateSystem: "WGS84", regionDataVersion: this.regionDataVersion };
  }

  private elapsed({ startedAt }: RouteContext): number {
    return this.clock() - startedAt;
  }

  private clock(): number {
    return (this.dependencies.clock ?? (() => performance.now()))();
  }

  private isJapan(request: RouteRequest): boolean {
    return this.dependencies.v2.regionsFor(request.locations, request.mode).has("JAPAN");
  }
}

/** Nothing for a place that no road leads to. */
function wayOf(drive: NormalizedMatrixElement | undefined): Way | undefined {
  const { distanceMeters, durationSeconds } = drive ?? {};
  return distanceMeters === undefined || durationSeconds === undefined ? undefined : { distanceMeters, durationSeconds };
}
