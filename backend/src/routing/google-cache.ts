import { createHmac } from "node:crypto";
import type { AnswerStore, CachedAnswer } from "../cache/answer-store.js";
import type {
  Coordinate,
  MatrixRequest,
  NormalizedMatrix,
  NormalizedMatrixElement,
  NormalizedRoute,
  RoadMode,
  RouteRequest,
} from "../contract.js";
import {
  GOOGLE_ANSWER_FIELDS,
  googleMatrixSettings,
  googleRoadRouteSettings,
  requireSomeRoute,
  type MatrixGridProvider,
  type RoutesProvider,
} from "../google/routes.js";
import { elementCount, planRectangles, type PlacePair, type Rectangle } from "./matrix-rectangles.js";

export type RoadRouteRequest = Extract<RouteRequest, { mode: RoadMode }>;

/** Reserves quota for what is about to be asked of Google, or throws when there is none. */
export type ReserveUnits = (units: number) => void;

export type CachedGoogleRoutesDependencies = Readonly<{
  google: RoutesProvider & MatrixGridProvider;
  store: AnswerStore;
  /** A stable server secret. Keys are keyed digests, so no place can be read back from one. */
  keySecret: Uint8Array;
  clock?: () => number;
  /** Told once when the store fails; from then on every request goes to Google as before. */
  onStoreError?: (error: unknown) => void;
}>;

type Answer = Omit<NormalizedMatrixElement, "originIndex" | "destinationIndex">;
type ElementKey = (pair: PlacePair) => string;

// Changing what a key is made of, or the shape of a stored answer, must change this, so that no old
// answer is read as a new one.
const KEY_VERSION = 1;

/**
 * Google's walking, cycling and driving answers, shared by every user of the official server. Driving
 * ignores traffic and nothing here depends on the time, so the same request gets the same answer: a
 * route is reused whole, a matrix element by element. Only what is missing is asked for and reserved,
 * and a place given twice is asked about once.
 */
export class CachedGoogleRoutes {
  private storeFailed = false;

  constructor(private readonly dependencies: CachedGoogleRoutesDependencies) {}

  async matrix(request: MatrixRequest, reserve: ReserveUnits): Promise<NormalizedMatrix> {
    const elements = await this.elements(request.mode, request.coordinates, matrixPairs(request), reserve);
    requireSomeRoute(elements);
    return { elements };
  }

  /** Only from the first place to each of the others, for one element each. Index 0 is that place. */
  async fromFirst(
    mode: RoadMode,
    places: readonly Coordinate[],
    reserve: ReserveUnits,
  ): Promise<NormalizedMatrixElement[]> {
    return this.elements(mode, places, places.slice(1).map((_, index) => [0, index + 1] as const), reserve);
  }

  private async elements(
    mode: RoadMode,
    places: readonly Coordinate[],
    indexPairs: ReadonlyArray<readonly [number, number]>,
    reserve: ReserveUnits,
  ): Promise<NormalizedMatrixElement[]> {
    const ids = places.map(placeId);
    const coordinates = new Map(ids.map((id, index) => [id, at(places, index)]));
    const settings = googleMatrixSettings(mode);
    const keyOf: ElementKey = (pair) =>
      this.digest({ kind: "matrix", fields: GOOGLE_ANSWER_FIELDS.matrix, settings, ...pair });
    const pairAt = ([origin, destination]: readonly [number, number]): PlacePair =>
      ({ origin: at(ids, origin), destination: at(ids, destination) });
    const needed = distinctPairs(indexPairs.map(pairAt));
    const keys = new Map(needed.map((pair) => [pairId(pair), keyOf(pair)]));
    const keyAt = (pair: PlacePair): string => present(keys.get(pairId(pair)));
    const cached = this.readMatrix([...keys.values()]);
    const missing = needed.filter((pair) => !cached.has(keyAt(pair)));
    const fresh = await this.askMissing(mode, planRectangles(missing, needed), coordinates, keyOf, reserve);
    return indexPairs.flatMap((indices): NormalizedMatrixElement[] => {
      const key = keyAt(pairAt(indices));
      const answer = fresh.get(key) ?? cached.get(key);
      if (answer === undefined) return [];
      return [{ originIndex: indices[0], destinationIndex: indices[1], ...answer }];
    });
  }

  async route(request: RoadRouteRequest, reserve: ReserveUnits): Promise<NormalizedRoute> {
    const key = this.digest({
      kind: "route",
      fields: GOOGLE_ANSWER_FIELDS.route,
      settings: googleRoadRouteSettings(request.mode),
      locations: request.locations.map(placeId),
    });
    const cached = parseRoute(this.readValues([key]).get(key), request.locations.length - 1);
    if (cached !== undefined) return cached;
    reserve(1);
    const route = await this.dependencies.google.route(request);
    this.write([{ key, kind: "route", value: JSON.stringify(route) }]);
    return route;
  }

  /**
   * Reserves everything first, then asks for the rectangles together. When one fails, the answers of
   * the others are still kept, since they are paid for, and the failure is passed on.
   */
  private async askMissing(
    mode: RoadMode,
    rectangles: readonly Rectangle[],
    coordinates: ReadonlyMap<string, Coordinate>,
    keyOf: ElementKey,
    reserve: ReserveUnits,
  ): Promise<Map<string, Answer>> {
    const answers = new Map<string, Answer>();
    if (rectangles.length === 0) return answers;
    reserve(elementCount(rectangles));
    const place = (id: string): Coordinate => present(coordinates.get(id));
    const grids = await Promise.allSettled(rectangles.map((rectangle) => this.dependencies.google.matrixGrid({
      mode,
      origins: rectangle.origins.map(place),
      destinations: rectangle.destinations.map(place),
    })));
    const stored: CachedAnswer[] = [];
    grids.forEach((grid, index) => {
      if (grid.status === "rejected") return;
      const rectangle = at(rectangles, index);
      for (const { originIndex, destinationIndex, ...answer } of grid.value) {
        const key = keyOf({ origin: at(rectangle.origins, originIndex), destination: at(rectangle.destinations, destinationIndex) });
        answers.set(key, answer);
        // Only a found route is kept: "unreachable" may also stand for a passing upstream fault.
        if (answer.status === "OK") {
          stored.push({ key, kind: "matrix", value: JSON.stringify([answer.distanceMeters, answer.durationSeconds]) });
        }
      }
    });
    this.write(stored);
    const failed = grids.find((grid) => grid.status === "rejected");
    if (failed !== undefined) throw failed.reason;
    return answers;
  }

  private readMatrix(keys: readonly string[]): ReadonlyMap<string, Answer> {
    const answers = new Map<string, Answer>();
    for (const [key, value] of this.readValues(keys)) {
      const answer = parseMatrixAnswer(value);
      if (answer !== undefined) answers.set(key, answer);
    }
    return answers;
  }

  private readValues(keys: readonly string[]): ReadonlyMap<string, string> {
    if (this.storeFailed) return new Map();
    try {
      return this.dependencies.store.read(keys, this.now());
    } catch (error) {
      this.fail(error);
      return new Map();
    }
  }

  private write(answers: readonly CachedAnswer[]): void {
    if (this.storeFailed || answers.length === 0) return;
    try {
      this.dependencies.store.write(answers, this.now());
    } catch (error) {
      this.fail(error);
    }
  }

  private fail(error: unknown): void {
    this.storeFailed = true;
    this.dependencies.onStoreError?.(error);
  }

  private now(): number {
    return this.dependencies.clock?.() ?? Date.now();
  }

  private digest(input: object): string {
    return createHmac("sha256", this.dependencies.keySecret)
      .update(JSON.stringify({ v: KEY_VERSION, ...input }))
      .digest("hex");
  }
}

function matrixPairs(request: MatrixRequest): Array<readonly [number, number]> {
  const count = request.coordinates.length;
  const firstDestination = request.firstIsOriginOnly === true ? 1 : 0;
  const pairs: Array<readonly [number, number]> = [];
  for (let origin = 0; origin < count; origin += 1) {
    for (let destination = firstDestination; destination < count; destination += 1) {
      pairs.push([origin, destination]);
    }
  }
  return pairs;
}

/** The same coordinate always gets the same id, and the id is all a key is made of. */
function placeId(coordinate: Coordinate): string {
  return JSON.stringify([coordinate.latitude, coordinate.longitude]);
}

function pairId(pair: PlacePair): string {
  return `${pair.origin}>${pair.destination}`;
}

function distinctPairs(pairs: readonly PlacePair[]): PlacePair[] {
  return [...new Map(pairs.map((pair) => [pairId(pair), pair])).values()];
}

function at<T>(list: readonly T[], index: number): T {
  return present(list[index]);
}

function present<T>(value: T | undefined): T {
  if (value === undefined) throw new Error("A matrix index or place is outside the request");
  return value;
}

function parseMatrixAnswer(value: string): Answer | undefined {
  const parsed = parseJson(value);
  if (!Array.isArray(parsed) || parsed.length !== 2) return undefined;
  const [distanceMeters, durationSeconds] = parsed as unknown[];
  if (!isNonNegative(distanceMeters) || !isNonNegative(durationSeconds)) return undefined;
  return { status: "OK", distanceMeters, durationSeconds };
}

function parseRoute(value: string | undefined, legCount: number): NormalizedRoute | undefined {
  if (value === undefined) return undefined;
  const parsed = parseJson(value);
  if (typeof parsed !== "object" || parsed === null) return undefined;
  const route = parsed as Partial<Record<keyof NormalizedRoute, unknown>>;
  if (!isNonNegative(route.distanceMeters) || !isNonNegative(route.durationSeconds)) return undefined;
  if (!Array.isArray(route.legs) || route.legs.length !== legCount) return undefined;
  return parsed as NormalizedRoute;
}

function parseJson(value: string): unknown {
  try {
    return JSON.parse(value);
  } catch {
    return undefined;
  }
}

function isNonNegative(value: unknown): value is number {
  return typeof value === "number" && Number.isFinite(value) && value >= 0;
}
