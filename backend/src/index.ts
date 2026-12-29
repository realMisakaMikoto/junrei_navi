import { mkdirSync, readFileSync } from "node:fs";
import { dirname, join } from "node:path";
import { buildApp } from "./app.js";
import { openAmapConnection, type AmapConnection } from "./amap/connection.js";
import { AmapRoutesClient } from "./amap/routes.js";
import { FirebaseJwtVerifier } from "./auth/firebase.js";
import { ANSWER_CACHE_FILE, SqliteAnswerStore } from "./cache/answer-store.js";
import { loadConfig } from "./config.js";
import { createApiRuntimeMarker, removeApiRuntimeMarker } from "./database-lifecycle.js";
import { deriveKey, deviceQuotaKey } from "./derived-keys.js";
import { GoogleOAuthTokenProvider } from "./google/oauth.js";
import { GoogleRoutesClient } from "./google/routes.js";
import { JsonSafeLogger } from "./logging.js";
import { SqliteQuotaLedger } from "./quota/ledger.js";
import { TokenBucketLimiter } from "./rate-limit.js";
import { TerritoryRegionClassifier } from "./region/classifier.js";
import { CachedGoogleRoutes } from "./routing/google-cache.js";
import { V2RoutingService } from "./routing/service.js";
import { V3RoutingService } from "./routing/v3.js";
import { CHELAILE_H5_LIMITS, ChelaileH5Client } from "./transit-live/h5-client.js";
import { TransitLiveService } from "./transit-live/service.js";
import { TransitousClient } from "./transitous/routes.js";
import { BAIDU_WEB_LIMITS, BaiduWebClient } from "./web/baidu.js";
import { GoogleWebClient } from "./web/google.js";
import { WebPlaceSearch } from "./web/place-search.js";
import { SourceGuard } from "./web/source-guard.js";

const logger = new JsonSafeLogger();
const config = loadConfig();
const HOUR_MILLIS = 60 * 60 * 1_000;
const DAY_MILLIS = 24 * HOUR_MILLIS;
mkdirSync(dirname(config.databasePath), { recursive: true, mode: 0o700 });
const runtimeMarker = createApiRuntimeMarker(config.databasePath);
let runtimeMarkerReleased = false;
const releaseRuntimeMarker = (): void => {
  if (runtimeMarkerReleased) return;
  removeApiRuntimeMarker(runtimeMarker);
  runtimeMarkerReleased = true;
};

try {
  const quota = SqliteQuotaLedger.open(config.databasePath, config.amap?.limits, config.googleLimits);
  const oauth = GoogleOAuthTokenProvider.fromFile(config.serviceAccountFile);
  const google = new GoogleRoutesClient({ projectId: config.projectId, oauth });
  const answerStore = openAnswerStore(join(dirname(config.databasePath), ANSWER_CACHE_FILE), config.googleCacheDays);
  const pruneTimer = answerStore === undefined ? undefined : startPruning(answerStore);
  const googleCache = answerStore === undefined ? undefined : new CachedGoogleRoutes({
    google,
    store: answerStore,
    keySecret: deriveKey(config.ipHmacKey, "google-answer-cache-v1"),
    onStoreError: reportCacheUnavailable,
  });
  const regions = loadRegions(config.regionDataFile);
  const amapConnection = config.amap?.preconnect === true ? openAmapConnection() : undefined;
  const amap = config.amap === undefined ? undefined : loadAmap(
    config.amap.apiKeyFile,
    config.amap.signatureSecretFile,
    amapConnection,
  );
  const routing = regions === undefined ? undefined : new V2RoutingService({
    regions,
    google,
    ...(amap === undefined ? {} : { amap }),
    googleQuota: quota,
    upstreamQuota: quota,
    ...(googleCache === undefined ? {} : { googleCache }),
  });
  const transitous = config.transitous === undefined ? undefined : new TransitousClient({
    userAgent: config.transitous.userAgent,
    dailyLimit: config.transitous.dailyLimit,
  });
  const v3Routing = routing === undefined ? undefined : new V3RoutingService({
    v2: routing,
    ...(transitous === undefined ? {} : { transitous }),
    ...(config.webGoogleEnabled ? { googleWeb: createGoogleWeb() } : {}),
    ...(config.webBaiduEnabled ? { baiduWeb: createBaiduWeb() } : {}),
    estimatesMatrix: config.matrixEstimateEnabled,
    onStandIn: (event) => logger.write({ level: "info", event }),
    onBaiduMiss: (miss) => logger.write({ level: "warn", event: "baidu_missed", ...miss }),
  });
  const app = buildApp({
    auth: new FirebaseJwtVerifier(config.projectId),
    routes: google,
    quota,
    rateLimiter: new TokenBucketLimiter({
      ipCapacity: 60,
      ipRefillPerSecond: 5,
      ipHmacKey: config.ipHmacKey,
    }),
    logger,
    deviceKey: deviceQuotaKey(config.ipHmacKey),
    v2: {
      ...(routing === undefined ? {} : { routing }),
      minimumAppVersion: config.minimumAppVersion,
      v1SunsetAt: config.v1SunsetAt,
      googleAvailable: true,
      amapAvailable: amap !== undefined,
    },
    v3: {
      ...(v3Routing === undefined ? {} : { routing: v3Routing }),
      minimumAppVersion: config.v3MinimumAppVersion,
      googleAvailable: true,
      amapAvailable: amap !== undefined,
    },
    ...(regions && (config.webGoogleEnabled || config.webBaiduEnabled) ? {
      placeSearch: new WebPlaceSearch({
        classify: (point) => regions.classify(point),
        google: config.webGoogleEnabled,
        baidu: config.webBaiduEnabled,
      }),
    } : {}),
    ...(config.transitLiveEnabled && regions ? { transitLive: createTransitLive(regions) } : {}),
  });
  await app.listen({ host: config.host, port: config.port });
  logger.write({ level: "info", event: "startup" });

  for (const signal of ["SIGINT", "SIGTERM"] as const) {
    process.once(signal, () => {
      void app.close()
        .then(() => {
          releaseRuntimeMarker();
        })
        .catch(() => {
          // Leave the marker behind when close is uncertain so restore stays blocked.
        })
        .finally(() => {
          amapConnection?.close();
          clearInterval(pruneTimer);
          answerStore?.close();
          logger.write({ level: "info", event: "shutdown" });
          process.exit(0);
        });
    });
  }
} catch (error) {
  // Startup may already hold SQLite. Keep the marker for explicit stale-marker recovery.
  throw error;
}

/** Without the shared cache every request goes to Google as before, so a failure here is not fatal. */
function openAnswerStore(path: string, days: number): SqliteAnswerStore | undefined {
  if (days === 0) return undefined;
  try {
    return SqliteAnswerStore.open(path, { ttlMillis: days * DAY_MILLIS });
  } catch {
    reportCacheUnavailable();
    return undefined;
  }
}

function createGoogleWeb(): GoogleWebClient {
  return new GoogleWebClient({
    guard: new SourceGuard({
      onTrouble: (trouble) => logger.write({ level: "warn", event: `google_web_${trouble}` }),
    }),
  });
}

function createBaiduWeb(): BaiduWebClient {
  return new BaiduWebClient({
    guard: new SourceGuard({
      limits: BAIDU_WEB_LIMITS,
      onTrouble: (trouble) => logger.write({ level: "warn", event: `baidu_web_${trouble}` }),
    }),
  });
}

function createTransitLive(regions: TerritoryRegionClassifier): TransitLiveService {
  const guard = new SourceGuard({
    limits: CHELAILE_H5_LIMITS,
    onTrouble: (trouble) => logger.write({ level: "warn", event: `transit_live_${trouble}` }),
  });
  return new TransitLiveService({ source: new ChelaileH5Client({ guard }), regions });
}

function reportCacheUnavailable(): void {
  logger.write({ level: "warn", event: "google_cache_unavailable" });
}

/** Expired answers are gone within an hour even on a quiet server. */
function startPruning(store: SqliteAnswerStore): NodeJS.Timeout {
  const prune = (): void => {
    try {
      store.prune(Date.now());
    } catch {
      reportCacheUnavailable();
    }
  };
  prune();
  const timer = setInterval(prune, HOUR_MILLIS);
  timer.unref();
  return timer;
}

function loadRegions(path: string): TerritoryRegionClassifier | undefined {
  try {
    return TerritoryRegionClassifier.load(path);
  } catch {
    return undefined;
  }
}

function loadAmap(
  apiKeyFile: string,
  signatureSecretFile: string,
  connection: AmapConnection | undefined,
): AmapRoutesClient | undefined {
  try {
    return new AmapRoutesClient({
      apiKey: readSecret(apiKeyFile),
      signingSecret: readSecret(signatureSecretFile),
      ...(connection === undefined ? {} : { fetch: connection.fetch }),
    });
  } catch {
    return undefined;
  }
}

function readSecret(path: string): string {
  const bytes = readFileSync(path);
  if (bytes.byteLength === 0 || bytes.byteLength > 4_096) throw new Error("Secret file is invalid");
  const value = bytes.toString("utf8").trim();
  if (value.length === 0) throw new Error("Secret file is invalid");
  return value;
}
