import type { IncomingMessage } from "node:http";
import { request as httpsRequest } from "node:https";
import type { Socket, TcpNetConnectOpts } from "node:net";
import { performance } from "node:perf_hooks";
import { pipeline, Readable } from "node:stream";
import { connect as tlsConnect, type ConnectionOptions } from "node:tls";
import { createGunzip } from "node:zlib";

const HTTPS_PORT = 443;
const DEFAULT_SIZE = 4;
const DEFAULT_MAX_IDLE_MILLIS = 20_000;
const DEFAULT_ACTIVE_MILLIS = 10_000;
const DEFAULT_CONNECT_TIMEOUT_MILLIS = 8_000;
/** Node gives up on an address after 250 ms by default, which a slow but healthy one can need. */
const ADDRESS_ATTEMPT_MILLIS = 1_000;
const BODYLESS_STATUSES: readonly number[] = [204, 205, 304];
const MAX_STATUS = 599;
/** How Node names a connection the other side has already closed. */
const DROPPED_CONNECTION_CODES: readonly unknown[] = ["ECONNRESET", "ECONNABORTED", "EPIPE"];

/** Opens a connection and resolves once a request can be written to it. */
export type SocketConnector = (signal?: AbortSignal) => Promise<Socket>;

export type PreconnectPoolOptions = Readonly<{
  connect: SocketConnector;
  size?: number;
  /** How long a spare connection is kept before it is replaced or dropped. */
  maxIdleMillis?: number;
  /** How long after the last request spare connections are still replaced. */
  activeMillis?: number;
  connectTimeoutMillis?: number;
  clock?: () => number;
}>;

type SpareSocket = Readonly<{ socket: Socket; release: () => void }>;

/**
 * Keeps a few finished connections to a host that closes every connection after one answer, so a
 * request need not wait for a new handshake. Nothing is held open while no requests are made.
 */
export class PreconnectPool {
  private spares: readonly SpareSocket[] = [];
  private readonly opening = new Set<AbortController>();
  private readonly size: number;
  private readonly maxIdleMillis: number;
  private readonly activeMillis: number;
  private readonly connectTimeoutMillis: number;
  private readonly clock: () => number;
  private lastUsedAt = Number.NEGATIVE_INFINITY;
  private closed = false;

  constructor(private readonly options: PreconnectPoolOptions) {
    this.size = options.size ?? DEFAULT_SIZE;
    this.maxIdleMillis = options.maxIdleMillis ?? DEFAULT_MAX_IDLE_MILLIS;
    this.activeMillis = options.activeMillis ?? DEFAULT_ACTIVE_MILLIS;
    this.connectTimeoutMillis = options.connectTimeoutMillis ?? DEFAULT_CONNECT_TIMEOUT_MILLIS;
    this.clock = options.clock ?? (() => performance.now());
  }

  /** Hands over a spare connection if one is ready, and starts replacing it. */
  take(): Socket | undefined {
    this.lastUsedAt = this.clock();
    const socket = this.takeUsable();
    // Only a few host names are looked up at a time, so a request without a spare goes first.
    setImmediate(() => this.refill());
    return socket;
  }

  /** A connection outside the spares, for a request that found none. */
  connect(signal?: AbortSignal): Promise<Socket> {
    return this.options.connect(signal);
  }

  close(): void {
    this.closed = true;
    for (const controller of this.opening) controller.abort();
    const spares = this.spares;
    this.spares = [];
    for (const spare of spares) discard(spare);
  }

  private takeUsable(): Socket | undefined {
    while (true) {
      const [spare, ...rest] = this.spares;
      if (spare === undefined) return undefined;
      this.spares = rest;
      if (isUsable(spare.socket)) {
        spare.release();
        spare.socket.ref();
        return spare.socket;
      }
      discard(spare);
    }
  }

  private refill(): void {
    if (this.closed || this.clock() - this.lastUsedAt > this.activeMillis) return;
    for (let count = this.spares.length + this.opening.size; count < this.size; count += 1) {
      void this.openSpare();
    }
  }

  private async openSpare(): Promise<void> {
    const controller = new AbortController();
    const timeout = setTimeout(() => controller.abort(), this.connectTimeoutMillis);
    timeout.unref();
    this.opening.add(controller);
    try {
      const socket = await this.options.connect(controller.signal);
      if (this.closed) socket.destroy();
      else this.keep(socket);
    } catch {
      // A spare is only a head start. The request that needs a connection opens its own and
      // reports the failure, and the next one tries for spares again.
    } finally {
      clearTimeout(timeout);
      this.opening.delete(controller);
    }
  }

  private keep(socket: Socket): void {
    const drop = (): void => {
      this.spares = this.spares.filter((other) => other !== spare);
      discard(spare);
    };
    const expiry = setTimeout(() => {
      drop();
      this.refill();
    }, this.maxIdleMillis);
    expiry.unref();
    const spare: SpareSocket = {
      socket,
      release: () => {
        clearTimeout(expiry);
        socket.off("end", drop);
        socket.off("close", drop);
      },
    };
    socket.once("end", drop);
    socket.once("close", drop);
    socket.unref();
    this.spares = [...this.spares, spare];
  }
}

function discard(spare: SpareSocket): void {
  spare.release();
  spare.socket.destroy();
}

/** Bytes nobody asked for mean the host has already given up on the connection. */
function isUsable(socket: Socket): boolean {
  return !socket.destroyed && socket.writable && socket.readable && socket.readableLength === 0;
}

/** Certificate and host name are always verified; the socket is handed out only after that. */
export function tlsConnector(host: string, port = HTTPS_PORT): SocketConnector {
  // Node's typings leave the address-attempt time out of the TLS options, though it is passed on.
  const options: ConnectionOptions & TcpNetConnectOpts = {
    host,
    port,
    servername: host,
    ALPNProtocols: ["http/1.1"],
    rejectUnauthorized: true,
    autoSelectFamilyAttemptTimeout: ADDRESS_ATTEMPT_MILLIS,
  };
  return (signal) => socketReady(tlsConnect(options).setNoDelay(true), "secureConnect", signal);
}

export function socketReady(
  socket: Socket,
  readyEvent: "connect" | "secureConnect",
  signal?: AbortSignal,
): Promise<Socket> {
  // Stays for the life of the socket: an idle one has no other listener, and an unhandled socket
  // error would end the process. Whoever uses the socket still gets the error from its own listener.
  socket.on("error", () => undefined);
  return new Promise((resolve, reject) => {
    const settle = (finish: () => void): void => {
      socket.off(readyEvent, onReady);
      socket.off("close", onClose);
      signal?.removeEventListener("abort", onAbort);
      finish();
    };
    const onReady = (): void => settle(() => resolve(socket));
    const onClose = (): void => settle(() => reject(new Error("The connection closed before it was ready")));
    const onAbort = (): void => {
      socket.destroy();
    };
    socket.once(readyEvent, onReady);
    socket.once("close", onClose);
    signal?.addEventListener("abort", onAbort, { once: true });
    if (signal?.aborted === true) onAbort();
  });
}

/** A `fetch` for GET requests to one HTTPS origin that starts on a spare connection when it can. */
export function preconnectingFetch(origin: string, pool: PreconnectPool): typeof fetch {
  return async (input, init) => {
    const url = permittedUrl(input, init, origin);
    const signal = init?.signal ?? undefined;
    signal?.throwIfAborted();
    const headers = { ...Object.fromEntries(new Headers(init?.headers)), "accept-encoding": "gzip" };
    const spare = pool.take();
    if (spare !== undefined) {
      try {
        return toResponse(await exchange(url, headers, signal, spare));
      } catch (error) {
        // The host may have dropped the spare as the request went out; a GET is safe to send again.
        if (!isDroppedConnection(error)) throw error;
      }
    }
    return toResponse(await exchange(url, headers, signal, await pool.connect(signal)));
  };
}

function isDroppedConnection(error: unknown): boolean {
  return error instanceof Error && "code" in error && DROPPED_CONNECTION_CODES.includes(error.code);
}

function permittedUrl(input: Parameters<typeof fetch>[0], init: RequestInit | undefined, origin: string): URL {
  if (typeof input !== "string" && !(input instanceof URL)) {
    throw new TypeError("Only a URL can be fetched on a spare connection");
  }
  const url = new URL(input);
  if (url.protocol !== "https:" || url.origin !== origin) {
    throw new TypeError("The spare connections belong to another origin");
  }
  if ((init?.method ?? "GET") !== "GET" || (init?.body ?? null) !== null) {
    throw new TypeError("Only GET requests without a body can use a spare connection");
  }
  return url;
}

function exchange(
  url: URL,
  headers: Readonly<Record<string, string>>,
  signal: AbortSignal | undefined,
  socket: Socket,
): Promise<IncomingMessage> {
  return new Promise((resolve, reject) => {
    const request = httpsRequest({
      method: "GET",
      host: url.hostname,
      // Without an agent Node assumes port 80 and would say so in the Host header.
      port: url.port === "" ? HTTPS_PORT : Number(url.port),
      defaultPort: HTTPS_PORT,
      path: `${url.pathname}${url.search}`,
      headers,
      createConnection: () => socket,
      ...(signal === undefined ? {} : { signal }),
    });
    request.once("response", resolve);
    // Node emits neither an answer nor an error when the host switches protocols.
    request.once("upgrade", (_message, upgraded) => {
      upgraded.destroy();
      reject(new Error("The host answered by switching protocols"));
    });
    // Whatever else may end a request, it must not be waited for after that.
    request.once("close", () => reject(new Error("The request ended without an answer")));
    // Also catches errors after the answer began; the body stream reports those to its reader.
    request.on("error", reject);
    request.end();
  });
}

function toResponse(message: IncomingMessage): Response {
  const status = message.statusCode ?? 0;
  if (status < 200 || (status >= 300 && status < 400) || status > MAX_STATUS) {
    message.destroy();
    throw new Error("The host answered with a redirect or an unusable status");
  }
  const headers = new Headers();
  for (const [name, value] of Object.entries(message.headers)) {
    if (value !== undefined) headers.set(name, Array.isArray(value) ? value.join(", ") : value);
  }
  if (BODYLESS_STATUSES.includes(status)) {
    message.resume();
    return new Response(null, { status, headers });
  }
  const encoding = message.headers["content-encoding"]?.toLowerCase() ?? "identity";
  if (encoding !== "gzip") {
    if (encoding !== "identity") {
      message.destroy();
      throw new Error("The host answered in an encoding that was not asked for");
    }
    return new Response(webBody(message), { status, headers });
  }
  // The length and encoding describe the compressed bytes, not the body handed on.
  headers.delete("content-encoding");
  headers.delete("content-length");
  const unzipped = pipeline(message, createGunzip(), () => undefined);
  return new Response(webBody(unzipped), { status, headers });
}

function webBody(stream: Readable): ReadableStream<Uint8Array> {
  return Readable.toWeb(stream) as ReadableStream<Uint8Array>;
}
