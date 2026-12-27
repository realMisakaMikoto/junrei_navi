import assert from "node:assert/strict";
import test from "node:test";
import type { Coordinate } from "../src/contract.js";
import { metersToPath } from "../src/geo/distance.js";
import { thinShapes } from "../src/geo/thin.js";

/** A road that sways by about 11 m, with a sharp corner in the middle. */
const road = (points: number, from = 0): Coordinate[] =>
  Array.from({ length: points }, (_, index) => ({
    latitude: 30 + (index > points / 2 ? (index - points / 2) * 0.0003 : 0),
    longitude: 110 + (from + index) * 0.0003 + Math.sin(index / 20) * 0.0001,
  }));

test("shapes that are few enough stay as they are", () => {
  const shapes = [road(50), road(50, 49)];
  assert.equal(thinShapes(shapes, 100), shapes);
});

test("too many points are thinned within a few metres, and every shape keeps its ends", () => {
  const shapes = [road(3_000), [], road(1), road(2), road(3_000, 2_999)];
  const thinned = thinShapes(shapes, 2_000);
  assert.ok(thinned.reduce((total, shape) => total + shape.length, 0) <= 2_000);
  shapes.forEach((shape, index) => {
    assert.deepEqual(thinned[index]?.at(0), shape.at(0));
    assert.deepEqual(thinned[index]?.at(-1), shape.at(-1));
  });
  for (const point of shapes[0] ?? []) assert.ok(metersToPath(point, thinned[0] ?? []) < 5);
});

test("a shape that comes back to where it began keeps its way", () => {
  const there = road(500);
  const [thinned] = thinShapes([[...there, ...there.toReversed()]], 100);
  assert.ok((thinned?.length ?? 0) > 2);
  for (const point of there) assert.ok(metersToPath(point, thinned ?? []) < 20);
});
