import assert from "node:assert/strict";
import { setTimeout as delay } from "node:timers/promises";
import { test } from "node:test";
import { AMAP_CONVERT_URL, AMAP_DISTANCE_URL, AmapRoutesClient, usageForMatrix } from "../src/amap/routes.js";
import type { Coordinate, NormalizedMatrix } from "../src/contract.js";
import { haversineMeters } from "../src/geo/distance.js";

type DistanceCall = Readonly<{ type: string | null; origins: string[]; destination: string | null }>;
type DistanceResult = Readonly<Record<string, unknown>>;

const NEAR: Coordinate[] = [
  { latitude: 30, longitude: 110 },
  { latitude: 30.01, longitude: 110 },
  { latitude: 30.01, longitude: 110.01 },
];
const FAR: Coordinate = { latitude: 30.2, longitude: 110 };

test("driving matrix batches origins by destination and runs its calls side by side", async () => {
  let active = 0;
  let maximumActive = 0;
  const { client, calls, conversionCalls } = distanceClient(async (call) => {
    active += 1;
    maximumActive = Math.max(maximumActive, active);
    await delay(2);
    active -= 1;
    return call.origins.map((_, index) => ({
      distance: String(100 + index),
      duration: String(10 + index),
      ignored: "must-not-pass-through",
    }));
  });

  const matrix = await client.matrix({ mode: "DRIVE", coordinates: NEAR, objective: "FASTEST" });
  assert.equal(calls.length, 3);
  assert.equal(maximumActive, 3);
  assert.equal(calls.every(({ type }) => type === "1"), true);
  const sent = NEAR.map(({ latitude, longitude }) => `${longitude},${latitude}`);
  assert.deepEqual(calls.map(({ destination }) => destination), sent);
  assert.deepEqual(calls.map(({ origins }) => origins), sent.map((place) => sent.filter((other) => other !== place)));
  assert.equal(conversionCalls(), 1);
  assert.equal(matrix.elements.length, 9);
  assert.deepEqual(matrix.elements[0], {
    originIndex: 0,
    destinationIndex: 0,
    status: "OK",
    distanceMeters: 0,
    durationSeconds: 0,
  });
  assert.equal(matrix.elements.every((element) => element.status === "OK"), true);
  assert.equal(JSON.stringify(matrix).includes("must-not-pass-through"), false);
});

test("driving keeps pairs without a road unreachable and rejects half an answer", async () => {
  const unreachable = distanceClient(async ({ origins }) => origins.map(() => ({ info: "no road" })));
  await assert.rejects(
    unreachable.client.matrix({ mode: "DRIVE", coordinates: NEAR, objective: "FASTEST" }),
    hasCode("NO_ROUTE"),
  );
  for (const results of [[], [{ distance: "5" }, { distance: "5" }]]) {
    const { client } = distanceClient(async () => results);
    await assert.rejects(
      client.matrix({ mode: "DRIVE", coordinates: NEAR, objective: "FASTEST" }),
      hasCode("UPSTREAM_UNAVAILABLE"),
    );
  }
});

test("a walking matrix measures each pair once and uses it in both directions", async () => {
  const { client, calls, conversionCalls } = distanceClient(async ({ origins }) =>
    origins.map((_, index) => ({ distance: String(1_000 + index), duration: String(800 + index) })));
  const request = { mode: "WALK", coordinates: NEAR, objective: "SHORTEST" } as const;
  const matrix = await client.matrix(request);

  assert.deepEqual(calls.map(({ type, origins }) => [type, origins.length]), [["3", 1], ["3", 2]]);
  assert.deepEqual(calls.map(({ destination }) => destination), ["110,30.01", "110.01,30.01"]);
  assert.equal(calls.length, usageForMatrix(request).distance);
  assert.equal(conversionCalls(), usageForMatrix(request).conversion);
  assert.deepEqual(pair(matrix, 1, 2), { distanceMeters: 1_001, durationSeconds: 801 });
  assert.equal(matrix.elements.length, 9);
  for (const { originIndex, destinationIndex } of matrix.elements) {
    assert.deepEqual(pair(matrix, originIndex, destinationIndex), pair(matrix, destinationIndex, originIndex));
  }
});

test("a bicycle matrix takes the walking length at a riding pace", async () => {
  const { client } = distanceClient(async ({ origins }) =>
    origins.map(() => ({ distance: "4200", duration: "3360" })));
  const matrix = await client.matrix({ mode: "BICYCLE", coordinates: NEAR, objective: "FASTEST" });
  assert.deepEqual(pair(matrix, 0, 1), { distanceMeters: 4_200, durationSeconds: 1_000 });
});

test("pairs too far to measure on foot are estimated and never sent", async () => {
  const { client, calls } = distanceClient(async ({ origins }) =>
    origins.map(() => ({ distance: "1500", duration: "1200" })));
  const near = NEAR[0] as Coordinate;
  const close = NEAR[1] as Coordinate;
  const matrix = await client.matrix({ mode: "WALK", coordinates: [near, close, FAR], objective: "FASTEST" });

  assert.equal(calls.length, 1);
  assert.deepEqual(pair(matrix, 0, 1), { distanceMeters: 1_500, durationSeconds: 1_200 });
  const estimate = pair(matrix, 0, 2);
  const straight = haversineMeters(near, FAR);
  assert.ok(Math.abs(estimate.distanceMeters - straight * 1.3) < straight * 0.01);
  assert.ok(Math.abs(estimate.durationSeconds - estimate.distanceMeters / 1.25) <= 1);
});

test("a pair AMap gives no length for is estimated instead of failing the order", async () => {
  for (const result of [{ info: "failed", code: "3" }, { distance: "-1", duration: "-1" }, { distance: "0" }, { distance: [] }]) {
    const { client } = distanceClient(async ({ origins }) => origins.map(() => result));
    const matrix = await client.matrix({ mode: "WALK", coordinates: NEAR, objective: "FASTEST" });
    const { distanceMeters, durationSeconds } = pair(matrix, 0, 1);
    assert.ok(distanceMeters > 1_400 && distanceMeters < 1_500, String(distanceMeters));
    assert.ok(durationSeconds > 1_100 && durationSeconds < 1_200, String(durationSeconds));
  }
  const refused = new AmapRoutesClient({
    ...CREDENTIALS,
    fetch: async (input) =>
      conversionResponse(new URL(String(input))) ?? Response.json({ status: "0", infocode: "20801" }),
  });
  const matrix = await refused.matrix({ mode: "WALK", coordinates: NEAR, objective: "FASTEST" });
  assert.equal(matrix.elements.every(({ status }) => status === "OK"), true);
});

test("an upstream failure is not hidden behind estimates", async () => {
  const { client } = distanceClient(async () => []);
  await assert.rejects(
    client.matrix({ mode: "WALK", coordinates: NEAR, objective: "FASTEST" }),
    hasCode("UPSTREAM_UNAVAILABLE"),
  );
  const exhausted = new AmapRoutesClient({
    ...CREDENTIALS,
    fetch: async (input) =>
      conversionResponse(new URL(String(input))) ?? Response.json({ status: "0", infocode: "10044" }),
  });
  await assert.rejects(
    exhausted.matrix({ mode: "BICYCLE", coordinates: NEAR, objective: "FASTEST" }),
    hasCode("QUOTA_EXHAUSTED"),
  );
});

test("the same place twice is no distance at all", async () => {
  const { client } = distanceClient(async ({ origins }) => origins.map(() => ({ distance: "0", duration: "0" })));
  const place = NEAR[0] as Coordinate;
  const matrix = await client.matrix({ mode: "WALK", coordinates: [place, place], objective: "FASTEST" });
  assert.deepEqual(pair(matrix, 0, 1), { distanceMeters: 0, durationSeconds: 0 });
});

const CREDENTIALS = { apiKey: "0".repeat(32), signingSecret: "1".repeat(32), requestStartsPerSecond: 1_000 } as const;

function distanceClient(answer: (call: DistanceCall) => Promise<readonly DistanceResult[]>): Readonly<{
  client: AmapRoutesClient;
  calls: DistanceCall[];
  conversionCalls: () => number;
}> {
  const calls: DistanceCall[] = [];
  let conversionCalls = 0;
  const client = new AmapRoutesClient({
    ...CREDENTIALS,
    fetch: async (input) => {
      const url = new URL(String(input));
      const converted = conversionResponse(url);
      if (converted !== undefined) {
        conversionCalls += 1;
        return converted;
      }
      assert.equal(`${url.origin}${url.pathname}`, AMAP_DISTANCE_URL);
      const call = {
        type: url.searchParams.get("type"),
        origins: (url.searchParams.get("origins") ?? "").split("|"),
        destination: url.searchParams.get("destination"),
      };
      calls.push(call);
      return Response.json({ status: "1", infocode: "10000", results: await answer(call) });
    },
  });
  return { client, calls, conversionCalls: () => conversionCalls };
}

/** Answers the conversion with the points themselves, so the distances show which points were sent. */
function conversionResponse(url: URL): Response | undefined {
  if (`${url.origin}${url.pathname}` !== AMAP_CONVERT_URL) return undefined;
  const locations = (url.searchParams.get("locations") ?? "").replaceAll("|", ";");
  return Response.json({ status: "1", infocode: "10000", locations });
}

function pair(matrix: NormalizedMatrix, originIndex: number, destinationIndex: number): {
  distanceMeters: number;
  durationSeconds: number;
} {
  const element = matrix.elements.find(
    (candidate) => candidate.originIndex === originIndex && candidate.destinationIndex === destinationIndex,
  );
  assert.ok(element?.distanceMeters !== undefined && element.durationSeconds !== undefined);
  return { distanceMeters: element.distanceMeters, durationSeconds: element.durationSeconds };
}

function hasCode(code: string): (error: unknown) => boolean {
  return (error) => typeof error === "object" && error !== null && "code" in error && error.code === code;
}
