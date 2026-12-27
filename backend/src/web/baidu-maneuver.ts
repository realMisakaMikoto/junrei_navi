import type { Coordinate } from "../contract.js";
import { haversineMeters } from "../geo/distance.js";

/**
 * Baidu's numeric turns are turned into the maneuver words the app already understands. Every
 * returned word maps to one `TurnKind`; an unknown or ambiguous turn yields nothing, never a guess.
 */
const DRIVE_TURNS: Readonly<Record<number, string>> = {
  1: "STRAIGHT",
  2: "TURN_SLIGHT_RIGHT",
  3: "TURN_RIGHT",
  4: "TURN_SHARP_RIGHT",
  5: "UTURN_LEFT",
  6: "TURN_SHARP_LEFT",
  7: "TURN_LEFT",
  8: "TURN_SLIGHT_LEFT",
  9: "FORK_LEFT",
  10: "FORK_RIGHT",
  11: "FORK_LEFT",
  12: "STRAIGHT",
  13: "FORK_RIGHT",
  14: "ROUNDABOUT_LEFT",
  15: "FERRY",
  16: "FERRY",
};

/** Current v6 walking steps use this smaller set; older/crossing variants fall back to words. */
const WALK_TURNS: Readonly<Record<number, string>> = {
  1: "STRAIGHT",
  2: "TURN_SLIGHT_RIGHT",
  3: "TURN_RIGHT",
  4: "TURN_SHARP_RIGHT",
  5: "UTURN_LEFT",
  6: "TURN_LEFT",
  7: "TURN_SLIGHT_LEFT",
  8: "TURN_SHARP_LEFT",
  17: "TURN_SLIGHT_LEFT",
  26: "TURN_LEFT",
  27: "TURN_RIGHT",
};

const INSTRUCTION_ACTIONS: readonly (readonly [RegExp, string])[] = [
  [/到达|终点/, "DESTINATION"],
  [/环岛/, "ROUNDABOUT_LEFT"],
  [/掉头|调头/, "UTURN_LEFT"],
  [/右前方|靠右前方/, "TURN_SLIGHT_RIGHT"],
  [/右后方/, "TURN_SHARP_RIGHT"],
  [/向右转|右转/, "TURN_RIGHT"],
  [/左前方|靠左前方/, "TURN_SLIGHT_LEFT"],
  [/左后方/, "TURN_SHARP_LEFT"],
  [/向左转|左转/, "TURN_LEFT"],
  [/靠(?:最)?左/, "FORK_LEFT"],
  [/靠(?:最)?右/, "FORK_RIGHT"],
  [/直行|直走|继续向前|沿中间/, "STRAIGHT"],
];

export function baiduDriveManeuver(turn: unknown, instruction?: string): string | undefined {
  const known = typeof turn === "number" ? DRIVE_TURNS[turn] : undefined;
  return known ?? fromInstruction(instruction);
}

export function baiduWalkManeuver(turnType: unknown, instruction?: string): string | undefined {
  const known = typeof turnType === "number" ? WALK_TURNS[turnType] : undefined;
  return known ?? fromInstruction(instruction);
}

/** Bicycle turns are not in a numeric table this project has verified; only clear words are used. */
export function baiduBikeManeuver(turnType: unknown, instruction?: string): string | undefined {
  if (turnType === 0) return undefined;
  return fromInstruction(instruction);
}

/** Turns with a meaning the plain line geometry cannot carry are kept when the page says so. */
const SPECIAL_MANEUVERS = new Set(["ROUNDABOUT_LEFT", "ROUNDABOUT_RIGHT", "FERRY", "FERRY_TRAIN"]);
/** Head and tail tangents are measured over this much of a step's own polyline. */
export const MANEUVER_TANGENT_METERS = 12;
/** A Baidu turn may sit this far before the step end or after the next step's start. */
export const MANEUVER_CANDIDATE_METERS = 30;
const MANEUVER_WINDOW_METERS = 45;

/**
 * Applies the signed turn bins to a degree angle; positive is counter-clockwise (left).
 * The bins are shared with tests so boundary degrees are explicit and stable.
 */
export function maneuverForTurnDegrees(degrees: number): string {
  if (!Number.isFinite(degrees)) throw new RangeError("Turn angle must be finite");
  const magnitude = Math.abs(degrees);
  const side = degrees >= 0 ? "LEFT" : "RIGHT";
  if (magnitude < 20) return "STRAIGHT";
  if (magnitude < 45) return `TURN_SLIGHT_${side}`;
  if (magnitude < 120) return `TURN_${side}`;
  if (magnitude < 160) return `TURN_SHARP_${side}`;
  return `UTURN_${side}`;
}

/**
 * Finds the strongest turn in the combined end/start window around the step boundary. Baidu
 * sometimes draws the real corner a little before a step ends or inside the next step's opening
 * metres, so comparing only the exact 12 m tangents at the seam misses it. Positive is a left turn.
 */
export function signedTurnDegrees(
  previousShape: readonly Coordinate[],
  nextShape: readonly Coordinate[],
): number | undefined {
  const previousTail = tailWindow(previousShape);
  const nextHead = headWindow(nextShape);
  if (previousTail.length < 2 || nextHead.length < 2) return undefined;
  const previousEnd = previousTail[previousTail.length - 1];
  const nextStart = nextHead[0];
  if (previousEnd === undefined || nextStart === undefined) return undefined;
  if (haversineMeters(previousEnd, nextStart) > 25) return undefined;
  const combined = [...previousTail, ...nextHead];
  const distances = cumulativeDistances(combined);
  const boundaryIndex = previousTail.length - 1;
  const boundaryDistance = distances[boundaryIndex] ?? 0;
  let strongest: number | undefined;
  for (let index = 1; index + 1 < combined.length; index += 1) {
    const distance = distances[index] ?? 0;
    if (Math.abs(distance - boundaryDistance) > MANEUVER_CANDIDATE_METERS + 1e-6) continue;
    const angle = turnAtVertex(combined, distances, index);
    if (angle === undefined) continue;
    if (strongest === undefined || Math.abs(angle) > Math.abs(strongest)) strongest = angle;
  }
  return strongest;
}

export function geometricManeuver(
  previousShape: readonly Coordinate[],
  nextShape: readonly Coordinate[],
): string | undefined {
  const degrees = signedTurnDegrees(previousShape, nextShape);
  return degrees === undefined ? undefined : maneuverForTurnDegrees(degrees);
}

/**
 * Maneuver for one step, named by the turn at its end as the app expects. The last step arrives;
 * a known roundabout/ferry code wins; otherwise geometry wins and the legacy word is only a fallback.
 */
export function roadStepManeuver(
  index: number,
  stepCount: number,
  currentShape: readonly Coordinate[],
  nextShape: readonly Coordinate[] | undefined,
  upstream: string | undefined,
): string | undefined {
  if (index === stepCount - 1) return "DESTINATION";
  if (upstream !== undefined && SPECIAL_MANEUVERS.has(upstream)) return upstream;
  if (nextShape !== undefined) {
    const geometric = geometricManeuver(currentShape, nextShape);
    if (geometric !== undefined) return geometric;
  }
  return upstream;
}

export function fromInstruction(instruction: string | undefined): string | undefined {
  if (instruction === undefined) return undefined;
  const text = instruction.replace(/<[^>]*>/g, " ").replace(/\s+/g, " ").trim();
  if (text.length === 0) return undefined;
  return INSTRUCTION_ACTIONS.find(([sentence]) => sentence.test(text))?.[1];
}

type Vector = Readonly<{ x: number; y: number }>;

function tailWindow(shape: readonly Coordinate[]): Coordinate[] {
  const geometry = withDistances(shape);
  if (geometry === undefined) return [];
  const { points, distances, total } = geometry;
  if (total <= MANEUVER_WINDOW_METERS) return [...points];
  const startDistance = total - MANEUVER_WINDOW_METERS;
  const result: Coordinate[] = [pointAtDistance(points, distances, startDistance)];
  for (let index = 0; index < points.length; index += 1) {
    const point = points[index];
    if (point !== undefined && (distances[index] ?? 0) > startDistance + 1e-9) result.push(point);
  }
  return result;
}

function headWindow(shape: readonly Coordinate[]): Coordinate[] {
  const geometry = withDistances(shape);
  if (geometry === undefined) return [];
  const { points, distances, total } = geometry;
  if (total <= MANEUVER_WINDOW_METERS) return [...points];
  const endDistance = MANEUVER_WINDOW_METERS;
  const result: Coordinate[] = [];
  for (let index = 0; index < points.length; index += 1) {
    const point = points[index];
    if (point !== undefined && (distances[index] ?? 0) < endDistance - 1e-9) result.push(point);
  }
  result.push(pointAtDistance(points, distances, endDistance));
  return result;
}

function withDistances(shape: readonly Coordinate[]): Readonly<{
  points: readonly Coordinate[];
  distances: readonly number[];
  total: number;
}> | undefined {
  if (shape.length < 2) return undefined;
  const distances = [0];
  for (let index = 1; index < shape.length; index += 1) {
    const previous = shape[index - 1];
    const current = shape[index];
    if (previous === undefined || current === undefined) return undefined;
    distances.push((distances[index - 1] ?? 0) + haversineMeters(previous, current));
  }
  const total = distances[distances.length - 1] ?? 0;
  if (!Number.isFinite(total) || total < 0.5) return undefined;
  return { points: shape, distances, total };
}

function cumulativeDistances(shape: readonly Coordinate[]): number[] {
  const distances = [0];
  for (let index = 1; index < shape.length; index += 1) {
    const previous = shape[index - 1];
    const current = shape[index];
    if (previous === undefined || current === undefined) break;
    distances.push((distances[index - 1] ?? 0) + haversineMeters(previous, current));
  }
  return distances;
}

function turnAtVertex(
  shape: readonly Coordinate[],
  distances: readonly number[],
  index: number,
): number | undefined {
  const vertex = shape[index];
  if (vertex === undefined) return undefined;
  const distance = distances[index] ?? 0;
  const total = distances[distances.length - 1] ?? 0;
  const before = pointAtDistance(shape, distances, Math.max(0, distance - MANEUVER_TANGENT_METERS));
  const after = pointAtDistance(shape, distances, Math.min(total, distance + MANEUVER_TANGENT_METERS));
  const incoming = tangentVector(before, vertex);
  const outgoing = tangentVector(vertex, after);
  if (incoming === undefined || outgoing === undefined) return undefined;
  const cross = incoming.x * outgoing.y - incoming.y * outgoing.x;
  const dot = incoming.x * outgoing.x + incoming.y * outgoing.y;
  const degrees = (Math.atan2(cross, dot) * 180) / Math.PI;
  return Number.isFinite(degrees) ? degrees : undefined;
}

function pointAtDistance(
  points: readonly Coordinate[],
  distances: readonly number[],
  distance: number,
): Coordinate {
  const first = points[0];
  const last = points[points.length - 1];
  if (first === undefined || last === undefined) throw new RangeError("Shape has no points");
  if (distance <= 0) return first;
  const total = distances[distances.length - 1] ?? 0;
  if (distance >= total) return last;
  for (let index = 1; index < points.length; index += 1) {
    const beforeDistance = distances[index - 1] ?? 0;
    const afterDistance = distances[index] ?? total;
    if (distance > afterDistance) continue;
    const before = points[index - 1];
    const after = points[index];
    if (before === undefined || after === undefined) return last;
    const segment = afterDistance - beforeDistance;
    if (segment <= 0) continue;
    const share = (distance - beforeDistance) / segment;
    return {
      latitude: before.latitude + (after.latitude - before.latitude) * share,
      longitude: before.longitude + (after.longitude - before.longitude) * share,
    };
  }
  return last;
}

function tangentVector(from: Coordinate, to: Coordinate): Vector | undefined {
  const latitude = ((from.latitude + to.latitude) / 2) * Math.PI / 180;
  const x = (to.longitude - from.longitude) * Math.cos(latitude);
  const y = to.latitude - from.latitude;
  if (Math.hypot(x, y) < 1e-10) return undefined;
  return { x, y };
}
