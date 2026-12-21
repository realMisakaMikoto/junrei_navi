import { createHmac } from "node:crypto";

/**
 * A key of its own for each use of the server's one stable secret (the IP HMAC key file), so that
 * no digest made for one use can be matched against those of another.
 */
export function deriveKey(secret: Uint8Array, purpose: string): Buffer {
  if (secret.byteLength < 32) throw new Error("The server secret must contain at least 32 bytes");
  return createHmac("sha256", secret).update(`anitabi:${purpose}`).digest();
}

/** Turns an anonymous uid into the key its daily quota is counted under; the uid is never stored. */
export function deviceQuotaKey(secret: Uint8Array): (uid: string) => string {
  const key = deriveKey(secret, "device-quota-v1");
  return (uid) => createHmac("sha256", key).update(uid).digest("hex");
}
