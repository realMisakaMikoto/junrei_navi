import { createHmac, randomBytes } from "node:crypto";
import { performance } from "node:perf_hooks";
import type { Coordinate } from "../contract.js";
import { formatCoordinatePair } from "./values.js";

const DEFAULT_TTL_MILLIS = 24 * 60 * 60 * 1_000;
const DEFAULT_MAX_ENTRIES = 10_000;
const KEY_BYTES = 32;

export type CityCodeCacheOptions = Readonly<{
  ttlMillis?: number;
  maxEntries?: number;
  clock?: () => number;
}>;

type CityCodeEntry = Readonly<{ cityCode: string; expiresAt: number }>;

/**
 * Remembers which city a coordinate is in, so the next stretch of a trip need not ask AMap again.
 * Only a digest of the coordinate is kept, under a key made at startup that never leaves memory.
 */
export class CityCodeCache {
  private readonly key = randomBytes(KEY_BYTES);
  private readonly entries = new Map<string, CityCodeEntry>();
  private readonly ttlMillis: number;
  private readonly maxEntries: number;
  private readonly clock: () => number;
  private expiry: NodeJS.Timeout | undefined;

  constructor(options: CityCodeCacheOptions = {}) {
    this.ttlMillis = options.ttlMillis ?? DEFAULT_TTL_MILLIS;
    this.maxEntries = options.maxEntries ?? DEFAULT_MAX_ENTRIES;
    this.clock = options.clock ?? (() => performance.now());
  }

  get(coordinate: Coordinate): string | undefined {
    const digest = this.digest(coordinate);
    const entry = this.entries.get(digest);
    if (entry === undefined) return undefined;
    if (this.clock() < entry.expiresAt) return entry.cityCode;
    this.entries.delete(digest);
    return undefined;
  }

  set(coordinate: Coordinate, cityCode: string): void {
    const digest = this.digest(coordinate);
    // Deleting first moves a renewed entry to the end, so the first key is always the oldest.
    this.entries.delete(digest);
    this.entries.set(digest, { cityCode, expiresAt: this.clock() + this.ttlMillis });
    if (this.entries.size > this.maxEntries) {
      const oldest = this.entries.keys().next().value;
      if (oldest !== undefined) this.entries.delete(oldest);
    }
    this.scheduleExpiry();
  }

  /** Entries also go when nobody asks for them again, so none is held longer than promised. */
  private scheduleExpiry(): void {
    const oldest = this.entries.values().next().value;
    if (this.expiry !== undefined || oldest === undefined) return;
    this.expiry = setTimeout(() => {
      this.expiry = undefined;
      this.dropExpired();
      this.scheduleExpiry();
    }, Math.max(1, oldest.expiresAt - this.clock()));
    this.expiry.unref();
  }

  private dropExpired(): void {
    const now = this.clock();
    for (const [digest, entry] of this.entries) {
      if (now < entry.expiresAt) return;
      this.entries.delete(digest);
    }
  }

  private digest(coordinate: Coordinate): string {
    return createHmac("sha256", this.key).update(formatCoordinatePair(coordinate)).digest("base64url");
  }
}
