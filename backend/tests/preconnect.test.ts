import assert from "node:assert/strict";
import { createServer, type IncomingMessage, type RequestListener, type Server } from "node:http";
import { connect as netConnect, type AddressInfo, type Socket } from "node:net";
import { setTimeout as delay } from "node:timers/promises";
import { test, type TestContext } from "node:test";
import { gzipSync } from "node:zlib";
import {
  PreconnectPool,
  preconnectingFetch,
  socketReady,
  type PreconnectPoolOptions,
} from "../src/upstream/preconnect.js";

const ORIGIN = "https://upstream.test";

test("a request goes out on a connection that was already open", async (t) => {
  const host = await startHost(t);
  const pool = host.pool({ size: 2 });
  const fetchOnSpare = preconnectingFetch(ORIGIN, pool);

  assert.deepEqual(await (await fetchOnSpare(`${ORIGIN}/first?a=1`)).json(), { path: "/first?a=1" });
  await eventually(() => host.opened() === 3);
  const openedBefore = host.opened();
  const response = await fetchOnSpare(`${ORIGIN}/second`, { headers: { accept: "application/json" } });
  assert.deepEqual(await response.json(), { path: "/second" });

  assert.equal(host.requests.length, 2);
  assert.equal(host.requests[1]?.headers.host, "upstream.test");
  assert.equal(host.requests[1]?.headers.accept, "application/json");
  assert.ok(host.requestPorts[1] !== undefined && host.requestPorts[1] !== host.requestPorts[0]);
  assert.ok(host.portsInOrder.slice(0, openedBefore).includes(host.requestPorts[1]));
});

test("spares the host has closed are dropped and never sent a request", async (t) => {
  const host = await startHost(t);
  const pool = host.pool({ size: 2 });
  pool.take();
  await eventually(() => host.opened() === 2);
  await delay(10);
  host.closeConnections();
  await delay(20);
  assert.equal(pool.take(), undefined);
});

test("a request that fails on a spare is sent once more on a new connection", async (t) => {
  let requests = 0;
  const host = await startHost(t, (request, response) => {
    requests += 1;
    if (requests === 1) request.socket.destroy();
    else response.end("{}");
  });
  const pool = host.pool({ size: 1 });
  pool.take();
  await eventually(() => host.opened() === 1);
  await delay(10);
  const response = await preconnectingFetch(ORIGIN, pool)(`${ORIGIN}/`);
  assert.equal(response.status, 200);
  await response.text();
  assert.equal(requests, 2);
});

test("a request that fails on its own new connection is not repeated", async (t) => {
  const host = await startHost(t, (request) => request.socket.destroy());
  const pool = host.pool({ size: 0 });
  await assert.rejects(preconnectingFetch(ORIGIN, pool)(`${ORIGIN}/`));
  assert.equal(host.requests.length, 1);
});

test("old spares are replaced while requests are recent and then left to run out", async (t) => {
  let now = 0;
  const host = await startHost(t);
  const pool = host.pool({ size: 1, maxIdleMillis: 25, activeMillis: 1_000, clock: () => now });
  pool.take();
  await eventually(() => host.opened() >= 3);
  now = 5_000;
  await delay(60);
  const openedWhenQuiet = host.opened();
  await delay(60);
  assert.equal(host.opened(), openedWhenQuiet);
  assert.equal(host.connected(), 0);
});

test("a request without a spare opens its own connection before any spare", async () => {
  const opened: string[] = [];
  const pool = new PreconnectPool({
    size: 2,
    connect: async (signal) => {
      opened.push(signal === undefined ? "own" : "spare");
      throw new Error("refused");
    },
  });
  await assert.rejects(preconnectingFetch(ORIGIN, pool)(`${ORIGIN}/`));
  await delay(10);
  assert.deepEqual(opened, ["own", "spare", "spare"]);
  pool.close();
});

test("a pool never holds more connections than its size", async (t) => {
  const host = await startHost(t);
  const pool = host.pool({ size: 3 });
  pool.take();
  pool.take();
  pool.take();
  await eventually(() => host.opened() === 3);
  await delay(20);
  assert.equal(host.opened(), 3);
});

test("closing the pool drops spares, abandons handshakes and opens nothing more", async (t) => {
  const host = await startHost(t);
  const pool = host.pool({ size: 2 });
  pool.take();
  await eventually(() => host.opened() === 2);
  await delay(10);
  pool.close();
  await eventually(() => host.connected() === 0);
  assert.equal(pool.take(), undefined);
  await delay(20);
  assert.equal(host.opened(), 2);

  let abandoned = false;
  const stuck = new PreconnectPool({
    size: 1,
    connect: (signal) => new Promise((_resolve, reject) => {
      signal?.addEventListener("abort", () => {
        abandoned = true;
        reject(new Error("aborted"));
      });
    }),
  });
  stuck.take();
  await delay(5);
  stuck.close();
  assert.equal(abandoned, true);
});

test("failing handshakes are not retried until the next request", async () => {
  let attempts = 0;
  const pool = new PreconnectPool({
    size: 2,
    connect: async () => {
      attempts += 1;
      throw new Error("refused");
    },
  });
  pool.take();
  await delay(20);
  assert.equal(attempts, 2);
  pool.take();
  await delay(20);
  assert.equal(attempts, 4);
  pool.close();
});

test("an abort ends a request before the answer and while the body is read", async (t) => {
  const host = await startHost(t, (request, response) => {
    if (request.url === "/silent") return;
    response.writeHead(200, { "content-length": "10" });
    response.write("half");
  });
  const fetchOnSpare = preconnectingFetch(ORIGIN, host.pool({ size: 1 }));
  await assert.rejects(fetchOnSpare(`${ORIGIN}/silent`, { signal: AbortSignal.timeout(30) }));
  const response = await fetchOnSpare(`${ORIGIN}/half`, { signal: AbortSignal.timeout(60) });
  await assert.rejects(response.text());
  await assert.rejects(fetchOnSpare(`${ORIGIN}/`, { signal: AbortSignal.abort() }));
  assert.equal(host.requests.filter(({ url }) => url === "/").length, 0);
});

test("a body the host cuts short is an error, not a short answer", async (t) => {
  const host = await startHost(t, (request, response) => {
    response.writeHead(200, { "content-length": "10" });
    response.write("half", () => request.socket.destroy());
  });
  const response = await preconnectingFetch(ORIGIN, host.pool({ size: 0 }))(`${ORIGIN}/`);
  await assert.rejects(response.text());
});

test("compressed answers are unpacked and a cancelled body frees its connection", async (t) => {
  const text = JSON.stringify({ text: "x".repeat(50_000) });
  const host = await startHost(t, (request, response) => {
    assert.equal(request.headers["accept-encoding"], "gzip");
    const body = gzipSync(text);
    response.writeHead(200, { "content-encoding": "gzip", "content-length": String(body.byteLength) });
    response.end(body);
  });
  const fetchOnSpare = preconnectingFetch(ORIGIN, host.pool({ size: 0 }));
  const response = await fetchOnSpare(`${ORIGIN}/`);
  assert.equal(response.headers.get("content-length"), null);
  assert.equal(await response.text(), text);
  await (await fetchOnSpare(`${ORIGIN}/`)).body?.cancel();
  await eventually(() => host.connected() === 0);
});

test("a broken compressed body is an error", async (t) => {
  const host = await startHost(t, (_request, response) => {
    response.writeHead(200, { "content-encoding": "gzip" });
    response.end("not gzip");
  });
  const response = await preconnectingFetch(ORIGIN, host.pool({ size: 0 }))(`${ORIGIN}/`);
  await assert.rejects(response.text());
});

test("redirects and unrequested encodings are refused without a second request", async (t) => {
  const host = await startHost(t, (request, response) => {
    if (request.url === "/moved") response.writeHead(302, { location: "https://elsewhere.test/" });
    else response.writeHead(200, { "content-encoding": "br" });
    response.end();
  });
  const pool = host.pool({ size: 1 });
  pool.take();
  await eventually(() => host.opened() === 1);
  await delay(10);
  const fetchOnSpare = preconnectingFetch(ORIGIN, pool);
  await assert.rejects(fetchOnSpare(`${ORIGIN}/moved`), /redirect/);
  await assert.rejects(fetchOnSpare(`${ORIGIN}/br`), /encoding/);
  assert.equal(host.requests.length, 2);
});

test("an answer that cannot be used is refused at once and not asked for again", async (t) => {
  const answers: Readonly<Record<string, string>> = {
    "/switch": "HTTP/1.1 101 Switching Protocols\r\nupgrade: other\r\nconnection: upgrade\r\n\r\n",
    "/status": "HTTP/1.1 999 Odd\r\ncontent-length: 0\r\n\r\n",
    "/garbled": "HTTP/1.1 200 OK\r\nbroken header\r\n\r\n",
  };
  const host = await startHost(t, (request) => request.socket.end(answers[request.url ?? ""]));
  const pool = host.pool({ size: 1 });
  pool.take();
  for (const [index, path] of Object.keys(answers).entries()) {
    // Every request takes the spare and has the next one opened.
    await eventually(() => host.opened() === index + 1);
    await delay(10);
    await assert.rejects(preconnectingFetch(ORIGIN, pool)(`${ORIGIN}${path}`));
  }
  await delay(20);
  assert.deepEqual(host.requests.map(({ url }) => url), Object.keys(answers));
});

test("only plain GET requests to the pool's own HTTPS origin are sent", async () => {
  const pool = new PreconnectPool({ connect: async () => assert.fail("must not connect") });
  const fetchOnSpare = preconnectingFetch(ORIGIN, pool);
  await assert.rejects(fetchOnSpare("https://elsewhere.test/"), TypeError);
  await assert.rejects(fetchOnSpare("http://upstream.test/"), TypeError);
  await assert.rejects(fetchOnSpare(`${ORIGIN}/`, { method: "POST" }), TypeError);
  await assert.rejects(fetchOnSpare(new Request(`${ORIGIN}/`)), TypeError);
  pool.close();
});

type Host = Readonly<{
  requests: IncomingMessage[];
  requestPorts: Array<number | undefined>;
  portsInOrder: Array<number | undefined>;
  opened: () => number;
  connected: () => number;
  closeConnections: () => void;
  pool: (options: Omit<PreconnectPoolOptions, "connect">) => PreconnectPool;
}>;

/** A plain local host that, like AMap, closes every connection after one answer. */
async function startHost(t: TestContext, answer: RequestListener = echoPath): Promise<Host> {
  const requests: IncomingMessage[] = [];
  const requestPorts: Array<number | undefined> = [];
  const portsInOrder: Array<number | undefined> = [];
  const sockets = new Set<Socket>();
  const pools: PreconnectPool[] = [];
  const server: Server = createServer((request, response) => {
    requests.push(request);
    requestPorts.push(request.socket.remotePort);
    response.setHeader("connection", "close");
    answer(request, response);
  });
  server.on("connection", (socket: Socket) => {
    portsInOrder.push(socket.remotePort);
    sockets.add(socket);
    socket.once("close", () => sockets.delete(socket));
  });
  await new Promise<void>((resolve) => server.listen(0, "127.0.0.1", resolve));
  const { port } = server.address() as AddressInfo;
  t.after(() => {
    for (const pool of pools) pool.close();
    for (const socket of sockets) socket.destroy();
    return new Promise<void>((resolve) => server.close(() => resolve()));
  });
  return {
    requests,
    requestPorts,
    portsInOrder,
    opened: () => portsInOrder.length,
    connected: () => sockets.size,
    closeConnections: () => {
      for (const socket of sockets) socket.destroy();
    },
    pool: (options) => {
      const pool = new PreconnectPool({
        ...options,
        connect: (signal) => socketReady(netConnect({ host: "127.0.0.1", port }), "connect", signal),
      });
      pools.push(pool);
      return pool;
    },
  };
}

function echoPath(request: IncomingMessage, response: Parameters<RequestListener>[1]): void {
  response.setHeader("content-type", "application/json");
  response.end(JSON.stringify({ path: request.url }));
}

async function eventually(condition: () => boolean): Promise<void> {
  const deadline = performance.now() + 2_000;
  while (!condition()) {
    if (performance.now() > deadline) assert.fail("The expected state was not reached in time");
    await delay(2);
  }
}
