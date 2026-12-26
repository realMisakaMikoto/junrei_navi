import assert from "node:assert/strict";
import test from "node:test";
import { ApiError } from "../src/errors.js";
import { SourceFault, SourceGuard, type SourceFaultKind, type SourceGuardOptions } from "../src/web/source-guard.js";

const MINUTE = 60_000;
const CALL = { timeoutMillis: 4_000 };

function guardWithClock(options: SourceGuardOptions = {}) {
  let millis = 0;
  let date = "2026-12-26T10:00:00Z";
  const faults: string[] = [];
  const guard = new SourceGuard({
    clock: () => millis,
    now: () => new Date(date),
    sleep: async (wait) => {
      millis += wait;
    },
    onTrouble: (trouble) => faults.push(trouble),
    ...options,
  });
  return {
    guard,
    faults,
    advance: (wait: number) => {
      millis += wait;
    },
    setDate: (value: string) => {
      date = value;
    },
  };
}

const failWith = (kind: SourceFaultKind) => async (): Promise<never> => {
  throw new SourceFault(kind);
};

const hasCode = (code: string) => (error: unknown) => error instanceof ApiError && error.code === code;

async function fails(guard: SourceGuard, kind: SourceFaultKind): Promise<void> {
  await assert.rejects(guard.run(CALL, failWith(kind)), hasCode("UPSTREAM_UNAVAILABLE"));
}

test("a source that blocks us is left alone for half an hour, then twice as long", async () => {
  const { guard, faults, advance } = guardWithClock();
  await fails(guard, "blocked");
  assert.equal(guard.available, false);

  let asked = 0;
  await assert.rejects(
    guard.run(CALL, async () => {
      asked += 1;
    }),
    hasCode("UPSTREAM_UNAVAILABLE"),
  );
  assert.equal(asked, 0);

  advance(30 * MINUTE - 1);
  assert.equal(guard.available, false);
  advance(1);
  assert.equal(guard.available, true);

  await fails(guard, "blocked");
  advance(59 * MINUTE);
  assert.equal(guard.available, false);
  advance(MINUTE);
  assert.equal(guard.available, true);
  assert.deepEqual(faults, ["blocked", "blocked"]);
});

test("the pause never grows beyond a day, and an answer starts it over", async () => {
  const { guard, advance } = guardWithClock();
  for (let round = 0; round < 8; round += 1) {
    await fails(guard, "blocked");
    advance(24 * 60 * MINUTE);
    assert.equal(guard.available, true);
  }
  assert.equal(await guard.run(CALL, async () => "answer"), "answer");
  await fails(guard, "blocked");
  advance(30 * MINUTE);
  assert.equal(guard.available, true);
});

test("requests already under way do not lengthen the pause", async () => {
  const { guard, faults, advance } = guardWithClock();
  const blocked = failWith("blocked");
  await Promise.allSettled([guard.run(CALL, blocked), guard.run(CALL, blocked)]);
  assert.deepEqual(faults, ["blocked"]);
  advance(30 * MINUTE);
  assert.equal(guard.available, true);
});

test("three failures in a row pause the source for five minutes", async () => {
  const { guard, faults, advance } = guardWithClock();
  await fails(guard, "failed");
  await fails(guard, "changed");
  assert.equal(guard.available, true);
  await fails(guard, "failed");
  assert.equal(guard.available, false);
  advance(5 * MINUTE);
  assert.equal(guard.available, true);
  assert.deepEqual(faults, ["changed", "paused"]);
});

test("failing for want of time says nothing about the source, but other faults still do", async () => {
  const { guard, faults } = guardWithClock();
  const hurried = { timeoutMillis: 1_900 };
  for (let count = 0; count < 5; count += 1) {
    await assert.rejects(guard.run(hurried, failWith("failed")), hasCode("UPSTREAM_UNAVAILABLE"));
  }
  assert.equal(guard.available, true);
  assert.deepEqual(faults, []);
  await assert.rejects(guard.run(hurried, failWith("blocked")), hasCode("UPSTREAM_UNAVAILABLE"));
  assert.equal(guard.available, false);
  assert.deepEqual(faults, ["blocked"]);
});

test("an answer in between, also that there is no route, clears the failures", async () => {
  const { guard } = guardWithClock();
  await fails(guard, "failed");
  await fails(guard, "failed");
  await assert.rejects(
    guard.run(CALL, async () => {
      throw new ApiError("NO_ROUTE");
    }),
    hasCode("NO_ROUTE"),
  );
  await fails(guard, "failed");
  await fails(guard, "failed");
  assert.equal(guard.available, true);
});

test("an unexpected error counts as a failure and never reaches the caller as it is", async () => {
  const { guard } = guardWithClock();
  await assert.rejects(
    guard.run(CALL, async () => {
      throw new TypeError("not a route");
    }),
    hasCode("UPSTREAM_UNAVAILABLE"),
  );
});

test("the daily limits hold for everybody together and for one device, and end with the day", async () => {
  const limits = { startsPerSecond: 100, daily: 3, deviceDaily: 2 };
  const { guard, setDate } = guardWithClock({ limits });
  const ask = (device?: string): Promise<string> =>
    guard.run(device === undefined ? CALL : { ...CALL, device }, async () => "answer");
  await ask("a");
  await ask("a");
  await assert.rejects(ask("a"), hasCode("QUOTA_EXHAUSTED"));
  await ask("b");
  await assert.rejects(ask("b"), hasCode("QUOTA_EXHAUSTED"));
  await assert.rejects(ask(), hasCode("QUOTA_EXHAUSTED"));
  assert.equal(guard.available, true);
  setDate("2026-12-27T00:00:00Z");
  assert.equal(await ask("a"), "answer");
});

test("waiting in line takes from the time of a request, and too little left is no request", async () => {
  const limits = { startsPerSecond: 1, daily: 100, deviceDaily: 100 };
  const { guard } = guardWithClock({ limits });
  const times: number[] = [];
  const ask = (timeoutMillis: number): Promise<void> =>
    guard.run({ timeoutMillis }, async (left) => {
      times.push(left);
    });
  await ask(4_000);
  await ask(4_000);
  await assert.rejects(ask(1_500), hasCode("UPSTREAM_UNAVAILABLE"));
  assert.deepEqual(times, [4_000, 3_000]);
  assert.equal(guard.available, true);
});
