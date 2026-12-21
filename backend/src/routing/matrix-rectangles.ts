/** A pair of places, each named by an id that is the same for the same coordinate. */
export type PlacePair = Readonly<{ origin: string; destination: string }>;

/** One matrix request: every origin against every destination. */
export type Rectangle = Readonly<{ origins: readonly string[]; destinations: readonly string[] }>;

type Axis = "origin" | "destination";

/**
 * The cheapest requests that cover every missing pair: the one rectangle of all rows and columns that
 * miss something, or a rectangle of the places whose whole row (or column) is missing plus one for
 * the rest. A new start point in a full square costs 2n − 1 elements that way instead of n². Never
 * more elements than the single rectangle; a tie goes to fewer requests.
 */
export function planRectangles(missing: readonly PlacePair[], needed: readonly PlacePair[]): Rectangle[] {
  if (missing.length === 0) return [];
  const options = [
    [rectangleOf(missing)],
    splitByWholeLines(missing, needed, "origin"),
    splitByWholeLines(missing, needed, "destination"),
  ];
  return options.reduce((best, option) => (elementCount(option) < elementCount(best) ? option : best));
}

export function elementCount(rectangles: readonly Rectangle[]): number {
  return rectangles.reduce((sum, rectangle) => sum + rectangle.origins.length * rectangle.destinations.length, 0);
}

function splitByWholeLines(missing: readonly PlacePair[], needed: readonly PlacePair[], axis: Axis): Rectangle[] {
  const neededCounts = countBy(needed, axis);
  const missingCounts = countBy(missing, axis);
  const whole = new Set([...missingCounts].filter(([id, count]) => neededCounts.get(id) === count).map(([id]) => id));
  const first = missing.filter((pair) => whole.has(pair[axis]));
  const rest = missing.filter((pair) => !whole.has(pair[axis]));
  return [first, rest].filter((pairs) => pairs.length > 0).map(rectangleOf);
}

/** Places keep the order in which they first appear, so a full square is asked for as it was given. */
function rectangleOf(pairs: readonly PlacePair[]): Rectangle {
  return {
    origins: [...new Set(pairs.map((pair) => pair.origin))],
    destinations: [...new Set(pairs.map((pair) => pair.destination))],
  };
}

function countBy(pairs: readonly PlacePair[], axis: Axis): Map<string, number> {
  const counts = new Map<string, number>();
  for (const pair of pairs) counts.set(pair[axis], (counts.get(pair[axis]) ?? 0) + 1);
  return counts;
}
