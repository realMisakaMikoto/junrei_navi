import type { ClientSources } from "./contract.js";
import { readFileSync } from "node:fs";
import { ApiError } from "./errors.js";
import {
  AMAP_UPSTREAM_BUCKETS,
  QUOTA_BUCKETS,
  QUOTA_LIMITS,
  type AmapUpstreamBucket,
  type AmapUpstreamLimits,
  type QuotaLimit,
  type QuotaBucket,
  type QuotaLimits,
} from "./quota/ledger.js";

export type AmapRuntimeConfig = Readonly<{
  apiKeyFile: string;
  signatureSecretFile: string;
  limits: AmapUpstreamLimits;
  /** Opens connections to AMap ahead of requests; `ANITABI_AMAP_PRECONNECT=0` turns it off. */
  preconnect: boolean;
}>;

export type TransitousRuntimeConfig = Readonly<{
  userAgent: string;
  dailyLimit: number;
}>;

export const DEFAULT_TRANSITOUS_USER_AGENT =
  "AnitabiNavigatorBackend/0.4 (+https://github.com/realMisakaMikoto/junrei_navi)";
const DEFAULT_TRANSITOUS_DAILY_LIMIT = 2_000;
const DEFAULT_GOOGLE_CACHE_DAYS = 30;
const MAX_GOOGLE_CACHE_DAYS = 30;
const SEMANTIC_VERSION = /^(?:0|[1-9]\d*)\.(?:0|[1-9]\d*)\.(?:0|[1-9]\d*)$/;

export type RuntimeConfig = Readonly<{
  projectId: string;
  serviceAccountFile: string;
  ipHmacKey: Uint8Array;
  databasePath: string;
  host: string;
  port: number;
  regionDataFile: string;
  minimumAppVersion: string;
  v1SunsetAt: string;
  /** Only the published, upgrade-tested Android release starts the 168-hour grace period. */
  domesticRoutesEndMillis?: number;
  amap?: AmapRuntimeConfig;
  v3MinimumAppVersion: string;
  transitous?: TransitousRuntimeConfig;
  /** Google caps: today's values unless `ANITABI_GOOGLE_<BUCKET>_MONTHLY_LIMIT` and so on say otherwise. */
  googleLimits: QuotaLimits;
  /** How long a shared Google road answer is kept; 0 turns the cache off. */
  googleCacheDays: number;
  /** Whether the interface behind the Google Maps page may be asked; off unless switched on. */
  webGoogleEnabled: boolean;
  /** Independent mobile stop switches. None of these enable a server-side provider. */
  clientSources: ClientSources;
  /** Whether a matrix that cannot be measured is estimated; off unless switched on. */
  matrixEstimateEnabled: boolean;
}>;

export function loadConfig(environment: NodeJS.ProcessEnv = process.env, nowMillis = Date.now()): RuntimeConfig {
  const firebaseProjectId = required(environment, "ANITABI_FIREBASE_PROJECT_ID");
  const googleProjectId = required(environment, "ANITABI_GOOGLE_PROJECT_ID");
  if (firebaseProjectId !== googleProjectId) {
    throw new ApiError("BACKEND_UNAVAILABLE");
  }
  const hmacFile = environment["ANITABI_IP_HMAC_KEY_FILE"] ?? "/run/secrets/ip_hmac_key";
  let ipHmacKey: Uint8Array;
  try {
    ipHmacKey = readFileSync(hmacFile);
  } catch (error) {
    throw new ApiError("BACKEND_UNAVAILABLE", { cause: error });
  }
  if (ipHmacKey.byteLength < 32) throw new ApiError("BACKEND_UNAVAILABLE");

  const port = Number(environment["ANITABI_PORT"] ?? "8787");
  if (!Number.isSafeInteger(port) || port < 1 || port > 65_535) {
    throw new ApiError("BACKEND_UNAVAILABLE");
  }
  const minimumAppVersion = environment["ANITABI_MINIMUM_APP_VERSION"] ?? "0.2.5";
  if (!SEMANTIC_VERSION.test(minimumAppVersion)) {
    throw new ApiError("BACKEND_UNAVAILABLE");
  }
  const v3MinimumAppVersion = environment["ANITABI_V3_MINIMUM_APP_VERSION"] ?? "0.4.0";
  if (!SEMANTIC_VERSION.test(v3MinimumAppVersion)) {
    throw new ApiError("BACKEND_UNAVAILABLE");
  }
  const releaseAt = required(environment, "ANITABI_V025_RELEASE_AT");
  const releaseAtMillis = Date.parse(releaseAt);
  if (!isCanonicalUtcInstant(releaseAt, releaseAtMillis)) {
    throw new ApiError("BACKEND_UNAVAILABLE");
  }
  const v1SunsetAt = new Date(releaseAtMillis + 14 * 24 * 60 * 60 * 1_000).toISOString();
  const sdkReleaseAt = environment["ANITABI_BAIDU_SDK_RELEASE_AT"];
  let domesticRoutesEndMillis: number | undefined;
  if (sdkReleaseAt !== undefined && sdkReleaseAt !== "") {
    const release = Date.parse(sdkReleaseAt);
    if (!isCanonicalUtcInstant(sdkReleaseAt, release)) throw new ApiError("BACKEND_UNAVAILABLE");
    domesticRoutesEndMillis = release + 168 * 60 * 60 * 1_000;
  }
  const retired = domesticRoutesEndMillis !== undefined && nowMillis >= domesticRoutesEndMillis;
  const amap = retired ? undefined : loadAmapConfig(environment);
  const transitous = loadTransitousConfig(environment);
  const googleLimits = loadGoogleLimits(environment);
  const googleCacheDays = loadGoogleCacheDays(environment);
  return {
    projectId: googleProjectId,
    serviceAccountFile:
      environment["ANITABI_SERVICE_ACCOUNT_FILE"] ?? "/run/secrets/google_service_account.json",
    ipHmacKey,
    databasePath: environment["ANITABI_DATABASE_PATH"] ?? "/data/anitabi.sqlite",
    host: environment["ANITABI_HOST"] ?? "0.0.0.0",
    port,
    regionDataFile:
      environment["ANITABI_REGION_DATA_FILE"] ?? "/run/region-data/territories.json",
    minimumAppVersion,
    v1SunsetAt,
    ...(domesticRoutesEndMillis === undefined ? {} : { domesticRoutesEndMillis }),
    ...(amap === undefined ? {} : { amap }),
    v3MinimumAppVersion,
    ...(transitous === undefined ? {} : { transitous }),
    googleLimits,
    googleCacheDays,
    webGoogleEnabled: environment["ANITABI_WEB_GOOGLE_ENABLED"] === "1",
    clientSources: {
      baiduPlaces: (environment["ANITABI_CLIENT_BAIDU_PLACES"] ?? "1") === "1",
      baiduRoutes: (environment["ANITABI_CLIENT_BAIDU_ROUTES"] ?? "1") === "1",
      chelaile: (environment["ANITABI_CLIENT_CHELAILE"] ?? "1") === "1",
    },
    matrixEstimateEnabled: environment["ANITABI_MATRIX_ESTIMATE_ENABLED"] === "1",
  };
}

// The most one request reserves: a matrix of 10 places, one route, a navigation of 25 destinations.
// A cap below that would refuse every such request.
const LARGEST_GOOGLE_REQUEST: Readonly<Record<QuotaBucket, number>> = { matrix: 100, route: 1, navigation: 25 };

/**
 * Raising a cap means paying Google for what goes beyond its free usage: set a budget alert and
 * per-day quotas in Google Cloud first (docs/GOOGLE_QUOTA_BILLING.md). A value that is set but not a
 * whole number of at least one request stops the server instead of falling back to a default.
 */
function loadGoogleLimits(environment: NodeJS.ProcessEnv): QuotaLimits {
  const limits = {} as Record<QuotaBucket, QuotaLimit>;
  for (const bucket of QUOTA_BUCKETS) {
    const prefix = `ANITABI_GOOGLE_${bucket.toUpperCase()}`;
    const limit = (suffix: string, fallback: number): number => {
      const value = optionalPositiveInteger(environment, `${prefix}_${suffix}`) ?? fallback;
      if (value < LARGEST_GOOGLE_REQUEST[bucket]) throw new ApiError("BACKEND_UNAVAILABLE");
      return value;
    };
    limits[bucket] = {
      monthly: limit("MONTHLY_LIMIT", QUOTA_LIMITS[bucket].monthly),
      deviceDaily: limit("DEVICE_DAILY_LIMIT", QUOTA_LIMITS[bucket].deviceDaily),
    };
  }
  return limits;
}

function loadGoogleCacheDays(environment: NodeJS.ProcessEnv): number {
  const value = environment["ANITABI_GOOGLE_CACHE_DAYS"];
  if (value === undefined || value === "") return DEFAULT_GOOGLE_CACHE_DAYS;
  const days = value === "0" ? 0 : positiveInteger(value);
  if (days === undefined || days > MAX_GOOGLE_CACHE_DAYS) throw new ApiError("BACKEND_UNAVAILABLE");
  return days;
}

function optionalPositiveInteger(environment: NodeJS.ProcessEnv, name: string): number | undefined {
  const value = environment[name];
  if (value === undefined || value === "") return undefined;
  const parsed = positiveInteger(value);
  if (parsed === undefined) throw new ApiError("BACKEND_UNAVAILABLE");
  return parsed;
}

function loadTransitousConfig(environment: NodeJS.ProcessEnv): TransitousRuntimeConfig | undefined {
  if (environment["ANITABI_TRANSITOUS_ENABLED"] !== "1") return undefined;
  const userAgent = environment["ANITABI_TRANSITOUS_USER_AGENT"] ?? DEFAULT_TRANSITOUS_USER_AGENT;
  if (!/^[\x20-\x7e]{8,200}$/.test(userAgent)) throw new ApiError("BACKEND_UNAVAILABLE");
  const configuredLimit = environment["ANITABI_TRANSITOUS_DAILY_LIMIT"];
  const dailyLimit = configuredLimit === undefined
    ? DEFAULT_TRANSITOUS_DAILY_LIMIT
    : positiveInteger(configuredLimit);
  if (dailyLimit === undefined) throw new ApiError("BACKEND_UNAVAILABLE");
  return { userAgent, dailyLimit };
}

function required(environment: NodeJS.ProcessEnv, name: string): string {
  const value = environment[name];
  if (value === undefined || value.length === 0 || value.length > 128) {
    throw new ApiError("BACKEND_UNAVAILABLE");
  }
  return value;
}

function loadAmapConfig(environment: NodeJS.ProcessEnv): AmapRuntimeConfig | undefined {
  if (environment["ANITABI_AMAP_ENABLED"] !== "1") return undefined;
  const limits = {} as Record<AmapUpstreamBucket, { daily: number; monthly: number }>;
  for (const bucket of AMAP_UPSTREAM_BUCKETS) {
    const prefix = `ANITABI_AMAP_${bucket.toUpperCase()}`;
    const daily = positiveInteger(environment[`${prefix}_DAILY_LIMIT`]);
    const monthly = positiveInteger(environment[`${prefix}_MONTHLY_LIMIT`]);
    if (daily === undefined || monthly === undefined || daily > monthly) return undefined;
    limits[bucket] = { daily, monthly };
  }
  return {
    apiKeyFile: environment["ANITABI_AMAP_API_KEY_FILE"] ?? "/run/secrets/amap_web_key",
    signatureSecretFile:
      environment["ANITABI_AMAP_SIGNATURE_SECRET_FILE"] ?? "/run/secrets/amap_signature_secret",
    limits,
    preconnect: environment["ANITABI_AMAP_PRECONNECT"] !== "0",
  };
}

function positiveInteger(value: string | undefined): number | undefined {
  if (value === undefined || !/^\d+$/.test(value)) return undefined;
  const parsed = Number(value);
  return Number.isSafeInteger(parsed) && parsed > 0 ? parsed : undefined;
}

function isCanonicalUtcInstant(value: string, milliseconds: number): boolean {
  if (!/^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}(?:\.\d{3})?Z$/.test(value)) return false;
  if (!Number.isFinite(milliseconds)) return false;
  const canonical = value.includes(".") ? value : value.replace("Z", ".000Z");
  return new Date(milliseconds).toISOString() === canonical;
}
