import { setTimeout as delay } from "node:timers/promises";
import type { TransitNotice } from "../contract.js";
import { optionalRecord, readableText } from "./values.js";

/** The older interface leaves out taxis and some last walks, but it alone tells what is wrong on a line. */
export const AMAP_LINE_NOTICES_URL = "https://restapi.amap.com/v3/direction/transit/integrated";

const MAX_NOTICE_LENGTH = 300;
/** A route that is there already does not wait longer for what is wrong on its lines. */
const WAIT_MILLIS = 1_000;

/** What is wrong on a line, by its id, which is the same in both interfaces, and by its name. */
export type LineNotices = ReadonlyMap<string, TransitNotice>;

export const NO_NOTICES: LineNotices = new Map();

/** Anything that comes in another form is left out: the route does not depend on it. */
export function readLineNotices(payload: Record<string, unknown>): LineNotices {
  const transits = optionalRecord(payload["route"])?.["transits"];
  if (!Array.isArray(transits)) return NO_NOTICES;
  return new Map(transits.flatMap((transit: unknown) => {
    const emergency = optionalRecord(optionalRecord(transit)?.["emergency"]);
    const title = readableText(emergency?.["ldescription"], MAX_NOTICE_LENGTH);
    if (title === undefined) return [];
    const notice: TransitNotice = emergency?.["linetype"] === "2" ? { title, affectsRide: false } : { title };
    return [emergency?.["busid"], emergency?.["busname"]].flatMap((line) => {
      const key = readableText(line);
      return key === undefined ? [] : [[key, notice] as const];
    });
  }));
}

export function noticeOf(line: Record<string, unknown>, notices: LineNotices): TransitNotice | undefined {
  const name = readableText(line["name"])?.replace(/[(（][^(（]*--.*$/, "");
  return notices.get(readableText(line["id"]) ?? "") ?? notices.get(name ?? "");
}

/** What has come of [notices] by the time the route is there, or little later. */
export async function withinReason(notices: Promise<LineNotices>): Promise<LineNotices> {
  const waiting = new AbortController();
  const nothing = delay(WAIT_MILLIS, NO_NOTICES, { signal: waiting.signal }).catch(() => NO_NOTICES);
  try {
    return await Promise.race([notices, nothing]);
  } finally {
    waiting.abort();
  }
}
