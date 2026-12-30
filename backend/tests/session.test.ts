import assert from "node:assert/strict";
import { test } from "node:test";
import { AnonymousSessions } from "../src/auth/session.js";
import { sessionServer } from "../src/auth/session-server.js";
import { TokenBucketLimiter } from "../src/rate-limit.js";
import { ApiError } from "../src/errors.js";

const url = "/v3/auth/anonymous";
const headers = { "x-forwarded-proto": "https", "x-forwarded-for": "192.0.2.1" };

function makeServer() {
  const sessions = new AnonymousSessions("test", { verify: async () => "uid" }, async () =>
    Response.json({ idToken: "id", refreshToken: "opaque", expiresIn: "3600" }));
  return sessionServer(sessions, new TokenBucketLimiter({
    ipCapacity: 1, ipRefillPerSecond: 0.001, ipHmacKey: new Uint8Array(32),
  }));
}

test("the session listener exposes only its HTTPS resource, without caching or reflecting inputs", async t => {
  const app = makeServer();
  t.after(() => app.close());
  const enabled = await app.inject({ url, headers });
  assert.equal(enabled.statusCode, 200);
  assert.equal(enabled.headers["cache-control"], "no-store");
  assert.deepEqual(enabled.json(), { enabled: true });
  for (const response of [
    await app.inject({ url }),
    await app.inject({ url: url + "?refresh=private", headers }),
    await app.inject({ url: "/v3/routes", headers }),
    await app.inject({ method: "POST", url, headers, payload: { uid: "private" } }),
    await app.inject({ method: "POST", url, headers: { ...headers, "content-type": "application/json" }, payload: "{private" }),
    await app.inject({ method: "POST", url, headers, payload: { refresh: "private".repeat(3000) } }),
  ]) {
    assert.equal(response.statusCode, 400);
    assert.equal(response.headers["cache-control"], "no-store");
    assert.equal(response.json().error.code, "INVALID_ARGUMENT");
    assert.doesNotMatch(response.body, /private/);
  }
});

test("session POSTs share a per-client budget across login and refresh, without blocking discovery", async t => {
  const app = makeServer();
  t.after(() => app.close());
  const signup = await app.inject({ method: "POST", url, headers, payload: {} });
  assert.equal(signup.statusCode, 200);
  assert.equal(signup.headers["cache-control"], "no-store");
  assert.deepEqual(signup.json(), { token: "id", refresh: "opaque", lifetime: 3600 });
  const limited = await app.inject({ method: "POST", url, headers, payload: {refresh: "opaque"} });
  assert.equal(limited.statusCode, 429);
  assert.equal(limited.headers["retry-after"], "30");
  assert.equal(limited.json().error.code, "RATE_LIMITED");
  assert.equal((await app.inject({ url, headers })).statusCode, 200);
  const other = await app.inject({
    method: "POST", url, headers: { ...headers, "x-forwarded-for": "192.0.2.2" }, payload: {},
  });
  assert.equal(other.statusCode, 200);
});

test("anonymous login and refresh go only to fixed endpoints and verify both ID tokens", async () => {
  const checked: string[] = [];
  const session = new AnonymousSessions("test", {
    verify: async token => { checked.push(token); return "uid"; },
  }, async (input, options) => {
    assert.equal(options?.redirect, "error");
    if (!checked.length) {
      assert.equal(input, "https://identitytoolkit.googleapis.com/v1/accounts:signUp?key=test");
      assert.equal(options?.body, '{"returnSecureToken":true}');
      return Response.json({ idToken: "a", refreshToken: "b", expiresIn: "3600" });
    }
    assert.equal(input, "https://securetoken.googleapis.com/v1/token?key=test");
    assert.equal(String(options?.body), "grant_type=refresh_token&refresh_token=b");
    return Response.json({ id_token: "c", refresh_token: "d", expires_in: "3600" });
  });
  assert.deepEqual(await session.issue({}), {token: "a", refresh: "b", lifetime: 3600});
  assert.deepEqual(await session.issue({refresh:"b"}), {token: "c", refresh: "d", lifetime: 3600});
  assert.deepEqual(checked, ["a","c"]);
});

test("invalid requests, disabled credentials and unverified tokens never result in new accounts", async () => {
  let requests = 0;
  const session = new AnonymousSessions("test", {
    verify: async () => { throw new ApiError("UNAUTHENTICATED"); },
  }, async () => ++requests === 1 ? new Response("private", {status: 400})
    : Response.json({ id_token: "bad", refresh_token: "bad", expires_in: 3600 }));
  for (const body of [null, [], {refresh:""}, {uid:"old"}, {refresh:"abc",url:"bad"}]) {
    await assert.rejects(session.issue(body), {code:"INVALID_ARGUMENT"});
  }
  for (let i = 0; i < 2; i++) await assert.rejects(session.issue({refresh:"abc"}), {code:"UNAUTHENTICATED"});
  assert.equal(requests, 2);
});

test("unavailable upstreams and malformed renewals never leak a credential or create an account", async () => {
  const failures = [
    () => new Response("private", { status: 503 }),
    () => Response.json({ id_token: "id", refresh_token: "", expires_in: 3600 }),
    () => Response.json({ id_token: "id", refresh_token: "new", expires_in: 7200 }),
    () => { throw new Error("private"); },
  ];
  for (const failure of failures) {
    let attempts = 0;
    const sessions = new AnonymousSessions("private", { verify: async () => "uid" }, async input => {
      assert.equal(new URL(String(input)).hostname, "securetoken.googleapis.com");
      attempts++;
      return failure();
    });
    await assert.rejects(sessions.issue({ refresh: "private" }), (error: unknown) => {
      assert.ok(error instanceof ApiError);
      assert.equal(error.code, "UPSTREAM_UNAVAILABLE");
      assert.doesNotMatch(String(error), /private/);
      return true;
    });
    assert.equal(attempts, 1);
  }
});
