import type { FastifyInstance, FastifyRequest } from "fastify";
import type { MatrixRequest, RouteRequest } from "../contract.js";
import { ApiError } from "../errors.js";
import {
  createHttpServer,
  parseVersion,
  requireAppVersion,
  validateTransitTimeWindow,
  type HttpServerOptions,
} from "../http-server.js";
import { routeBodySchema, v3MatrixBodySchema } from "../schemas.js";
import type { OwnProvider } from "./declared-region.js";
import type { OwnRouting } from "./routing.js";

export type OwnAppDependencies = Omit<
  HttpServerOptions,
  "beforeAuth" | "afterAuth" | "trustsOnlyNearestProxy" | "insecureCode"
> & Readonly<{
  routing: OwnRouting;
  minimumAppVersion: string;
  nowMillis?: () => number;
}>;

const PROVIDERS: readonly string[] = ["GOOGLE", "AMAP", "TRANSITOUS"] satisfies readonly OwnProvider[];
const REGION_DATA_VERSION = /^[\x21-\x7e]{1,128}$/;
const accessBodySchema = { type: "object", additionalProperties: false } as const;

/**
 * A user's own server: the official v3 routes, opened by an access code instead of the project's
 * sign-in, with the provider named by the app in `X-Anitabi-Provider`.
 */
export function buildOwnApp(dependencies: OwnAppDependencies): FastifyInstance {
  const { routing, minimumAppVersion } = dependencies;
  if (parseVersion(minimumAppVersion) === undefined) {
    throw new Error("The minimum app version must be a stable semantic version");
  }
  const app = createHttpServer({
    ...dependencies,
    // Some tunnels only add to what a caller claims, so the address comes from the nearest proxy.
    trustsOnlyNearestProxy: true,
    // A proxy that does not say HTTPS is a fault of the server, not of the trip that was asked for.
    insecureCode: "BACKEND_UNAVAILABLE",
    afterAuth: (_endpoint, request) => requireAppVersion(request, minimumAppVersion),
  });

  app.get("/health", async (_request, reply) => {
    const { healthy } = dependencies.quota.health();
    return reply.status(healthy ? 200 : 503).send({ service: healthy ? "ok" : "unavailable" });
  });

  app.post("/v3/access", { schema: { body: accessBodySchema } }, async () => ({
    apiVersion: "3",
    providers: routing.providers,
  }));

  app.post<{ Body: MatrixRequest }>("/v3/matrix", { schema: { body: v3MatrixBodySchema } }, async (request) => {
    const provider = declaredProvider(request);
    // Transitous only plans rides, and a matrix is always of roads.
    if (provider === "TRANSITOUS") throw new ApiError("INVALID_ARGUMENT");
    return routing.forProvider(provider, regionDataVersion(request)).matrix(request.body);
  });

  app.post<{ Body: RouteRequest }>("/v3/route", { schema: { body: routeBodySchema } }, async (request) => {
    const provider = declaredProvider(request);
    requirePlannable(request.body, provider);
    if (provider !== "AMAP") validateTransitTimeWindow(request.body, dependencies.nowMillis?.() ?? Date.now());
    return routing.forProvider(provider, regionDataVersion(request)).route(request.body, {
      walkFallback: request.headers["x-anitabi-walk-fallback"] === "1" && routing.canWalk(provider),
    });
  });

  return app;
}

function requirePlannable(request: RouteRequest, provider: OwnProvider): void {
  if (request.mode === "TRANSIT" ? request.locations.length !== 2 : provider === "TRANSITOUS") {
    throw new ApiError("INVALID_ARGUMENT");
  }
}

function declaredProvider(request: FastifyRequest): OwnProvider {
  const provider = request.headers["x-anitabi-provider"];
  if (typeof provider !== "string" || !PROVIDERS.includes(provider)) throw new ApiError("INVALID_ARGUMENT");
  return provider as OwnProvider;
}

function regionDataVersion(request: FastifyRequest): string {
  const version = request.headers["x-anitabi-region-data-version"];
  if (typeof version !== "string" || !REGION_DATA_VERSION.test(version)) throw new ApiError("INVALID_ARGUMENT");
  return version;
}
