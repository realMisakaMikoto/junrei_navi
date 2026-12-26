import type { Coordinate } from "../contract.js";

/**
 * Google's web answers are arrays of arrays in which only the position says what a value is. Nothing
 * is assumed to be there: a position that is missing or of another type reads as `undefined`.
 */
export function at(value: unknown, ...path: readonly number[]): unknown {
  let current = value;
  for (const index of path) {
    if (!Array.isArray(current)) return undefined;
    current = current[index];
  }
  return current ?? undefined;
}

export function listAt(value: unknown, ...path: readonly number[]): readonly unknown[] | undefined {
  const found = at(value, ...path);
  return Array.isArray(found) ? found : undefined;
}

export function amountAt(value: unknown, ...path: readonly number[]): number | undefined {
  const found = at(value, ...path);
  return typeof found === "number" && Number.isFinite(found) && found >= 0 ? found : undefined;
}

export function textAt(value: unknown, ...path: readonly number[]): string | undefined {
  const found = at(value, ...path);
  return typeof found === "string" ? cleanText(found) : undefined;
}

/** A place is written `[null, null, latitude, longitude]`. */
export function placeAt(value: unknown, ...path: readonly number[]): Coordinate | undefined {
  const place = at(value, ...path);
  const latitude = at(place, 2);
  const longitude = at(place, 3);
  if (!isDegrees(latitude, 90) || !isDegrees(longitude, 180)) return undefined;
  return { latitude, longitude };
}

const MAX_TEXT_LENGTH = 512;

function cleanText(value: string): string | undefined {
  const text = value.replace(/\s+/g, " ").trim();
  if (text.length === 0 || text.length > MAX_TEXT_LENGTH || /[\u0000-\u001f\u007f]/.test(text)) return undefined;
  return text;
}

function isDegrees(value: unknown, limit: number): value is number {
  return typeof value === "number" && Number.isFinite(value) && Math.abs(value) <= limit;
}
