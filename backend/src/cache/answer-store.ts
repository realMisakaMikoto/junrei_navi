import Database from "better-sqlite3";

export const ANSWER_CACHE_TABLE = "google_answer_cache";

/** The cache's own file beside the ledger. Backups copy only the ledger, so route answers never reach one. */
export const ANSWER_CACHE_FILE = "google-answer-cache.sqlite";

const CACHED_KINDS = ["route", "matrix"] as const;
export type CachedAnswerKind = (typeof CACHED_KINDS)[number];

export type CachedAnswer = Readonly<{
  /** A keyed digest of the request; the places themselves are never stored as a key. */
  key: string;
  kind: CachedAnswerKind;
  value: string;
}>;

export interface AnswerStore {
  /** The values of the keys that are stored and not yet expired. */
  read(keys: readonly string[], nowMillis: number): ReadonlyMap<string, string>;
  /** Stores or renews the answers, each for the store's whole lifetime from `nowMillis`. */
  write(answers: readonly CachedAnswer[], nowMillis: number): void;
}

export type AnswerStoreOptions = Readonly<{
  ttlMillis: number;
  /** Past this many rows of a kind, the ones closest to expiry go first. */
  maxRows?: Readonly<Record<CachedAnswerKind, number>>;
}>;

// A stored route is a few kilobytes and a matrix element a few dozen bytes: both stay under ~100 MB.
const DEFAULT_MAX_ROWS: Readonly<Record<CachedAnswerKind, number>> = { route: 20_000, matrix: 500_000 };
const KEY_PATTERN = /^[0-9a-f]{64}$/;

type ValueRow = { value: string };
type CountRow = { count: number };

/**
 * Google answers shared by every user of the official server, in a SQLite file of their own so that
 * the ledger's backups, integrity check and health never depend on them. Losing a write costs a
 * second request, never a wrong answer.
 */
export class SqliteAnswerStore implements AnswerStore {
  private readonly ttlMillis: number;
  private readonly maxRows: Readonly<Record<CachedAnswerKind, number>>;
  private readonly readStatement: Database.Statement;
  private readonly writeTransaction: (answers: readonly CachedAnswer[], expiresAt: number) => void;
  private readonly deleteExpired: Database.Statement;
  private readonly countRows: Database.Statement;
  private readonly deleteOldest: Database.Statement;

  constructor(private readonly database: Database.Database, options: AnswerStoreOptions) {
    this.ttlMillis = requirePositive(options.ttlMillis);
    this.maxRows = options.maxRows ?? DEFAULT_MAX_ROWS;
    requirePositive(this.maxRows.route);
    requirePositive(this.maxRows.matrix);
    database.pragma("journal_mode = WAL");
    // Answers can always be asked for again, so a commit need not wait for the disk.
    database.pragma("synchronous = NORMAL");
    database.pragma("busy_timeout = 5000");
    // A removed answer is overwritten, not left behind in a free page.
    database.pragma("secure_delete = ON");
    database.exec(`
      CREATE TABLE IF NOT EXISTS ${ANSWER_CACHE_TABLE} (
        key TEXT PRIMARY KEY,
        kind TEXT NOT NULL CHECK (kind IN ('route', 'matrix')),
        value TEXT NOT NULL,
        expires_at INTEGER NOT NULL
      ) STRICT;
      CREATE INDEX IF NOT EXISTS ${ANSWER_CACHE_TABLE}_by_expiry
        ON ${ANSWER_CACHE_TABLE}(kind, expires_at);
    `);
    this.readStatement = database.prepare(
      `SELECT value FROM ${ANSWER_CACHE_TABLE} WHERE key = ? AND expires_at > ?`,
    );
    const upsert = database.prepare(`
      INSERT INTO ${ANSWER_CACHE_TABLE}(key, kind, value, expires_at) VALUES (?, ?, ?, ?)
      ON CONFLICT(key) DO UPDATE SET kind = excluded.kind, value = excluded.value, expires_at = excluded.expires_at
    `);
    this.writeTransaction = database.transaction((answers: readonly CachedAnswer[], expiresAt: number) => {
      for (const answer of answers) upsert.run(answer.key, answer.kind, answer.value, expiresAt);
    });
    // Each of these goes through the (kind, expires_at) index rather than reading every answer.
    this.deleteExpired = database.prepare(`DELETE FROM ${ANSWER_CACHE_TABLE} WHERE kind = ? AND expires_at <= ?`);
    this.countRows = database.prepare(`SELECT count(*) AS count FROM ${ANSWER_CACHE_TABLE} WHERE kind = ?`);
    this.deleteOldest = database.prepare(`
      DELETE FROM ${ANSWER_CACHE_TABLE} WHERE key IN (
        SELECT key FROM ${ANSWER_CACHE_TABLE} WHERE kind = ? ORDER BY expires_at LIMIT ?
      )
    `);
  }

  static open(path: string, options: AnswerStoreOptions): SqliteAnswerStore {
    const database = new Database(path);
    try {
      return new SqliteAnswerStore(database, options);
    } catch (error) {
      database.close();
      throw error;
    }
  }

  read(keys: readonly string[], nowMillis: number): ReadonlyMap<string, string> {
    const values = new Map<string, string>();
    for (const key of new Set(keys)) {
      requireKey(key);
      const row = this.readStatement.get(key, nowMillis) as ValueRow | undefined;
      if (row !== undefined) values.set(key, row.value);
    }
    return values;
  }

  write(answers: readonly CachedAnswer[], nowMillis: number): void {
    if (answers.length === 0) return;
    for (const answer of answers) requireKey(answer.key);
    this.writeTransaction(answers, nowMillis + this.ttlMillis);
  }

  /** Removes expired answers, then the ones closest to expiry past each kind's limit. */
  prune(nowMillis: number): void {
    for (const kind of CACHED_KINDS) {
      this.deleteExpired.run(kind, nowMillis);
      const { count } = this.countRows.get(kind) as CountRow;
      const surplus = count - this.maxRows[kind];
      if (surplus > 0) this.deleteOldest.run(kind, surplus);
    }
  }

  close(): void {
    this.database.close();
  }
}

function requireKey(key: string): void {
  if (!KEY_PATTERN.test(key)) throw new Error("A cache key must be a SHA-256 digest");
}

function requirePositive(value: number): number {
  if (!Number.isSafeInteger(value) || value <= 0) throw new Error("Cache limits must be positive integers");
  return value;
}
