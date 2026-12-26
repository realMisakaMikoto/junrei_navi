import assert from "node:assert/strict";
import { test } from "node:test";
import Database from "better-sqlite3";
import { ANSWER_CACHE_TABLE, SqliteAnswerStore, type AnswerStore } from "../src/cache/answer-store.js";
import type {
  Coordinate,
  MatrixRequest,
  NormalizedMatrixElement,
  NormalizedRoute,
  RouteRequest,
} from "../src/contract.js";
import type { MatrixGrid, MatrixGridProvider, RoutesProvider } from "../src/google/routes.js";
import { CachedGoogleRoutes } from "../src/routing/google-cache.js";
import { planRectangles } from "../src/routing/matrix-rectangles.js";

// Synthetic places; none of them is a real pilgrimage point.
const A = { latitude: 10.001, longitude: 20.001 };
const B = { latitude: 10.002, longitude: 20.004 };
const C = { latitude: 10.006, longitude: 20.003 };
const D = { latitude: 10.009, longitude: 20.008 };
const X = { latitude: 10.012, longitude: 20.0005 };
const E = { latitude: 10.015, longitude: 20.011 };
const SECRET = new Uint8Array(32).fill(9);
const DAY = 24 * 60 * 60 * 1_000;

test("a matrix asked again comes from the cache, with no Google call and no quota", async () => {
  const fixture = createFixture();
  const request = matrix([A, B, C, D]);
  const first = await fixture.cache.matrix(request, fixture.reserve);
  assert.deepEqual(fixture.reserved, [16]);
  assert.equal(fixture.google.grids.length, 1);

  const second = await fixture.cache.matrix(request, fixture.reserve);
  assert.deepEqual(fixture.reserved, [16]);
  assert.equal(fixture.google.grids.length, 1);
  assert.deepEqual(second, first);
  assert.deepEqual(first, { elements: squareAnswer([A, B, C, D]) });
});

test("a cold request asks Google for exactly the square it asked for before", async () => {
  const fixture = createFixture();
  await fixture.cache.matrix(matrix([A, B, C]), fixture.reserve);
  assert.deepEqual(fixture.google.grids, [{ mode: "WALK", origins: [A, B, C], destinations: [A, B, C] }]);
});

test("a new start with only the first point as an origin asks for its one row", async () => {
  const fixture = createFixture();
  await fixture.cache.matrix(matrix([A, B, C, D]), fixture.reserve);

  const answer = await fixture.cache.matrix(matrix([X, B, C, D], { firstIsOriginOnly: true }), fixture.reserve);
  assert.deepEqual(fixture.reserved, [16, 3]);
  assert.deepEqual(fixture.google.grids.at(-1), { mode: "WALK", origins: [X], destinations: [B, C, D] });
  const expected = squareAnswer([X, B, C, D]).filter((element) => element.destinationIndex !== 0);
  assert.deepEqual(answer, { elements: expected });
});

test("one place against several others costs one element each, and only once", async () => {
  const fixture = createFixture();
  const answer = await fixture.cache.fromFirst("DRIVE", [X, B, C, D], fixture.reserve);
  assert.deepEqual(fixture.google.grids, [{ mode: "DRIVE", origins: [X], destinations: [B, C, D] }]);
  assert.deepEqual(answer.map(({ originIndex, destinationIndex }) => [originIndex, destinationIndex]), [[0, 1], [0, 2], [0, 3]]);
  assert.deepEqual(await fixture.cache.fromFirst("DRIVE", [X, C, B], fixture.reserve), [
    { ...answer[1], destinationIndex: 1 },
    { ...answer[0], destinationIndex: 2 },
  ]);
  assert.deepEqual(fixture.reserved, [3]);
});

test("an old app's new start costs its row and column, not the whole square again", async () => {
  const fixture = createFixture();
  await fixture.cache.matrix(matrix([A, B, C, D]), fixture.reserve);

  const answer = await fixture.cache.matrix(matrix([X, B, C, D]), fixture.reserve);
  // Row X (4) and column X of the others (3): 7 elements instead of 16.
  assert.deepEqual(fixture.reserved, [16, 7]);
  assert.deepEqual(fixture.google.grids.slice(1), [
    { mode: "WALK", origins: [X], destinations: [X, B, C, D] },
    { mode: "WALK", origins: [B, C, D], destinations: [X] },
  ]);
  assert.deepEqual(answer, { elements: squareAnswer([X, B, C, D]) });
});

test("a stop added to a window asks only for what involves it", async () => {
  const fixture = createFixture();
  await fixture.cache.matrix(matrix([X, B, C, D], { firstIsOriginOnly: true }), fixture.reserve);

  const answer = await fixture.cache.matrix(matrix([X, B, C, D, E], { firstIsOriginOnly: true }), fixture.reserve);
  // E's row (4) and the others' column to E (4): 8 elements instead of the 20 of one rectangle.
  assert.deepEqual(fixture.reserved, [12, 8]);
  assert.deepEqual(fixture.google.grids.slice(1), [
    { mode: "WALK", origins: [E], destinations: [B, C, D, E] },
    { mode: "WALK", origins: [X, B, C, D], destinations: [E] },
  ]);
  const expected = squareAnswer([X, B, C, D, E]).filter((element) => element.destinationIndex !== 0);
  assert.deepEqual(answer, { elements: expected });
});

test("when one rectangle fails, the answers of the others are kept and only the failed part is asked again", async () => {
  const fixture = createFixture();
  await fixture.cache.matrix(matrix([A, B, C, D]), fixture.reserve);
  fixture.google.failWhen = (grid) => grid.origins.length > 1;
  await assert.rejects(fixture.cache.matrix(matrix([X, B, C, D]), fixture.reserve), /upstream/);
  fixture.google.failWhen = undefined;

  const answer = await fixture.cache.matrix(matrix([X, B, C, D]), fixture.reserve);
  // Row X came back the first time and is kept; only the failed column of the others is asked again.
  assert.deepEqual(fixture.reserved, [16, 7, 3]);
  assert.deepEqual(fixture.google.grids.at(-1), { mode: "WALK", origins: [B, C, D], destinations: [X] });
  assert.deepEqual(answer, { elements: squareAnswer([X, B, C, D]) });
});

test("whatever is cached, a matrix reserves what it asks, asks each needed pair once and answers as Google would", async () => {
  const random = seededRandom(12_345);
  // Eight synthetic places, so requests share many pairs and repeat places.
  const pool = Array.from({ length: 8 }, (_, index) => ({ latitude: 10 + index * 0.001, longitude: 20 + ((index * 3) % 8) * 0.001 }));
  const pick = (): Coordinate => ({ ...present(pool[Math.floor(random() * pool.length)]) });
  for (let run = 0; run < 60; run += 1) {
    const fixture = createFixture();
    for (let step = 0; step < 6; step += 1) {
      const places = Array.from({ length: 2 + Math.floor(random() * 9) }, pick);
      const firstIsOriginOnly = random() < 0.5;
      const first = firstIsOriginOnly ? 1 : 0;
      const before = { grids: fixture.google.grids.length, reserved: fixture.reserved.length };
      const answer = await fixture.cache.matrix(matrix(places, { firstIsOriginOnly }), fixture.reserve);

      const asked = fixture.google.grids.slice(before.grids).flatMap((grid) =>
        grid.origins.flatMap((origin) => grid.destinations.map((destination) => placePair(origin, destination)))
      );
      const needed = new Set(places.flatMap((origin) => places.slice(first).map((destination) => placePair(origin, destination))));
      const reserved = fixture.reserved.slice(before.reserved).reduce((total, units) => total + units, 0);
      assert.equal(reserved, asked.length, "what is reserved is what is asked");
      assert.equal(new Set(asked).size, asked.length, "no pair is asked twice");
      assert.ok(asked.every((pair) => needed.has(pair)), "only pairs of the request are asked");
      assert.ok(asked.length <= places.length * (places.length - first), "never more than without the cache");
      assert.deepEqual(answer, { elements: squareAnswer(places).filter((element) => element.destinationIndex >= first) });
    }
  }
});

test("rectangles never cost more than the one rectangle of every missing row and column", () => {
  const ids = ["a", "b", "c", "d"];
  const needed = ids.flatMap((origin) => ids.map((destination) => ({ origin, destination })));
  const scattered = [
    { origin: "a", destination: "b" },
    { origin: "c", destination: "d" },
  ];
  assert.deepEqual(planRectangles(scattered, needed), [{ origins: ["a", "c"], destinations: ["b", "d"] }]);
  assert.deepEqual(planRectangles([], needed), []);
  assert.deepEqual(planRectangles(needed, needed), [{ origins: ids, destinations: ids }]);
});

test("the same place given twice is asked about once and answered at both indices", async () => {
  const fixture = createFixture();
  const answer = await fixture.cache.matrix(matrix([A, B, { ...B }]), fixture.reserve);
  assert.deepEqual(fixture.reserved, [4]);
  assert.deepEqual(fixture.google.grids, [{ mode: "WALK", origins: [A, B], destinations: [A, B] }]);
  assert.deepEqual(answer, { elements: squareAnswer([A, B, B]) });
});

test("answers are kept per mode, and only routes that exist are kept", async () => {
  const fixture = createFixture();
  fixture.google.unreachable.add(placePair(A, B));
  const walk = await fixture.cache.matrix(matrix([A, B]), fixture.reserve);
  assert.deepEqual(walk.elements.find((element) => element.originIndex === 0 && element.destinationIndex === 1), {
    originIndex: 0,
    destinationIndex: 1,
    status: "UNREACHABLE",
  });
  fixture.google.unreachable.clear();

  await fixture.cache.matrix(matrix([A, B]), fixture.reserve);
  // Only A→B, the one that was unreachable, is asked again.
  assert.deepEqual(fixture.google.grids.at(-1), { mode: "WALK", origins: [A], destinations: [B] });
  await fixture.cache.matrix(matrix([A, B], { mode: "DRIVE" }), fixture.reserve);
  assert.deepEqual(fixture.google.grids.at(-1), { mode: "DRIVE", origins: [A, B], destinations: [A, B] });
  assert.deepEqual(fixture.reserved, [4, 1, 4]);
});

test("a matrix with no route between different places still has no route", async () => {
  const fixture = createFixture();
  fixture.google.unreachable.add(placePair(A, B));
  fixture.google.unreachable.add(placePair(B, A));
  await assert.rejects(fixture.cache.matrix(matrix([A, B]), fixture.reserve), hasCode("NO_ROUTE"));
  // The diagonal stays cached, A→B and B→A are asked again (as the one rectangle around them),
  // and the answer is still no route.
  await assert.rejects(fixture.cache.matrix(matrix([A, B]), fixture.reserve), hasCode("NO_ROUTE"));
  assert.deepEqual(fixture.reserved, [4, 4]);
  assert.deepEqual(fixture.google.grids.at(-1), { mode: "WALK", origins: [A, B], destinations: [B, A] });
});

test("a route asked again comes from the cache; other places or modes do not", async () => {
  const fixture = createFixture();
  const walk: RouteRequest = { mode: "WALK", locations: [A, B, C] };
  const first = await fixture.cache.route(walk, fixture.reserve);
  const second = await fixture.cache.route({ mode: "WALK", locations: [{ ...A }, { ...B }, { ...C }] }, fixture.reserve);
  assert.deepEqual(second, first);
  assert.equal(fixture.google.routes.length, 1);
  assert.deepEqual(fixture.reserved, [1]);

  await fixture.cache.route({ mode: "BICYCLE", locations: [A, B, C] }, fixture.reserve);
  await fixture.cache.route({ mode: "WALK", locations: [A, C, B] }, fixture.reserve);
  assert.equal(fixture.google.routes.length, 3);
  assert.deepEqual(fixture.reserved, [1, 1, 1]);
});

test("an answer is asked for again once it has expired", async () => {
  const fixture = createFixture();
  await fixture.cache.route({ mode: "DRIVE", locations: [A, B] }, fixture.reserve);
  await fixture.cache.matrix(matrix([A, B]), fixture.reserve);
  fixture.advance(30 * DAY - 1);
  await fixture.cache.route({ mode: "DRIVE", locations: [A, B] }, fixture.reserve);
  await fixture.cache.matrix(matrix([A, B]), fixture.reserve);
  assert.deepEqual(fixture.reserved, [1, 4]);

  fixture.advance(1);
  await fixture.cache.route({ mode: "DRIVE", locations: [A, B] }, fixture.reserve);
  await fixture.cache.matrix(matrix([A, B]), fixture.reserve);
  assert.deepEqual(fixture.reserved, [1, 4, 1, 4]);
});

test("no quota means no Google call and nothing new in the cache", async () => {
  const fixture = createFixture();
  const refuse = (): never => {
    throw Object.assign(new Error("quota"), { code: "QUOTA_EXHAUSTED" });
  };
  await assert.rejects(fixture.cache.matrix(matrix([A, B]), refuse), hasCode("QUOTA_EXHAUSTED"));
  await assert.rejects(fixture.cache.route({ mode: "WALK", locations: [A, B] }, refuse), hasCode("QUOTA_EXHAUSTED"));
  assert.equal(fixture.google.grids.length, 0);
  assert.equal(fixture.google.routes.length, 0);
  assert.equal(fixture.rows().length, 0);
});

test("the cache keeps keyed digests and numbers, never places", async () => {
  const fixture = createFixture();
  await fixture.cache.matrix(matrix([A, B]), fixture.reserve);
  const rows = fixture.rows();
  assert.equal(rows.length, 4);
  for (const row of rows) {
    assert.match(row.key, /^[0-9a-f]{64}$/);
    assert.equal(row.kind, "matrix");
    assert.doesNotMatch(row.value, /10\.00|20\.00/);
  }
  // Another server secret makes other keys, so a digest cannot be looked up without the secret.
  const other = new CachedGoogleRoutes({ google: fixture.google, store: fixture.store, keySecret: new Uint8Array(32).fill(1) });
  await other.matrix(matrix([A, B]), fixture.reserve);
  assert.equal(fixture.rows().length, 8);
});

test("a failing store is reported once, and every request then goes to Google as before", async () => {
  const google = new GridGoogle();
  let reports = 0;
  const reserved: number[] = [];
  const broken: AnswerStore = {
    read: () => {
      throw new Error("disk");
    },
    write: () => {
      throw new Error("disk");
    },
  };
  const cache = new CachedGoogleRoutes({ google, store: broken, keySecret: SECRET, onStoreError: () => (reports += 1) });
  const reserve = (units: number): void => {
    reserved.push(units);
  };
  const answer = await cache.matrix(matrix([A, B]), reserve);
  await cache.matrix(matrix([A, B]), reserve);
  await cache.route({ mode: "WALK", locations: [A, B] }, reserve);
  assert.deepEqual(answer, { elements: squareAnswer([A, B]) });
  assert.deepEqual(reserved, [4, 4, 1]);
  assert.equal(reports, 1);
});

test("stored answers that cannot be read are asked for again", async () => {
  const fixture = createFixture();
  await fixture.cache.matrix(matrix([A, B]), fixture.reserve);
  await fixture.cache.route({ mode: "WALK", locations: [A, B] }, fixture.reserve);
  fixture.database.prepare(`UPDATE ${ANSWER_CACHE_TABLE} SET value = '{broken'`).run();
  await fixture.cache.matrix(matrix([A, B]), fixture.reserve);
  await fixture.cache.route({ mode: "WALK", locations: [A, B] }, fixture.reserve);
  assert.deepEqual(fixture.reserved, [4, 1, 4, 1]);
});

test("pruning removes expired rows, then the ones closest to expiry past a kind's limit", () => {
  const database = new Database(":memory:");
  const store = new SqliteAnswerStore(database, { ttlMillis: 10, maxRows: { route: 2, matrix: 2 } });
  const key = (index: number): string => index.toString(16).padStart(64, "0");
  store.write([{ key: key(1), kind: "route", value: "1" }], 0);
  store.write([{ key: key(2), kind: "route", value: "2" }], 5);
  store.write([{ key: key(3), kind: "route", value: "3" }, { key: key(4), kind: "matrix", value: "4" }], 8);
  store.prune(9);
  // Route 1 is past the limit of two routes and goes first; matrix 4 stays.
  assert.deepEqual([...store.read([key(1), key(2), key(3), key(4)], 9).keys()], [key(2), key(3), key(4)]);
  store.write([{ key: key(5), kind: "matrix", value: "5" }], 16);
  store.prune(16);
  // Route 2 expired at 15.
  const left = database.prepare(`SELECT key FROM ${ANSWER_CACHE_TABLE} ORDER BY key`).all() as Array<{ key: string }>;
  assert.deepEqual(left.map((row) => row.key), [key(3), key(4), key(5)]);
  // What is removed is overwritten rather than left in a free page.
  assert.equal(database.pragma("secure_delete", { simple: true }), 1);
  assert.throws(() => store.read(["not-a-digest"], 0));
  store.close();
});

class GridGoogle implements RoutesProvider, MatrixGridProvider {
  readonly grids: MatrixGrid[] = [];
  readonly routes: RouteRequest[] = [];
  readonly unreachable = new Set<string>();
  failWhen: ((grid: MatrixGrid) => boolean) | undefined = undefined;

  async matrix(_request: MatrixRequest): Promise<never> {
    throw new Error("The cache asks for grids only");
  }

  async matrixGrid(grid: MatrixGrid): Promise<NormalizedMatrixElement[]> {
    this.grids.push({ mode: grid.mode, origins: [...grid.origins], destinations: [...grid.destinations] });
    if (this.failWhen?.(grid) === true) throw new Error("upstream");
    return grid.origins.flatMap((origin, originIndex) =>
      grid.destinations.map((destination, destinationIndex) =>
        this.unreachable.has(placePair(origin, destination))
          ? { originIndex, destinationIndex, status: "UNREACHABLE" as const }
          : { originIndex, destinationIndex, ...travel(origin, destination) }
      )
    );
  }

  async route(request: RouteRequest): Promise<NormalizedRoute> {
    this.routes.push(request);
    const legs = request.locations.slice(1).map((destination, index) => {
      const leg = travel(request.locations[index] ?? destination, destination);
      return { distanceMeters: leg.distanceMeters, durationSeconds: leg.durationSeconds, steps: [] };
    });
    return {
      distanceMeters: legs.reduce((sum, leg) => sum + leg.distanceMeters, 0),
      durationSeconds: legs.reduce((sum, leg) => sum + leg.durationSeconds, 0),
      encodedPolyline: `shape-${this.routes.length}`,
      legs,
    };
  }
}

/** What a fresh Google answer for the whole square would be, in request order. */
function squareAnswer(places: readonly Coordinate[]): NormalizedMatrixElement[] {
  return places.flatMap((origin, originIndex) =>
    places.map((destination, destinationIndex) => ({ originIndex, destinationIndex, ...travel(origin, destination) }))
  );
}

function travel(origin: Coordinate, destination: Coordinate) {
  const meters = Math.round(
    (Math.abs(origin.latitude - destination.latitude) + Math.abs(origin.longitude - destination.longitude)) * 100_000,
  );
  return { status: "OK" as const, distanceMeters: meters, durationSeconds: meters * 0.8 };
}

function placePair(origin: Coordinate, destination: Coordinate): string {
  return JSON.stringify([origin, destination]);
}

function matrix(
  coordinates: Coordinate[],
  options: { firstIsOriginOnly?: boolean; mode?: MatrixRequest["mode"] } = {},
): MatrixRequest {
  return {
    mode: options.mode ?? "WALK",
    coordinates,
    objective: "FASTEST",
    ...(options.firstIsOriginOnly === undefined ? {} : { firstIsOriginOnly: options.firstIsOriginOnly }),
  };
}

function createFixture() {
  let now = Date.parse("2026-12-21T00:00:00Z");
  const database = new Database(":memory:");
  const store = new SqliteAnswerStore(database, { ttlMillis: 30 * DAY });
  const google = new GridGoogle();
  const reserved: number[] = [];
  const cache = new CachedGoogleRoutes({ google, store, keySecret: SECRET, clock: () => now });
  return {
    cache,
    google,
    store,
    database,
    reserved,
    reserve: (units: number): void => {
      reserved.push(units);
    },
    advance: (millis: number): void => {
      now += millis;
    },
    rows: () => database.prepare(`SELECT key, kind, value FROM ${ANSWER_CACHE_TABLE}`).all() as Array<{
      key: string;
      kind: string;
      value: string;
    }>,
  };
}

function present<T>(value: T | undefined): T {
  assert.notEqual(value, undefined);
  return value as T;
}

/** A small linear congruential generator, so a failure can be run again. */
function seededRandom(seed: number): () => number {
  let state = seed;
  return () => {
    state = (Math.imul(state, 1_103_515_245) + 12_345) >>> 0;
    return state / 4_294_967_296;
  };
}

function hasCode(code: string): (error: unknown) => boolean {
  return (error) => typeof error === "object" && error !== null && "code" in error && error.code === code;
}
