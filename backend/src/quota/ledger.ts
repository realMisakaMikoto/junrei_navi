import Database from "better-sqlite3";
import { ApiError } from "../errors.js";

export const QUOTA_BUCKETS = ["matrix", "route", "navigation"] as const;
export type QuotaBucket = (typeof QUOTA_BUCKETS)[number];

export type QuotaLimit = Readonly<{
  /** Shared by every user, per UTC month. */
  monthly: number;
  /** For each signed-in device, per UTC day. */
  deviceDaily: number;
}>;
export type QuotaLimits = Readonly<Record<QuotaBucket, QuotaLimit>>;

/**
 * Defaults, also for a user's own server. The months stay below Google's free 10,000 calls or
 * elements, and a device's day is far above what planning and navigating a long trip asks for.
 */
export const QUOTA_LIMITS: QuotaLimits = {
  matrix: { monthly: 9_000, deviceDaily: 2_000 },
  route: { monthly: 9_000, deviceDaily: 500 },
  navigation: { monthly: 900, deviceDaily: 100 },
};

export type QuotaReservation = Readonly<{
  bucket: QuotaBucket;
  units: number;
  /** The opaque key of the device that asked (an HMAC of its uid); without one only the month counts. */
  device?: string;
  now?: Date;
}>;

export type QuotaReservationResult = Readonly<{
  monthlyUsed: number;
  monthlyRemaining: number;
}>;

export type LedgerHealth = Readonly<{
  healthy: boolean;
  billingEnabled: boolean;
}>;

export interface QuotaLedger {
  reserve(reservation: QuotaReservation): QuotaReservationResult;
  health(): LedgerHealth;
  close(): void;
}

export const AMAP_UPSTREAM_BUCKETS = ["conversion", "geocode", "distance", "route"] as const;
export type AmapUpstreamBucket = (typeof AMAP_UPSTREAM_BUCKETS)[number];

export type UpstreamLimit = Readonly<{ daily: number; monthly: number }>;
export type AmapUpstreamLimits = Readonly<Record<AmapUpstreamBucket, UpstreamLimit>>;
export type UpstreamReservation = Readonly<{ bucket: AmapUpstreamBucket; units: number }>;

export interface UpstreamUsageLedger {
  reserveAmap(reservations: readonly UpstreamReservation[], now?: Date): void;
  amapHealth(): Readonly<{ healthy: boolean; configured: boolean; billingEnabled: boolean }>;
}

type UsageRow = { used: unknown };
type MetadataRow = { value: string };

// Device rows are told apart from the inert per-UID rows of old ledgers, which are never touched.
const DEVICE_SUBJECT_PREFIX = "d1:";
const DEVICE_KEY_PATTERN = /^[0-9a-f]{64}$/;

export class SqliteQuotaLedger implements QuotaLedger {
  private healthy = true;
  private lastDevicePruneDay = "";
  private readonly reserveTransaction: (
    reservation: QuotaReservation & Readonly<{ now: Date }>,
  ) => QuotaReservationResult;
  private readonly reserveAmapTransaction: (
    reservations: readonly UpstreamReservation[],
    now: Date,
  ) => void;

  constructor(
    private readonly database: Database.Database,
    private readonly amapLimits?: AmapUpstreamLimits,
    private readonly limits: QuotaLimits = QUOTA_LIMITS,
  ) {
    try {
      database.pragma("journal_mode = WAL");
      database.pragma("synchronous = FULL");
      database.pragma("busy_timeout = 5000");
      database.exec(`
        CREATE TABLE IF NOT EXISTS quota_usage (
          -- The uid dimension holds each device's daily usage under an HMAC of its uid
          -- ('d1:' subjects). Rows of older ledgers with other subjects stay inert.
          dimension TEXT NOT NULL CHECK (dimension IN ('global', 'uid')),
          bucket TEXT NOT NULL CHECK (bucket IN ('matrix', 'route', 'navigation')),
          subject TEXT NOT NULL,
          period TEXT NOT NULL,
          used INTEGER NOT NULL CHECK (used >= 0),
          PRIMARY KEY (dimension, bucket, subject, period)
        ) STRICT;

        CREATE TABLE IF NOT EXISTS quota_metadata (
          key TEXT PRIMARY KEY,
          value TEXT NOT NULL
        ) STRICT;

        INSERT OR IGNORE INTO quota_metadata(key, value)
        VALUES ('billing_enabled', '1');

        CREATE TABLE IF NOT EXISTS upstream_usage (
          provider TEXT NOT NULL CHECK (provider IN ('amap')),
          bucket TEXT NOT NULL CHECK (bucket IN ('conversion', 'geocode', 'distance', 'route')),
          period_kind TEXT NOT NULL CHECK (period_kind IN ('day', 'month')),
          period TEXT NOT NULL,
          used INTEGER NOT NULL CHECK (used >= 0),
          PRIMARY KEY (provider, bucket, period_kind, period)
        ) STRICT;
      `);
      if (amapLimits !== undefined) validateAmapLimits(amapLimits);
      validateQuotaLimits(limits);
      const integrityRows = database.pragma("integrity_check") as Array<Record<string, string>>;
      const integrityValues = integrityRows.flatMap((row) => Object.values(row));
      if (integrityValues.length !== 1 || integrityValues[0] !== "ok") {
        throw new Error("SQLite integrity check failed");
      }
    } catch (error) {
      this.healthy = false;
      try {
        database.close();
      } catch {}
      throw new ApiError("BACKEND_UNAVAILABLE", { cause: error });
    }

    this.reserveTransaction = database.transaction(
      (reservation: QuotaReservation & Readonly<{ now: Date }>): QuotaReservationResult => {
        if (!this.billingEnabled()) throw new ApiError("BACKEND_UNAVAILABLE");

        const limits = this.limits[reservation.bucket];
        const month = reservation.now.toISOString().slice(0, 7);
        const day = reservation.now.toISOString().slice(0, 10);
        const monthlyUsed = this.readGlobalUsage(reservation.bucket, month);

        if (monthlyUsed + reservation.units > limits.monthly) {
          throw new ApiError("QUOTA_EXHAUSTED");
        }
        const subject = reservation.device === undefined
          ? undefined
          : `${DEVICE_SUBJECT_PREFIX}${reservation.device}`;
        if (
          subject !== undefined &&
          this.readDeviceUsage(reservation.bucket, subject, day) + reservation.units > limits.deviceDaily
        ) {
          throw new ApiError("QUOTA_EXHAUSTED");
        }

        this.addGlobalUsage(reservation.bucket, month, reservation.units);
        if (subject !== undefined) {
          this.addDeviceUsage(reservation.bucket, subject, day, reservation.units);
          this.pruneDeviceUsage(day);
        }

        const nextMonthly = monthlyUsed + reservation.units;
        return {
          monthlyUsed: nextMonthly,
          monthlyRemaining: limits.monthly - nextMonthly,
        };
      },
    ).immediate;

    this.reserveAmapTransaction = database.transaction(
      (reservations: readonly UpstreamReservation[], now: Date): void => {
        if (!this.billingEnabled()) throw new ApiError("BACKEND_UNAVAILABLE");
        if (this.amapLimits === undefined) throw new ApiError("BACKEND_UNAVAILABLE");
        const aggregated = aggregateUpstreamReservations(reservations);
        const day = now.toISOString().slice(0, 10);
        const month = now.toISOString().slice(0, 7);

        for (const reservation of aggregated) {
          const limits = this.amapLimits[reservation.bucket];
          const dailyUsed = this.readAmapUsage(reservation.bucket, "day", day);
          const monthlyUsed = this.readAmapUsage(reservation.bucket, "month", month);
          if (
            dailyUsed + reservation.units > limits.daily ||
            monthlyUsed + reservation.units > limits.monthly
          ) {
            throw new ApiError("QUOTA_EXHAUSTED");
          }
        }
        for (const reservation of aggregated) {
          this.addAmapUsage(reservation.bucket, "day", day, reservation.units);
          this.addAmapUsage(reservation.bucket, "month", month, reservation.units);
        }
      },
    ).immediate;
  }

  static open(
    path: string,
    amapLimits?: AmapUpstreamLimits,
    limits?: QuotaLimits,
  ): QuotaLedger & UpstreamUsageLedger {
    try {
      return new SqliteQuotaLedger(new Database(path), amapLimits, limits);
    } catch {
      return new UnavailableQuotaLedger();
    }
  }

  reserve(reservation: QuotaReservation): QuotaReservationResult {
    if (!this.healthy) throw new ApiError("BACKEND_UNAVAILABLE");
    if (!Number.isSafeInteger(reservation.units) || reservation.units <= 0) {
      throw new ApiError("INVALID_ARGUMENT");
    }
    if (reservation.device !== undefined && !DEVICE_KEY_PATTERN.test(reservation.device)) {
      throw new ApiError("INVALID_ARGUMENT");
    }

    try {
      return this.reserveTransaction({
        ...reservation,
        now: reservation.now ?? new Date(),
      });
    } catch (error) {
      if (error instanceof ApiError) throw error;
      this.healthy = false;
      throw new ApiError("BACKEND_UNAVAILABLE", { cause: error });
    }
  }

  health(): LedgerHealth {
    if (!this.healthy) return { healthy: false, billingEnabled: false };
    try {
      this.database.prepare("SELECT 1").get();
      return { healthy: true, billingEnabled: this.billingEnabled() };
    } catch {
      this.healthy = false;
      return { healthy: false, billingEnabled: false };
    }
  }

  reserveAmap(reservations: readonly UpstreamReservation[], now = new Date()): void {
    if (!this.healthy) throw new ApiError("BACKEND_UNAVAILABLE");
    try {
      this.reserveAmapTransaction(reservations, now);
    } catch (error) {
      if (error instanceof ApiError) throw error;
      this.healthy = false;
      throw new ApiError("BACKEND_UNAVAILABLE", { cause: error });
    }
  }

  amapHealth(): Readonly<{ healthy: boolean; configured: boolean; billingEnabled: boolean }> {
    const health = this.health();
    return {
      healthy: health.healthy,
      configured: this.amapLimits !== undefined,
      billingEnabled: health.billingEnabled,
    };
  }

  setBillingEnabled(enabled: boolean): void {
    if (!this.healthy) throw new ApiError("BACKEND_UNAVAILABLE");
    try {
      this.database
        .prepare("UPDATE quota_metadata SET value = ? WHERE key = 'billing_enabled'")
        .run(enabled ? "1" : "0");
    } catch (error) {
      this.healthy = false;
      throw new ApiError("BACKEND_UNAVAILABLE", { cause: error });
    }
  }

  close(): void {
    this.database.close();
  }

  private billingEnabled(): boolean {
    const row = this.database
      .prepare("SELECT value FROM quota_metadata WHERE key = 'billing_enabled'")
      .get() as MetadataRow | undefined;
    return row?.value === "1";
  }

  private readGlobalUsage(bucket: QuotaBucket, period: string): number {
    const row = this.database
      .prepare(
        "SELECT used FROM quota_usage WHERE dimension = 'global' AND bucket = ? AND subject = '*' AND period = ?",
      )
      .get(bucket, period) as UsageRow | undefined;
    return requireSafeStoredUsage(row?.used);
  }

  private addGlobalUsage(bucket: QuotaBucket, period: string, units: number): void {
    this.database
      .prepare(`
        INSERT INTO quota_usage(dimension, bucket, subject, period, used)
        VALUES ('global', ?, '*', ?, ?)
        ON CONFLICT(dimension, bucket, subject, period)
        DO UPDATE SET used = used + excluded.used
      `)
      .run(bucket, period, units);
  }

  private readDeviceUsage(bucket: QuotaBucket, subject: string, day: string): number {
    const row = this.database
      .prepare(
        "SELECT used FROM quota_usage WHERE dimension = 'uid' AND bucket = ? AND subject = ? AND period = ?",
      )
      .get(bucket, subject, day) as UsageRow | undefined;
    return requireSafeStoredUsage(row?.used);
  }

  private addDeviceUsage(bucket: QuotaBucket, subject: string, day: string, units: number): void {
    this.database
      .prepare(`
        INSERT INTO quota_usage(dimension, bucket, subject, period, used)
        VALUES ('uid', ?, ?, ?, ?)
        ON CONFLICT(dimension, bucket, subject, period)
        DO UPDATE SET used = used + excluded.used
      `)
      .run(bucket, subject, day, units);
  }

  /** Once a UTC day, forgets device days before yesterday; only today's count is ever read. */
  private pruneDeviceUsage(day: string): void {
    if (day === this.lastDevicePruneDay) return;
    const yesterday = new Date(Date.parse(`${day}T00:00:00Z`) - 24 * 60 * 60 * 1_000).toISOString().slice(0, 10);
    this.database
      .prepare("DELETE FROM quota_usage WHERE dimension = 'uid' AND subject LIKE ? AND period < ?")
      .run(`${DEVICE_SUBJECT_PREFIX}%`, yesterday);
    this.lastDevicePruneDay = day;
  }

  private readAmapUsage(
    bucket: AmapUpstreamBucket,
    periodKind: "day" | "month",
    period: string,
  ): number {
    const row = this.database
      .prepare(
        "SELECT used FROM upstream_usage WHERE provider = 'amap' AND bucket = ? AND period_kind = ? AND period = ?",
      )
      .get(bucket, periodKind, period) as UsageRow | undefined;
    return requireSafeStoredUsage(row?.used);
  }

  private addAmapUsage(
    bucket: AmapUpstreamBucket,
    periodKind: "day" | "month",
    period: string,
    units: number,
  ): void {
    this.database
      .prepare(`
        INSERT INTO upstream_usage(provider, bucket, period_kind, period, used)
        VALUES ('amap', ?, ?, ?, ?)
        ON CONFLICT(provider, bucket, period_kind, period)
        DO UPDATE SET used = used + excluded.used
      `)
      .run(bucket, periodKind, period, units);
  }
}

export class UnavailableQuotaLedger implements QuotaLedger, UpstreamUsageLedger {
  reserve(_reservation: QuotaReservation): never {
    throw new ApiError("BACKEND_UNAVAILABLE");
  }

  health(): LedgerHealth {
    return { healthy: false, billingEnabled: false };
  }

  reserveAmap(_reservations: readonly UpstreamReservation[], _now?: Date): never {
    throw new ApiError("BACKEND_UNAVAILABLE");
  }

  amapHealth(): Readonly<{ healthy: boolean; configured: boolean; billingEnabled: boolean }> {
    return { healthy: false, configured: false, billingEnabled: false };
  }

  close(): void {}
}

function validateAmapLimits(limits: AmapUpstreamLimits): void {
  for (const bucket of AMAP_UPSTREAM_BUCKETS) {
    const value = limits[bucket];
    if (
      !Number.isSafeInteger(value.daily) || value.daily <= 0 ||
      !Number.isSafeInteger(value.monthly) || value.monthly <= 0 ||
      value.daily > value.monthly
    ) {
      throw new ApiError("BACKEND_UNAVAILABLE");
    }
  }
}

function validateQuotaLimits(limits: QuotaLimits): void {
  for (const bucket of QUOTA_BUCKETS) {
    const value = limits[bucket];
    if (
      !Number.isSafeInteger(value.monthly) || value.monthly <= 0 ||
      !Number.isSafeInteger(value.deviceDaily) || value.deviceDaily <= 0
    ) {
      throw new ApiError("BACKEND_UNAVAILABLE");
    }
  }
}

function aggregateUpstreamReservations(
  reservations: readonly UpstreamReservation[],
): readonly UpstreamReservation[] {
  if (reservations.length === 0) throw new ApiError("INVALID_ARGUMENT");
  const totals = new Map<AmapUpstreamBucket, number>();
  for (const reservation of reservations) {
    if (!AMAP_UPSTREAM_BUCKETS.includes(reservation.bucket)) throw new ApiError("INVALID_ARGUMENT");
    if (!Number.isSafeInteger(reservation.units) || reservation.units <= 0) {
      throw new ApiError("INVALID_ARGUMENT");
    }
    const total = (totals.get(reservation.bucket) ?? 0) + reservation.units;
    if (!Number.isSafeInteger(total)) throw new ApiError("INVALID_ARGUMENT");
    totals.set(reservation.bucket, total);
  }
  return [...totals].map(([bucket, units]) => ({ bucket, units }));
}

function requireSafeStoredUsage(value: unknown): number {
  if (value === undefined) return 0;
  if (typeof value !== "number" || !Number.isSafeInteger(value) || value < 0) {
    throw new Error("Stored quota usage is outside the safe integer range");
  }
  return value;
}
