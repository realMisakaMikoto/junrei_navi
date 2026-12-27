import { ApiError } from "../errors.js";

const RATE_WINDOW_MILLIS = 1_000;

/** Reads a JSON body without ever buffering more than `maxBytes`. */
export async function readBoundedJson(response: Response, maxBytes: number): Promise<unknown> {
  const text = await readBoundedText(response, maxBytes);
  try {
    return JSON.parse(text) as unknown;
  } catch {
    throw new ApiError("UPSTREAM_UNAVAILABLE");
  }
}

/** Reads a UTF-8 body without ever buffering more than `maxBytes`. */
export async function readBoundedText(response: Response, maxBytes: number): Promise<string> {
  const contentLength = response.headers.get("content-length");
  if (contentLength !== null) {
    if (!/^\d+$/.test(contentLength) || Number(contentLength) > maxBytes) {
      await cancelBody(response);
      throw new ApiError("UPSTREAM_UNAVAILABLE");
    }
  }
  if (response.body === null) throw new ApiError("UPSTREAM_UNAVAILABLE");
  const reader = response.body.getReader();
  const chunks: Uint8Array[] = [];
  let totalBytes = 0;
  try {
    while (true) {
      const result = await reader.read();
      if (result.done) break;
      totalBytes += result.value.byteLength;
      if (totalBytes > maxBytes) {
        await reader.cancel();
        throw new ApiError("UPSTREAM_UNAVAILABLE");
      }
      chunks.push(result.value);
    }
    const bytes = new Uint8Array(totalBytes);
    let offset = 0;
    for (const chunk of chunks) {
      bytes.set(chunk, offset);
      offset += chunk.byteLength;
    }
    return new TextDecoder("utf-8", { fatal: true }).decode(bytes);
  } catch (error) {
    if (error instanceof ApiError) throw error;
    throw new ApiError("UPSTREAM_UNAVAILABLE");
  } finally {
    reader.releaseLock();
  }
}

export async function cancelBody(response: Response): Promise<void> {
  try {
    await response.body?.cancel();
  } catch {
    // The body is intentionally ignored for safe upstream error mapping.
  }
}

type SemaphoreWaiter = Readonly<{
  resolve: (release: () => void) => void;
  timeout: ReturnType<typeof setTimeout>;
}>;

/** Bounds concurrent upstream calls and rejects instead of queueing without limit. */
export class AsyncSemaphore {
  private active = 0;
  private readonly waiters: SemaphoreWaiter[] = [];

  constructor(
    private readonly limit: number,
    private readonly maxWaiters: number,
  ) {}

  acquire(timeoutMillis: number): Promise<() => void> {
    if (this.active < this.limit) {
      this.active += 1;
      return Promise.resolve(this.releaseFunction());
    }
    if (this.waiters.length >= this.maxWaiters) {
      return Promise.reject(new ApiError("UPSTREAM_UNAVAILABLE"));
    }
    return new Promise((resolve, reject) => {
      let waiter: SemaphoreWaiter | undefined;
      const timeout = setTimeout(() => {
        if (waiter === undefined) return;
        const index = this.waiters.indexOf(waiter);
        if (index < 0) return;
        this.waiters.splice(index, 1);
        reject(new ApiError("UPSTREAM_UNAVAILABLE"));
      }, timeoutMillis);
      waiter = { resolve, timeout };
      this.waiters.push(waiter);
    });
  }

  private releaseFunction(): () => void {
    let released = false;
    return () => {
      if (released) return;
      released = true;
      const waiter = this.waiters.shift();
      if (waiter === undefined) {
        this.active -= 1;
        return;
      }
      clearTimeout(waiter.timeout);
      waiter.resolve(this.releaseFunction());
    };
  }
}

/** Spaces request starts so that at most `maximumStarts` begin in any one-second window. */
export class SlidingWindowStartLimiter {
  private readonly starts: number[] = [];
  private tail: Promise<void> = Promise.resolve();

  constructor(
    private readonly maximumStarts: number,
    private readonly clock: () => number,
    private readonly sleep: (milliseconds: number) => Promise<void>,
  ) {}

  acquire(): Promise<void> {
    const next = this.tail.then(() => this.waitForSlot());
    this.tail = next.catch(() => undefined);
    return next;
  }

  /** How long the last of `count` starts would have to wait if all of them were asked for now. */
  waitMillisFor(count: number): number {
    const now = this.clock();
    const planned = this.starts.filter((start) => now - start < RATE_WINDOW_MILLIS);
    for (let index = 0; index < count; index += 1) {
      const blocking = planned[planned.length - this.maximumStarts];
      planned.push(blocking === undefined ? now : Math.max(now, blocking + RATE_WINDOW_MILLIS));
    }
    return Math.max(0, (planned.at(-1) ?? now) - now);
  }

  private async waitForSlot(): Promise<void> {
    while (true) {
      const now = this.clock();
      if (!Number.isFinite(now)) throw new ApiError("BACKEND_UNAVAILABLE");
      while (this.starts.length > 0 && now - (this.starts[0] ?? now) >= RATE_WINDOW_MILLIS) {
        this.starts.shift();
      }
      if (this.starts.length < this.maximumStarts) {
        this.starts.push(now);
        return;
      }
      const oldest = this.starts[0];
      if (oldest === undefined) throw new ApiError("BACKEND_UNAVAILABLE");
      const waitMillis = Math.max(1, Math.ceil(oldest + RATE_WINDOW_MILLIS - now));
      await this.sleep(waitMillis);
    }
  }
}

/** Maps in order with at most `concurrency` calls under way; the first failure rejects the whole map. */
export async function mapWithConcurrency<T, R>(
  values: readonly T[],
  concurrency: number,
  mapper: (value: T, index: number) => Promise<R>,
): Promise<R[]> {
  const results: Array<R | undefined> = new Array(values.length);
  let nextIndex = 0;
  const worker = async (): Promise<void> => {
    while (true) {
      const index = nextIndex;
      nextIndex += 1;
      if (index >= values.length) return;
      const value = values[index];
      if (value === undefined) throw new ApiError("BACKEND_UNAVAILABLE");
      results[index] = await mapper(value, index);
    }
  };
  await Promise.all(Array.from({ length: Math.min(concurrency, values.length) }, () => worker()));
  return results.map((result) => {
    if (result === undefined) throw new ApiError("BACKEND_UNAVAILABLE");
    return result;
  });
}
