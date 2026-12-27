import type {
  Coordinate,
  MatrixRequest,
  NormalizedMatrix,
  NormalizedMatrixElement,
  NormalizedRoute,
  RouteRequest,
  V2MatrixResponse,
  V2NavigationReservation,
  V2NavigationReservationRequest,
  V2RouteResponse,
} from "../contract.js";
import { ApiError } from "../errors.js";
import { googleMatrixElementCount, type RoutesProvider } from "../google/routes.js";
import type { QuotaBucket, QuotaLedger, UpstreamReservation, UpstreamUsageLedger } from "../quota/ledger.js";
import { providerForRegion, type RegionClassifier } from "../region/classifier.js";
import type { CachedGoogleRoutes, ReserveUnits } from "./google-cache.js";

export interface AmapRoutesProvider extends RoutesProvider {
  usageForMatrix(request: MatrixRequest): readonly UpstreamReservation[];
  usageForRoute(request: RouteRequest): readonly UpstreamReservation[];
}

export type V2RoutingDependencies = Readonly<{
  regions: RegionClassifier;
  google: RoutesProvider;
  amap?: AmapRoutesProvider;
  googleQuota: QuotaLedger;
  upstreamQuota: UpstreamUsageLedger;
  /** Google road answers shared between users. Only the official server has one. */
  googleCache?: CachedGoogleRoutes;
}>;

/** Who asked, as far as quota is concerned. */
export type RoutingCaller = Readonly<{
  /** The opaque key of the signed-in device, for its daily cap; none means no per-device cap. */
  device?: string;
}>;

export class V2RoutingService {
  constructor(private readonly dependencies: V2RoutingDependencies) {}

  get regionDataVersion(): string {
    return this.dependencies.regions.metadata.version;
  }

  get amapEnabled(): boolean {
    const health = this.dependencies.upstreamQuota.amapHealth();
    return this.dependencies.amap !== undefined && health.healthy && health.configured && health.billingEnabled;
  }

  providerFor(coordinates: readonly Coordinate[], mode?: string): "GOOGLE" | "AMAP" {
    return this.dependencies.regions.classifyJourney(coordinates, mode).provider;
  }

  regionsFor(coordinates: readonly Coordinate[], mode?: string): ReadonlySet<string> {
    return this.dependencies.regions.classifyJourney(coordinates, mode).regions;
  }

  matrixProviderAvailable(provider: "GOOGLE" | "AMAP"): boolean {
    return provider === "GOOGLE" || this.amapEnabled;
  }

  async matrix(request: MatrixRequest, caller: RoutingCaller = {}): Promise<V2MatrixResponse> {
    const selection = this.dependencies.regions.classifyJourney(request.coordinates, request.mode);
    if (selection.provider === "GOOGLE") {
      const reserve = this.googleReserver("matrix", caller);
      const cache = this.dependencies.googleCache;
      if (cache !== undefined) return this.withMetadata(await cache.matrix(request, reserve), "GOOGLE", "WGS84");
      reserve(googleMatrixElementCount(request));
      return this.withMetadata(await this.dependencies.google.matrix(request), "GOOGLE", "WGS84");
    }
    const amap = this.requireAmap();
    this.dependencies.upstreamQuota.reserveAmap(amap.usageForMatrix(request));
    return this.withMetadata(await amap.matrix(request), "AMAP", "GCJ02");
  }

  /**
   * How far each of `places` is by car from `from`, in their order and without a shape. It is only for
   * comparing places in the regions that Google answers for, and only where its answers are shared.
   */
  async drivesFrom(
    from: Coordinate,
    places: readonly Coordinate[],
    caller: RoutingCaller = {},
  ): Promise<Array<NormalizedMatrixElement | undefined>> {
    const cache = this.dependencies.googleCache;
    if (cache === undefined) throw new ApiError("UPSTREAM_UNAVAILABLE");
    if (places.length === 0) return [];
    const elements = await cache.fromFirst("DRIVE", [from, ...places], this.googleReserver("matrix", caller));
    const byPlace = new Map(elements.map((element) => [element.destinationIndex, element]));
    return places.map((_, index) => byPlace.get(index + 1));
  }

  async route(request: RouteRequest, caller: RoutingCaller = {}): Promise<V2RouteResponse> {
    const selection = this.dependencies.regions.classifyJourney(request.locations, request.mode);
    if (selection.provider === "GOOGLE") {
      const reserve = this.googleReserver("route", caller);
      const cache = this.dependencies.googleCache;
      // Transit depends on the time it is asked for, so it is never shared.
      if (cache !== undefined && request.mode !== "TRANSIT") {
        return this.withMetadata(await cache.route(request, reserve), "GOOGLE", "WGS84");
      }
      reserve(1);
      return this.withMetadata(await this.dependencies.google.route(request), "GOOGLE", "WGS84");
    }
    if (
      request.mode === "TRANSIT" &&
      (request.arrivalTime !== undefined || request.transitTravelModes !== undefined)
    ) {
      throw new ApiError("INVALID_ARGUMENT");
    }
    const amap = this.requireAmap();
    this.dependencies.upstreamQuota.reserveAmap(amap.usageForRoute(request));
    return this.withMetadata(await amap.route(request), "AMAP", "GCJ02");
  }

  reserveNavigation(
    request: V2NavigationReservationRequest,
    caller: RoutingCaller = {},
  ): V2NavigationReservation {
    const coordinates = [request.origin, ...request.destinations];
    const selection = this.dependencies.regions.classifyJourney(coordinates);
    if (selection.provider === "GOOGLE") {
      this.googleReserver("navigation", caller)(request.destinations.length);
      return {
        reservedDestinations: request.destinations.length,
        executionStrategy: "GOOGLE_NAVIGATION_SDK",
        provider: "GOOGLE",
        coordinateSystem: "WGS84",
        regionDataVersion: this.regionDataVersion,
      };
    }
    if (!this.amapEnabled) throw new ApiError("BACKEND_UNAVAILABLE");
    return {
      reservedDestinations: request.destinations.length,
      executionStrategy: "EXTERNAL_AMAP_MAINLAND",
      provider: "AMAP",
      coordinateSystem: "WGS84",
      regionDataVersion: this.regionDataVersion,
    };
  }

  assertV1GoogleCoordinates(coordinates: readonly Coordinate[]): void {
    for (const coordinate of coordinates) {
      const region = this.dependencies.regions.classify(coordinate);
      if (region === undefined) throw new ApiError("REGION_UNRESOLVED");
      if (providerForRegion(region) === "AMAP") throw new ApiError("CLIENT_UPGRADE_REQUIRED");
    }
  }

  private googleReserver(bucket: QuotaBucket, caller: RoutingCaller): ReserveUnits {
    return (units) => {
      this.dependencies.googleQuota.reserve({
        bucket,
        units,
        ...(caller.device === undefined ? {} : { device: caller.device }),
      });
    };
  }

  private requireAmap(): AmapRoutesProvider {
    if (!this.amapEnabled || this.dependencies.amap === undefined) {
      throw new ApiError("BACKEND_UNAVAILABLE");
    }
    return this.dependencies.amap;
  }

  private withMetadata<T extends NormalizedMatrix | NormalizedRoute>(
    response: T,
    provider: "GOOGLE" | "AMAP",
    coordinateSystem: "WGS84" | "GCJ02",
  ): T & { provider: "GOOGLE" | "AMAP"; coordinateSystem: "WGS84" | "GCJ02"; regionDataVersion: string } {
    return {
      ...response,
      provider,
      coordinateSystem,
      regionDataVersion: this.regionDataVersion,
    };
  }
}
