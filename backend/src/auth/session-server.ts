import Fastify from "fastify";
import { ApiError, errorBody } from "../errors.js";
import type { TokenBucketLimiter } from "../rate-limit.js";
import type { AnonymousSessions } from "./session.js";

/** Only nginx can reach this listener via the loopback ingress. Never log auth request bodies. */
export function sessionServer(sessions: Pick<AnonymousSessions, "issue">, limiter: TokenBucketLimiter) {
  const app = Fastify({ logger: false, bodyLimit: 16 * 1024, trustProxy: (_host, hop) => hop === 0 });
  const path = "/v3/auth/anonymous";
  app.addHook("onRequest", async (request, reply) => {
    reply.header("Cache-Control", "no-store");
    if (request.protocol !== "https" || request.url !== path) throw new ApiError("INVALID_ARGUMENT");
  });
  app.get(path, async () => ({ enabled: true }));
  app.post(path, async request => {
    if (!limiter.consume(request.ip)) throw new ApiError("RATE_LIMITED", { retryAfterSeconds: 30 });
    return sessions.issue(request.body);
  });
  app.setErrorHandler((error, _request, reply) => {
    const safe = error instanceof ApiError ? error : new ApiError("INVALID_ARGUMENT");
    if (safe.retryAfterSeconds) reply.header("Retry-After", String(safe.retryAfterSeconds));
    void reply.status(safe.statusCode).send(errorBody(safe));
  });
  return app;
}
