import Fastify, { type FastifyInstance, type FastifyRequest } from "fastify";
import type { RouteRequest } from "./contract.js";
import { ApiError, errorBody, type ApiErrorCode } from "./errors.js";
import { latencyBucket, type SafeLogger } from "./logging.js";
import type { QuotaLedger } from "./quota/ledger.js";
import type { TokenBucketLimiter } from "./rate-limit.js";

export type HttpServerOptions = Readonly<{
  auth: Readonly<{ verify(token: string): Promise<unknown> }>;
  quota: QuotaLedger;
  rateLimiter: TokenBucketLimiter;
  logger: SafeLogger;
  allowInsecureForTests?: boolean;
  /**
   * Believes the forwarded headers of the nearest proxy only. Without it the whole chain counts,
   * which is right where the proxy overwrites the headers, as the official one does.
   */
  trustsOnlyNearestProxy?: boolean;
  /** What a POST without HTTPS is answered with, `INVALID_ARGUMENT` unless said otherwise. */
  insecureCode?: ApiErrorCode;
  /** Runs for every POST before anything else about it is looked at. */
  beforeAuth?: (endpoint: string) => void;
  /** Runs for every POST of a caller who was let in, with what `auth.verify` said about them. */
  afterAuth?: (endpoint: string, request: FastifyRequest, principal: unknown) => void;
}>;

/**
 * What the official server and a user's own server have in common: POSTs need HTTPS, JSON and a
 * bearer token, errors leave with a fixed message, and the log holds no address, token or place.
 */
export function createHttpServer(options: HttpServerOptions): FastifyInstance {
  const app = Fastify({
    logger: false,
    bodyLimit: 16 * 1_024,
    ajv: { customOptions: { removeAdditional: false } },
    // The container port is published on host loopback only. The configured
    // reverse proxy overwrites forwarded headers, so the container trusts that hop.
    trustProxy: options.trustsOnlyNearestProxy === true ? (_address, hop) => hop < 1 : true,
  });
  const requestStartedAt = new WeakMap<FastifyRequest, number>();
  const requestErrorCode = new WeakMap<FastifyRequest, string>();

  app.addHook("onRequest", async (request) => {
    requestStartedAt.set(request, performance.now());
  });

  app.addHook("preHandler", async (request) => {
    if (request.method !== "POST") return;
    const endpoint = routeTemplate(request);
    options.beforeAuth?.(endpoint);
    if (!options.allowInsecureForTests && request.protocol !== "https") {
      throw new ApiError(options.insecureCode ?? "INVALID_ARGUMENT");
    }
    if (!isJsonContentType(request.headers["content-type"])) {
      throw new ApiError("INVALID_ARGUMENT");
    }
    const principal = await options.auth.verify(bearerToken(request));
    if (!options.rateLimiter.consume(request.ip)) {
      throw new ApiError("RATE_LIMITED", { retryAfterSeconds: 1 });
    }
    options.afterAuth?.(endpoint, request, principal);
  });

  app.setErrorHandler((error, request, reply) => {
    const apiError = normalizeError(error);
    requestErrorCode.set(request, apiError.code);
    if (apiError.retryAfterSeconds !== undefined) {
      reply.header("Retry-After", String(apiError.retryAfterSeconds));
    }
    void reply.status(apiError.statusCode).send(errorBody(apiError));
  });

  app.addHook("onResponse", async (request, reply) => {
    const start = requestStartedAt.get(request) ?? performance.now();
    const errorCode = requestErrorCode.get(request);
    options.logger.write({
      level: reply.statusCode >= 500 ? "error" : reply.statusCode >= 400 ? "warn" : "info",
      event: "request_complete",
      endpoint: routeTemplate(request),
      statusCode: reply.statusCode,
      latencyBucket: latencyBucket(performance.now() - start),
      ...(errorCode === undefined ? {} : { errorCode }),
    });
  });

  app.addHook("onClose", async () => {
    options.quota.close();
  });

  return app;
}

/** Refuses an app older than the server can serve, and one that does not say how old it is. */
export function requireAppVersion(request: FastifyRequest, minimumAppVersion: string): void {
  const appVersion = request.headers["x-anitabi-app-version"];
  if (typeof appVersion !== "string" || !versionAtLeast(appVersion, minimumAppVersion)) {
    throw new ApiError("CLIENT_UPGRADE_REQUIRED");
  }
}

const DAY_MILLIS = 24 * 60 * 60 * 1_000;

export function validateTransitTimeWindow(request: RouteRequest, nowMillis: number): void {
  if (request.mode !== "TRANSIT") return;
  const value = request.departureTime ?? request.arrivalTime;
  if (value === undefined) return;
  const timeMillis = Date.parse(value);
  if (
    !Number.isFinite(timeMillis) ||
    timeMillis < nowMillis - 7 * DAY_MILLIS ||
    timeMillis > nowMillis + 100 * DAY_MILLIS
  ) {
    throw new ApiError("INVALID_ARGUMENT");
  }
}

function bearerToken(request: FastifyRequest): string {
  const authorization = request.headers.authorization;
  if (typeof authorization !== "string" || !authorization.startsWith("Bearer ")) {
    throw new ApiError("UNAUTHENTICATED");
  }
  const token = authorization.slice("Bearer ".length);
  if (token.length === 0 || token.length > 8_192) throw new ApiError("UNAUTHENTICATED");
  return token;
}

function normalizeError(error: unknown): ApiError {
  if (error instanceof ApiError) return error;
  if (
    typeof error === "object" &&
    error !== null &&
    ("validation" in error || ("code" in error && error.code === "FST_ERR_CTP_BODY_TOO_LARGE"))
  ) {
    return new ApiError("INVALID_ARGUMENT", { cause: error });
  }
  return new ApiError("BACKEND_UNAVAILABLE", { cause: error });
}

function isJsonContentType(value: string | undefined): boolean {
  return value?.split(";", 1)[0]?.trim().toLowerCase() === "application/json";
}

function routeTemplate(request: FastifyRequest): string {
  return request.routeOptions.url ?? "unknown";
}

function versionAtLeast(candidate: string, minimum: string): boolean {
  const candidateParts = parseVersion(candidate);
  const minimumParts = parseVersion(minimum);
  if (candidateParts === undefined || minimumParts === undefined) return false;
  for (let index = 0; index < 3; index += 1) {
    const candidatePart = candidateParts[index] ?? 0;
    const minimumPart = minimumParts[index] ?? 0;
    if (candidatePart !== minimumPart) return candidatePart > minimumPart;
  }
  return true;
}

export function parseVersion(value: string): readonly [number, number, number] | undefined {
  if (value.length > 64) return undefined;
  const match = /^(0|[1-9]\d*)\.(0|[1-9]\d*)\.(0|[1-9]\d*)$/.exec(value);
  if (match === null) return undefined;
  const parts = match.slice(1, 4).map(Number);
  if (!parts.every(Number.isSafeInteger)) return undefined;
  return [parts[0] ?? 0, parts[1] ?? 0, parts[2] ?? 0];
}
