import type {
  Coordinate,
  NormalizedTransitDetails,
  TransitNotice,
  TransitStop,
} from "../contract.js";
import { lineColors } from "../line-colors.js";
import { tidyLines, withoutGaps } from "../transit-details.js";
import { required } from "./google-answer.js";
import { amountAt, at, listAt, placeAt, textAt } from "./positional.js";

/** The parts of the line above a ride, by the number that stands in front of each. */
const LINE_PIECE = 5;
/** In the text of the line, behind its name. */
const LINE_COLOR = 2;
const LINE_TEXT_COLOR = 3;
const TRIP_PIECE = 6;
const HEADSIGN_PIECE = 7;
const SERVICE_PIECE = 15;
/** Trains that stop everywhere are what a user expects of a line, so its name does not say that. */
const ORDINARY_SERVICES = new Set(["普通", "各站停车"]);
/** The picture of a line is named after the letters on its signs, as in "jp2ltr-v2/jr-west-kansai/A.png". */
const LINE_SIGN = /\/([A-Z]{1,3})\.png$/;

/** Where a stop says something, as Google lists it. */
const STOP = {
  name: 0,
  arrival: 2,
  departure: 3,
  place: 4,
  platform: 5,
  plannedArrival: 7,
  plannedDeparture: 8,
  punctuality: 10,
} as const;

const MAX_STOPS = 150;

const VEHICLE_TYPE_BY_CODE: ReadonlyMap<number, string> = new Map([
  [2, "BUS"],
  [3, "FERRY"],
  [18, "RAIL"],
  [273, "SUBWAY"],
  [274, "TRAM"],
  [290, "HIGH_SPEED_TRAIN"],
]);

export type RideStep = Readonly<{ start?: Coordinate; durationSeconds: number; transit: NormalizedTransitDetails }>;

/** A ride from what stands above it in the list of parts: its line, its stops and what is said about it. */
export function readRide(header: unknown): RideStep {
  const boarding = at(header, 6, 12);
  const alighting = at(header, 6, 13);
  const start = placeAt(boarding, STOP.place);
  return {
    ...(start === undefined ? {} : { start }),
    durationSeconds: required(amountAt(header, 3, 0)),
    transit: withoutGaps<NormalizedTransitDetails>({
      // Where the next train leaves from the same platform, the name only stands with the stop itself.
      departureStop: required(textAt(header, 6, 0) ?? textAt(boarding, STOP.name)),
      arrivalStop: required(textAt(header, 6, 1) ?? textAt(alighting, STOP.name)),
      departureTime: instantAt(boarding, STOP.departure, 0),
      arrivalTime: instantAt(alighting, STOP.arrival, 0),
      scheduledDepartureTime: instantAt(boarding, STOP.plannedDeparture, 0),
      scheduledArrivalTime: instantAt(alighting, STOP.plannedArrival, 0),
      departureTimeZone: textAt(boarding, STOP.departure, 1),
      arrivalTimeZone: textAt(alighting, STOP.arrival, 1),
      departurePlatform: platformOf(boarding),
      arrivalPlatform: platformOf(alighting),
      realtime: isFollowed(boarding) || isFollowed(alighting) ? true : undefined,
      ...lineOf(header),
      vehicleName: textAt(header, 6, 4, 0, 0),
      vehicleType: VEHICLE_TYPE_BY_CODE.get(amountAt(header, 6, 11) ?? Number.NaN),
      stopCount: amountAt(header, 6, 2),
      stops: stopsOnTheWay(header),
      notices: noticesOf(header),
    }),
  };
}

/** Whether anybody follows the ride on its way: 0 stands for a time that is only the timetable's. */
function isFollowed(stop: unknown): boolean {
  return (amountAt(stop, STOP.punctuality) ?? 0) > 0;
}

function lineOf(header: unknown) {
  const pieces = at(header, 14);
  const line = linePiece(pieces);
  return {
    lineName: lineName(pieces),
    ...lineColors(at(line, LINE_COLOR), at(line, LINE_TEXT_COLOR)),
    lineShortName: lineSign(pieces),
    headsign: pieceText(pieces, HEADSIGN_PIECE),
    service: pieceText(pieces, SERVICE_PIECE),
  };
}

/** Where a ride only stops on its way, with the times there. */
function stopsOnTheWay(header: unknown): TransitStop[] | undefined {
  const stops = (listAt(header, 6, 14) ?? []).slice(0, MAX_STOPS).flatMap((stop): TransitStop[] => {
    const name = textAt(stop, STOP.name);
    return name === undefined ? [] : [withoutGaps<TransitStop>({
      name,
      coordinate: placeAt(stop, STOP.place),
      arrivalTime: instantAt(stop, STOP.arrival, 0),
      departureTime: instantAt(stop, STOP.departure, 0),
      scheduledArrivalTime: instantAt(stop, STOP.plannedArrival, 0),
      scheduledDepartureTime: instantAt(stop, STOP.plannedDeparture, 0),
      platform: platformOf(stop),
    })];
  });
  return stops.length === 0 ? undefined : stops;
}

/** The list on this specific ride, in the order shown in Maps. Slot 2 is the short
 * status revealed with the body. Slot 6 is an update time, not an expiry or a sort key. */
function noticesOf(header: unknown): TransitNotice[] | undefined {
  const notices = (listAt(header, 9) ?? []).flatMap((notice): TransitNotice[] => {
    const title = textAt(notice, 1);
    return title === undefined ? [] : [withoutGaps<TransitNotice>({
      title,
      presentation: amountAt(notice, 0) === 1 ? "GOOGLE_WARNING" : "GOOGLE_INFO",
      affectsRide: false,
      summary: textAt(notice, 2),
      text: tidyLines(at(notice, 3)),
      updatedAt: instantAt(notice, 6, 0),
    })];
  });
  return notices.length === 0 ? undefined : notices;
}

/** Some railways write the word for platform in front of the number, and the app says that word itself. */
function platformOf(stop: unknown): string | undefined {
  const platform = textAt(stop, STOP.platform);
  return platform?.replace(/^(ホーム|のりば)\s*/, "") || undefined;
}

/**
 * What to look for on the platform: "东海道新干线 希望 23", "舞女 5（特急）" or "嵯峨野线（快速）".
 * The kind of train matters, because a fast one does not stop everywhere on its line.
 */
function lineName(pieces: unknown): string | undefined {
  const line = pieceText(pieces, LINE_PIECE);
  const trip = pieceText(pieces, TRIP_PIECE);
  const service = pieceText(pieces, SERVICE_PIECE);
  const isTripEnough = line === undefined || trip?.startsWith(line) === true;
  const name = isTripEnough ? trip : [line, trip].filter((part) => part !== undefined).join(" ");
  if (name === undefined) return service;
  const isServiceTold = service === undefined || ORDINARY_SERVICES.has(service) || name.includes(service);
  return isServiceTold ? name : `${name}（${service}）`;
}

/** The text of the line as a whole. A picture of the line comes first, under the same number. */
function linePiece(pieces: unknown): unknown {
  if (!Array.isArray(pieces)) return undefined;
  const texts = pieces.filter((piece) => at(piece, 0) === LINE_PIECE).map((piece) => at(piece, 1));
  return texts.find((text) => textAt(text, 0) !== undefined);
}

/** The letters on the signs of the line, where Google shows a picture of them. */
function lineSign(pieces: unknown): string | undefined {
  if (!Array.isArray(pieces)) return undefined;
  return pieces
    .filter((piece) => at(piece, 0) === LINE_PIECE)
    .map((piece) => LINE_SIGN.exec(textAt(piece, 2, 1) ?? "")?.[1])
    .find((letters) => letters !== undefined);
}

function pieceText(pieces: unknown, kind: number): string | undefined {
  if (!Array.isArray(pieces)) return undefined;
  return pieces
    .filter((piece) => at(piece, 0) === kind)
    .map((piece) => textAt(piece, 1, 0))
    .find((text) => text !== undefined);
}

function instantAt(value: unknown, ...path: readonly number[]): string | undefined {
  const seconds = amountAt(value, ...path);
  if (seconds === undefined) return undefined;
  const instant = new Date(seconds * 1_000);
  return Number.isNaN(instant.getTime()) ? undefined : `${instant.toISOString().slice(0, 19)}Z`;
}
