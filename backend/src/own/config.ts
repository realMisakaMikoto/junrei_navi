import { readFileSync } from "node:fs";
import { join } from "node:path";
import { DEFAULT_TRANSITOUS_USER_AGENT } from "../config.js";
import type { AmapUpstreamLimits } from "../quota/ledger.js";
import { AccessCodeVerifier } from "./access.js";

/** Four of these a month stay below the 150,000 calls AMap gives a personal key for free. */
const OWN_SERVER_AMAP_LIMIT = { daily: 1_200, monthly: 36_000 } as const;
export const OWN_SERVER_AMAP_LIMITS: AmapUpstreamLimits = {
  conversion: OWN_SERVER_AMAP_LIMIT,
  geocode: OWN_SERVER_AMAP_LIMIT,
  distance: OWN_SERVER_AMAP_LIMIT,
  route: OWN_SERVER_AMAP_LIMIT,
};
/** Transitous is run by volunteers; this is plenty for a few people. */
export const OWN_SERVER_TRANSITOUS_DAILY_LIMIT = 500;
const MAX_SECRET_FILE_BYTES = 16_384;

export type OwnServerConfig = Readonly<{
  access: AccessCodeVerifier;
  googleApiKey?: string;
  amapApiKey?: string;
  transitous?: Readonly<{ userAgent: string; dailyLimit: number }>;
  databasePath: string;
  host: string;
  port: number;
}>;

/**
 * Reads what the owner of a server put into its folder of secrets. Only the access codes have to be
 * there; a key that is missing or empty leaves its provider switched off. Whoever starts the server
 * reads these messages, so they name the file at fault and never what is in it.
 */
export function loadOwnConfig(environment: NodeJS.ProcessEnv = process.env): OwnServerConfig {
  const secrets = environment["ANITABI_OWN_SECRETS"] ?? "/run/anitabi-own";
  const accessCodes = readOptional(join(secrets, "access-codes"));
  if (accessCodes === undefined) throw new Error("access-codes is missing or empty");
  const googleApiKey = readKey(secrets, "google-api-key");
  const amapApiKey = readKey(secrets, "amap-web-key");
  return {
    access: AccessCodeVerifier.fromText(accessCodes),
    ...(googleApiKey === undefined ? {} : { googleApiKey }),
    ...(amapApiKey === undefined ? {} : { amapApiKey }),
    ...(environment["ANITABI_TRANSITOUS_ENABLED"] === "0" ? {} : {
      transitous: { userAgent: DEFAULT_TRANSITOUS_USER_AGENT, dailyLimit: OWN_SERVER_TRANSITOUS_DAILY_LIMIT },
    }),
    databasePath: environment["ANITABI_DATABASE_PATH"] ?? "/data/anitabi.sqlite",
    host: environment["ANITABI_HOST"] ?? "0.0.0.0",
    port: port(environment["ANITABI_PORT"] ?? "8787"),
  };
}

function readKey(directory: string, name: string): string | undefined {
  const key = readOptional(join(directory, name))?.trim();
  if (key === undefined || key.length === 0) return undefined;
  if (!/^[\x21-\x7e]{16,256}$/.test(key)) throw new Error(`${name} does not hold one key`);
  return key;
}

function readOptional(path: string): string | undefined {
  let bytes: Buffer;
  try {
    bytes = readFileSync(path);
  } catch (error) {
    if ((error as NodeJS.ErrnoException).code === "ENOENT") return undefined;
    throw new Error(`${path} cannot be read; its owner must be ANITABI_RUN_AS from .env`, { cause: error });
  }
  if (bytes.byteLength > MAX_SECRET_FILE_BYTES) throw new Error(`${path} is too large`);
  const text = bytes.toString("utf8");
  return text.trim().length === 0 ? undefined : text;
}

function port(value: string): number {
  const parsed = Number(value);
  if (!Number.isSafeInteger(parsed) || parsed < 1 || parsed > 65_535) throw new Error("ANITABI_PORT is not a port");
  return parsed;
}
