import type {
  Coordinate,
  NormalizedRoute,
  NormalizedRouteStep,
  NormalizedTransitDetails,
} from "../contract.js";
import { pathMeters } from "../geo/distance.js";
import { encodePolyline } from "../geo/polyline.js";
import { lineColors } from "../line-colors.js";
import { normalizedStep, readSegmentSteps, required, type WebRoute, type WebStep } from "./google-answer.js";
import type { TransitTimeAnchor } from "./google-request.js";
import { sliceByStarts } from "./path-slices.js";
import { amountAt, at, listAt, placeAt, textAt } from "./positional.js";
import { SourceFault } from "./source-guard.js";

const WALK_SEGMENT = 2;
const RIDE_SEGMENT = 3;
/** Further off the asked time than this, the time in the request was not read the way it was meant. */
const TIME_TOLERANCE_SECONDS = 300;

/** The parts of the line above a ride, by the number that stands in front of each. */
const LINE_PIECE = 5;
/** In the text of the line, behind its name. */
const LINE_COLOR = 2;
const LINE_TEXT_COLOR = 3;
const TRIP_PIECE = 6;
const HEADSIGN_PIECE = 7;
const SERVICE_PIECE = 15;
/** Trains that stop everywhere are what a user expects of a line, so that is not said. */
const ORDINARY_SERVICES = new Set(["普通", "各站停车"]);

const VEHICLE_TYPE_BY_CODE: ReadonlyMap<number, string> = new Map([
  [2, "BUS"],
  [3, "FERRY"],
  [18, "RAIL"],
  [273, "SUBWAY"],
  [274, "TRAM"],
  [290, "HIGH_SPEED_TRAIN"],
]);

type RideStep = Readonly<{ start?: Coordinate; durationSeconds: number; transit: NormalizedTransitDetails }>;
type TransitPart = Readonly<{ walk: WebStep }> | Readonly<{ ride: RideStep }>;

export function normalizeTransitRoute(route: WebRoute, anchor: TransitTimeAnchor): NormalizedRoute {
  const parts = segmentsOf(route.legs).flatMap(readPart);
  if (!isOnTime(parts, anchor)) throw new SourceFault("changed");
  const shapes = sliceByStarts(route.path, parts.map((part) => ("walk" in part ? part.walk : part.ride)));
  const total = {
    distanceMeters: route.distanceMeters,
    durationSeconds: route.durationSeconds,
    encodedPolyline: encodePolyline(route.path),
  };
  const steps = parts.map((part, index) => transitStep(part, shapes[index] ?? []));
  return { ...total, legs: [{ ...total, steps }] };
}

/** Whether a route has a ride in it; a trip on foot is never presented as one by train. */
export function isTransitTrip(route: unknown): boolean {
  const kinds = segmentsOf(at(route, 1)).map((segment) => at(segment, 0, 0));
  return kinds.includes(RIDE_SEGMENT) &&
    kinds.every((kind) => kind === RIDE_SEGMENT || kind === WALK_SEGMENT);
}

function segmentsOf(legs: unknown): readonly unknown[] {
  return required(listAt(legs, 0, 1));
}

function readPart(segment: unknown): TransitPart[] {
  if (at(segment, 0, 0) === RIDE_SEGMENT) return [{ ride: readRide(at(segment, 0)) }];
  const steps = readSegmentSteps(segment);
  const stated = amountAt(segment, 0, 3, 0) ?? 0;
  const untold = stated - steps.reduce((total, step) => total + step.durationSeconds, 0);
  // The app works out when to set off from these times, so none of the walk may go missing.
  return steps.map((step, index) => ({
    walk: index === steps.length - 1 && untold > 0
      ? { ...step, durationSeconds: step.durationSeconds + untold }
      : step,
  }));
}

function transitStep(part: TransitPart, shape: readonly Coordinate[]): NormalizedRouteStep {
  if ("walk" in part) return normalizedStep(part.walk, "WALK", shape);
  return {
    travelMode: "TRANSIT",
    distanceMeters: Math.round(pathMeters(shape)),
    durationSeconds: part.ride.durationSeconds,
    ...(shape.length === 0 ? {} : { encodedPolyline: encodePolyline(shape) }),
    transit: part.ride.transit,
  };
}

function readRide(header: unknown): RideStep {
  const boarding = at(header, 6, 12);
  const alighting = at(header, 6, 13);
  const start = placeAt(boarding, 4);
  const line = linePiece(at(header, 14));
  const { lineColor, lineTextColor } = lineColors(at(line, LINE_COLOR), at(line, LINE_TEXT_COLOR));
  const values: Record<keyof NormalizedTransitDetails, string | number | undefined> = {
    // Where the next train leaves from the same platform, the name only stands with the stop itself.
    departureStop: required(textAt(header, 6, 0) ?? textAt(boarding, 0)),
    arrivalStop: required(textAt(header, 6, 1) ?? textAt(alighting, 0)),
    departureTime: instantAt(boarding, 3, 0),
    arrivalTime: instantAt(alighting, 2, 0),
    departureTimeZone: textAt(boarding, 3, 1),
    arrivalTimeZone: textAt(alighting, 2, 1),
    lineName: lineName(at(header, 14)),
    lineShortName: undefined,
    lineColor,
    lineTextColor,
    headsign: pieceText(at(header, 14), HEADSIGN_PIECE),
    vehicleName: textAt(header, 6, 4, 0, 0),
    vehicleType: VEHICLE_TYPE_BY_CODE.get(amountAt(header, 6, 11) ?? Number.NaN),
    stopCount: amountAt(header, 6, 2),
  };
  return {
    ...(start === undefined ? {} : { start }),
    durationSeconds: required(amountAt(header, 3, 0)),
    transit: Object.fromEntries(
      Object.entries(values).filter(([, value]) => value !== undefined),
    ) as NormalizedTransitDetails,
  };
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

function isOnTime(parts: readonly TransitPart[], anchor: TransitTimeAnchor): boolean {
  const rides = parts.flatMap((part) => ("ride" in part ? [part.ride.transit] : []));
  const told = anchor.isArrival ? rides.at(-1)?.arrivalTime : rides[0]?.departureTime;
  if (told === undefined) return true;
  const lateSeconds = (Date.parse(told) - anchor.time.getTime()) / 1_000;
  return anchor.isArrival ? lateSeconds <= TIME_TOLERANCE_SECONDS : lateSeconds >= -TIME_TOLERANCE_SECONDS;
}
