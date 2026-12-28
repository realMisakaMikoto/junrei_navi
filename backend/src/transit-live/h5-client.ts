import { createHash } from "node:crypto";
import type { Coordinate } from "../contract.js";
import { cancelBody, readBoundedText } from "../upstream/http.js";
import { SourceFault, type SourceCall, type SourceGuard, type SourceLimits } from "../web/source-guard.js";
import { cityIdOf, lineDetailOf, linesOf, parseH5Answer } from "./h5-answer.js";
import type { LineDetailQuery, LiveLine, LiveLineDetail, LiveLineSource } from "./types.js";

export const CHELAILE_H5_LIMITS: SourceLimits = { startsPerSecond: 2, daily: 2_000, deviceDaily: 600 };
export const CHELAILE_H5_TIMEOUT_MILLIS = 2_500;

const BASE_URL = "https://web.chelaile.net.cn/api";
const MAX_RESPONSE_BYTES = 2 * 1_024 * 1_024;
const SIGNATURE_SALT = "qwihrnbtmj";
/** The city a request comes from before its real one is known; the coordinate decides. */
const ANY_CITY_ID = "040";

type QueryParameters = Readonly<Record<string, string>>;

/** The order counts: the signature is made over the parameters as they are written here. */
const DEFAULT_PARAMETERS: QueryParameters = {
  s: "h5",
  wxs: "wx_app",
  sign: "1",
  h5RealData: "1",
  v: "3.11.28",
  src: "weixinapp_cx",
  ctm_mp: "mp_wx",
  vc: "2",
  favoriteGray: "1",
  gpstype: "wgs",
  geo_type: "wgs",
  scene: "1256",
};

/** Fixed H5 protocol headers. No caller headers, cookies or account identifiers are forwarded. */
const HEADERS: Readonly<Record<string, string>> = {
  accept: "*/*",
  "accept-language": "zh-CN,zh;q=0.9",
  "content-type": "text",
  referer: "https://servicewechat.com/wx71d589ea01ce3321/814/page-frame.html",
  "user-agent":
    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/132.0.0.0 " +
    "Safari/537.36 MicroMessenger/7.0.20.1781(0x6700143B) NetType/WIFI MiniProgramEnv/Windows " +
    "WindowsWechat/WMPF WindowsWechat(0x63090a13) UnifiedPCWindowsWechat(0xf254173b) XWEB/18055",
  xweb_xhr: "1",
};

export type ChelaileH5ClientOptions = Readonly<{ guard: SourceGuard; fetch?: typeof fetch }>;

/**
 * Asks the web interface of 车来了 when buses come. It is not published and may change or close at
 * any time, so everything about its form is kept in this folder, and nothing depends on an answer.
 */
export class ChelaileH5Client implements LiveLineSource {
  private readonly fetchImplementation: typeof fetch;

  constructor(private readonly options: ChelaileH5ClientOptions) {
    this.fetchImplementation = options.fetch ?? fetch;
  }

  city(near: Coordinate, call: SourceCall): Promise<string | undefined> {
    return this.ask(
      "/goocity/city/localCity",
      { cityId: ANY_CITY_ID, localCityId: "undefined", ...placeParameters(near) },
      call,
      (text) => cityIdOf(parseH5Answer(text)),
    );
  }

  search(cityId: string, name: string, call: SourceCall): Promise<readonly LiveLine[]> {
    return this.ask(
      "/bus/query!nSearch.action",
      { cityId, localCityId: cityId, key: name, supportPhyStn: "true" },
      call,
      (text) => linesOf(parseH5Answer(text)),
    );
  }

  lineDetail(query: LineDetailQuery, call: SourceCall): Promise<LiveLineDetail | undefined> {
    const { cityId, lineId, direction, targetOrder, near } = query;
    return this.ask(
      "/bus/line!lineDetail.action",
      {
        cityId,
        localCityId: cityId,
        lineId,
        direction,
        stationId: "",
        targetOrder: String(targetOrder),
        ...placeParameters(near),
        userId: "",
        h5Id: "",
        unionId: "",
        accountId: "",
        secret: "",
      },
      call,
      (text) => lineDetailOf(parseH5Answer(text)),
    );
  }

  /** Reads the answer within the guard, so that one in an unknown form counts against the source. */
  private ask<T>(path: string, parameters: QueryParameters, call: SourceCall, read: (text: string) => T): Promise<T> {
    const url = signedUrl(path, { ...DEFAULT_PARAMETERS, ...parameters });
    return this.options.guard.run(call, async (timeoutMillis) => read(await this.getText(url, timeoutMillis)));
  }

  private async getText(url: string, timeoutMillis: number): Promise<string> {
    let response: Response;
    try {
      response = await this.fetchImplementation(url, {
        method: "GET",
        headers: HEADERS,
        redirect: "manual",
        credentials: "omit",
        signal: AbortSignal.timeout(timeoutMillis),
      });
    } catch (error) {
      throw new SourceFault("failed", { cause: error });
    }
    const fault = faultOf(response.status);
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
}

/** The MD5 of all parameters in their order, empty ones too, with a fixed text at the end. */
export function cryptoSign(parameters: QueryParameters): string {
  const text = Object.entries(parameters).map(([key, value]) => `"${key}"="${value}"`).join("&");
  return createHash("md5").update(text + SIGNATURE_SALT, "utf8").digest("hex");
}

function signedUrl(path: string, parameters: QueryParameters): string {
  const query = new URLSearchParams({ ...parameters, cryptoSign: cryptoSign(parameters) });
  return `${BASE_URL}${path}?${query.toString()}`;
}

function placeParameters({ latitude, longitude }: Coordinate): QueryParameters {
  const lat = String(latitude);
  const lng = String(longitude);
  return { lat, lng, geo_lat: lat, geo_lng: lng };
}

/** The content type says nothing here: the source sends JSON as `text/html`. */
function faultOf(status: number): SourceFault | undefined {
  if ((status >= 300 && status < 400) || status === 401 || status === 403 || status === 429) {
    return new SourceFault("blocked");
  }
  if (status >= 500) return new SourceFault("failed");
  return status >= 200 && status < 300 ? undefined : new SourceFault("changed");
}
