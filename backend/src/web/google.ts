import type { NormalizedRoute, RouteRequest } from "../contract.js";
import { ApiError } from "../errors.js";
import { cancelBody, readBoundedText } from "../upstream/http.js";
import { normalizeRoadRoute, readWebRoute } from "./google-answer.js";
import { googleWebJapanTransitUrl, googleWebRoadUrl, type TransitTimeAnchor } from "./google-request.js";
import { isTransitTrip, normalizeTransitRoute } from "./google-transit.js";
import { SourceFault, type SourceCall, type SourceGuard } from "./source-guard.js";

const MAX_RESPONSE_BYTES = 4_194_304;

export type WebRoadRequest = Exclude<RouteRequest, { mode: "TRANSIT" }>;
export type WebTransitRequest = Extract<RouteRequest, { mode: "TRANSIT" }>;

export interface GoogleWebRoutesProvider {
  readonly available: boolean;
  road(request: WebRoadRequest, call: SourceCall): Promise<NormalizedRoute>;
  /** Only for trips within Japan. */
  japanTransit(request: WebTransitRequest, call: SourceCall): Promise<NormalizedRoute>;
}

export type GoogleWebClientOptions = Readonly<{
  guard: SourceGuard;
  fetch?: typeof fetch;
  now?: () => Date;
}>;

/**
 * Reads routes from the interface behind the Google Maps page. It is not a published interface and
 * may change or close at any time, so it only ever stands beside another source. No account, cookie
 * or key is sent, and the client does not claim to be a browser.
 */
export class GoogleWebClient implements GoogleWebRoutesProvider {
  private readonly fetchImplementation: typeof fetch;
  private readonly now: () => Date;

  constructor(private readonly options: GoogleWebClientOptions) {
    this.fetchImplementation = options.fetch ?? fetch;
    this.now = options.now ?? (() => new Date());
  }

  get available(): boolean {
    return this.options.guard.available;
  }

  async road(request: WebRoadRequest, call: SourceCall): Promise<NormalizedRoute> {
    const { mode, locations } = request;
    if (locations.length < 2) throw new ApiError("INVALID_ARGUMENT");
    return this.options.guard.run(call, async (timeoutMillis) => {
      const answer = await requestGoogleText(this.fetchImplementation, googleWebRoadUrl(mode, locations), timeoutMillis);
      return normalizeRoadRoute(readWebRoute(answer, locations.length), mode);
    });
  }

  async japanTransit(request: WebTransitRequest, call: SourceCall): Promise<NormalizedRoute> {
    const [origin, destination] = request.locations;
    if (origin === undefined || destination === undefined || request.locations.length !== 2) {
      throw new ApiError("INVALID_ARGUMENT");
    }
    const anchor = timeAnchor(request, this.now);
    return this.options.guard.run(call, async (timeoutMillis) => {
      const url = googleWebJapanTransitUrl(origin, destination, anchor);
      const answer = await requestGoogleText(this.fetchImplementation, url, timeoutMillis);
      return normalizeTransitRoute(readWebRoute(answer, 2, isTransitTrip), anchor);
    });
  }
}

/** Only a fixed Google Maps endpoint may receive the query. Never forward app credentials. */
export async function requestGoogleText(fetchImplementation: typeof fetch, url: string, timeoutMillis: number): Promise<string> {
  const target = new URL(url);
  if (target.origin !== "https://www.google.com" || target.username || target.password ||
      (target.pathname !== "/maps/preview/directions" && target.pathname !== "/search")) {
    throw new SourceFault("changed");
  }
  let response: Response;
  try {
    response = await fetchImplementation(url, {
      method: "GET",
      headers: { accept: "application/json" },
      credentials: "omit",
      redirect: "manual",
      signal: AbortSignal.timeout(timeoutMillis),
    });
  } catch (error) {
    throw new SourceFault("failed", { cause: error });
  }
  const fault = faultOf(response);
  if (fault !== undefined) {
    await cancelBody(response);
    throw fault;
  }
  try {
    return await readBoundedText(response, MAX_RESPONSE_BYTES);
  } catch (error) {
    throw new SourceFault("failed", { cause: error });
  }
}

/** Being sent elsewhere, being refused, or getting a page to look at all mean "not like this". */
function faultOf(response: Response): SourceFault | undefined {
  const { status } = response;
  if ((status >= 300 && status < 400) || status === 403 || status === 429) return new SourceFault("blocked");
  if (status >= 500) return new SourceFault("failed");
  if (!response.ok) return new SourceFault("changed");
  const isJson = response.headers.get("content-type")?.toLowerCase().includes("application/json") === true;
  return isJson ? undefined : new SourceFault("blocked");
}

function timeAnchor(request: WebTransitRequest, now: () => Date): TransitTimeAnchor {
  if (request.arrivalTime !== undefined) return { time: new Date(request.arrivalTime), isArrival: true };
  return {
    time: request.departureTime === undefined ? now() : new Date(request.departureTime),
    isArrival: false,
  };
}
