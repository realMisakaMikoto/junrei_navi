import assert from "node:assert/strict";
import { test } from "node:test";
import { latencyBucket } from "../src/logging.js";

test("request times fall into buckets that tell slow requests apart", () => {
  const cases = [
    [0, "lt_100ms"],
    [99.9, "lt_100ms"],
    [100, "100_499ms"],
    [500, "500_1999ms"],
    [2_000, "2000_4999ms"],
    [5_000, "5000_9999ms"],
    [9_999.9, "5000_9999ms"],
    [10_000, "gte_10000ms"],
  ] as const;
  for (const [milliseconds, bucket] of cases) assert.equal(latencyBucket(milliseconds), bucket);
});
