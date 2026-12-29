import type { NormalizedTransitDetails, TransitNotice, TransitStop } from "../contract.js";
import { lineColors } from "../line-colors.js";
import { tidyLines, withoutGaps } from "../transit-details.js";
import { stopPlace } from "./ride-shape.js";

const MAX_TEXT_LENGTH = 256;
const MAX_STOPS = 150;
const MAX_NOTICES = 4;
const MAX_LINES_LENGTH = 1_500;
const LONG_NUMERIC_ID = /^\d{5,}$/;

type Fields = Readonly<Record<string, unknown>>;

/** What is told about a ride: its line, its stops with their times and platforms, and any disruption. */
export function transitDetails(leg: Fields): NormalizedTransitDetails {
  const from = fieldsOf(leg["from"]);
  const to = fieldsOf(leg["to"]);
  const shortName = optionalText(leg["routeShortName"]) ?? optionalText(leg["displayName"]);
  const lineShortName = shortName !== undefined && !LONG_NUMERIC_ID.test(shortName) ? shortName : undefined;
  const between = Array.isArray(leg["intermediateStops"]) ? leg["intermediateStops"].map(fieldsOf) : [];
  const isFollowed = leg["realTime"] === true;
  const stops = stopsOf(between, isFollowed);
  const notices = noticesOf(leg["alerts"]);
  return withoutGaps<NormalizedTransitDetails>({
    departureStop: optionalText(from["name"]),
    arrivalStop: optionalText(to["name"]),
    departureTime: optionalInstantText(from["departure"]),
    arrivalTime: optionalInstantText(to["arrival"]),
    scheduledDepartureTime: isFollowed ? optionalInstantText(from["scheduledDeparture"]) : undefined,
    scheduledArrivalTime: isFollowed ? optionalInstantText(to["scheduledArrival"]) : undefined,
    realtime: isFollowed ? true : undefined,
    departurePlatform: optionalText(from["track"]) ?? optionalText(from["scheduledTrack"]),
    arrivalPlatform: optionalText(to["track"]) ?? optionalText(to["scheduledTrack"]),
    departureTimeZone: optionalText(from["tz"]),
    arrivalTimeZone: optionalText(to["tz"]),
    lineName: optionalText(leg["routeLongName"]) ?? lineShortName ?? optionalText(leg["tripShortName"]),
    lineShortName,
    ...lineColors(leg["routeColor"], leg["routeTextColor"]),
    headsign: optionalText(leg["headsign"]),
    vehicleName: optionalText(leg["agencyName"]),
    vehicleType: vehicleType(leg["mode"]),
    stopCount: between.length + 1,
    stops: stops.length === 0 ? undefined : stops,
    notices: notices.length === 0 ? undefined : notices,
  });
}

function stopsOf(between: readonly Fields[], isFollowed: boolean): TransitStop[] {
  return between.slice(0, MAX_STOPS).flatMap((stop): TransitStop[] => {
    const name = optionalText(stop["name"]);
    return name === undefined ? [] : [withoutGaps<TransitStop>({
      name,
      coordinate: stopPlace(stop),
      arrivalTime: optionalInstantText(stop["arrival"]),
      departureTime: optionalInstantText(stop["departure"]),
      scheduledArrivalTime: isFollowed ? optionalInstantText(stop["scheduledArrival"]) : undefined,
      scheduledDepartureTime: isFollowed ? optionalInstantText(stop["scheduledDeparture"]) : undefined,
      platform: optionalText(stop["track"]) ?? optionalText(stop["scheduledTrack"]),
    })];
  });
}

function noticesOf(alerts: unknown): TransitNotice[] {
  if (!Array.isArray(alerts)) return [];
  return alerts.map(fieldsOf).flatMap((alert): TransitNotice[] => {
    const title = optionalText(alert["headerText"]);
    const text = tidyLines(alert["descriptionText"])?.slice(0, MAX_LINES_LENGTH);
    return title === undefined ? [] : [withoutGaps<TransitNotice>({ title, text: text === title ? undefined : text })];
  }).slice(0, MAX_NOTICES);
}

function fieldsOf(value: unknown): Fields {
  return typeof value === "object" && value !== null && !Array.isArray(value) ? value as Fields : {};
}

function vehicleType(mode: unknown): string | undefined {
  switch (mode) {
    case "SUBWAY":
    case "METRO":
      return "SUBWAY";
    case "TRAM":
      return "TRAM";
    case "BUS":
    case "COACH":
      return "BUS";
    case "FERRY":
      return "FERRY";
    case "HIGHSPEED_RAIL":
      return "HIGH_SPEED_TRAIN";
    case "LONG_DISTANCE":
    case "NIGHT_RAIL":
    case "REGIONAL_FAST_RAIL":
    case "REGIONAL_RAIL":
    case "SUBURBAN":
    case "RAIL":
      return "RAIL";
    case "FUNICULAR":
      return "FUNICULAR";
    case "AERIAL_LIFT":
      return "GONDOLA_LIFT";
    default:
      return undefined;
  }
}

export function optionalInstantText(value: unknown): string | undefined {
  if (typeof value !== "string" || !Number.isFinite(Date.parse(value))) return undefined;
  return value;
}

export function optionalText(value: unknown): string | undefined {
  if (typeof value !== "string") return undefined;
  const trimmed = value.trim();
  if (trimmed.length === 0 || trimmed.length > MAX_TEXT_LENGTH) return undefined;
  if (/[\u0000-\u001f\u007f]/.test(trimmed)) return undefined;
  return trimmed;
}
