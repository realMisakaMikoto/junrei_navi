import type { Coordinate, RoadMode } from "../contract.js";

export const GOOGLE_WEB_DIRECTIONS_URL = "https://www.google.com/maps/preview/directions";

const LANGUAGE_CODE = "zh-CN";
const TRAVEL_MODE = { DRIVE: 0, BICYCLE: 1, WALK: 2, TRANSIT: 3 } as const;
/** Japan has one time zone and no summer time. */
const JAPAN_OFFSET_SECONDS = 9 * 60 * 60;

export type TransitTimeAnchor = Readonly<{ time: Date; isArrival: boolean }>;

/**
 * The page of Google Maps asks for a route in `pb`, a list of `!<field><type><value>` in which `m<n>`
 * opens a message of the next n entries. The format is not published. What the fields mean was
 * worked out in ai-ecoverse/skills (pull request 476, Apache-2.0) and nick-choudhary/gmaps-scraper
 * (pull request 6, MIT), and was checked against real answers on 2026-12-26.
 */
export function googleWebRoadUrl(mode: RoadMode, locations: readonly Coordinate[]): string {
  return directionsUrl(locations, [WITH_SHAPES, travelMode(TRAVEL_MODE[mode])]);
}

/** Only for places in Japan: the time is written as the clock on the wall there shows it. */
export function googleWebJapanTransitUrl(
  origin: Coordinate,
  destination: Coordinate,
  anchor: TransitTimeAnchor,
): string {
  const wallClock = Math.floor(anchor.time.getTime() / 1_000) + JAPAN_OFFSET_SECONDS;
  const time = anchor.isArrival ? `!19m3!1e1!2e2!3j${wallClock}` : `!19m2!2e2!3j${wallClock}`;
  return directionsUrl([origin, destination], [WITH_SHAPES, travelMode(TRAVEL_MODE.TRANSIT), time]);
}

const WITH_SHAPES = "!14b1";

function travelMode(mode: number): string {
  return `!20m2!1e${mode}!2e3`;
}

function directionsUrl(locations: readonly Coordinate[], options: readonly string[]): string {
  const settings = options.join("");
  const pb = `${locations.map(waypoint).join("")}!6m${entryCount(settings)}${settings}`;
  // Only digits, letters, "!", "-" and "." are in it, so there is nothing to escape.
  return `${GOOGLE_WEB_DIRECTIONS_URL}?hl=${LANGUAGE_CODE}&pb=${pb}`;
}

function waypoint({ latitude, longitude }: Coordinate): string {
  return `!1m4!3m2!3d${degrees(latitude)}!4d${degrees(longitude)}!6e2`;
}

/** Never in the form `1e-7`; a tenth of a metre is exact enough. */
function degrees(value: number): string {
  return value.toFixed(6);
}

function entryCount(settings: string): number {
  return settings.split("!").length - 1;
}
