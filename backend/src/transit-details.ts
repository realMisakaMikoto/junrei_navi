import type { NormalizedTransitDetails } from "./contract.js";

const MAX_LATER_DEPARTURES = 3;
const MAX_LINES_LENGTH = 1_500;

/** The same without the values that are not there, for types that only know of values that are. */
export function withoutGaps<T extends object>(values: { [Key in keyof T]: T[Key] | undefined }): T {
  return Object.fromEntries(Object.entries(values).filter(([, value]) => value !== undefined)) as T;
}

/** A text of several lines, such as what a railway writes about a disruption. */
export function tidyLines(value: unknown): string | undefined {
  if (typeof value !== "string") return undefined;
  const lines = value.split(/\r?\n/).map((line) => line.replace(/[\s\u0000-\u001f\u007f]+/g, " ").trim());
  const text = lines.join("\n").replace(/\n{3,}/g, "\n\n").trim();
  return text.length === 0 ? undefined : text.slice(0, MAX_LINES_LENGTH);
}

/** Trains of one line have names of their own, as "希望 23" and "光 505", but all of them its colour. */
function isSameLine(ride: NormalizedTransitDetails, other: NormalizedTransitDetails): boolean {
  return ride.lineColor === undefined ? other.lineName === ride.lineName : other.lineColor === ride.lineColor;
}

/**
 * The ride with the times at which the user could still go the same way: those of later rides of its
 * line between the same two stops, out of the [others] that the source has suggested anyway.
 */
export function withLaterDepartures(
  ride: NormalizedTransitDetails,
  others: readonly NormalizedTransitDetails[],
): NormalizedTransitDetails {
  if (ride.departureTime === undefined) return ride;
  const leaves = Date.parse(ride.departureTime);
  const isSameWay = (other: NormalizedTransitDetails): boolean =>
    other.departureStop === ride.departureStop &&
    other.arrivalStop === ride.arrivalStop &&
    other.vehicleName === ride.vehicleName &&
    isSameLine(ride, other);
  const times = others
    .filter(isSameWay)
    .flatMap((other) => other.departureTime ?? [])
    .filter((time) => Date.parse(time) > leaves)
    .toSorted((a, b) => Date.parse(a) - Date.parse(b));
  const unique = times.filter((time, index) => Date.parse(time) !== Date.parse(times[index - 1] ?? ""));
  return unique.length === 0 ? ride : { ...ride, laterDepartures: unique.slice(0, MAX_LATER_DEPARTURES) };
}
