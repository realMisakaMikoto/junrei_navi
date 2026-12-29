import { createHash } from "node:crypto";
import type { Coordinate, RoadMode } from "../contract.js";
import { ApiError } from "../errors.js";
import { type MercatorPoint, wgs84ToBd09Mc } from "../geo/bd09.js";
import { cancelBody, readBoundedText } from "../upstream/http.js";
import { SourceFault } from "./source-guard.js";

export const BAIDU_WEB_ORIGIN = "https://map.baidu.com";
/** `0` is the page's all-country city context; the server still resolves coordinates' city. */
export const BAIDU_WEB_AUTO_CITY = "0";
/** A walk of 2,000 km is over 3 MB. */
export const BAIDU_WEB_MAX_RESPONSE_BYTES = 8_388_608;

const PREFIX =
  "https://map.baidu.com/?newmap=1&reqflag=pcmap&biz=1&from=webmap&da_par=direct&pcevaname=pc4.1&qt=";
const SECKEY = "seckey=-1,-1";
const DEPARTURE_NAME = encodeURIComponent("起点");
const ARRIVAL_NAME = encodeURIComponent("终点");
const CHINA_OFFSET_MILLIS = 8 * 60 * 60 * 1_000;
const ALLOWED_CONTENT_TYPES = new Set([
  "text/javascript",
  "application/javascript",
  "application/x-javascript",
  "application/json",
]);
/** A city bus answer (`type` 14) with this error says that there is no public transport. */
const TRANSIT_ANSWER_TYPE = 14;
const NO_TRANSIT_ERROR = 6;
const VERIFICATION_PAGE = /百度安全验证|安全验证|验证码|wappass|captcha|jigsaw|vcode|verify/i;

export type BaiduEnvelope = Readonly<{
  result: Readonly<Record<string, unknown>>;
  content: unknown;
  currentCity: unknown;
}>;

/** Every request goes to one fixed anonymous host and always carries the web page's secKey. */
export function baiduWebRoadUrl(mode: RoadMode, origin: Coordinate, destination: Coordinate): string {
  const start = wgs84ToBd09Mc(origin);
  const end = wgs84ToBd09Mc(destination);
  const sn = `1$$$$${formatMercator(start)}$$${DEPARTURE_NAME}$$$$$$`;
  const en = `1$$$$${formatMercator(end)}$$${ARRIVAL_NAME}$$$$$$`;
  if (mode === "WALK") {
    return `${PREFIX}walk&c=${BAIDU_WEB_AUTO_CITY}&sn=${sn}&en=${en}&version=6&spath_type=1&run=0&${SECKEY}`;
  }
  if (mode === "BICYCLE") {
    return `${PREFIX}cycle&c=${BAIDU_WEB_AUTO_CITY}&sn=${sn}&en=${en}&version=6&spath_type=1&vehicle=0&${SECKEY}`;
  }
  return `${PREFIX}nav&navtp=0&c=${BAIDU_WEB_AUTO_CITY}&sy=0&drag=0&sc=${BAIDU_WEB_AUTO_CITY}&st=1&ec=${BAIDU_WEB_AUTO_CITY}&et=1&sn=${sn}&en=${en}&version=4&mrs=1&route_traffic=1&${SECKEY}`;
}

export function baiduWebTransitUrl(
  origin: Coordinate,
  destination: Coordinate,
  departureTime: string | undefined,
  now: () => Date,
): string {
  const start = wgs84ToBd09Mc(origin);
  const end = wgs84ToBd09Mc(destination);
  const snake = `1$$$$${formatMercator(start)}$$${DEPARTURE_NAME}$$0$$$$`;
  const endPoint = `1$$$$${formatMercator(end)}$$${ARRIVAL_NAME}$$0$$$$`;
  const bounds = boundingBox(start, end);
  const exptime = chinaWallClock(departureTime, now);
  return `${PREFIX}bt&version=5&exptype=dep&exptime=${encodeURIComponent(exptime)}` +
    `&c=${BAIDU_WEB_AUTO_CITY}&sc=${BAIDU_WEB_AUTO_CITY}&ec=${BAIDU_WEB_AUTO_CITY}` +
    `&pn=0&rn=5&da_src=pcmappg.searchBox.button&tn=B_NORMAL_MAP&nn=0&ie=utf-8&l=13` +
    `&b=${encodeURIComponent(bounds)}&sn=${snake}&en=${endPoint}&${SECKEY}`;
}

/** Line details are signed with an unsalted MD5 of `qt=bsl&uid=<uid>` and never carry suid/euid. */
export function baiduWebBslUrl(city: string, uid: string): string {
  const safeCity = digits(city);
  const safeUid = identifier(uid);
  const gsign = createHash("md5").update(`qt=bsl&uid=${safeUid}`, "utf8").digest("hex");
  return `${PREFIX}bsl&newmap=1&c=${safeCity}&uid=${encodeURIComponent(safeUid)}&gsign=${gsign}&${SECKEY}`;
}

export function baiduWebBlgUrl(
  city: string,
  start: MercatorPoint,
  end: MercatorPoint,
  uids: readonly string[],
): string {
  const safeCity = digits(city);
  const list = uids.map(identifier);
  if (list.length === 0) throw new SourceFault("changed");
  return `${PREFIX}blg&blgtp=0&c=${safeCity}&sn=${formatMercator(start)}&en=${formatMercator(end)}` +
    `&uids=[${list.join(",")}]&${SECKEY}`;
}

/** Sends one anonymous GET without following redirects, cookies, auth or a browser disguise. */
export async function requestBaiduText(
  fetchImplementation: typeof fetch,
  url: string,
  timeoutMillis: number,
): Promise<string> {
  const parsed = new URL(url);
  if (parsed.protocol !== "https:" || parsed.hostname !== "map.baidu.com" || parsed.port !== "") {
    throw new Error("Baidu web requests must use the fixed host");
  }
  if (!Number.isFinite(timeoutMillis) || timeoutMillis < 1) throw new SourceFault("failed");
  let response: Response;
  try {
    response = await fetchImplementation(url, {
      method: "GET",
      headers: { accept: "application/json" },
      redirect: "manual",
      credentials: "omit",
      signal: AbortSignal.timeout(Math.max(1, Math.floor(timeoutMillis))),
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
    return await readBoundedText(response, BAIDU_WEB_MAX_RESPONSE_BYTES);
  } catch (error) {
    throw new SourceFault("failed", { cause: error });
  }
}

/**
 * Parses the JSON returned with a JavaScript content type. Verification/HTML bodies and the
 * 606-byte, `type: 11` answer without a secKey are stopped or changed shapes, never "no route".
 */
export function parseBaiduEnvelope(text: string): BaiduEnvelope {
  const trimmed = text.replace(/^\uFEFF/, "").trimStart();
  if (trimmed.length === 0) throw new SourceFault("changed");
  if (trimmed.startsWith("<")) throw new SourceFault("blocked");
  let parsed: unknown;
  try {
    parsed = JSON.parse(trimmed) as unknown;
  } catch (error) {
    if (VERIFICATION_PAGE.test(trimmed.slice(0, 8_192))) throw new SourceFault("blocked", { cause: error });
    throw new SourceFault("changed", { cause: error });
  }
  if (!isRecord(parsed)) throw new SourceFault("changed");
  const result = parsed["result"];
  if (!isRecord(result)) throw new SourceFault("changed");
  const challenge = result["anti_session"];
  if (isRecord(challenge) && challenge["need_recaptcha"] === true) throw new SourceFault("blocked");
  if (result["type"] === 11 || result["current_null"] === 1 || result["current_null"] === "1") {
    throw new SourceFault("blocked");
  }
  if (result["type"] === undefined || result["type"] === null) throw new SourceFault("changed");
  const error = result["error"];
  if (result["type"] === TRANSIT_ANSWER_TYPE && Number(error) === NO_TRANSIT_ERROR) throw new ApiError("NO_ROUTE");
  if (error !== undefined && error !== 0 && error !== "0") throw new SourceFault("changed");
  return { result, content: parsed["content"], currentCity: parsed["current_city"] };
}

function faultOf(response: Response): SourceFault | undefined {
  const { status } = response;
  if ((status >= 300 && status < 400) || status === 401 || status === 403 || status === 429) {
    return new SourceFault("blocked");
  }
  if (status >= 500) return new SourceFault("failed");
  if (!response.ok) return new SourceFault("changed");
  const mime = response.headers.get("content-type")?.split(";", 1)[0]?.trim().toLowerCase();
  if (mime === undefined || !ALLOWED_CONTENT_TYPES.has(mime)) return new SourceFault("blocked");
  return undefined;
}

function chinaWallClock(departureTime: string | undefined, now: () => Date): string {
  const instant = departureTime === undefined ? now() : new Date(departureTime);
  const millis = instant.getTime();
  if (!Number.isFinite(millis)) throw new ApiError("INVALID_ARGUMENT");
  return new Date(millis + CHINA_OFFSET_MILLIS).toISOString().slice(0, 19);
}

function boundingBox(start: MercatorPoint, end: MercatorPoint): string {
  const padding = Math.max(10_000, Math.ceil(Math.max(Math.abs(end.x - start.x), Math.abs(end.y - start.y)) * 0.25));
  const minX = Math.round(Math.min(start.x, end.x) - padding);
  const minY = Math.round(Math.min(start.y, end.y) - padding);
  const maxX = Math.round(Math.max(start.x, end.x) + padding);
  const maxY = Math.round(Math.max(start.y, end.y) + padding);
  return `(${minX},${minY};${maxX},${maxY})`;
}

export function formatMercator(point: MercatorPoint): string {
  if (!Number.isFinite(point.x) || !Number.isFinite(point.y)) throw new SourceFault("changed");
  return `${Math.round(point.x)},${Math.round(point.y)}`;
}

function digits(value: string): string {
  if (!/^\d{1,10}$/.test(value)) throw new SourceFault("changed");
  return value;
}

function identifier(value: string): string {
  if (!/^[A-Za-z0-9_-]{1,128}$/.test(value)) throw new SourceFault("changed");
  return value;
}

function isRecord(value: unknown): value is Record<string, unknown> {
  return typeof value === "object" && value !== null && !Array.isArray(value);
}
