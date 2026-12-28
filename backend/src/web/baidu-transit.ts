import type {
  Coordinate,
  NormalizedRoute,
  NormalizedRouteLeg,
  NormalizedRouteStep,
  NormalizedTransitDetails,
  TransitStop,
} from "../contract.js";
import { ApiError } from "../errors.js";
import { bd09McToWgs84, wgs84ToBd09Mc } from "../geo/bd09.js";
import { encodePolyline } from "../geo/polyline.js";
import {
  assertShapeMatchesDistance,
  decodeLegacyGeo,
  decodeOptionalLine,
  decodeOptionalWalk,
  mergeShapes,
  readCompressedPoint,
} from "./baidu-geometry.js";
import {
  BAIDU_WEB_AUTO_CITY,
  baiduWebBlgUrl,
  baiduWebBslUrl,
  type BaiduEnvelope,
} from "./baidu-request.js";
import { SourceFault } from "./source-guard.js";

const MAX_PLANS = 12;
const MAX_RIDES = 12;
const MAX_STATIONS = 250;
const MAX_TEXT_LENGTH = 256;
const LOCAL_INSTANT = /^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}$/;
const CLOCK = /^([01]\d|2[0-3]):[0-5]\d$/;
const HEX_COLOR = /^#[0-9a-fA-F]{6}$/;

type RecordValue = Readonly<Record<string, unknown>>;

export type BaiduTransitSupport = Readonly<{
  origin: Coordinate;
  destination: Coordinate;
  getJson: (url: string) => Promise<BaiduEnvelope>;
  remainingMillis: () => number;
  available: () => boolean;
}>;

type ExtFields = Readonly<{
  time: number;
  distance: number;
  walkTime: number;
  walkDistance: number;
  departTime?: string;
  arriveTime?: string;
}>;

type StopRaw = Readonly<{
  name?: string;
  uid?: string;
  geo?: string;
}>;

type WalkRaw = Readonly<{
  distance: number;
  time: number;
  geo?: string;
  exit?: string;
  entrance?: string;
}>;

type StopEntry = Readonly<{
  getOn: StopRaw;
  getOff: StopRaw;
  walk: WalkRaw;
}>;

type RideRaw = Readonly<{
  uid: string;
  name?: string;
  geo?: string;
  time: number;
  distance: number;
  stationNum: number;
  stUid: string;
  edUid: string;
  lineColor?: string;
  lastStation?: string;
  startTime?: string;
  endTime?: string;
  type?: number;
}>;

type ParsedPlan = Readonly<{
  ext: ExtFields;
  stops: readonly StopEntry[];
  rides: readonly RideRaw[];
}>;

type LineInfo = Readonly<{
  name?: string;
  lineColor?: string;
  startTime?: string;
  endTime?: string;
  stations: readonly (TransitStop & Readonly<{ uid: string }>)[];
}>;

/**
 * Turns the first usable city bus scheme into a route. Rides and walks must have real geometry;
 * the page's `blg` call fills missing parts, and a scheme that still lacks geometry is dropped.
 */
export async function normalizeBaiduTransit(
  answer: BaiduEnvelope,
  support: BaiduTransitSupport,
): Promise<NormalizedRoute> {
  const type = answer.result["type"];
  if (type === 48) throw new ApiError("UPSTREAM_UNAVAILABLE");
  if (type !== 14) throw changed();
  const total = optionalNumber(answer.result["total"]);
  if (total === 0) throw new ApiError("NO_ROUTE");
  if (!Array.isArray(answer.content)) throw changed();
  if (answer.content.length === 0) throw new ApiError("NO_ROUTE");
  const city = cityOf(answer.currentCity);
  let lastFailure: unknown;
  for (const rawPlan of answer.content.slice(0, MAX_PLANS)) {
    if (support.remainingMillis() < 1) break;
    try {
      const plan = readPlan(rawPlan);
      return await buildPlan(plan, city, support);
    } catch (error) {
      if (!support.available()) throw error;
      if (error instanceof SourceFault && error.kind === "blocked") throw error;
      if (error instanceof ApiError || error instanceof SourceFault) {
        lastFailure = error;
        continue;
      }
      throw error;
    }
  }
  if (lastFailure instanceof ApiError || lastFailure instanceof SourceFault) throw lastFailure;
  throw new ApiError("UPSTREAM_UNAVAILABLE");
}

async function buildPlan(
  plan: ParsedPlan,
  city: string,
  support: BaiduTransitSupport,
): Promise<NormalizedRoute> {
  validateTiming(plan);
  const rideShapes: Array<Coordinate[] | undefined> = plan.rides.map((ride) => decodeOptionalLine(ride.geo));
  const walkShapes: Array<Coordinate[] | undefined> = plan.stops.map((stop) =>
    stop.walk.distance === 0 && stop.walk.time === 0 ? [] : decodeOptionalWalk(stop.walk.geo),
  );
  if (hasMissingGeometry(plan, rideShapes, walkShapes)) {
    await fillWithBlg(plan, rideShapes, walkShapes, city, support);
  }
  if (hasMissingGeometry(plan, rideShapes, walkShapes)) throw changed();

  for (const [index, ride] of plan.rides.entries()) {
    const shape = rideShapes[index];
    if (shape === undefined) throw changed();
    assertShapeMatchesDistance(shape, ride.distance, 100);
  }
  for (const [index, stop] of plan.stops.entries()) {
    const shape = walkShapes[index];
    if (shape === undefined) throw changed();
    if (stop.walk.distance > 0 || stop.walk.time > 0) {
      // Short walks through stations can be longer than the outdoor polyline drawn for them.
      assertShapeMatchesDistance(shape, stop.walk.distance, 500);
    }
  }

  const lines = await readLines(plan.rides, city, support);
  const rawSteps: Array<Readonly<{ step: NormalizedRouteStep; shape: Coordinate[] }>> = [];
  for (const [index, ride] of plan.rides.entries()) {
    const walk = plan.stops[index]?.walk;
    const walkShape = walkShapes[index];
    if (walk !== undefined && walkShape !== undefined && (walk.distance > 0 || walk.time > 0)) {
      rawSteps.push({
        step: {
          travelMode: "WALK",
          distanceMeters: walk.distance,
          durationSeconds: walk.time,
          ...(walkShape.length === 0 ? {} : { encodedPolyline: encodePolyline(walkShape) }),
          instruction: "步行",
        },
        shape: walkShape,
      });
    }
    const shape = rideShapes[index];
    const boarding = plan.stops[index];
    const alighting = plan.stops[index + 1];
    if (shape === undefined || boarding?.getOn.name === undefined || alighting?.getOff.name === undefined) throw changed();
    const line = lines[index];
    rawSteps.push({
      step: {
        travelMode: "TRANSIT",
        distanceMeters: ride.distance,
        durationSeconds: ride.time,
        ...(shape.length === 0 ? {} : { encodedPolyline: encodePolyline(shape) }),
        transit: transitDetails(ride, boarding, alighting, line),
      },
      shape,
    });
  }
  const trailingWalk = plan.stops[plan.rides.length]?.walk;
  const trailingShape = walkShapes[plan.rides.length];
  if (
    trailingWalk !== undefined && trailingShape !== undefined &&
    (trailingWalk.distance > 0 || trailingWalk.time > 0)
  ) {
    rawSteps.push({
      step: {
        travelMode: "WALK",
        distanceMeters: trailingWalk.distance,
        durationSeconds: trailingWalk.time,
        ...(trailingShape.length === 0 ? {} : { encodedPolyline: encodePolyline(trailingShape) }),
        instruction: "步行",
      },
      shape: trailingShape,
    });
  }
  if (rawSteps.length === 0) throw changed();
  const shape = mergeShapes(rawSteps.map(({ shape: stepShape }) => stepShape));
  assertShapeMatchesDistance(shape, plan.ext.distance, 500);
  const steps = rawSteps.map(({ step }) => step);
  const encodedPolyline = encodePolyline(shape);
  const leg: NormalizedRouteLeg = {
    distanceMeters: plan.ext.distance,
    durationSeconds: plan.ext.time,
    encodedPolyline,
    steps,
  };
  return {
    distanceMeters: plan.ext.distance,
    durationSeconds: plan.ext.time,
    encodedPolyline,
    legs: [leg],
  };
}

function readPlan(value: unknown): ParsedPlan {
  const object = requiredRecord(value);
  const ext = readExt(requiredArray(object["exts"])[0]);
  const rawStops = requiredArray(object["stops"]);
  const firstStopList = requiredArray(rawStops[0]);
  if (firstStopList.length < 2 || firstStopList.length > MAX_RIDES + 1) throw changed();
  const stops = firstStopList.map(readStopEntry);
  const lines = requiredArray(object["lines"]);
  const firstLineList = requiredArray(lines[0]);
  const rides = firstLineList
    .filter((item): item is RecordValue => typeof item === "object" && item !== null && !Array.isArray(item))
    .map(readRide);
  if (rides.length === 0 || rides.length !== stops.length - 1) throw changed();
  return { ext, stops, rides };
}

function readExt(value: unknown): ExtFields {
  const ext = requiredRecord(value);
  const departTime = optionalString(ext["depart_time"]);
  const arriveTime = optionalString(ext["arrive_time"]);
  return {
    time: requiredAmount(ext["time"]),
    distance: requiredAmount(ext["distance"]),
    walkTime: requiredAmount(ext["walk_time"]),
    walkDistance: requiredAmount(ext["walk_distance"]),
    ...(departTime === undefined ? {} : { departTime }),
    ...(arriveTime === undefined ? {} : { arriveTime }),
  };
}

function readStopEntry(value: unknown): StopEntry {
  const stop = requiredRecord(value);
  return {
    getOn: readStop(stop["getOn"]),
    getOff: readStop(stop["getOff"]),
    walk: readWalk(stop["walk"]),
  };
}

function readStop(value: unknown): StopRaw {
  if (value === undefined || value === null) return {};
  const stop = requiredRecord(value);
  const name = cleanText(stop["name"], MAX_TEXT_LENGTH);
  const uid = optionalString(stop["uid"]);
  const geo = optionalString(stop["geo"]);
  return {
    ...(name === undefined ? {} : { name }),
    ...(uid === undefined ? {} : { uid }),
    ...(geo === undefined ? {} : { geo }),
  };
}

function readWalk(value: unknown): WalkRaw {
  if (value === undefined || value === null) return { distance: 0, time: 0 };
  const walk = requiredRecord(value);
  const geo = optionalString(walk["geo"]);
  // A transfer walk starts at the previous ride's exit and ends at the next ride's entrance.
  const exit = gateName(walk["sname"]);
  const entrance = gateName(walk["ename"]);
  return {
    distance: requiredAmount(walk["distance"] ?? 0),
    time: requiredAmount(walk["time"] ?? 0),
    ...(geo === undefined ? {} : { geo }),
    ...(exit === undefined ? {} : { exit }),
    ...(entrance === undefined ? {} : { entrance }),
  };
}

/** The app supplies the direction, so “B东北入口” and “C东南口出” need only the sign names. */
function gateName(value: unknown): string | undefined {
  const label = cleanText(value, 64);
  if (!label || /^(?:出入|出|入)?口$/.test(label)) return undefined;
  const gate = label.replace(/口[入出]$/, "口").replace(/(?<!出)入口$/, "口").replace(/\s+口$/, "口");
  if (gate.length < 2 || !gate.endsWith("口")) return undefined;
  return gate.replace(/^(\d+)口$/, "$1号口");
}

function readRide(value: RecordValue): RideRaw {
  const uid = requiredString(value["uid"]);
  const name = cleanText(value["name"], MAX_TEXT_LENGTH);
  const geo = optionalString(value["geo"]);
  const lineColor = optionalString(value["lineColor"] ?? value["line_color"]);
  const lastStation = cleanText(value["last_station"], MAX_TEXT_LENGTH);
  const startTime = optionalString(value["startTime"]);
  const endTime = optionalString(value["endTime"]);
  const type = optionalNumber(value["type"]);
  const stationNum = requiredAmount(value["station_num"]);
  if (!Number.isInteger(stationNum)) throw changed();
  return {
    uid,
    ...(name === undefined ? {} : { name }),
    ...(geo === undefined ? {} : { geo }),
    time: requiredAmount(value["time"]),
    distance: requiredAmount(value["distance"]),
    stationNum,
    stUid: requiredString(value["st_uid"]),
    edUid: requiredString(value["ed_uid"]),
    ...(lineColor === undefined ? {} : { lineColor }),
    ...(lastStation === undefined ? {} : { lastStation }),
    ...(startTime === undefined ? {} : { startTime }),
    ...(endTime === undefined ? {} : { endTime }),
    ...(type === undefined ? {} : { type }),
  };
}

function validateTiming(plan: ParsedPlan): void {
  const walkTime = sum(plan.stops.map((stop) => stop.walk.time));
  const walkDistance = sum(plan.stops.map((stop) => stop.walk.distance));
  const rideTime = sum(plan.rides.map((ride) => ride.time));
  const rideDistance = sum(plan.rides.map((ride) => ride.distance));
  if (Math.abs(walkTime - plan.ext.walkTime) > Math.max(5, plan.ext.walkTime * 0.02) + 1e-9) throw changed();
  if (Math.abs(walkDistance - plan.ext.walkDistance) > Math.max(10, plan.ext.walkDistance * 0.02) + 1e-9) {
    throw changed();
  }
  if (Math.abs(walkDistance + rideDistance - plan.ext.distance) > Math.max(10, plan.ext.distance * 0.02) + 1e-9) {
    throw changed();
  }
  if (walkTime + rideTime > plan.ext.time + 1) throw changed();
  if (plan.ext.departTime !== undefined && plan.ext.arriveTime !== undefined) {
    const depart = localInstant(plan.ext.departTime);
    const arrive = localInstant(plan.ext.arriveTime);
    if (depart === undefined || arrive === undefined || arrive < depart) throw changed();
    if (Math.abs((arrive - depart) / 1_000 - plan.ext.time) > Math.max(5, plan.ext.time * 0.01)) throw changed();
  }
}

async function fillWithBlg(
  plan: ParsedPlan,
  rideShapes: Array<Coordinate[] | undefined>,
  walkShapes: Array<Coordinate[] | undefined>,
  city: string,
  support: BaiduTransitSupport,
): Promise<void> {
  let response: BaiduEnvelope;
  try {
    const start = readCompressedPoint(plan.stops[0]?.getOff.geo) ?? bdPoint(support.origin);
    const end = readCompressedPoint(plan.stops.at(-1)?.getOn.geo) ?? bdPoint(support.destination);
    const uids = plan.rides.flatMap((ride) => [ride.stUid, ride.edUid]);
    response = await support.getJson(baiduWebBlgUrl(city, start, end, uids));
  } catch (error) {
    if (!support.available()) throw error;
    if (error instanceof SourceFault && error.kind === "blocked") throw error;
    return;
  }
  const content = response.content;
  if (typeof content !== "object" || content === null || Array.isArray(content)) return;
  const record = content as RecordValue;
  const rawLines = Array.isArray(record["line"]) ? record["line"] : [];
  const byUid = new Map<string, unknown>();
  rawLines.forEach((item, index) => {
    if (typeof item !== "object" || item === null || Array.isArray(item)) return;
    const line = item as RecordValue;
    const uid = optionalString(line["uid"]);
    if (uid !== undefined) byUid.set(uid, line["geo"]);
    if (index < plan.rides.length) {
      const ride = plan.rides[index];
      if (ride !== undefined && uid === undefined) byUid.set(ride.uid, line["geo"]);
    }
  });
  for (const [index, ride] of plan.rides.entries()) {
    if (rideShapes[index] !== undefined) continue;
    const geo = byUid.get(ride.uid);
    if (geo !== undefined) rideShapes[index] = decodeOptionalLine(geo);
  }
  const rawWalks = Array.isArray(record["walk"]) ? record["walk"] : [];
  for (const [index, shape] of walkShapes.entries()) {
    if (shape !== undefined) continue;
    const item = rawWalks[index];
    if (typeof item !== "object" || item === null || Array.isArray(item)) continue;
    const geo = (item as RecordValue)["geo"];
    if (geo !== undefined) walkShapes[index] = decodeOptionalWalk(geo);
  }
}

function hasMissingGeometry(
  plan: ParsedPlan,
  rideShapes: readonly (Coordinate[] | undefined)[],
  walkShapes: readonly (Coordinate[] | undefined)[],
): boolean {
  return plan.rides.some((_, index) => rideShapes[index] === undefined) ||
    plan.stops.some((stop, index) =>
      (stop.walk.distance > 0 || stop.walk.time > 0) && walkShapes[index] === undefined);
}

async function readLines(
  rides: readonly RideRaw[],
  city: string,
  support: BaiduTransitSupport,
): Promise<Array<LineInfo | undefined>> {
  const cache = new Map<string, LineInfo | undefined>();
  const result: Array<LineInfo | undefined> = [];
  for (const ride of rides) {
    if (support.remainingMillis() < 1) {
      result.push(undefined);
      continue;
    }
    if (cache.has(ride.uid)) {
      result.push(cache.get(ride.uid));
      continue;
    }
    let line: LineInfo | undefined;
    try {
      const answer = await support.getJson(baiduWebBslUrl(city, ride.uid));
      line = readLineInfo(answer.content);
    } catch (error) {
      if (!support.available()) throw error;
      if (error instanceof SourceFault && error.kind === "blocked") throw error;
      line = undefined;
    }
    cache.set(ride.uid, line);
    result.push(line);
  }
  return result;
}

function readLineInfo(content: unknown): LineInfo | undefined {
  if (!Array.isArray(content) || content[0] === undefined) return undefined;
  const raw = content[0];
  if (typeof raw !== "object" || raw === null || Array.isArray(raw)) return undefined;
  const line = raw as RecordValue;
  const name = cleanText(line["name"], MAX_TEXT_LENGTH);
  const lineColor = optionalString(line["lineColor"] ?? line["line_color"]);
  const startTime = optionalString(line["startTime"]);
  const endTime = optionalString(line["endTime"]);
  const rawStations = Array.isArray(line["stations"]) ? line["stations"].slice(0, MAX_STATIONS) : [];
  const stations = rawStations.flatMap((value) => {
    if (typeof value !== "object" || value === null || Array.isArray(value)) return [];
    const station = value as RecordValue;
    const uid = optionalString(station["uid"]);
    const stationName = cleanText(station["name"], MAX_TEXT_LENGTH);
    return uid === undefined || stationName === undefined ? [] : [{ uid, name: stationName, ...stationLocation(station["geo"]) }];
  });
  if (name === undefined && stations.length === 0) return undefined;
  return {
    ...(name === undefined ? {} : { name }),
    ...(lineColor === undefined ? {} : { lineColor }),
    ...(startTime === undefined ? {} : { startTime }),
    ...(endTime === undefined ? {} : { endTime }),
    stations,
  };
}

function stationLocation(geo: unknown): Pick<TransitStop, "coordinate"> {
  if (typeof geo !== "string" || geo.length > 1024) return {};
  try {
    const point = geo.startsWith("1|") ? decodeLegacyGeo(geo)[0] : readCompressedPoint(geo);
    if (!point || (point.x === 0 && point.y === 0)) return {};
    const coordinate = bd09McToWgs84(point);
    return Math.abs(coordinate.latitude) <= 90 && Math.abs(coordinate.longitude) <= 180 ? { coordinate } : {};
  } catch {
    return {};
  }
}

function transitDetails(
  ride: RideRaw,
  boarding: StopEntry,
  alighting: StopEntry,
  line: LineInfo | undefined,
): NormalizedTransitDetails {
  const color = [line?.lineColor, ride.lineColor]
    .find((value): value is string => value !== undefined && HEX_COLOR.test(value));
  // The ride has the times of the stop to get on at, the line only those of where it begins.
  const firstDeparture = [ride.startTime, line?.startTime]
    .find((value): value is string => value !== undefined && CLOCK.test(value));
  const lastDeparture = [ride.endTime, line?.endTime]
    .find((value): value is string => value !== undefined && CLOCK.test(value));
  const stopsOnTheWay = intermediateStops(ride, line);
  const headsign = ride.lastStation ?? line?.stations.at(-1)?.name;
  const lineName = line?.name ?? ride.name;
  const vehicleType = vehicleTypeOf(ride, line);
  const hasGates = vehicleType === "SUBWAY" || vehicleType === "LIGHT_RAIL";
  const details: { -readonly [Name in keyof NormalizedTransitDetails]?: NormalizedTransitDetails[Name] | undefined } = {
    departureStop: boarding.getOn.name,
    arrivalStop: alighting.getOff.name,
    departureEntrance: hasGates ? boarding.walk.entrance : undefined,
    arrivalExit: hasGates ? alighting.walk.exit : undefined,
    lineName,
    lineColor: color,
    headsign,
    vehicleType,
    stopCount: ride.stationNum,
    stops: stopsOnTheWay,
    firstDeparture,
    lastDeparture,
  };
  return Object.fromEntries(Object.entries(details).filter(([, value]) => value !== undefined)) as NormalizedTransitDetails;
}

function intermediateStops(ride: RideRaw, line: LineInfo | undefined): TransitStop[] | undefined {
  if (line === undefined || line.stations.length === 0) return undefined;
  // A circular line can call at the same station twice. Match the ordered pair, not the first name.
  const origins = line.stations.flatMap((station, index) =>
    station.uid === ride.stUid && line.stations[index + ride.stationNum]?.uid === ride.edUid ? [index] : [],
  );
  const boardIndex = origins[0];
  if (boardIndex === undefined || origins.length !== 1) return undefined;
  const stops = line.stations.slice(boardIndex + 1, boardIndex + ride.stationNum)
    .map(({ uid: _privateId, ...stop }) => stop);
  return stops.length === 0 ? undefined : stops;
}

// As in the app's chineseLineName, the last pair of brackets can contain stops
// with brackets of their own, e.g. 12路(北门(东侧)--南门(地铁站)).
function withoutLineEnds(name: string): string {
  if (!/[）)]$/.test(name)) return name;
  let depth = 0;
  for (let index = name.length - 1; index > 0; index--) {
    const char = name[index];
    if (char === ")" || char === "）") depth++;
    if (char === "(" || char === "（") depth--;
    if (depth === 0) return /[-—]/.test(name.slice(index)) ? name.slice(0, index) : name;
  }
  return name;
}

function vehicleTypeOf(ride: RideRaw, line: LineInfo | undefined): string {
  const name = withoutLineEnds(ride.name ?? line?.name ?? "");
  if (ride.type !== 1 && /^地铁(?:公交)?接驳/.test(name)) return "BUS";
  if (ride.type === 1 || /地铁|轻轨|磁浮|磁悬浮|有轨电车/.test(name)) {
    return /有轨电车/.test(name) ? "TRAM" : /轻轨|磁悬浮|磁浮/.test(name) ? "LIGHT_RAIL" : "SUBWAY";
  }
  if (/铁路|火车|高铁/.test(name)) return "TRAIN";
  if (/轮渡|渡轮/.test(name)) return "FERRY";
  return "BUS";
}

function cityOf(value: unknown): string {
  if (typeof value !== "object" || value === null || Array.isArray(value)) return BAIDU_WEB_AUTO_CITY;
  const code = (value as RecordValue)["code"];
  if (typeof code === "number" && Number.isInteger(code) && code >= 0) return String(code);
  if (typeof code === "string" && /^\d{1,10}$/.test(code)) return code;
  return BAIDU_WEB_AUTO_CITY;
}

function bdPoint(coordinate: Coordinate): Readonly<{ x: number; y: number }> {
  try {
    return wgs84ToBd09Mc(coordinate);
  } catch {
    throw changed();
  }
}

function localInstant(value: string): number | undefined {
  if (!LOCAL_INSTANT.test(value)) return undefined;
  const millis = Date.parse(`${value}+08:00`);
  return Number.isFinite(millis) ? millis : undefined;
}

function cleanText(value: unknown, maxLength: number): string | undefined {
  if (typeof value !== "string") return undefined;
  const text = value
    .replace(/<[^>]*>/g, " ")
    .replace(/&nbsp;/gi, " ")
    .replace(/\s+/g, " ")
    .trim();
  if (text.length === 0 || text.length > maxLength || /[\u0000-\u001f\u007f]/.test(text)) return undefined;
  return text;
}

function requiredRecord(value: unknown): RecordValue {
  if (typeof value !== "object" || value === null || Array.isArray(value)) throw changed();
  return value as RecordValue;
}

function requiredArray(value: unknown): readonly unknown[] {
  if (!Array.isArray(value)) throw changed();
  return value;
}

function requiredAmount(value: unknown): number {
  if (typeof value !== "number" || !Number.isFinite(value) || value < 0) throw changed();
  return value;
}

function optionalNumber(value: unknown): number | undefined {
  return typeof value === "number" && Number.isFinite(value) && value >= 0 ? value : undefined;
}

function requiredString(value: unknown): string {
  if (typeof value !== "string" || value.length === 0 || value.length > 128) throw changed();
  return value;
}

function optionalString(value: unknown): string | undefined {
  return typeof value === "string" && value.length > 0 ? value : undefined;
}

function sum(values: readonly number[]): number {
  const total = values.reduce((accumulator, value) => accumulator + value, 0);
  if (!Number.isFinite(total)) throw changed();
  return total;
}

function changed(cause?: unknown): SourceFault {
  return new SourceFault("changed", cause === undefined ? undefined : { cause });
}
