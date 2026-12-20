import { randomBytes } from "node:crypto";
import { mkdirSync } from "node:fs";
import { dirname } from "node:path";
import { openAmapConnection } from "../amap/connection.js";
import { AmapRoutesClient } from "../amap/routes.js";
import { GoogleRoutesClient } from "../google/routes.js";
import { JsonSafeLogger } from "../logging.js";
import { SqliteQuotaLedger } from "../quota/ledger.js";
import { TokenBucketLimiter } from "../rate-limit.js";
import { TransitousClient } from "../transitous/routes.js";
import { buildOwnApp } from "./app.js";
import { loadOwnConfig, OWN_SERVER_AMAP_LIMITS } from "./config.js";
import { OwnRouting } from "./routing.js";

/** The first app that can talk to a server other than the official one. */
const MINIMUM_APP_VERSION = "0.5.0";

const logger = new JsonSafeLogger();
const config = loadOwnConfig();
mkdirSync(dirname(config.databasePath), { recursive: true, mode: 0o700 });
const quota = SqliteQuotaLedger.open(config.databasePath, OWN_SERVER_AMAP_LIMITS);
const amapConnection = config.amapApiKey === undefined ? undefined : openAmapConnection();
const app = buildOwnApp({
  auth: config.access,
  quota,
  rateLimiter: new TokenBucketLimiter({
    ipCapacity: 60,
    ipRefillPerSecond: 5,
    // The addresses are only kept in memory, so the key need not outlive the process either.
    ipHmacKey: randomBytes(32),
  }),
  logger,
  minimumAppVersion: MINIMUM_APP_VERSION,
  routing: new OwnRouting({
    quota,
    ...(config.googleApiKey === undefined ? {} : { google: new GoogleRoutesClient({ apiKey: config.googleApiKey }) }),
    ...(config.amapApiKey === undefined || amapConnection === undefined ? {} : {
      amap: new AmapRoutesClient({ apiKey: config.amapApiKey, fetch: amapConnection.fetch }),
    }),
    ...(config.transitous === undefined ? {} : { transitous: new TransitousClient(config.transitous) }),
  }),
});
await app.listen({ host: config.host, port: config.port });
logger.write({ level: "info", event: "startup" });

for (const signal of ["SIGINT", "SIGTERM"] as const) {
  process.once(signal, () => {
    void app.close().finally(() => {
      amapConnection?.close();
      logger.write({ level: "info", event: "shutdown" });
      process.exit(0);
    });
  });
}
