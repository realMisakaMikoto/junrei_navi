import { randomBytes } from "node:crypto";
import { readFileSync } from "node:fs";
import { TokenBucketLimiter } from "../rate-limit.js";
import { FirebaseJwtVerifier } from "./firebase.js";
import { AnonymousSessions } from "./session.js";
import { sessionServer } from "./session-server.js";

// Same Firebase project and verifier as the route API, isolated from its ledger and provider keys.
const project = readFileSync("/run/secrets/project", "utf8").trim();
const key = readFileSync("/run/secrets/firebase_auth_key", "utf8").trim();
if (!key) throw new Error("Missing Firebase project key");
const sessions = new AnonymousSessions(key, new FirebaseJwtVerifier(project));
const limiter = new TokenBucketLimiter({ ipCapacity: 8, ipRefillPerSecond: 1 / 30, ipHmacKey: randomBytes(32) });
const app = sessionServer(sessions, limiter);
await app.listen({ host: "0.0.0.0", port: 8787 });
