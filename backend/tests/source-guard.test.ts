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
  const { guard, faults, advance } = guardWithClock();
  const hurried = { timeoutMillis: 1_900 };
  for (let count = 0; count < 5; count += 1) {
    await assert.rejects(guard.run(hurried, failWith("failed")), hasCode("UPSTREAM_UNAVAILABLE"));
    advance(1_000);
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

test("a used-up quota is refused at once, without waiting in line or taking a start", async () => {
  const sleeps: number[] = [];
  const { guard } = guardWithClock({
    limits: { startsPerSecond: 1, daily: 1, deviceDaily: 1 },
    sleep: async (wait) => {
      sleeps.push(wait);
    },
  });
  await guard.run(CALL, async () => "answer");
  for (let count = 0; count < 10; count += 1) {
    await assert.rejects(guard.run(CALL, async () => "answer"), hasCode("QUOTA_EXHAUSTED"));
  }
  assert.deepEqual(sleeps, []);
});

test("in a crowd, those whose turn would come too late are refused at once", async () => {
  const { guard, advance } = guardWithClock({ sleep: () => new Promise(() => undefined) });
  let started = 0;
  let refused = 0;
  for (let count = 0; count < 12; count += 1) {
    void guard.run(CALL, async () => {
      started += 1;
    }).catch((error: unknown) => {
      if (hasCode("UPSTREAM_UNAVAILABLE")(error)) refused += 1;
    });
  }
  await new Promise((resolve) => setImmediate(resolve));
  // Two start in each of the seconds 0, 1 and 2; a start after 3 seconds leaves too little time.
  assert.equal(started, 2);
  assert.equal(refused, 6);
  advance(3_000);
  assert.equal(guard.available, true);
});

test("those who come later do not push out a request that was let in before them", async () => {
  // The first three hold all the places, and the fourth waits for one of them.
  const sleepers: Array<() => void> = [];
  const { guard, advance } = guardWithClock({
    limits: { startsPerSecond: 4, daily: 100, deviceDaily: 100 },
    sleep: () => new Promise((resolve) => sleepers.push(resolve)),
  });
  const settle = (): Promise<void> => new Promise((resolve) => setImmediate(resolve));
  const under = Array.from({ length: 3 }, () => Promise.withResolvers<string>());
  const running = under.map((answer) => guard.run(CALL, () => answer.promise));
  const fourth = guard.run({ timeoutMillis: 2_500 }, async () => "fourth");
  await settle();
  const later = Array.from({ length: 8 }, () => guard.run({ timeoutMillis: 9_000 }, async () => "later"));
  advance(900);
  under[0]?.resolve("first");
  assert.equal(await fourth, "fourth");
  under.slice(1).forEach((answer) => answer.resolve("done"));
  await Promise.all(running);
  while (sleepers.length > 0 || await Promise.race([Promise.all(later).then(() => false), settle().then(() => true)])) {
    advance(1_000);
    sleepers.splice(0).forEach((wake) => wake());
    await settle();
  }
  assert.deepEqual(await Promise.all(later), Array.from({ length: 8 }, () => "later"));
});

test("a request that only just has its time is still let in when nobody is before it", async () => {
  const { guard } = guardWithClock();
  assert.equal(await guard.run({ timeoutMillis: 1_000 }, async () => "answer"), "answer");
});

test("parts of an answer say nothing about the source until the caller does", async () => {
  const { guard } = guardWithClock({ limits: { startsPerSecond: 100, daily: 100, deviceDaily: 100 } });
  const part = (): Promise<string> => guard.run(CALL, async () => "part", { isWholeAnswer: false });
  for (let count = 0; count < 2; count += 1) {
    await part();
    guard.noteFault("changed");
  }
  await part();
  guard.noteAnswer();
  for (let count = 0; count < 2; count += 1) {
    await part();
    guard.noteFault("changed");
  }
  assert.equal(guard.available, true);
  await part();
  guard.noteFault("changed");
  assert.equal(guard.available, false);
});
