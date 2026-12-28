import { SourceFault } from "../web/source-guard.js";
import type { LiveBus, LiveLine, LiveLineDetail, LivePrediction, LiveStation } from "./types.js";

const SUCCESS_STATUS = "00";
/** "The line has changed, search again": an answer about the line and no fault of the source. */
const LINE_GONE_STATUS = "10004";
/** What the source gives as the city of a place it does not serve. */
const NO_CITY_ID = "-1";
/** A prediction taken from the timetable instead of from a bus on its way. */
const TIMETABLE_TYPE = 1;
const MAX_ID_LENGTH = 64;

type JsonRecord = Readonly<Record<string, unknown>>;
type Envelope = Readonly<{ status: string | undefined; data: JsonRecord }>;

/** Takes the JSON out of the `**YGKJ…YGKJ##` around it. Undefined `data` would be no answer at all. */
export function parseH5Answer(text: string): Envelope {
  if (text.replace(/^\uFEFF/, "").trimStart().startsWith("<")) throw new SourceFault("blocked");
  const start = text.indexOf("{");
  const end = text.lastIndexOf("}");
  if (start < 0 || end < start) throw new SourceFault("changed");
  let parsed: unknown;
  try {
    parsed = JSON.parse(text.slice(start, end + 1)) as unknown;
  } catch (error) {
    throw new SourceFault("changed", { cause: error });
  }
  const answer = recordOf(recordOf(parsed)["jsonr"]);
  const status = answer["status"];
  return { status: status === undefined ? undefined : String(status), data: recordOf(answer["data"]) };
}

export function cityIdOf(answer: Envelope): string | undefined {
  const cityId = idOf(recordOf(successful(answer)["localCity"])["cityId"]);
  return cityId === NO_CITY_ID ? undefined : cityId;
}

export function linesOf(answer: Envelope): readonly LiveLine[] {
  return listOf(recordOf(successful(answer)["result"])["lines"]).map((value) => {
    const line = recordOf(value);
    const lineNo = textOf(line["lineNo"]);
    const name = textOf(line["name"]);
    if (name === undefined && lineNo === undefined) throw new SourceFault("changed");
    return {
      lineId: idOf(line["lineId"]),
      direction: idOf(line["direction"] ?? 0),
      name: name ?? "",
      ...(lineNo === undefined ? {} : { lineNo }),
    };
  });
}

export function lineDetailOf(answer: Envelope): LiveLineDetail | undefined {
  if (answer.status === LINE_GONE_STATUS) return undefined;
  const data = successful(answer);
  const line = recordOf(data["line"]);
  const targetOrder = wholeNumber(data["targetOrder"]);
  return {
    ...(targetOrder === undefined ? {} : { targetOrder }),
    destinations: [line["endSn"], line["destinationName"]].flatMap((name) => textOf(name) ?? []),
    stations: listOf(data["stations"]).map(stationOf),
    // A line that does not run at this hour has no list of buses at all.
    buses: data["buses"] === undefined || data["buses"] === null ? [] : listOf(data["buses"]).map(busOf),
  };
}

function stationOf(value: unknown): LiveStation {
  const station = recordOf(value);
  const order = wholeNumber(station["order"]);
  const name = textOf(station["sn"]);
  if (order === undefined || name === undefined) throw new SourceFault("changed");
  return { order, name };
}

function busOf(value: unknown): LiveBus {
  const bus = recordOf(value);
  const order = wholeNumber(bus["order"]);
  const travels = bus["travels"];
  const isTimetable = isSchedule(bus);
  const predictions = isTimetable || travels === undefined || travels === null ? [] : listOf(travels).flatMap(predictionOf);
  return { ...(order === undefined ? {} : { order }), predictions };
}

function predictionOf(value: unknown): readonly LivePrediction[] {
  const travel = recordOf(value);
  const order = wholeNumber(travel["order"]);
  const seconds = wholeNumber(travel["travelTime"]);
  if (order === undefined || seconds === undefined || seconds < 0 || isSchedule(travel)) return [];
  return [{ order, seconds }];
}

function isSchedule(value: JsonRecord): boolean {
  return value["rType"] === TIMETABLE_TYPE || value["rType"] === String(TIMETABLE_TYPE);
}

function successful(answer: Envelope): JsonRecord {
  if (answer.status !== undefined && answer.status !== SUCCESS_STATUS) throw new SourceFault("changed");
  return answer.data;
}

function recordOf(value: unknown): JsonRecord {
  if (typeof value !== "object" || value === null || Array.isArray(value)) throw new SourceFault("changed");
  return value as JsonRecord;
}

function listOf(value: unknown): readonly unknown[] {
  if (!Array.isArray(value)) throw new SourceFault("changed");
  return value;
}

function idOf(value: unknown): string {
  const id = typeof value === "number" ? String(value) : value;
  if (typeof id !== "string" || id.length === 0 || id.length > MAX_ID_LENGTH) throw new SourceFault("changed");
  return id;
}

function textOf(value: unknown): string | undefined {
  return typeof value === "string" && value.trim().length > 0 ? value : undefined;
}

function wholeNumber(value: unknown): number | undefined {
  return typeof value === "number" && Number.isSafeInteger(value) ? value : undefined;
}
