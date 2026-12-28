import type { TransitLiveRequest } from "../contract.js";
import type { LiveLine, LiveLineDetail, LiveStation } from "./types.js";

const LINE_SUFFIX = /(?:线路|路)$/u;

export type StopPair = Readonly<{ departure: LiveStation; arrival: LiveStation }>;

/** The same name in one form, whatever the width of its signs and letters. */
export function plainName(name: string): string {
  return name.normalize("NFKC").replace(/\s+/gu, "").toUpperCase();
}

/** "102路" is "102" for the source. */
export function lineNameWithoutSuffix(name: string): string {
  const plain = plainName(name);
  return plain.replace(LINE_SUFFIX, "") || plain;
}

/** Compare all matching directions, including those indexed by number rather than by name. */
export function linesNamed(lines: readonly LiveLine[], lineName: string): readonly LiveLine[] {
  const wanted = lineNameWithoutSuffix(lineName);
  return lines.filter(({ name, lineNo }) => {
    if (lineNameWithoutSuffix(name) === wanted) return true;
    if (lineNo === undefined) return false;
    const number = plainName(lineNo);
    return number === wanted || (/^\d+$/u.test(number) && number.replace(/^0+(?=\d)/u, "") === wanted);
  });
}

/** Where the ride begins and ends on this line. Undefined unless it is clear, and in this order. */
export function stopsOfRide(stations: readonly LiveStation[], request: TransitLiveRequest): StopPair | undefined {
  const departure = uniqueStop(stations, request.departureStop);
  if (!departure) return undefined;
  // A loop may visit the same stop on both sides of the boarding point (Shanghai 805).
  const ahead = stations.filter((station) => station.order > departure.order);
  const arrival = uniqueStop(ahead, request.arrivalStop);
  return arrival && { departure, arrival };
}

export function goesTo(detail: LiveLineDetail, direction: string | undefined): boolean {
  if (direction === undefined) return false;
  const wanted = plainName(direction);
  return detail.destinations.some((name) => plainName(name) === wanted);
}

/** Keep qualifiers and platform numbers. Two stops can differ only by one such suffix. */
function uniqueStop(stations: readonly LiveStation[], name: string): LiveStation | undefined {
  const wanted = plainName(name);
  const found = stations.filter((station) => plainName(station.name) === wanted);
  return found.length === 1 ? found[0] : undefined;
}
