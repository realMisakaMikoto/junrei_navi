import type { NormalizedTransitDetails } from "./contract.js";

const HEX_COLOR = /^#?([0-9a-f]{6})$/i;

/**
 * The colours a line has on its signs, as `#rrggbb`: what it is drawn in, and what is written on
 * that. Anything else a source says there is left out, and words without a ground of their own too.
 */
export function lineColors(
  ground: unknown,
  words: unknown,
): Pick<NormalizedTransitDetails, "lineColor" | "lineTextColor"> {
  const lineColor = hexColor(ground);
  if (lineColor === undefined) return {};
  const lineTextColor = hexColor(words);
  return lineTextColor === undefined ? { lineColor } : { lineColor, lineTextColor };
}

function hexColor(value: unknown): string | undefined {
  if (typeof value !== "string") return undefined;
  const digits = HEX_COLOR.exec(value.trim())?.[1];
  return digits === undefined ? undefined : `#${digits.toLowerCase()}`;
}
