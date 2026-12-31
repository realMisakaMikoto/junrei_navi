import { ApiError } from "../errors.js";
import type { FirebaseTokenVerifier } from "./firebase.js";

/** Fixed upstreams only. No request headers, URLs, bodies or upstream errors go into logs. */
export class AnonymousSessions {
  constructor(
    private readonly key: string,
    private readonly verifier: FirebaseTokenVerifier,
    private readonly request: typeof fetch = fetch,
  ) {}

  async issue(body: unknown) {
    if (!body || typeof body !== "object" || Array.isArray(body)) throw new ApiError("INVALID_ARGUMENT");
    const refresh = (body as Record<string, unknown>)["refresh"];
    if (Object.keys(body).length !== (refresh === undefined ? 0 : 1) ||
        (refresh !== undefined && (typeof refresh !== "string" || !refresh.trim() || refresh.length > 8192))) {
      throw new ApiError("INVALID_ARGUMENT");
    }
    const endpoint = refresh === undefined
      ? "https://identitytoolkit.googleapis.com/v1/accounts:signUp"
      : "https://securetoken.googleapis.com/v1/token";
    try {
      const response = await this.request(endpoint + "?key=" + encodeURIComponent(this.key), {
        method: "POST",
        redirect: "error",
        signal: AbortSignal.timeout(6000),
        headers: { "Content-Type": refresh === undefined ? "application/json" : "application/x-www-form-urlencoded" },
        body: refresh === undefined ? JSON.stringify({ returnSecureToken: true })
          : new URLSearchParams({ grant_type: "refresh_token", refresh_token: refresh }),
      });
      if (!response.ok) {
        await response.body?.cancel();
        throw new ApiError(response.status === 400 ? "UNAUTHENTICATED" : "UPSTREAM_UNAVAILABLE");
      }
      const data = await response.json() as Record<string, unknown>;
      const token = data[refresh === undefined ? "idToken" : "id_token"];
      const next = data[refresh === undefined ? "refreshToken" : "refresh_token"];
      const lifetime = Number(data[refresh === undefined ? "expiresIn" : "expires_in"]);
      if (typeof token !== "string" || typeof next !== "string" || !next ||
          !Number.isSafeInteger(lifetime) || lifetime < 1 || lifetime > 3600) throw new Error();
      await this.verifier.verify(token);
      return { token, refresh: next, lifetime };
    } catch (error) {
      if (error instanceof ApiError) throw error;
      throw new ApiError("UPSTREAM_UNAVAILABLE");
    }
  }
}
