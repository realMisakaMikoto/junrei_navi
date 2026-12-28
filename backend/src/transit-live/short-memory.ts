export type ShortMemoryOptions = Readonly<{ ttlMillis: number; maxEntries: number; clock: () => number }>;

type Entry<T> = Readonly<{ value: T; storedAt: number }>;

/** What was looked up lately, only in memory and never more than `maxEntries`. The oldest goes first. */
export class ShortMemory<T> {
  private readonly entries = new Map<string, Entry<T>>();
  private expiry: NodeJS.Timeout | undefined;

  constructor(private readonly options: ShortMemoryOptions) {}

  get(key: string): Readonly<{ value: T; ageMillis: number }> | undefined {
    const entry = this.entries.get(key);
    if (entry === undefined) return undefined;
    const ageMillis = this.options.clock() - entry.storedAt;
    if (ageMillis <= this.options.ttlMillis) return { value: entry.value, ageMillis };
    this.entries.delete(key);
    return undefined;
  }

  set(key: string, value: T): void {
    // Deleting first moves a renewed entry to the end, so the first key is always the oldest.
    this.entries.delete(key);
    this.entries.set(key, { value, storedAt: this.options.clock() });
    this.scheduleExpiry();
    if (this.entries.size <= this.options.maxEntries) return;
    const oldest = this.entries.keys().next().value;
    if (oldest !== undefined) this.entries.delete(oldest);
  }

  delete(key: string): void {
    this.entries.delete(key);
  }

  /** Discard expired stops and predictions even when no other request arrives. */
  private scheduleExpiry(): void {
    const oldest = this.entries.values().next().value;
    if (this.expiry || !oldest) return;
    const { clock, ttlMillis } = this.options;
    this.expiry = setTimeout(() => {
      this.expiry = undefined;
      const now = clock();
      for (const [key, entry] of this.entries) {
        if (now - entry.storedAt <= ttlMillis) break;
        this.entries.delete(key);
      }
      this.scheduleExpiry();
    }, Math.max(1, oldest.storedAt + ttlMillis - clock() + 1));
    this.expiry.unref();
  }
}

/** Lets those who ask for the same thing at the same time wait for one answer. */
export class SharedFlights<T> {
  private readonly flights = new Map<string, Promise<T>>();

  run(key: string, ask: () => Promise<T>): Promise<T> {
    const underWay = this.flights.get(key);
    if (underWay !== undefined) return underWay;
    const flight = ask().finally(() => this.flights.delete(key));
    this.flights.set(key, flight);
    return flight;
  }
}
