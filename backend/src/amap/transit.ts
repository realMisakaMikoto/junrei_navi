import type {
  NormalizedRouteLeg,
  NormalizedRouteStep,
  NormalizedTransitDetails,
  TransitNotice,
  TransitStop,
} from "../contract.js";
import { ApiError } from "../errors.js";
import { gcj02ToWgs84 } from "../geo/gcj02.js";
import {
  type LegWithGeometry,
  mergeGeometry,
  normalizeRoadStep,
  optionalTransitPolyline,
  requireGeometryForNontrivialLeg,
  type StepWithGeometry,
  withEncodedPolyline,
} from "./legs.js";
import { type LineNotices, NO_NOTICES, noticeOf } from "./line-notices.js";
import {
  optionalAmapNumber,
  optionalRecord,
  parseCoordinatePair,
  readableText,
  requireAmapNumber,
  requireRecord,
} from "./values.js";

const CHINA_ZONE = "Asia/Shanghai";
const CHINA_OFFSET_MILLIS = 8 * 60 * 60 * 1_000;
const DAY_MILLIS = 24 * 60 * 60 * 1_000;
const MAX_STOPS = 200;
const MAX_NAME_LENGTH = 256;
const MAX_NOTICE_LENGTH = 300;

/** What AMap says when the last ride may have left, and when none runs at that hour. */
const HOURS_WARNINGS: ReadonlyMap<unknown, string> = new Map([
  ["1", "可能错过末班车"],
  ["2", "不在运营时间内"],
]);

/** When a journey begins, by the clocks in China. */
export type ChinaDeparture = Readonly<{ date: string; time: string }>;

export function chinaDateAndTime(departureTime: string | undefined, now: () => Date): ChinaDeparture {
  const instant = departureTime === undefined ? now() : new Date(departureTime);
  const milliseconds = instant.getTime();
  if (!Number.isFinite(milliseconds)) throw new ApiError("INVALID_ARGUMENT");
  const chinaTime = new Date(milliseconds + CHINA_OFFSET_MILLIS).toISOString();
  return { date: chinaTime.slice(0, 10), time: chinaTime.slice(11, 16) };
}

/** Reads the first trip of a public transport answer, with what is wrong on its lines. A trip without any ride is no trip here. */
export function normalizeTransitLeg(
  payload: Record<string, unknown>,
  departure: ChinaDeparture,
  lineNotices: LineNotices = NO_NOTICES,
): LegWithGeometry {
  const route = requireRecord(payload["route"]);
  const transits = route["transits"];
  if (!Array.isArray(transits)) throw new ApiError("UPSTREAM_UNAVAILABLE");
  if (transits.length === 0) throw new ApiError("NO_ROUTE");
  const transit = requireRecord(transits[0]);
  const cost = requireRecord(transit["cost"]);
  const distanceMeters = requireAmapNumber(transit["distance"]);
  const durationSeconds = requireAmapNumber(cost["duration"]);
  const steps = normalizeSegments(transit["segments"], departure, lineNotices);
  if (!steps.some(({ step }) => step.travelMode === "TRANSIT")) throw new ApiError("NO_ROUTE");
  const points = mergeGeometry(steps.map(({ points: stepPoints }) => stepPoints));
  requireGeometryForNontrivialLeg(distanceMeters, durationSeconds, points);
  const legBase: NormalizedRouteLeg = {
    distanceMeters,
    durationSeconds,
    steps: steps.map(({ step }) => step),
  };
  return { leg: withEncodedPolyline(legBase, points), points };
}

function normalizeSegments(value: unknown, departure: ChinaDeparture, lineNotices: LineNotices): StepWithGeometry[] {
  if (!Array.isArray(value)) throw new ApiError("UPSTREAM_UNAVAILABLE");
  const segments = value.map(requireRecord);
  const firstTrain = segments.findIndex((segment) => isFilled(segment["railway"]));
  return segments.flatMap((segment, index) => {
    // Nobody knows which train the user takes in the end, and with that when they are here.
    const isTimeKnown = firstTrain < 0 || index <= firstTrain;
    const railway = normalizeTransitRailway(segment["railway"], departure);
    const taxi = normalizeTransitTaxi(segment["taxi"]);
    return [
      ...normalizeTransitWalking(segment["walking"]),
      ...normalizeTransitBus(segment["bus"], lineNotices, isTimeKnown),
      ...(railway === undefined ? [] : [railway]),
      ...(taxi === undefined ? [] : [taxi]),
    ];
  });
}

function normalizeTransitWalking(value: unknown): StepWithGeometry[] {
  if (!isFilled(value)) return [];
  const distanceMeters = optionalAmapNumber(value["distance"]) ?? 0;
  const durationSeconds = durationOf(value);
  const steps = value["steps"];
  if (Array.isArray(steps) && steps.length > 0) {
    return withSharedDuration(steps.map((step) => normalizeRoadStep(step, "WALK", true)), durationSeconds);
  }
  if (distanceMeters === 0 && durationSeconds === 0) return [];
  return [{ step: { travelMode: "WALK", distanceMeters, durationSeconds }, points: [] }];
}

/** AMap says how long a walk takes, but not its steps: each gets as much of it as it has of the length. */
function withSharedDuration(steps: StepWithGeometry[], durationSeconds: number): StepWithGeometry[] {
  const distanceMeters = steps.reduce((sum, { step }) => sum + step.distanceMeters, 0);
  if (distanceMeters === 0 || steps.some(({ step }) => step.durationSeconds > 0)) return steps;
  return steps.map(({ step, points }) => ({
    step: { ...step, durationSeconds: Math.round((durationSeconds * step.distanceMeters) / distanceMeters) },
    points,
  }));
}

function normalizeTransitBus(value: unknown, lineNotices: LineNotices, isTimeKnown: boolean): StepWithGeometry[] {
  if (!isFilled(value)) return [];
  const buslines = value["buslines"];
  if (!Array.isArray(buslines)) throw new ApiError("UPSTREAM_UNAVAILABLE");
  return buslines.map((lineValue) => {
    const line = requireRecord(lineValue);
    const stops = stopsOf(line["via_stops"]);
    const notices = [isTimeKnown ? hoursWarning(line) : undefined, noticeOf(line, lineNotices)]
      .filter((notice) => notice !== undefined);
    return rideStep(line, durationOf(line), {
      departureStop: stopName(line["departure_stop"] ?? line["start_stop"]),
      arrivalStop: stopName(line["arrival_stop"] ?? line["end_stop"]),
      departureEntrance: gateName(line["departure_stop"], "entrance"),
      arrivalExit: gateName(line["arrival_stop"], "exit"),
      lineName: readableText(line["name"], MAX_NAME_LENGTH),
      vehicleType: normalizeVehicleType(line["type"]),
      stopCount: rideLength(line["via_num"], stops),
      stops,
      notices: notices.length === 0 ? undefined : notices,
      firstDeparture: clock(line["station_start_time"]),
      lastDeparture: clock(line["station_end_time"]),
    });
  });
}

/**
 * AMap takes any train of the day as its example, whatever time was asked for. So its times stand
 * where the timetable has them, and not where a ride is expected.
 */
function normalizeTransitRailway(value: unknown, departure: ChinaDeparture): StepWithGeometry | undefined {
  if (!isFilled(value)) return undefined;
  const durationSeconds = optionalAmapNumber(
    value["duration"] ?? optionalRecord(value["cost"])?.["duration"] ?? value["time"],
  ) ?? 0;
  const leaves = trainTime(optionalRecord(value["departure_stop"])?.["time"], departure);
  const arrives = leaves === undefined || durationSeconds === 0 ? undefined : leaves + durationSeconds * 1_000;
  const stops = stopsOf(value["via_stops"], leaves, departure);
  return rideStep(value, durationSeconds, {
    departureStop: stopName(value["departure_stop"]),
    arrivalStop: stopName(value["arrival_stop"]),
    lineName: readableText(value["trip"], MAX_NAME_LENGTH),
    vehicleType: "TRAIN",
    service: /字头的(.{1,8}?)(?:火车)?$/.exec(readableText(value["type"]) ?? "")?.[1],
    headsign: /-([^()（）-]+)[)）]$/.exec(readableText(value["name"]) ?? "")?.[1],
    stopCount: rideLength(undefined, stops),
    stops,
    ...(leaves === undefined || arrives === undefined ? {} : {
      scheduledDepartureTime: chinaTime(leaves),
      scheduledArrivalTime: chinaTime(arrives),
      departureTimeZone: CHINA_ZONE,
      arrivalTimeZone: CHINA_ZONE,
    }),
  });
}

function normalizeTransitTaxi(value: unknown): StepWithGeometry | undefined {
  if (!isFilled(value)) return undefined;
  const distanceMeters = optionalAmapNumber(value["distance"]) ?? 0;
  const durationSeconds = durationOf(value) || (optionalAmapNumber(value["drivetime"]) ?? 0);
  const points = optionalTransitPolyline(value["polyline"]);
  return {
    step: withEncodedPolyline({ travelMode: "DRIVE", distanceMeters, durationSeconds }, points),
    points,
  };
}

function rideStep(
  ride: Record<string, unknown>,
  durationSeconds: number,
  details: { [Name in keyof NormalizedTransitDetails]?: NormalizedTransitDetails[Name] | undefined },
): StepWithGeometry {
  const points = optionalTransitPolyline(ride["polyline"]);
  const transit = Object.fromEntries(
    Object.entries(details).filter(([, value]) => value !== undefined),
  ) as NormalizedTransitDetails;
  const base: NormalizedRouteStep = {
    travelMode: "TRANSIT",
    distanceMeters: optionalAmapNumber(ride["distance"]) ?? 0,
    durationSeconds,
    ...(Object.keys(transit).length === 0 ? {} : { transit }),
  };
  return { step: withEncodedPolyline(base, points), points };
}

/** A line that may not run any more at that hour. */
function hoursWarning(line: Record<string, unknown>): TransitNotice | undefined {
  const warning = HOURS_WARNINGS.get(line["bustimetag"]);
  return warning === undefined ? undefined : { title: readableText(line["bus_time_tips"], MAX_NOTICE_LENGTH) ?? warning, affectsRide: true };
}

/** The stops between; those of a train, which leaves at [trainLeaves], with the time it gets there. */
function stopsOf(value: unknown, trainLeaves?: number, departure?: ChinaDeparture): TransitStop[] | undefined {
  if (!Array.isArray(value) || value.length === 0 || value.length > MAX_STOPS) return undefined;
  const stops = value.flatMap((stop: unknown) => {
    const name = readableText(optionalRecord(stop)?.["name"]);
    if (name === undefined) return [];
    const time = departure === undefined ? undefined : trainTime(optionalRecord(stop)?.["time"], departure);
    const station = { name, ...stationLocation(optionalRecord(stop)?.["location"]) };
    if (time === undefined || trainLeaves === undefined) return [station];
    return [{ ...station, scheduledArrivalTime: chinaTime(time < trainLeaves ? time + DAY_MILLIS : time) }];
  });
  // With one of them missing the others would be counted wrongly.
  return stops.length === value.length ? stops : undefined;
}

function stationLocation(location: unknown): Pick<TransitStop, "coordinate"> {
  if (typeof location !== "string") return {};
  try {
    return { coordinate: gcj02ToWgs84(parseCoordinatePair(location)) };
  } catch {
    // Some stations only have a name. An invalid optional coordinate must not discard the ride.
    return {};
  }
}

/** How many stops the user stays on for, the one to get off at included. */
function rideLength(stopsBetween: unknown, stops: readonly TransitStop[] | undefined): number | undefined {
  if (typeof stopsBetween === "string" && /^\d{1,3}$/.test(stopsBetween)) return Number(stopsBetween) + 1;
  return stops === undefined ? undefined : stops.length + 1;
}

function durationOf(value: Record<string, unknown>): number {
  return optionalAmapNumber(value["duration"] ?? optionalRecord(value["cost"])?.["duration"]) ?? 0;
}

function gateName(stop: unknown, kind: "entrance" | "exit"): string | undefined {
  return readableText(optionalRecord(optionalRecord(stop)?.[kind])?.["name"], 64);
}

function stopName(value: unknown): string | undefined {
  return readableText(optionalRecord(value)?.["name"], MAX_NAME_LENGTH);
}

/** "0512" as "05:12". */
function clock(value: unknown): string | undefined {
  const digits = /^([01]\d|2[0-3])([0-5]\d)$/.exec(readableText(value) ?? "");
  return digits === null ? undefined : `${digits[1]}:${digits[2]}`;
}

/** Milliseconds for "2135" on the day of the journey; hours from 24 on belong to the next one. */
function trainTime(value: unknown, departure: ChinaDeparture): number | undefined {
  const digits = /^([0-4]\d)([0-5]\d)$/.exec(readableText(value) ?? "");
  if (digits === null) return undefined;
  const midnight = Date.parse(`${departure.date}T00:00:00+08:00`);
  return midnight + (Number(digits[1]) * 60 + Number(digits[2])) * 60_000;
}

function chinaTime(milliseconds: number): string {
  return new Date(milliseconds + CHINA_OFFSET_MILLIS).toISOString().replace(/\.\d+Z$/, "+08:00");
}

/** AMap leaves out what a trip does not have as an empty object, an empty list or not at all. */
function isFilled(value: unknown): value is Record<string, unknown> {
  const record = optionalRecord(value);
  return record !== undefined && Object.keys(record).length > 0;
}

function normalizeVehicleType(value: unknown): string | undefined {
  const type = readableText(value, 128);
  if (type === undefined) return undefined;
  if (type.includes("地铁")) return "SUBWAY";
  // Not 电车 alone: a 无轨电车 is a bus with wires above it.
  if (type.includes("有轨电车")) return "TRAM";
  if (type.includes("轻轨") || type.includes("磁悬浮")) return "LIGHT_RAIL";
  if (type.includes("铁路") || type.includes("火车") || type.includes("高铁")) return "TRAIN";
  if (type.includes("公交") || type.includes("巴士") || type.includes("无轨电车") || /bus/i.test(type)) return "BUS";
  return undefined;
}
