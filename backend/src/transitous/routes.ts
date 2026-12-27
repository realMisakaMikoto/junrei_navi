import { performance } from "node:perf_hooks";
import { setTimeout as delay } from "node:timers/promises";
import type {
  Coordinate,
  NormalizedRoute,
  NormalizedRouteStep,
  NormalizedTransitDetails,
  RouteRequest,
  TransitTravelMode,
} from "../contract.js";
import { ApiError } from "../errors.js";
import { haversineMeters, pathMeters } from "../geo/distance.js";
import { CLIENT_POLYLINE_PRECISION, decodePolyline, encodePolyline } from "../geo/polyline.js";
import { withLaterDepartures } from "../transit-details.js";
import {
  AsyncSemaphore,
  cancelBody,
  readBoundedJson,
  SlidingWindowStartLimiter,
} from "../upstream/http.js";
import { optionalInstantText, optionalText, transitDetails } from "./ride-details.js";
import { stopsInsteadOfShape } from "./ride-shape.js";

export const TRANSITOUS_PLAN_URL = "https://api.transitous.org/api/v6/plan";
export const TRANSITOUS_ATTRIBUTION = "Transitous · https://transitous.org";

const DEFAULT_TIMEOUT_MILLIS = 12_000;
const DEFAULT_MAX_RESPONSE_BYTES = 4_194_304;
const DEFAULT_REQUEST_STARTS_PER_SECOND = 2;
const DEFAULT_DAILY_LIMIT = 2_000;
const MAX_CONCURRENCY = 2;
const MAX_QUEUE = 16;
/** Transitous walks at most 15 minutes to or from a stop unless asked for more. */
const LONGER_WALK_SECONDS = 2_400;
/** Closer than this, a ride found only by walking further to a stop is no help. */
const LONGER_WALK_MIN_TRIP_METERS = 1_000;
/** Keeps both queries together within the app's 10-second wait in the usual case. */
const LONGER_WALK_TIMEOUT_MILLIS = 5_000;

type TransitRouteRequest = Extract<RouteRequest, { mode: "TRANSIT" }>;

export type TransitousClientOptions = Readonly<{
  userAgent: string;
  dailyLimit?: number;
  fetch?: typeof fetch;
  timeoutMillis?: number;
  maxResponseBytes?: number;
  now?: () => Date;
  requestStartsPerSecond?: number;
}>;

export interface TransitousRoutesProvider {
  route(request: TransitRouteRequest): Promise<NormalizedRoute>;
}

/**
 * Transitous is a free community service. This client identifies itself, spaces
 * request starts, and keeps a process-local daily ceiling as a courtesy limit.
 */
export class TransitousClient implements TransitousRoutesProvider {
  private readonly fetchImplementation: typeof fetch;
  private readonly now: () => Date;
  private readonly semaphore = new AsyncSemaphore(MAX_CONCURRENCY, MAX_QUEUE);
  private readonly startLimiter: SlidingWindowStartLimiter;
  private readonly dailyLimit: number;
  private readonly timeoutMillis: number;
  private usageDay = "";
  private usageCount = 0;

  constructor(private readonly options: TransitousClientOptions) {
    if (!/^[\x20-\x7e]{8,200}$/.test(options.userAgent)) {
      throw new Error("A descriptive Transitous User-Agent is required");
    }
    this.fetchImplementation = options.fetch ?? fetch;
    this.now = options.now ?? (() => new Date());
    this.timeoutMillis = options.timeoutMillis ?? DEFAULT_TIMEOUT_MILLIS;
    this.dailyLimit = options.dailyLimit ?? DEFAULT_DAILY_LIMIT;
    this.startLimiter = new SlidingWindowStartLimiter(
      options.requestStartsPerSecond ?? DEFAULT_REQUEST_STARTS_PER_SECOND,
      () => performance.now(),
      (milliseconds) => delay(milliseconds),
    );
  }

  async route(request: TransitRouteRequest): Promise<NormalizedRoute> {
    const [origin, destination] = request.locations;
    if (origin === undefined || destination === undefined || request.locations.length !== 2) {
      throw new ApiError("INVALID_ARGUMENT");
    }
    const url = planUrl(request, origin, destination, this.now);
    this.reserveDailyUnit();
    const payload = await this.getJson(url, this.timeoutMillis);
    const itinerary =
      chooseItinerary(payload["itineraries"], request) ??
      (await this.longerWalkItinerary(url, request, origin, destination));
    if (itinerary === undefined) throw new ApiError("NO_ROUTE");
    return normalizeItinerary(itinerary);
  }

  /**
   * Asks once more with longer walks to and from the stops. The first query already answered
   * "no ride", so a second one that cannot be made or fails leaves that answer standing.
   */
  private async longerWalkItinerary(
    url: string,
    request: TransitRouteRequest,
    origin: Coordinate,
    destination: Coordinate,
  ): Promise<ChosenItinerary | undefined> {
    if (haversineMeters(origin, destination) < LONGER_WALK_MIN_TRIP_METERS) return undefined;
    try {
      this.reserveDailyUnit();
      const payload = await this.getJson(
        withLongerWalks(url),
        Math.min(this.timeoutMillis, LONGER_WALK_TIMEOUT_MILLIS),
      );
      return chooseItinerary(payload["itineraries"], request);
    } catch (error) {
      if (error instanceof ApiError) return undefined;
      throw error;
    }
  }

  private reserveDailyUnit(): void {
    const day = this.now().toISOString().slice(0, 10);
    if (day !== this.usageDay) {
      this.usageDay = day;
      this.usageCount = 0;
    }
    if (this.usageCount >= this.dailyLimit) throw new ApiError("QUOTA_EXHAUSTED");
    this.usageCount += 1;
  }

  private async getJson(url: string, timeoutMillis: number): Promise<Record<string, unknown>> {
    const release = await this.semaphore.acquire(timeoutMillis);
    try {
      await this.startLimiter.acquire();
      let response: Response;
      try {
        response = await this.fetchImplementation(url, {
          method: "GET",
          headers: { accept: "application/json", "user-agent": this.options.userAgent },
          redirect: "error",
          signal: AbortSignal.timeout(timeoutMillis),
        });
      } catch {
        throw new ApiError("UPSTREAM_UNAVAILABLE");
      }
      if (!response.ok) {
        await cancelBody(response);
        if (response.status === 429) throw new ApiError("RATE_LIMITED");
        throw new ApiError("UPSTREAM_UNAVAILABLE");
      }
      const payload = await readBoundedJson(
        response,
        this.options.maxResponseBytes ?? DEFAULT_MAX_RESPONSE_BYTES,
      );
      return requireRecord(payload);
    } finally {
      release();
    }
  }
}

function planUrl(
  request: TransitRouteRequest,
  origin: Coordinate,
  destination: Coordinate,
  now: () => Date,
): string {
  const url = new URL(TRANSITOUS_PLAN_URL);
  url.searchParams.set("fromPlace", formatPlace(origin));
  url.searchParams.set("toPlace", formatPlace(destination));
  const time = request.arrivalTime ?? request.departureTime;
  url.searchParams.set("time", wholeUtcSeconds(time === undefined ? now() : new Date(time)));
  if (request.arrivalTime !== undefined) url.searchParams.set("arriveBy", "true");
  if (request.transitTravelModes !== undefined) {
    url.searchParams.set("transitModes", motisModes(request.transitTravelModes).join(","));
  }
  return url.toString();
}

function withLongerWalks(planUrlText: string): string {
  const url = new URL(planUrlText);
  url.searchParams.set("maxPreTransitTime", String(LONGER_WALK_SECONDS));
  url.searchParams.set("maxPostTransitTime", String(LONGER_WALK_SECONDS));
  return url.toString();
}

/** Transitous misreads fractions longer than milliseconds and plans for another day. */
function wholeUtcSeconds(time: Date): string {
  return `${time.toISOString().slice(0, 19)}Z`;
}

function formatPlace(coordinate: Coordinate): string {
  return `${coordinate.latitude.toFixed(6)},${coordinate.longitude.toFixed(6)}`;
}

function motisModes(modes: readonly TransitTravelMode[]): string[] {
  const mapped = new Set<string>();
  for (const mode of modes) {
    if (mode === "BUS") {
      mapped.add("BUS");
      mapped.add("COACH");
    } else if (mode === "SUBWAY") {
      mapped.add("SUBWAY");
    } else if (mode === "LIGHT_RAIL") {
      mapped.add("TRAM");
    } else {
      mapped.add("RAIL");
    }
  }
  return [...mapped];
}

type Itinerary = Readonly<{
  record: Record<string, unknown>;
  legs: Record<string, unknown>[];
  durationSeconds: number;
  transfers: number;
  walkingSeconds: number;
  startMillis: number;
  endMillis: number;
}>;

/** An itinerary with the rides of those that were not chosen. */
type ChosenItinerary = Itinerary & Readonly<{ others: readonly NormalizedTransitDetails[] }>;

/**
 * Picks one itinerary that really uses transit and runs as scheduled; walking-only
 * plans are never presented as transit. `undefined` when there is none.
 */
function chooseItinerary(value: unknown, request: TransitRouteRequest): ChosenItinerary | undefined {
  if (!Array.isArray(value)) throw new ApiError("UPSTREAM_UNAVAILABLE");
  const candidates = value.map(toItinerary).filter((itinerary) =>
    itinerary.legs.some((leg) => !isStreetMode(leg["mode"])) &&
    !itinerary.legs.some((leg) => leg["cancelled"] === true),
  );
  const [chosen, ...others] = candidates.toSorted(itineraryComparator(request));
  return chosen === undefined ? undefined : { ...chosen, others: others.flatMap(ridesOf) };
}

function itineraryComparator(request: TransitRouteRequest): (a: Itinerary, b: Itinerary) => number {
  const byTime = request.arrivalTime === undefined
    ? (a: Itinerary, b: Itinerary) => a.endMillis - b.endMillis
    : (a: Itinerary, b: Itinerary) => b.startMillis - a.startMillis;
  return (a, b) => {
    if (request.transitRoutingPreference === "FEWER_TRANSFERS" && a.transfers !== b.transfers) {
      return a.transfers - b.transfers;
    }
    if (request.transitRoutingPreference === "LESS_WALKING" && a.walkingSeconds !== b.walkingSeconds) {
      return a.walkingSeconds - b.walkingSeconds;
    }
    return byTime(a, b) || a.durationSeconds - b.durationSeconds;
  };
}

function toItinerary(value: unknown): Itinerary {
  const record = requireRecord(value);
  const legsValue = record["legs"];
  if (!Array.isArray(legsValue) || legsValue.length === 0) throw new ApiError("UPSTREAM_UNAVAILABLE");
  const legs = legsValue.map(requireRecord);
  return {
    record,
    legs,
    durationSeconds: requireNonNegativeNumber(record["duration"]),
    transfers: optionalNonNegativeNumber(record["transfers"]) ?? 0,
    walkingSeconds: legs
      .filter((leg) => isStreetMode(leg["mode"]))
      .reduce((total, leg) => total + (optionalNonNegativeNumber(leg["duration"]) ?? 0), 0),
    startMillis: requireInstant(record["startTime"]),
    endMillis: requireInstant(record["endTime"]),
  };
}

function normalizeItinerary(itinerary: ChosenItinerary): NormalizedRoute {
  const shaped = itinerary.legs.map((leg) => normalizeLeg(leg, itinerary.others));
  const points = shaped.flatMap((entry) => entry.points);
  const steps = shaped.map((entry) => entry.step);
  const distanceMeters = steps.reduce((total, step) => total + step.distanceMeters, 0);
  const encodedPolyline = points.length >= 2
    ? encodePolyline(points, CLIENT_POLYLINE_PRECISION)
    : undefined;
  const base = { distanceMeters, durationSeconds: itinerary.durationSeconds };
  const leg = encodedPolyline === undefined ? { ...base, steps } : { ...base, encodedPolyline, steps };
  return encodedPolyline === undefined
    ? { ...base, legs: [leg] }
    : { ...base, encodedPolyline, legs: [leg] };
}

function ridesOf(itinerary: Itinerary): NormalizedTransitDetails[] {
  return itinerary.legs.filter((leg) => !isStreetMode(leg["mode"])).map((leg) => transitDetails(leg));
}

function normalizeLeg(
  leg: Record<string, unknown>,
  others: readonly NormalizedTransitDetails[],
): Readonly<{ step: NormalizedRouteStep; points: Coordinate[] }> {
  const shape = legPoints(leg["legGeometry"]);
  const durationSeconds = requireNonNegativeNumber(leg["duration"]);
  const stops = isStreetMode(leg["mode"]) ? undefined : stopsInsteadOfShape(leg, shape, durationSeconds);
  const points = stops ?? shape;
  const distanceMeters = stops === undefined
    ? optionalNonNegativeNumber(leg["distance"]) ?? pathLengthMeters(points)
    : pathLengthMeters(stops);
  const encodedPolyline = points.length >= 2 ? encodePolyline(points, CLIENT_POLYLINE_PRECISION) : undefined;
  const to = requireRecord(leg["to"]);
  const base: NormalizedRouteStep = isStreetMode(leg["mode"])
    ? {
        travelMode: "WALK",
        distanceMeters,
        durationSeconds,
        ...walkingInstruction(to),
      }
    : {
        travelMode: "TRANSIT",
        distanceMeters,
        durationSeconds,
        transit: withLaterDepartures(transitDetails(leg), others),
      };
  return {
    step: encodedPolyline === undefined ? base : { ...base, encodedPolyline },
    points,
  };
}

function walkingInstruction(to: Record<string, unknown>): { instruction?: string } {
  const name = optionalText(to["name"]);
  if (name === undefined || name === "END" || to["vertexType"] !== "TRANSIT") return {};
  return { instruction: `步行至${name}` };
}

function isStreetMode(mode: unknown): boolean {
  return mode === "WALK" || mode === "BIKE" || mode === "CAR" || mode === "RENTAL" || mode === "FLEX";
}

function legPoints(value: unknown): Coordinate[] {
  const geometry = requireRecord(value);
  const points = geometry["points"];
  const precision = geometry["precision"];
  if (typeof points !== "string" || typeof precision !== "number") throw new ApiError("UPSTREAM_UNAVAILABLE");
  return decodePolyline(points, precision);
}

function pathLengthMeters(points: readonly Coordinate[]): number {
  return Math.round(pathMeters(points));
}

function requireInstant(value: unknown): number {
  const text = optionalInstantText(value);
  if (text === undefined) throw new ApiError("UPSTREAM_UNAVAILABLE");
  return Date.parse(text);
}

function requireNonNegativeNumber(value: unknown): number {
  const parsed = optionalNonNegativeNumber(value);
  if (parsed === undefined) throw new ApiError("UPSTREAM_UNAVAILABLE");
  return parsed;
}

function optionalNonNegativeNumber(value: unknown): number | undefined {
  return typeof value === "number" && Number.isFinite(value) && value >= 0 ? value : undefined;
}

function requireRecord(value: unknown): Record<string, unknown> {
  if (typeof value !== "object" || value === null || Array.isArray(value)) {
    throw new ApiError("UPSTREAM_UNAVAILABLE");
  }
  return value as Record<string, unknown>;
}
