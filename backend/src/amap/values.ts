import type { Coordinate } from "../contract.js";
import { ApiError } from "../errors.js";

export function parseCoordinatePair(value: string): Coordinate {
  const pieces = value.split(",");
  if (pieces.length !== 2) throw new ApiError("UPSTREAM_UNAVAILABLE");
  const longitude = parseCoordinateNumber(pieces[0], -180, 180);
  const latitude = parseCoordinateNumber(pieces[1], -90, 90);
  return { latitude, longitude };
}

function parseCoordinateNumber(value: string | undefined, minimum: number, maximum: number): number {
  if (value === undefined || !/^-?(?:0|[1-9]\d{0,2})(?:\.\d{1,12})?$/.test(value)) {
    throw new ApiError("UPSTREAM_UNAVAILABLE");
  }
  const parsed = Number(value);
  if (!Number.isFinite(parsed) || parsed < minimum || parsed > maximum) {
    throw new ApiError("UPSTREAM_UNAVAILABLE");
  }
  return parsed;
}

export function formatCoordinatePair(coordinate: Coordinate): string {
  return `${formatCoordinate(coordinate.longitude)},${formatCoordinate(coordinate.latitude)}`;
}

function formatCoordinate(value: number): string {
  const normalized = Object.is(value, -0) ? 0 : value;
  return normalized.toFixed(6).replace(/(?:\.0+|(?:(\.\d*?)0+))$/, "$1");
}

export function requireAmapNumber(value: unknown): number {
  const parsed = optionalAmapNumber(value);
  if (parsed === undefined) throw new ApiError("UPSTREAM_UNAVAILABLE");
  return parsed;
}

export function optionalAmapNumber(value: unknown): number | undefined {
  if (value === undefined || value === "") return undefined;
  if (typeof value === "number") {
    if (Number.isFinite(value) && value >= 0 && value <= Number.MAX_SAFE_INTEGER) return value;
    throw new ApiError("UPSTREAM_UNAVAILABLE");
  }
  if (typeof value !== "string" || !/^\d+(?:\.\d+)?$/.test(value)) {
    throw new ApiError("UPSTREAM_UNAVAILABLE");
  }
  const parsed = Number(value);
  if (!Number.isFinite(parsed) || parsed < 0 || parsed > Number.MAX_SAFE_INTEGER) {
    throw new ApiError("UPSTREAM_UNAVAILABLE");
  }
  return parsed;
}

export function requireString(value: unknown, minimumLength: number, maximumLength: number): string {
  if (typeof value !== "string" || value.length < minimumLength || value.length > maximumLength) {
    throw new ApiError("UPSTREAM_UNAVAILABLE");
  }
  return value;
}

export function optionalSafeString(value: unknown, maximumLength: number): string | undefined {
  if (value === undefined || value === "") return undefined;
  const text = requireString(value, 1, maximumLength);
  if (/[\u0000-\u0008\u000b\u000c\u000e-\u001f\u007f]/.test(text)) {
    throw new ApiError("UPSTREAM_UNAVAILABLE");
  }
  return text;
}

/** For what a route can do without: AMap writes nothing as "" or as an empty list. */
export function readableText(value: unknown, maximumLength = 256): string | undefined {
  if (typeof value !== "string" || value.length > maximumLength || /[\u0000-\u001f\u007f]/.test(value)) return undefined;
  return value.trim() === "" ? undefined : value.trim();
}

export function requireRecord(value: unknown): Record<string, unknown> {
  if (typeof value !== "object" || value === null || Array.isArray(value)) {
    throw new ApiError("UPSTREAM_UNAVAILABLE");
  }
  return value as Record<string, unknown>;
}

export function optionalRecord(value: unknown): Record<string, unknown> | undefined {
  return typeof value === "object" && value !== null && !Array.isArray(value)
    ? (value as Record<string, unknown>)
    : undefined;
}

export function sumFinite(values: readonly number[]): number {
  const sum = values.reduce((total, value) => total + value, 0);
  if (!Number.isFinite(sum) || sum < 0 || sum > Number.MAX_SAFE_INTEGER) {
    throw new ApiError("UPSTREAM_UNAVAILABLE");
  }
  return sum;
}
