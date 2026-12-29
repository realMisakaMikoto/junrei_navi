import type { Coordinate } from "../contract.js";

export function isCoordinate(value: unknown): value is Coordinate {
  if (typeof value !== "object" || value === null) return false;
  const candidate = value as Partial<Coordinate>;
  return typeof candidate.latitude === "number" && Number.isFinite(candidate.latitude) &&
    typeof candidate.longitude === "number" && Number.isFinite(candidate.longitude) &&
    Math.abs(candidate.latitude) <= 90 && Math.abs(candidate.longitude) <= 180;
}
