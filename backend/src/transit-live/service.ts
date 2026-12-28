import { performance } from "node:perf_hooks";
import type { Coordinate, TransitLiveRequest, TransitLiveResponse } from "../contract.js";
import { ApiError } from "../errors.js";
import type { RegionClassifier } from "../region/classifier.js";
import type { SourceCall } from "../web/source-guard.js";
import { CHELAILE_H5_TIMEOUT_MILLIS } from "./h5-client.js";
import { goesTo, lineNameWithoutSuffix, linesNamed, plainName, stopsOfRide } from "./matching.js";
import { SharedFlights, ShortMemory } from "./short-memory.js";
import type {
  LiveLine,
  LiveLineDetail,
  LiveLineSource,
  TransitLiveCaller,
  TransitLiveProvider,
} from "./types.js";

const SECOND_MILLIS = 1_000;
const MINUTE_MILLIS = 60 * SECOND_MILLIS;
const HOUR_MILLIS = 60 * MINUTE_MILLIS;
/** Within this time everybody at one stop gets the same answer. */
const FRESH_MILLIS = 10 * SECOND_MILLIS;
/** An older answer still helps while the source cannot be asked. */
const USABLE_MILLIS = 45 * SECOND_MILLIS;
/** A name with more lines than this is no clear one, and asking for them all would take too long. */
const MAX_CANDIDATES = 6;
const NOTHING_KNOWN: TransitLiveResponse = { provider: "CHELAILE" };

const MEMORY = {
  cities: { ttlMillis: 24 * HOUR_MILLIS, maxEntries: 2_000 },
  searches: { ttlMillis: HOUR_MILLIS, maxEntries: 1_000 },
  rides: { ttlMillis: 6 * HOUR_MILLIS, maxEntries: 1_000 },
  /** A ride that was not found is not looked for at every poll, or it would use up the day's requests. */
  misses: { ttlMillis: 10 * MINUTE_MILLIS, maxEntries: 1_000 },
  details: { ttlMillis: USABLE_MILLIS, maxEntries: 200 },
} as const;

/** Where a ride begins at the source: a direction of a line and the number of the stop on it. */
type FoundRide = Readonly<{ cityId: string; lineId: string; direction: string; order: number }>;
type Observation = Readonly<{ detail: LiveLineDetail; observedAt: string }>;
type AgedObservation = Observation & Readonly<{ ageMillis: number }>;
type Candidate = Readonly<{ line: LiveLine; order: number; hasDirection: boolean }>;

export type TransitLiveServiceOptions = Readonly<{
  source: LiveLineSource;
  regions?: Pick<RegionClassifier, "classify">;
  freshMillis?: number;
  usableMillis?: number;
  /** Milliseconds that only move forward. */
  clock?: () => number;
  now?: () => Date;
}>;

/**
 * Finds a planned bus ride at 车来了 and says when the next buses reach its first stop. It never
 * guesses: a ride that is not found, or that could be two, gets an answer without a time.
 */
export class TransitLiveService implements TransitLiveProvider {
  private readonly now: () => Date;
  private readonly cities: ShortMemory<string | undefined>;
  private readonly searches: ShortMemory<readonly LiveLine[]>;
  private readonly rides: ShortMemory<FoundRide>;
  private readonly misses: ShortMemory<true>;
  private readonly details: ShortMemory<Observation>;
  private readonly cityFlights = new SharedFlights<string | undefined>();
  private readonly searchFlights = new SharedFlights<readonly LiveLine[]>();
  private readonly rideFlights = new SharedFlights<FoundRide | undefined>();
  private readonly detailFlights = new SharedFlights<Observation | undefined>();

  constructor(private readonly options: TransitLiveServiceOptions) {
    const clock = options.clock ?? (() => performance.now());
    this.now = options.now ?? (() => new Date());
    this.cities = new ShortMemory({ ...MEMORY.cities, clock });
    this.searches = new ShortMemory({ ...MEMORY.searches, clock });
    this.rides = new ShortMemory({ ...MEMORY.rides, clock });
    this.misses = new ShortMemory({ ...MEMORY.misses, clock });
    this.details = new ShortMemory({ ...MEMORY.details, ttlMillis: options.usableMillis ?? USABLE_MILLIS, clock });
  }

  async arrival(request: TransitLiveRequest, caller: TransitLiveCaller): Promise<TransitLiveResponse> {
    return (await this.lookup(request, caller)) ?? NOTHING_KNOWN;
  }

  /** The smoke check distinguishes an ambiguous ride from a match with no predictions. */
  async lookup(request: TransitLiveRequest, caller: TransitLiveCaller): Promise<TransitLiveResponse | undefined> {
    const { regions } = this.options;
    if (regions && [request.boarding, request.alighting].some((point) => regions.classify(point) !== "MAINLAND_CHINA")) {
      return undefined;
    }
    const call: SourceCall = { ...caller, timeoutMillis: CHELAILE_H5_TIMEOUT_MILLIS };
    const cityId = await this.cityOf(request.boarding, call);
    if (cityId === undefined) return undefined;
    const key = rideKey(cityId, request);
    const known = this.rides.get(key)?.value;
    if (known !== undefined) {
      const answer = await this.answerFor(known, request, call);
      if (answer !== undefined) return answer;
      // The line has other stops by now, so it is looked for once more.
      this.rides.delete(key);
      this.searches.delete(searchKey(cityId, request.lineName));
      this.details.delete(detailKey({ ...known, order: 0 }));
    }
    const found = await this.rideFlights.run(key, () => this.find(key, cityId, request, call));
    if (found === undefined) return undefined;
    const answer = await this.answerFor(found, request, call);
    if (answer === undefined) this.rides.delete(key);
    return answer;
  }

  private async cityOf(near: Coordinate, call: SourceCall): Promise<string | undefined> {
    const key = `${near.latitude.toFixed(2)},${near.longitude.toFixed(2)}`;
    const known = this.cities.get(key);
    if (known !== undefined) return known.value;
    return this.cityFlights.run(key, async () => {
      const cityId = await this.options.source.city(near, call);
      this.cities.set(key, cityId);
      return cityId;
    });
  }

  private async find(
    key: string,
    cityId: string,
    request: TransitLiveRequest,
    call: SourceCall,
  ): Promise<FoundRide | undefined> {
    if (this.misses.get(key) !== undefined) return undefined;
    const lines = linesNamed(await this.linesCalled(cityId, request.lineName, call), request.lineName);
    const candidates = lines.length > MAX_CANDIDATES ? [] : await this.candidates(cityId, lines, request, call);
    const best = onlyBest(candidates);
    if (best === undefined) {
      this.misses.set(key, true);
      return undefined;
    }
    const ride = { cityId, lineId: best.line.lineId, direction: best.line.direction, order: best.order };
    this.rides.set(key, ride);
    return ride;
  }

  private async linesCalled(cityId: string, lineName: string, call: SourceCall): Promise<readonly LiveLine[]> {
    const key = searchKey(cityId, lineName);
    const known = this.searches.get(key)?.value;
    if (known !== undefined) return known;
    return this.searchFlights.run(key, async () => {
      const shortName = lineNameWithoutSuffix(lineName);
      const lines = await this.options.source.search(cityId, lineName, call);
      const found = lines.length > 0 || shortName === plainName(lineName)
        ? lines
        : await this.options.source.search(cityId, shortName, call);
      this.searches.set(key, found);
      return found;
    });
  }

  /** One after the other: the guard turns away requests that would have to wait in line for long. */
  private async candidates(
    cityId: string,
    lines: readonly LiveLine[],
    request: TransitLiveRequest,
    call: SourceCall,
  ): Promise<readonly Candidate[]> {
    const candidates: Candidate[] = [];
    for (const line of lines) {
      const { lineId, direction } = line;
      const observation = await this.latest({ cityId, lineId, direction, order: 0 }, request.boarding, call);
      const order = observation && stopsOfRide(observation.detail.stations, request)?.departure.order;
      if (observation === undefined || order === undefined) continue;
      candidates.push({ line, order, hasDirection: goesTo(observation.detail, request.direction) });
    }
    return candidates;
  }

  /** Undefined where the line does not have the stops of this ride where they were found. */
  private async answerFor(
    ride: FoundRide,
    request: TransitLiveRequest,
    call: SourceCall,
  ): Promise<TransitLiveResponse | undefined> {
    const observation = await this.latest(ride, request.boarding, call);
    if (observation === undefined) return undefined;
    const stops = stopsOfRide(observation.detail.stations, request);
    return stops?.departure.order === ride.order ? responseOf(observation, ride.order) : undefined;
  }

  private async latest(ride: FoundRide, near: Coordinate, call: SourceCall): Promise<AgedObservation | undefined> {
    const key = detailKey(ride);
    const known = this.details.get(key);
    if (known !== undefined && known.ageMillis < (this.options.freshMillis ?? FRESH_MILLIS)) {
      return { ...known.value, ageMillis: known.ageMillis };
    }
    try {
      const observation = await this.detailFlights.run(key, async () => {
        const { cityId, lineId, direction, order } = ride;
        const detail = await this.options.source.lineDetail({ cityId, lineId, direction, targetOrder: order, near }, call);
        if (!detail) {
          this.details.delete(key);
          return undefined;
        }
        const latest = { detail, observedAt: this.now().toISOString() };
        this.details.set(key, latest);
        // With 0 H5 chooses a nearby platform. Only reuse that prediction for its own stop.
        if (order === 0 && detail.targetOrder !== undefined && detail.targetOrder > 0) {
          this.details.set(detailKey({ ...ride, order: detail.targetOrder }), latest);
        }
        return latest;
      });
      return observation && { ...observation, ageMillis: 0 };
    } catch (error) {
      const usable = error instanceof ApiError && error.code === "UPSTREAM_UNAVAILABLE" ? this.details.get(key) : undefined;
      if (usable === undefined) throw error;
      return { ...usable.value, ageMillis: usable.ageMillis };
    }
  }
}

function searchKey(cityId: string, name: string): string {
  return JSON.stringify([cityId, plainName(name)]);
}

function rideKey(cityId: string, request: TransitLiveRequest): string {
  const { lineName, direction, departureStop, arrivalStop } = request;
  return JSON.stringify([cityId, ...[lineName, direction ?? "", departureStop, arrivalStop].map(plainName)]);
}

/** The predictions are for one stop, so the stop belongs to what an answer is kept under. */
function detailKey({ cityId, lineId, direction, order }: FoundRide): string {
  return JSON.stringify([cityId, lineId, direction, order]);
}

/** Those that go where the ride goes come first; two that are equally good are none. */
function onlyBest(candidates: readonly Candidate[]): Candidate | undefined {
  const inDirection = candidates.filter(({ hasDirection }) => hasDirection);
  const best = inDirection.length > 0 ? inDirection : candidates;
  return best.length === 1 ? best[0] : undefined;
}

function responseOf({ detail, observedAt, ageMillis }: AgedObservation, order: number): TransitLiveResponse {
  const elapsed = Math.floor(ageMillis / SECOND_MILLIS);
  const arrivals = detail.buses
    .flatMap((bus) => {
      const prediction = bus.predictions.find((item) => item.order === order);
      return prediction ? [{ seconds: prediction.seconds, busOrder: bus.order }] : [];
    })
    .sort((first, second) => first.seconds - second.seconds);
  const [first, second] = arrivals;
  if (first === undefined) return NOTHING_KNOWN;
  return {
    ...NOTHING_KNOWN,
    etaSeconds: Math.max(0, first.seconds - elapsed),
    ...(second === undefined ? {} : { nextEtaSeconds: Math.max(0, second.seconds - elapsed) }),
    ...(first.busOrder === undefined ? {} : { stopsAway: Math.max(0, order - first.busOrder) }),
    observedAt,
  };
}
