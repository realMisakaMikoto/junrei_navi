import { performance } from "node:perf_hooks";
import { setTimeout as delay } from "node:timers/promises";
import { ApiError } from "../errors.js";
import { AsyncSemaphore, SlidingWindowStartLimiter } from "../upstream/http.js";

const MINUTE_MILLIS = 60_000;
const FIRST_BLOCK_PAUSE_MILLIS = 30 * MINUTE_MILLIS;
const LONGEST_BLOCK_PAUSE_MILLIS = 24 * 60 * MINUTE_MILLIS;
const FAULT_PAUSE_MILLIS = 5 * MINUTE_MILLIS;
const FAULTS_BEFORE_PAUSE = 3;
const MAX_CONCURRENCY = 3;
const MAX_QUEUE = 16;
/** With less than this left after waiting in line, a request would only fail for want of time. */
const MIN_REQUEST_MILLIS = 1_000;
/** A request that had less time than this and failed says nothing about the source. */
const FAIR_REQUEST_MILLIS = 2_000;
const DEFAULT_LIMITS: SourceLimits = { startsPerSecond: 2, daily: 2_000, deviceDaily: 300 };

/**
 * Why a web page's own interface could not be used:
 * - `blocked`: it asked for a check, sent us elsewhere or refused us. That is an answer, so it is
 *   left alone for a while. Nothing here solves a check or tries to look like somebody else.
 * - `changed`: it answered in a shape this code does not know.
 * - `failed`: it did not answer in time, or said that it is broken.
 */
export type SourceFaultKind = "blocked" | "changed" | "failed";

export class SourceFault extends Error {
  constructor(readonly kind: SourceFaultKind, options?: ErrorOptions) {
    super(`The web source is unusable: ${kind}`, options);
    this.name = "SourceFault";
  }
}

export type SourceLimits = Readonly<{
  startsPerSecond: number;
  /** Shared by every user, per UTC day; counted in memory, as a courtesy and not as a bill. */
  daily: number;
  deviceDaily: number;
}>;

/** `paused` follows a few failures in a row; being blocked pauses the source by itself. */
export type SourceTrouble = "blocked" | "changed" | "paused";

export type SourceGuardOptions = Readonly<{
  limits?: SourceLimits;
  /** Milliseconds that only move forward, for waits and pauses. */
  clock?: () => number;
  now?: () => Date;
  sleep?: (milliseconds: number) => Promise<void>;
  /** Told what is wrong with the source, and nothing about the request. */
  onTrouble?: (trouble: SourceTrouble) => void;
}>;

export type SourceCall = Readonly<{
  timeoutMillis: number;
  /** The opaque key of the signed-in device, as for the quota of the official interfaces. */
  device?: string;
}>;

/** Keeps the use of one unofficial web interface small, and stops using it as soon as it objects. */
export class SourceGuard {
  private readonly limits: SourceLimits;
  private readonly clock: () => number;
  private readonly now: () => Date;
  private readonly semaphore = new AsyncSemaphore(MAX_CONCURRENCY, MAX_QUEUE);
  private readonly starts: SlidingWindowStartLimiter;
  private pausedUntil = Number.NEGATIVE_INFINITY;
  private nextBlockPauseMillis = FIRST_BLOCK_PAUSE_MILLIS;
  private faults = 0;
  private usageDay = "";
  private usedToday = 0;
  private usedByDevice: ReadonlyMap<string, number> = new Map();
  /** Requests that were let in and wait for one under way to end, or for their start. */
  private waitingForPlace = 0;
  private waitingForStart = 0;

  constructor(private readonly options: SourceGuardOptions = {}) {
    this.limits = options.limits ?? DEFAULT_LIMITS;
    this.clock = options.clock ?? (() => performance.now());
    this.now = options.now ?? (() => new Date());
    this.starts = new SlidingWindowStartLimiter(
      this.limits.startsPerSecond,
      this.clock,
      options.sleep ?? ((milliseconds) => delay(milliseconds)),
    );
  }

  get available(): boolean {
    return this.clock() >= this.pausedUntil;
  }

  /** A caller found a changed/blocked/failed answer after the transport call; count it the same way. */
  noteFault(kind: SourceFaultKind): void {
    this.record(kind);
  }

  /** A caller could use what several requests, run without `isWholeAnswer`, came to. */
  noteAnswer(): void {
    this.recover();
  }

  /**
   * Refuses at once what would only be refused, or be too late, after waiting in line: the caller
   * has another source to ask, and needs the time for it.
   */
  assertRoomFor(call: SourceCall, requests = 1): void {
    if (this.available) this.assertQuota(call.device, requests);
    this.assertStart(call, this.waitingForPlace + this.waitingForStart + requests);
  }

  /** `turn` counts the starts up to and including the last one that is needed. */
  private assertStart(call: SourceCall, turn: number): void {
    if (!this.available) throw new ApiError("UPSTREAM_UNAVAILABLE");
    const wait = this.starts.waitMillisFor(turn);
    const spare = call.timeoutMillis - MIN_REQUEST_MILLIS - wait;
    // A wait that leaves exactly the least time is too long in practice, as no timer is that exact.
    if (spare < 0 || (wait > 0 && spare === 0)) throw new ApiError("UPSTREAM_UNAVAILABLE");
  }

  /**
   * Runs one request, which gets the time that is left of `timeoutMillis`. Every way in which the
   * source lets us down comes out as `UPSTREAM_UNAVAILABLE`; an `ApiError` of the request itself,
   * such as `NO_ROUTE`, is an answer and passes through. Without `isWholeAnswer` a success says
   * nothing yet about the source, and the caller reports with `noteAnswer` or `noteFault`.
   */
  async run<T>(
    call: SourceCall,
    request: (timeoutMillis: number) => Promise<T>,
    { isWholeAnswer = true }: Readonly<{ isWholeAnswer?: boolean }> = {},
  ): Promise<T> {
    this.assertRoomFor(call);
    const deadline = this.clock() + call.timeoutMillis;
    const release = await this.freePlace(call.timeoutMillis);
    try {
      // The wait for a place may have used up the time, and then the start is left to somebody else.
      // Those still waiting for a place come later, so only those ahead count.
      this.assertStart({ ...call, timeoutMillis: deadline - this.clock() }, this.waitingForStart + 1);
      await this.nextStart();
      const left = Math.floor(deadline - this.clock());
      // It may have been paused by another request while this one waited.
      if (left < MIN_REQUEST_MILLIS || !this.available) throw new ApiError("UPSTREAM_UNAVAILABLE");
      this.count(call.device);
      return await this.watch(left, request, isWholeAnswer);
    } finally {
      release();
    }
  }

  private async freePlace(timeoutMillis: number): Promise<() => void> {
    this.waitingForPlace += 1;
    try {
      return await this.semaphore.acquire(timeoutMillis);
    } finally {
      this.waitingForPlace -= 1;
    }
  }

  private async nextStart(): Promise<void> {
    this.waitingForStart += 1;
    try {
      await this.starts.acquire();
    } finally {
      this.waitingForStart -= 1;
    }
  }

  private async watch<T>(
    timeoutMillis: number,
    request: (timeoutMillis: number) => Promise<T>,
    isWholeAnswer: boolean,
  ): Promise<T> {
    try {
      const answer = await request(timeoutMillis);
      if (isWholeAnswer) this.recover();
      return answer;
    } catch (error) {
      if (error instanceof ApiError) {
        if (error.code === "NO_ROUTE") this.recover();
        throw error;
      }
      const kind = error instanceof SourceFault ? error.kind : "failed";
      if (kind !== "failed" || timeoutMillis >= FAIR_REQUEST_MILLIS) this.record(kind);
      throw new ApiError("UPSTREAM_UNAVAILABLE", { cause: error });
    }
  }

  private recover(): void {
    // An answer that was already under way when another request was blocked does not end the pause.
    if (!this.available) return;
    this.faults = 0;
    this.nextBlockPauseMillis = FIRST_BLOCK_PAUSE_MILLIS;
  }

  private record(kind: SourceFaultKind): void {
    if (kind === "blocked") {
      // Requests that were already under way when the first was blocked do not lengthen the pause.
      if (!this.available) return;
      this.pausedUntil = this.clock() + this.nextBlockPauseMillis;
      this.nextBlockPauseMillis = Math.min(this.nextBlockPauseMillis * 2, LONGEST_BLOCK_PAUSE_MILLIS);
      this.options.onTrouble?.("blocked");
      return;
    }
    this.faults += 1;
    if (kind === "changed") this.options.onTrouble?.("changed");
    if (this.faults < FAULTS_BEFORE_PAUSE) return;
    this.faults = 0;
    this.pausedUntil = Math.max(this.pausedUntil, this.clock() + FAULT_PAUSE_MILLIS);
    this.options.onTrouble?.("paused");
  }

  private count(device: string | undefined): void {
    this.assertQuota(device, 1);
    this.usedToday += 1;
    if (device !== undefined) {
      this.usedByDevice = new Map([...this.usedByDevice, [device, (this.usedByDevice.get(device) ?? 0) + 1]]);
    }
  }

  private assertQuota(device: string | undefined, requests: number): void {
    this.beginDay();
    const usedByDevice = device === undefined ? 0 : this.usedByDevice.get(device) ?? 0;
    if (this.usedToday + requests > this.limits.daily || usedByDevice + requests > this.limits.deviceDaily) {
      throw new ApiError("QUOTA_EXHAUSTED");
    }
  }

  private beginDay(): void {
    const day = this.now().toISOString().slice(0, 10);
    if (day === this.usageDay) return;
    this.usageDay = day;
    this.usedToday = 0;
    this.usedByDevice = new Map();
  }
}
