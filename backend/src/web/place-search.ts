import type { Coordinate, TerritoryRegion } from "../contract.js";
import { ApiError } from "../errors.js";
import { isCoordinate } from "../geo/coordinate.js";
import { gcj02ToWgs84 } from "../geo/gcj02.js";
import type { RoutingCaller } from "../routing/service.js";
import { parseGuarded } from "./google-answer.js";
import { requestGoogleText } from "./google.js";
import { at, listAt, placeAt, textAt } from "./positional.js";
import { SourceFault, SourceGuard } from "./source-guard.js";

type Source = "GOOGLE" | "BAIDU";
type Classify = (point: Coordinate) => TerritoryRegion | undefined;
type Place = Readonly<{ name: string; address?: string; coordinate: Coordinate }>;
export type PlaceQuery = Readonly<{ query: string; source: Source }>;
type Answer = Readonly<{ source: Source; status: "OK" | "CHECK_REQUIRED"; places: readonly Place[] }>;

export interface PlaceSearch {
  search(request: PlaceQuery, caller: RoutingCaller): Promise<Answer>;
}

export const searchBodySchema = {
  type: "object", additionalProperties: false, required: ["source", "query"],
  properties: {
    source: { type: "string", enum: ["GOOGLE", "BAIDU"] },
    query: { type: "string", minLength: 1, maxLength: 120 },
  },
} as const;

const LIMIT = 8;
// These requests must never consume the budget or trigger a pause for turn-by-turn directions.
const limits = { startsPerSecond: 1, daily: 1_000, deviceDaily: 60 };

type Options = Readonly<{
  google: boolean;
  classify: Classify;
  fetch?: typeof fetch;
}>;

/** One explicit submission, one fixed source. Do not receive device locations, fetch a
 * user-supplied URL, run scripts, send cookies or cache addresses in the route database. */
export class WebPlaceSearch implements PlaceSearch {
  private readonly guard = new SourceGuard({ limits });
  private blocked = false;

  constructor(private readonly options: Options) {}

  async search({ source, query }: PlaceQuery, caller: RoutingCaller): Promise<Answer> {
    if (!["GOOGLE", "BAIDU"].includes(source) || typeof query !== "string" ||
        !query.trim() || query.length > 120 || !query.isWellFormed() || /[\u0000-\u001f\u007f]/u.test(query)) {
      throw new ApiError("INVALID_ARGUMENT");
    }
    if (source !== "GOOGLE" || !this.options.google) throw new ApiError("PROVIDER_DISABLED");
    const { guard } = this;
    const paused = { source, status: "CHECK_REQUIRED", places: [] } as const;
    if (!guard.available && this.blocked) return paused;
    if (guard.available) this.blocked = false;
    const request = this.options.fetch ?? fetch;
    const term = encodeURIComponent(query.trim());
    try {
      const places = await guard.run({ ...caller, timeoutMillis: 7_000 }, async (timeout) => {
        const url = "https://www.google.com/search?tbm=map&hl=zh-CN&pb=!7i8!10b1&q=" + term;
        return googlePlaces(await requestGoogleText(request, url, timeout), this.options.classify);
      });
      return { source, status: "OK", places };
    } catch (error) {
      if (error instanceof ApiError && error.cause instanceof SourceFault && error.cause.kind === "blocked") {
        this.blocked = true;
        return paused;
      }
      throw error;
    }
  }
}

function label(value: unknown): string | undefined {
  if (typeof value !== "string") return undefined;
  const text = value.trim().replace(/\s+/g, " ");
  return text && text.length <= 256 && !/[\u0000-\u001f\u007f\u202a-\u202e\u2066-\u2069]/u.test(text) ? text : undefined;
}

function add(places: Place[], coordinate: Coordinate, name: string | undefined, address: string | undefined): void {
  if (!name || !isCoordinate(coordinate) || (coordinate.latitude === 0 && coordinate.longitude === 0)) return;
  if (places.some((p) => p.name === name && p.coordinate.latitude === coordinate.latitude &&
    p.coordinate.longitude === coordinate.longitude)) return;
  places.push({ name, coordinate, ...(address && address !== name ? { address } : {}) });
}

/** Only read the place block. The viewport centre, ad links and arbitrary coordinate pairs aren't results. */
export function googlePlaces(text: string, classify: Classify): Place[] {
  const data = parseGuarded(text);
  const rows = listAt(data, 0, 1);
  if (!rows || textAt(data, 0, 0) === undefined) throw new SourceFault("changed");
  const places: Place[] = [];
  let records = 0;
  for (const row of rows.slice(0, 32)) {
    const item = listAt(row, 14);
    if (!item) continue;
    records++;
    const raw = placeAt(item, 9);
    if (!raw) continue;
    const region = classify(raw);
    const point = region === "MAINLAND_CHINA" ? gcj02ToWgs84(raw) : raw;
    const address = label(at(item, 39)) ?? label(listAt(item, 2)?.filter((p) => typeof p === "string").join(", "));
    add(places, point, label(at(item, 11)), address);
    if (places.length >= LIMIT) break;
  }
  if (records && places.length === 0) throw new SourceFault("changed");
  return places;
}
