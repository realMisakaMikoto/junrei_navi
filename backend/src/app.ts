import type { FastifyInstance, FastifyRequest } from "fastify";
import type {
  MatrixRequest,
  NavigationReservationRequest,
  RouteRequest,
  V2NavigationReservationRequest,
  V2Policy,
  V3Policy,
} from "./contract.js";
import { ApiError } from "./errors.js";
import type { FirebaseTokenVerifier } from "./auth/firebase.js";
import type { RoutesProvider } from "./google/routes.js";
import {
  createHttpServer,
  parseVersion,
  requireAppVersion,
  validateTransitTimeWindow,
} from "./http-server.js";
import type { SafeLogger } from "./logging.js";
import type { QuotaLedger } from "./quota/ledger.js";
import type { TokenBucketLimiter } from "./rate-limit.js";
import type { RoutingCaller, V2RoutingService } from "./routing/service.js";
import type { V3RoutingService } from "./routing/v3.js";
import { searchBodySchema, type PlaceQuery, type PlaceSearch } from "./web/place-search.js";
import {
  matrixBodySchema,
  navigationReservationBodySchema,
  routeBodySchema,
  v2NavigationReservationBodySchema,
  v3MatrixBodySchema,
} from "./schemas.js";

export type V2AppDependencies = Readonly<{
  routing?: V2RoutingService;
  minimumAppVersion: string;
  v1SunsetAt: string;
  googleAvailable: boolean;
  amapAvailable: boolean;
}>;

export type V3AppDependencies = Readonly<{
  clientSources?: V3Policy["clientSources"];
  routing?: V3RoutingService;
  minimumAppVersion: string;
  googleAvailable: boolean;
  amapAvailable: boolean;
}>;

export type AppDependencies = Readonly<{
  auth: FirebaseTokenVerifier;
  routes: RoutesProvider;
  quota: QuotaLedger;
  rateLimiter: TokenBucketLimiter;
  logger: SafeLogger;
  allowInsecureForTests?: boolean;
  nowMillis?: () => number;
  domesticRoutesEndMillis?: number;
  /**
   * Turns the anonymous uid of a caller into the opaque key its daily Google quota is counted under.
   * Without it there is no per-device cap.
   */
  deviceKey?: (uid: string) => string;
  v2?: V2AppDependencies;
  v3?: V3AppDependencies;
  placeSearch?: PlaceSearch;
}>;

export function buildApp(dependencies: AppDependencies): FastifyInstance {
  validateV2Configuration(dependencies.v2);
  validateV3Configuration(dependencies.v3);
  const callers = new WeakMap<FastifyRequest, RoutingCaller>();
  const callerOf = (request: FastifyRequest): RoutingCaller => callers.get(request) ?? {};
  const app = createHttpServer({
    ...dependencies,
    beforeAuth: (endpoint) => {
      if (endpoint.startsWith("/v1/") && v1Expired(dependencies)) {
        throw new ApiError("CLIENT_UPGRADE_REQUIRED");
      }
    },
    afterAuth: (endpoint, request, principal) => {
      if (endpoint.startsWith("/v2/")) requireV2Headers(request, dependencies.v2);
      if (endpoint.startsWith("/v3/")) requireV3Headers(request, dependencies.v3);
      if (dependencies.deviceKey !== undefined && typeof principal === "string") {
        callers.set(request, { device: dependencies.deviceKey(principal) });
      }
    },
  });

  app.get("/v1/health", async (_request, reply) => {
    const health = dependencies.quota.health();
    const available = health.healthy && health.billingEnabled;
    return reply.status(available ? 200 : 503).send({
      service: available ? "ok" : "unavailable",
      database: health.healthy ? "ok" : "unavailable",
    });
  });

  app.get("/v2/health", async (_request, reply) => {
    const databaseHealth = dependencies.quota.health();
    const v2 = dependencies.v2;
    const health = {
      database: databaseHealth.healthy ? "ok" : "unavailable",
      regionData: v2?.routing === undefined ? "unavailable" : "ok",
      google: v2?.googleAvailable === true && databaseHealth.healthy && databaseHealth.billingEnabled
        ? "ok"
        : "unavailable",
      amap: domesticRoutesRetired(dependencies) ? "retired" :
        v2?.amapAvailable === true && v2.routing?.amapEnabled === true ? "ok" : "unavailable",
    } as const;
    const available = Object.values(health).every((value) => value === "ok" || value === "retired");
    return reply.status(available ? 200 : 503).send(health);
  });

  app.get("/v2/policy", async (_request, reply) => {
    const v2 = dependencies.v2;
    const routing = v2?.routing;
    if (v2 === undefined || routing === undefined) throw new ApiError("BACKEND_UNAVAILABLE");
    const databaseHealth = dependencies.quota.health();
    const policy: V2Policy = {
      apiVersion: "2",
      regionDataVersion: routing.regionDataVersion,
      minimumAppVersion: v2.minimumAppVersion,
      v1SunsetAt: v2.v1SunsetAt,
      providers: {
        google: v2.googleAvailable && databaseHealth.healthy && databaseHealth.billingEnabled
          ? "enabled"
          : "disabled",
        amap: !domesticRoutesRetired(dependencies) && v2.amapAvailable && routing.amapEnabled ? "enabled" : "disabled",
      },
    };
    return reply.send(policy);
  });

  app.post<{ Body: MatrixRequest }>(
    "/v1/matrix",
    { schema: { body: matrixBodySchema } },
    async (request) => {
      dependencies.v2?.routing?.assertV1GoogleCoordinates(request.body.coordinates);
      requireV1RegionSafety(dependencies);
      const elementCount = request.body.coordinates.length ** 2;
      dependencies.quota.reserve({ bucket: "matrix", units: elementCount, ...callerOf(request) });
      return dependencies.routes.matrix(request.body);
    },
  );

  app.post<{ Body: RouteRequest }>(
    "/v1/route",
    { schema: { body: routeBodySchema } },
    async (request) => {
      if (request.body.mode === "TRANSIT" && request.body.locations.length !== 2) {
        throw new ApiError("INVALID_ARGUMENT");
      }
      dependencies.v2?.routing?.assertV1GoogleCoordinates(request.body.locations);
      requireV1RegionSafety(dependencies);
      validateTransitTimeWindow(request.body, dependencies.nowMillis?.() ?? Date.now());
      dependencies.quota.reserve({ bucket: "route", units: 1, ...callerOf(request) });
      return dependencies.routes.route(request.body);
    },
  );

  app.post<{ Body: MatrixRequest }>(
    "/v2/matrix",
    { schema: { body: matrixBodySchema } },
    async (request) => {
      const routing = requireV2Routing(dependencies);
      rejectRetiredDomestic(dependencies, () => routing.providerFor(request.body.coordinates, request.body.mode));
      return routing.matrix(request.body, callerOf(request));
    },
  );

  app.post<{ Body: RouteRequest }>(
    "/v2/route",
    { schema: { body: routeBodySchema } },
    async (request) => {
      if (request.body.mode === "TRANSIT" && request.body.locations.length !== 2) {
        throw new ApiError("INVALID_ARGUMENT");
      }
      const routing = requireV2Routing(dependencies);
      const selection = routingPreview(request.body.locations, request.body.mode, routing);
      rejectRetiredDomestic(dependencies, () => selection);
      if (selection === "GOOGLE") {
        validateTransitTimeWindow(request.body, dependencies.nowMillis?.() ?? Date.now());
      }
      return routing.route(request.body, callerOf(request));
    },
  );

  app.post<{ Body: V2NavigationReservationRequest }>(
    "/v2/navigation/reserve",
    { schema: { body: v2NavigationReservationBodySchema } },
    async (request) => {
      const routing = requireV2Routing(dependencies);
      rejectRetiredDomestic(dependencies, () => routing.providerFor([request.body.origin, ...request.body.destinations]));
      return routing.reserveNavigation(request.body, callerOf(request));
    },
  );

  app.post<{ Body: NavigationReservationRequest }>(
    "/v1/navigation/reserve",
    { schema: { body: navigationReservationBodySchema } },
    async (request) => {
      dependencies.quota.reserve({
        bucket: "navigation",
        units: request.body.destinationCount,
        ...callerOf(request),
      });
      return {
        reservedDestinations: request.body.destinationCount,
        // Public v0.2.3 clients require this legacy field while deserializing.
        remainingToday: LEGACY_UNBOUNDED_REMAINING_TODAY,
      };
    },
  );

  registerV3Routes(app, dependencies, callerOf);

  return app;
}

const LEGACY_UNBOUNDED_REMAINING_TODAY = 2_147_483_647;

function domesticRoutesRetired(dependencies: AppDependencies): boolean {
  const end = dependencies.domesticRoutesEndMillis;
  return end !== undefined && (dependencies.nowMillis?.() ?? Date.now()) >= end;
}

/** Only the official HTTP surface retires. Classification still rejects mixed or unresolved trips. */
function rejectRetiredDomestic(dependencies: AppDependencies, provider: () => string): void {
  if (domesticRoutesRetired(dependencies) && provider() === "AMAP") {
    throw new ApiError("CLIENT_UPGRADE_REQUIRED");
  }
}

function v1Expired(dependencies: AppDependencies): boolean {
  const sunset = dependencies.v2?.v1SunsetAt;
  return sunset !== undefined && (dependencies.nowMillis?.() ?? Date.now()) >= Date.parse(sunset);
}

function requireV2Headers(
  request: FastifyRequest,
  v2: V2AppDependencies | undefined,
): void {
  const routing = v2?.routing;
  if (v2 === undefined || routing === undefined) throw new ApiError("BACKEND_UNAVAILABLE");
  requireClientHeaders(request, v2.minimumAppVersion, routing.regionDataVersion);
}

function requireV3Headers(
  request: FastifyRequest,
  v3: V3AppDependencies | undefined,
): void {
  const routing = v3?.routing;
  if (v3 === undefined || routing === undefined) throw new ApiError("BACKEND_UNAVAILABLE");
  requireClientHeaders(request, v3.minimumAppVersion, routing.regionDataVersion);
}

function requireClientHeaders(
  request: FastifyRequest,
  minimumAppVersion: string,
  regionDataVersion: string,
): void {
  requireAppVersion(request, minimumAppVersion);
  const header = request.headers["x-anitabi-region-data-version"];
  if (typeof header !== "string" || header !== regionDataVersion) {
    throw new ApiError("REGION_DATA_OUTDATED");
  }
}

function validateV2Configuration(v2: V2AppDependencies | undefined): void {
  if (v2 === undefined) return;
  if (parseVersion(v2.minimumAppVersion) === undefined) {
    throw new Error("The minimum app version must be a stable semantic version");
  }
  const sunsetMillis = Date.parse(v2.v1SunsetAt);
  if (!isCanonicalUtcInstant(v2.v1SunsetAt, sunsetMillis)) {
    throw new Error("The v1 sunset must be a UTC instant");
  }
}

function validateV3Configuration(v3: V3AppDependencies | undefined): void {
  if (v3 !== undefined && parseVersion(v3.minimumAppVersion) === undefined) {
    throw new Error("The v3 minimum app version must be a stable semantic version");
  }
}

function isCanonicalUtcInstant(value: string, milliseconds: number): boolean {
  if (!/^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}(?:\.\d{3})?Z$/.test(value)) return false;
  if (!Number.isFinite(milliseconds)) return false;
  const canonical = value.includes(".") ? value : value.replace("Z", ".000Z");
  return new Date(milliseconds).toISOString() === canonical;
}

function requireV2Routing(dependencies: AppDependencies): V2RoutingService {
  const routing = dependencies.v2?.routing;
  if (routing === undefined) throw new ApiError("BACKEND_UNAVAILABLE");
  return routing;
}

function requireV1RegionSafety(dependencies: AppDependencies): void {
  if (dependencies.v2 !== undefined && dependencies.v2.routing === undefined) {
    throw new ApiError("BACKEND_UNAVAILABLE");
  }
}

function routingPreview(
  coordinates: readonly { latitude: number; longitude: number }[],
  mode: string,
  routing: V2RoutingService,
): "GOOGLE" | "AMAP" {
  return routing.providerFor(coordinates, mode);
}

function registerV3Routes(
  app: FastifyInstance,
  dependencies: AppDependencies,
  callerOf: (request: FastifyRequest) => RoutingCaller,
): void {
  app.get("/v3/health", async (_request, reply) => {
    const databaseHealth = dependencies.quota.health();
    const retired = domesticRoutesRetired(dependencies);
    const providers = v3ProviderStates(dependencies, retired);
    const health = {
      database: databaseHealth.healthy ? "ok" : "unavailable",
      regionData: dependencies.v3?.routing === undefined ? "unavailable" : "ok",
      google: providers.google === "enabled" ? "ok" : "unavailable",
      amap: retired ? "retired" : providers.amap === "enabled" ? "ok" : "unavailable",
      transitous: providers.transitous === "enabled" ? "ok" : "unavailable",
    } as const;
    const available = Object.values(health).every((value) => value === "ok" || value === "retired");
    return reply.status(available ? 200 : 503).send(health);
  });

  app.get("/v3/policy", async (_request, reply) => {
    const v3 = dependencies.v3;
    const routing = v3?.routing;
    if (v3 === undefined || routing === undefined) throw new ApiError("BACKEND_UNAVAILABLE");
    const retired = domesticRoutesRetired(dependencies);
    const clientSources = retired
      ? { baiduPlaces: true, chelaile: true, ...v3.clientSources, baiduRoutes: false }
      : v3.clientSources;
    const policy: V3Policy = {
      apiVersion: "3",
      regionDataVersion: routing.regionDataVersion,
      minimumAppVersion: v3.minimumAppVersion,
      providers: v3ProviderStates(dependencies, retired),
      ...(clientSources ? { clientSources } : {}),
    };
    return reply.send(policy);
  });

  app.post<{ Body: MatrixRequest }>(
    "/v3/matrix",
    { schema: { body: v3MatrixBodySchema } },
    async (request) => {
      const routing = requireV3Routing(dependencies);
      rejectRetiredDomestic(dependencies, () => routing.matrixProviderFor(request.body));
      return routing.matrix(request.body, callerOf(request));
    },
  );

  app.post<{ Body: RouteRequest }>(
    "/v3/route",
    { schema: { body: routeBodySchema } },
    async (request) => {
      if (request.body.mode === "TRANSIT" && request.body.locations.length !== 2) {
        throw new ApiError("INVALID_ARGUMENT");
      }
      const routing = requireV3Routing(dependencies);
      const provider = routing.providerFor(request.body);
      rejectRetiredDomestic(dependencies, () => provider);
      if (provider !== "AMAP") {
        validateTransitTimeWindow(request.body, dependencies.nowMillis?.() ?? Date.now());
      }
      return routing.route(request.body, {
        walkFallback: request.headers["x-anitabi-walk-fallback"] === "1",
        googleTransit: request.headers["x-anitabi-google-transit"] === "1",
        caller: callerOf(request),
      });
    },
  );

  app.post<{ Body: PlaceQuery }>(
    "/v3/places/search",
    { schema: { body: searchBodySchema } },
    async (request, reply) => {
      reply.header("Cache-Control", "no-store");
      // Older builds still submit Baidu here. Never hand those terms to another source.
      if (request.body.source === "BAIDU") throw new ApiError("PROVIDER_DISABLED");
      if (!dependencies.placeSearch) throw new ApiError("BACKEND_UNAVAILABLE");
      return dependencies.placeSearch.search(request.body, callerOf(request));
    },
  );
}

function v3ProviderStates(dependencies: AppDependencies, retired: boolean): V3Policy["providers"] {
  const v3 = dependencies.v3;
  const routing = v3?.routing;
  const databaseHealth = dependencies.quota.health();
  const googleReady = v3?.googleAvailable === true && databaseHealth.healthy && databaseHealth.billingEnabled;
  return {
    google: googleReady ? "enabled" : "disabled",
    amap: !retired && v3?.amapAvailable === true && routing?.amapEnabled === true ? "enabled" : "disabled",
    transitous: routing?.transitousEnabled === true ? "enabled" : "disabled",
  };
}

function requireV3Routing(dependencies: AppDependencies): V3RoutingService {
  const routing = dependencies.v3?.routing;
  if (routing === undefined) throw new ApiError("BACKEND_UNAVAILABLE");
  return routing;
}
