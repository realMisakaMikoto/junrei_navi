import { createHash, timingSafeEqual } from "node:crypto";
import { ApiError } from "../errors.js";

/** Long enough that guessing is hopeless; `own/setup.sh` makes codes of 43 characters. */
const ACCESS_CODE = /^[A-Za-z0-9_-]{32,128}$/;

/**
 * Lets in whoever sends one of the codes in the server's file: one code per line, with a name
 * behind it if its owner wants to remember who has it. A line that is taken out closes the server
 * to that code at the next start.
 */
export class AccessCodeVerifier {
  private constructor(private readonly digests: readonly Buffer[]) {}

  static fromText(text: string): AccessCodeVerifier {
    const codes = text
      .split(/\r?\n/)
      .map((line) => line.trim())
      .filter((line) => line.length > 0 && !line.startsWith("#"))
      .map((line) => line.split(/\s+/, 1)[0] ?? "");
    if (codes.length === 0) throw new Error("The access code file holds no code");
    if (!codes.every((code) => ACCESS_CODE.test(code))) {
      throw new Error("The access code file holds a code that is too short or has other characters in it");
    }
    return new AccessCodeVerifier(codes.map(digest));
  }

  async verify(token: string): Promise<void> {
    const candidate = digest(token);
    // Every code is compared, and as a digest, so that the time taken says nothing about them.
    const matches = this.digests.filter((known) => timingSafeEqual(known, candidate));
    if (matches.length === 0) throw new ApiError("UNAUTHENTICATED");
  }
}

function digest(code: string): Buffer {
  return createHash("sha256").update(code, "utf8").digest();
}
