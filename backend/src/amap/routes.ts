import { createHash } from "node:crypto";
import { performance } from "node:perf_hooks";
import { setTimeout as delay } from "node:timers/promises";
import type {
  Coordinate,
  MatrixRequest,
  NormalizedMatrix,
  NormalizedRoute,
  NormalizedRouteLeg,
  RoadMode,
  RouteRequest,
  TransitRoutingPreference,
} from "../contract.js";
import { ApiError } from "../errors.js";
import { wgs84ToGcj02 } from "../geo/gcj02.js";
import type { UpstreamReservation } from "../quota/ledger.js";
import {
  AsyncSemaphore,
  cancelBody,
  mapWithConcurrency,
  readBoundedJson,
  SlidingWindowStartLimiter,
} from "../upstream/http.js";
import { CityCodeCache } from "./city-cache.js";
import {
  type LegWithGeometry,
  mergeGeometry,
  normalizeRoadStep,
  requireGeometryForNontrivialLeg,
  withEncodedPolyline,
} from "./legs.js";
import { drivingMatrix, onFootMatrix, type AmapGetJson } from "./matrix.js";
import { AMAP_LINE_NOTICES_URL, type LineNotices, NO_NOTICES, readLineNotices, withinReason } from "./line-notices.js";
import { type ChinaDeparture, chinaDateAndTime, normalizeTransitLeg } from "./transit.js";
import {
  formatCoordinatePair,
  parseCoordinatePair,
  requireAmapNumber,
  requireRecord,
  requireString,
  sumFinite,
} from "./values.js";

export { AMAP_DISTANCE_URL } from "./matrix.js";

export const AMAP_CONVERT_URL =
  "https://restapi.amap.com/v3/assistant/coordinate/convert";
export const AMAP_DRIVING_URL = "https://restapi.amap.com/v5/direction/driving";
export const AMAP_WALKING_URL = "https://restapi.amap.com/v5/direction/walking";
export const AMAP_BICYCLING_URL = "https://restapi.amap.com/v5/direction/bicycling";
export const AMAP_TRANSIT_URL =
  "https://restapi.amap.com/v5/direction/transit/integrated";
export const AMAP_REVERSE_GEOCODE_URL = "https://restapi.amap.com/v3/geocode/regeo";

const MAX_CONVERSION_BATCH_SIZE = 40;
/** Above the start limit on purpose: the number of starts per second is what AMap counts. */
const MAX_UPSTREAM_CONCURRENCY = 4;
const MAX_UPSTREAM_QUEUE = 64;
const DEFAULT_MAX_REQUEST_STARTS_PER_SECOND = 3;
const MAX_CONFIGURED_REQUEST_STARTS_PER_SECOND = 1_000;
const DEFAULT_TIMEOUT_MILLIS = 8_000;
const MAX_TIMEOUT_MILLIS = 30_000;
const DEFAULT_MAX_RESPONSE_BYTES = 1_048_576;
const MAX_CONFIGURED_RESPONSE_BYTES = 2_097_152;
/** AMap refused the call only because too many started in the same second. */
const QPS_REFUSAL_CODES: readonly unknown[] = ["10019", "10020", "10021"];
const QPS_RETRY_PAUSE_MILLIS = 1_100;

export type AmapUsage = Readonly<{
  conversion: number;
  geocode: number;
  distance: number;
  route: number;
}>;

export type AmapRoutesClientOptions = Readonly<{
  apiKey: string;
  /** Only for a key with digital signatures switched on in the AMap console. */
  signingSecret?: string;
  fetch?: typeof fetch;
  timeoutMillis?: number;
  maxResponseBytes?: number;
  now?: () => Date;
  requestStartsPerSecond?: number;
  requestStartClock?: () => number;
  requestStartSleep?: (milliseconds: number) => Promise<void>;
  cityCodes?: CityCodeCache;
}>;

type TransitRouteRequest = Extract<RouteRequest, { mode: "TRANSIT" }>;

type KnownCityCode = string | undefined;

function leadsToAnotherCity(from: KnownCityCode, to: KnownCityCode): boolean {
  return from !== undefined && to !== undefined && from !== to;
}

/** The most calls a matrix can take; walks and rides are measured once for both directions. */
export function usageForMatrix(request: MatrixRequest): AmapUsage {
  validateMatrixRequest(request);
  const count = request.coordinates.length;
  return {
    conversion: conversionCalls(count),
    geocode: 0,
    distance: request.mode === "DRIVE" ? count : count - 1,
    route: 0,
  };
}

/** The most calls a route can take, with no city known beforehand. */
export function usageForRoute(request: RouteRequest): AmapUsage {
  validateRouteRequest(request);
  const count = request.locations.length;
  return {
    conversion: conversionCalls(count),
    geocode: request.mode === "TRANSIT" ? count : 0,
    distance: 0,
    // Within a city AMap is asked as well what is wrong on the lines.
    route: request.mode === "TRANSIT" ? (count - 1) * 2 : count - 1,
  };
}

export class AmapRoutesClient {
  private readonly fetchImplementation: typeof fetch;
  private readonly timeoutMillis: number;
  private readonly maxResponseBytes: number;
  private readonly now: () => Date;
  private readonly requestStartLimiter: SlidingWindowStartLimiter;
  private readonly sleep: (milliseconds: number) => Promise<void>;
  private readonly cityCodes: CityCodeCache;
  /** What was known when the quota was reserved, so the route makes exactly the calls it paid for. */
  private readonly reservedCityCodes = new WeakMap<RouteRequest, readonly KnownCityCode[]>();
  private readonly fetchSemaphore = new AsyncSemaphore(
    MAX_UPSTREAM_CONCURRENCY,
    MAX_UPSTREAM_QUEUE,
  );

  constructor(private readonly options: AmapRoutesClientOptions) {
    const { apiKey, signingSecret } = options;
    if (!isSafeCredential(apiKey) || (signingSecret !== undefined && !isSafeCredential(signingSecret))) {
      throw new Error("AMap credentials are required");
    }
    this.fetchImplementation = options.fetch ?? fetch;
    this.timeoutMillis = boundedInteger(
      options.timeoutMillis ?? DEFAULT_TIMEOUT_MILLIS,
      1,
      MAX_TIMEOUT_MILLIS,
      "AMap timeout",
    );
    this.maxResponseBytes = boundedInteger(
      options.maxResponseBytes ?? DEFAULT_MAX_RESPONSE_BYTES,
      1,
      MAX_CONFIGURED_RESPONSE_BYTES,
      "AMap response limit",
    );
    this.now = options.now ?? (() => new Date());
    this.sleep = options.requestStartSleep ?? ((milliseconds) => delay(milliseconds));
    this.cityCodes = options.cityCodes ?? new CityCodeCache();
    this.requestStartLimiter = new SlidingWindowStartLimiter(
      boundedInteger(
        options.requestStartsPerSecond ?? DEFAULT_MAX_REQUEST_STARTS_PER_SECOND,
        1,
        MAX_CONFIGURED_REQUEST_STARTS_PER_SECOND,
        "AMap request-start limit",
      ),
      options.requestStartClock ?? (() => performance.now()),
      this.sleep,
    );
  }

  usageForMatrix(request: MatrixRequest): readonly UpstreamReservation[] {
    return toUpstreamReservations(usageForMatrix(request));
  }

  usageForRoute(request: RouteRequest): readonly UpstreamReservation[] {
    const usage = usageForRoute(request);
    if (request.mode !== "TRANSIT") return toUpstreamReservations(usage);
    const known = this.knownCityCodes(request);
    this.reservedCityCodes.set(request, known);
    return toUpstreamReservations({
      ...usage,
      geocode: known.filter((cityCode) => cityCode === undefined).length,
      route: known.slice(1).reduce((calls, city, index) => calls + (leadsToAnotherCity(known[index], city) ? 1 : 2), 0),
    });
  }

  async matrix(request: MatrixRequest): Promise<NormalizedMatrix> {
    usageForMatrix(request);
    const coordinates = await this.convertCoordinates(request.coordinates);
    const getJson: AmapGetJson = (endpoint, parameters) => this.getJson(endpoint, parameters);
    const elements =
      request.mode === "DRIVE"
        ? await drivingMatrix(coordinates, getJson, MAX_UPSTREAM_CONCURRENCY)
        : await onFootMatrix(coordinates, request.mode, getJson, MAX_UPSTREAM_CONCURRENCY);
    if (!elements.some((element) => element.originIndex !== element.destinationIndex && element.status === "OK")) {
      throw new ApiError("NO_ROUTE");
    }
    return { elements };
  }

  async route(request: RouteRequest): Promise<NormalizedRoute> {
    usageForRoute(request);
    if (request.mode === "DRIVE" || request.mode === "WALK" || request.mode === "BICYCLE") {
      const pairs = adjacentPairs(await this.convertCoordinates(request.locations));
      const legs = await mapWithConcurrency(pairs, MAX_UPSTREAM_CONCURRENCY, ([origin, destination]) =>
        this.roadLeg([origin, destination], request.mode),
      );
      return combineLegs(legs);
    }

    const transitRequest = request as TransitRouteRequest;
    const [coordinates, cityCodes] = await Promise.all([
      this.convertCoordinates(request.locations),
      this.cityCodesFor(request),
    ]);
    const departure = chinaDateAndTime(transitRequest.departureTime, this.now);
    const strategy = transitStrategy(transitRequest.transitRoutingPreference);
    const pairs = adjacentPairs(coordinates);
    const legs = await mapWithConcurrency(pairs, MAX_UPSTREAM_CONCURRENCY, ([origin, destination], index) => {
      const city1 = cityCodes[index];
      const city2 = cityCodes[index + 1];
      if (city1 === undefined || city2 === undefined) throw new ApiError("UPSTREAM_UNAVAILABLE");
      return this.transitLeg(origin, destination, city1, city2, departure, strategy);
    });
    return combineLegs(legs);
  }

  /**
   * AMap's own conversion, for every point a route or distance is asked for. The published
   * transform agrees with it at sea level but is up to about 8 m off on the Tibetan Plateau.
   */
  async convertCoordinates(coordinates: readonly Coordinate[]): Promise<Coordinate[]> {
    validateCoordinates(coordinates, 1, 400);
    const batches: Coordinate[][] = [];
    for (let index = 0; index < coordinates.length; index += MAX_CONVERSION_BATCH_SIZE) {
      batches.push(coordinates.slice(index, index + MAX_CONVERSION_BATCH_SIZE));
    }
    const converted = await mapWithConcurrency(
      batches,
      MAX_UPSTREAM_CONCURRENCY,
      (batch) => this.convertBatch(batch),
    );
    return converted.flat();
  }

  private async convertBatch(coordinates: readonly Coordinate[]): Promise<Coordinate[]> {
    if (coordinates.length === 0 || coordinates.length > MAX_CONVERSION_BATCH_SIZE) {
      throw new ApiError("INVALID_ARGUMENT");
    }
    const payload = await this.getJson(AMAP_CONVERT_URL, {
      coordsys: "gps",
      locations: coordinates.map(formatCoordinatePair).join("|"),
    });
    const locations = requireString(payload["locations"], 1, 16_384);
    const converted = locations.split(";").map(parseCoordinatePair);
    if (converted.length !== coordinates.length) throw new ApiError("UPSTREAM_UNAVAILABLE");
    return converted;
  }

  private async roadLeg(coordinates: readonly Coordinate[], mode: RoadMode): Promise<LegWithGeometry> {
    const origin = coordinates[0];
    const destination = coordinates.at(-1);
    if (origin === undefined || destination === undefined || coordinates.length !== 2) {
      throw new ApiError("INVALID_ARGUMENT");
    }
    const parameters: Record<string, string> = {
      destination: formatCoordinatePair(destination),
      origin: formatCoordinatePair(origin),
      show_fields: "cost,polyline,navi",
    };
    if (mode === "DRIVE") {
      parameters["strategy"] = "0";
    }
    const payload = await this.getJson(roadUrl(mode), parameters);
    return normalizeRoadLeg(payload, mode);
  }

  private knownCityCodes(request: RouteRequest): readonly KnownCityCode[] {
    return request.locations.map((location) => this.cityCodes.get(wgs84ToGcj02(location)));
  }

  /** A few metres do not change the city, so this need not wait for AMap's own conversion. */
  private cityCodesFor(request: RouteRequest): Promise<readonly string[]> {
    const known = this.reservedCityCodes.get(request) ?? this.knownCityCodes(request);
    return mapWithConcurrency(
      request.locations.map(wgs84ToGcj02),
      MAX_UPSTREAM_CONCURRENCY,
      async (coordinate, index) => known[index] ?? this.lookUpCityCode(coordinate),
    );
  }

  private async lookUpCityCode(coordinate: Coordinate): Promise<string> {
    const cityCode = await this.reverseGeocodeCityCode(coordinate);
    this.cityCodes.set(coordinate, cityCode);
    return cityCode;
  }

  private async reverseGeocodeCityCode(coordinate: Coordinate): Promise<string> {
    const payload = await this.getJson(AMAP_REVERSE_GEOCODE_URL, {
      extensions: "base",
      location: formatCoordinatePair(coordinate),
      radius: "1000",
    });
    const regeocode = requireRecord(payload["regeocode"]);
    const addressComponent = requireRecord(regeocode["addressComponent"]);
    const cityCode = addressComponent["citycode"];
    if (typeof cityCode === "string" && /^\d{3,6}$/.test(cityCode)) return cityCode;
    const adcode = requireString(addressComponent["adcode"], 6, 6);
    if (!/^\d{6}$/.test(adcode)) throw new ApiError("UPSTREAM_UNAVAILABLE");
    return adcode;
  }

  private async transitLeg(
    origin: Coordinate,
    destination: Coordinate,
    city1: string,
    city2: string,
    departure: ChinaDeparture,
    strategy: string,
  ): Promise<LegWithGeometry> {
    const question = {
      date: departure.date,
      destination: formatCoordinatePair(destination),
      // Not documented for v5, but only with it does a train have its stops.
      extensions: "all",
      origin: formatCoordinatePair(origin),
      strategy,
      time: departure.time,
    };
    const route = this.getJson(AMAP_TRANSIT_URL, { ...question, city1, city2, show_fields: "cost,polyline" });
    const notices = city1 === city2 ? this.lineNotices({ ...question, city: city1, cityd: city2 }) : undefined;
    const payload = await route;
    return normalizeTransitLeg(payload, departure, notices === undefined ? NO_NOTICES : await withinReason(notices));
  }

  /** What is wrong on the lines around there. Nobody misses a route because this could not be asked. */
  private async lineNotices(question: Readonly<Record<string, string>>): Promise<LineNotices> {
    try {
      return readLineNotices(await this.getJson(AMAP_LINE_NOTICES_URL, question));
    } catch {
      return NO_NOTICES;
    }
  }

  private async getJson(endpoint: string, parameters: Readonly<Record<string, string>>): Promise<Record<string, unknown>> {
    let url: string;
    try {
      url = requestUrl(endpoint, parameters, this.options.apiKey, this.options.signingSecret);
    } catch {
      throw new ApiError("BACKEND_UNAVAILABLE");
    }
    const release = await this.fetchSemaphore.acquire(this.timeoutMillis);
    try {
      const record = await this.fetchRecordOnceMoreIfRushed(url);
      if (record["status"] !== "1" || record["infocode"] !== "10000") {
        throw amapApiError(record["infocode"]);
      }
      return record;
    } finally {
      release();
    }
  }

  private async fetchRecordOnceMoreIfRushed(url: string): Promise<Record<string, unknown>> {
    const record = await this.fetchRecord(url);
    if (!QPS_REFUSAL_CODES.includes(record["infocode"])) return record;
    await this.sleep(QPS_RETRY_PAUSE_MILLIS);
    return this.fetchRecord(url);
  }

  private async fetchRecord(url: string): Promise<Record<string, unknown>> {
    await this.requestStartLimiter.acquire();
    let response: Response;
    try {
      response = await this.fetchImplementation(url, {
        method: "GET",
        headers: { accept: "application/json" },
        redirect: "error",
        signal: AbortSignal.timeout(this.timeoutMillis),
      });
    } catch {
      throw new ApiError("UPSTREAM_UNAVAILABLE");
    }
    if (!response.ok) {
      await cancelBody(response);
      if (response.status === 429) throw new ApiError("RATE_LIMITED");
      throw new ApiError("UPSTREAM_UNAVAILABLE");
    }
    return requireRecord(await readBoundedJson(response, this.maxResponseBytes));
  }
}

function normalizeRoadLeg(payload: Record<string, unknown>, mode: RoadMode): LegWithGeometry {
  const route = requireRecord(payload["route"]);
  const paths = route["paths"];
  if (!Array.isArray(paths)) throw new ApiError("UPSTREAM_UNAVAILABLE");
  if (paths.length === 0) throw new ApiError("NO_ROUTE");
  const path = requireRecord(paths[0]);
  const distanceMeters = requireAmapNumber(path["distance"]);
  const durationSeconds = mode === "BICYCLE"
    ? requireAmapNumber(path["duration"])
    : requireAmapNumber(requireRecord(path["cost"])["duration"]);
  const stepsValue = path["steps"];
  if (!Array.isArray(stepsValue)) throw new ApiError("UPSTREAM_UNAVAILABLE");
  const steps = stepsValue.map((value) => normalizeRoadStep(value, mode));
  const points = mergeGeometry(steps.map(({ points: stepPoints }) => stepPoints));
  requireGeometryForNontrivialLeg(distanceMeters, durationSeconds, points);
  const legBase: NormalizedRouteLeg = {
    distanceMeters,
    durationSeconds,
    steps: steps.map(({ step }) => step),
  };
  return {
    leg: withEncodedPolyline(legBase, points),
    points,
  };
}

function conversionCalls(count: number): number {
  return Math.ceil(count / MAX_CONVERSION_BATCH_SIZE);
}

function toUpstreamReservations(usage: AmapUsage): readonly UpstreamReservation[] {
  const buckets: ReadonlyArray<keyof AmapUsage> = ["conversion", "geocode", "distance", "route"];
  return buckets.flatMap((bucket) => usage[bucket] === 0 ? [] : [{ bucket, units: usage[bucket] }]);
}

function combineLegs(legs: readonly LegWithGeometry[]): NormalizedRoute {
  if (legs.length === 0) throw new ApiError("NO_ROUTE");
  const distanceMeters = sumFinite(legs.map(({ leg }) => leg.distanceMeters));
  const durationSeconds = sumFinite(legs.map(({ leg }) => leg.durationSeconds));
  const points = mergeGeometry(legs.map(({ points: legPoints }) => legPoints));
  const base: NormalizedRoute = {
    distanceMeters,
    durationSeconds,
    legs: legs.map(({ leg }) => leg),
  };
  return withEncodedPolyline(base, points);
}

function roadUrl(mode: RoadMode): string {
  if (mode === "DRIVE") return AMAP_DRIVING_URL;
  if (mode === "WALK") return AMAP_WALKING_URL;
  return AMAP_BICYCLING_URL;
}

function transitStrategy(preference: TransitRoutingPreference | undefined): string {
  if (preference === "LESS_WALKING") return "3";
  if (preference === "FEWER_TRANSFERS") return "2";
  return "0";
}

function adjacentPairs<T>(values: readonly T[]): Array<readonly [T, T]> {
  const pairs: Array<readonly [T, T]> = [];
  for (let index = 0; index + 1 < values.length; index += 1) {
    const origin = values[index];
    const destination = values[index + 1];
    if (origin === undefined || destination === undefined) throw new ApiError("UPSTREAM_UNAVAILABLE");
    pairs.push([origin, destination]);
  }
  return pairs;
}

function requestUrl(
  endpoint: string,
  parameters: Readonly<Record<string, string>>,
  apiKey: string,
  signingSecret: string | undefined,
): string {
  const entries = Object.entries({ ...parameters, key: apiKey, output: "json" }).sort(([left], [right]) =>
    left < right ? -1 : left > right ? 1 : 0,
  );
  const url = new URL(endpoint);
  for (const [key, value] of entries) url.searchParams.append(key, value);
  if (signingSecret === undefined) return url.toString();
  const canonicalQuery = entries.map(([key, value]) => `${key}=${value}`).join("&");
  const signature = createHash("md5").update(canonicalQuery + signingSecret, "utf8").digest("hex");
  url.searchParams.append("sig", signature);
  return url.toString();
}

function amapApiError(value: unknown): ApiError {
  if (typeof value !== "string") return new ApiError("UPSTREAM_UNAVAILABLE");
  if (["10003", "10029", "10044", "10045", "40000", "40003"].includes(value)) {
    return new ApiError("QUOTA_EXHAUSTED");
  }
  if (["10004", "10014", "10015", "10019", "10020", "10021"].includes(value)) {
    return new ApiError("RATE_LIMITED");
  }
  if (["20800", "20801", "20802", "20803"].includes(value)) return new ApiError("NO_ROUTE");
  return new ApiError("UPSTREAM_UNAVAILABLE");
}

function validateMatrixRequest(request: MatrixRequest): void {
  if (request.mode !== "DRIVE" && request.mode !== "WALK" && request.mode !== "BICYCLE") {
    throw new ApiError("INVALID_ARGUMENT");
  }
  if (request.objective !== "FASTEST" && request.objective !== "SHORTEST") {
    throw new ApiError("INVALID_ARGUMENT");
  }
  validateCoordinates(request.coordinates, 2, 10);
}

function validateRouteRequest(request: RouteRequest): void {
  if (request.mode !== "DRIVE" && request.mode !== "WALK" && request.mode !== "BICYCLE" && request.mode !== "TRANSIT") {
    throw new ApiError("INVALID_ARGUMENT");
  }
  validateCoordinates(request.locations, 2, 12);
  if (request.mode === "TRANSIT") {
    if (request.arrivalTime !== undefined || request.transitTravelModes !== undefined) {
      throw new ApiError("INVALID_ARGUMENT");
    }
    if (
      request.transitRoutingPreference !== undefined &&
      request.transitRoutingPreference !== "LESS_WALKING" &&
      request.transitRoutingPreference !== "FEWER_TRANSFERS"
    ) {
      throw new ApiError("INVALID_ARGUMENT");
    }
    if (request.departureTime !== undefined && !isRfc3339(request.departureTime)) {
      throw new ApiError("INVALID_ARGUMENT");
    }
  }
}

function validateCoordinates(coordinates: readonly Coordinate[], minimum: number, maximum: number): void {
  if (!Array.isArray(coordinates) || coordinates.length < minimum || coordinates.length > maximum) {
    throw new ApiError("INVALID_ARGUMENT");
  }
  for (const coordinate of coordinates) {
    if (
      typeof coordinate !== "object" ||
      coordinate === null ||
      !Number.isFinite(coordinate.latitude) ||
      !Number.isFinite(coordinate.longitude) ||
      coordinate.latitude < -90 ||
      coordinate.latitude > 90 ||
      coordinate.longitude < -180 ||
      coordinate.longitude > 180
    ) {
      throw new ApiError("INVALID_ARGUMENT");
    }
  }
}

function isRfc3339(value: string): boolean {
  return /^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}(?:\.\d+)?(?:Z|[+-]\d{2}:\d{2})$/.test(value) &&
    Number.isFinite(Date.parse(value));
}

function isSafeCredential(value: string): boolean {
  return typeof value === "string" && value.length > 0 && value.length <= 256 && !/[\u0000-\u001f\u007f]/.test(value);
}

function boundedInteger(value: number, minimum: number, maximum: number, label: string): number {
  if (!Number.isSafeInteger(value) || value < minimum || value > maximum) {
    throw new Error(`${label} is invalid`);
  }
  return value;
}
