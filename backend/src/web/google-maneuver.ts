const TURN_SIDES = new Set(["LEFT", "RIGHT"]);
const TURN_SHARPNESS = new Set(["SLIGHT", "SHARP"]);
const PASSED_ON = new Set(["MERGE", "NAME_CHANGE", "STRAIGHT", "DEPART"]);

/** How Google begins the sentence of a plain turn. Nothing else is read out of a sentence. */
const TURN_SENTENCES: readonly (readonly [RegExp, string])[] = [
  [/^向左转/, "TURN_LEFT"],
  [/^向右转/, "TURN_RIGHT"],
  [/^稍微?向左转/, "TURN_SLIGHT_LEFT"],
  [/^稍微?向右转/, "TURN_SLIGHT_RIGHT"],
  [/^继续(?:直行|前行)/, "STRAIGHT"],
];

/**
 * The turn of a step in the words of the official interface, which the app has its arrows for. Most
 * steps carry it as `<step maneuver='TURN'>…<turn side='LEFT' type='SLIGHT'>`. A turn whose side is
 * not told gets no arrow, since a wrong one is worse than none.
 */
export function googleManeuver(markup: unknown, instruction: string | undefined): string | undefined {
  const kind = typeof markup === "string" ? attribute(markup, "step", "maneuver") : undefined;
  if (typeof markup !== "string" || kind === undefined) return fromSentence(instruction);
  if (PASSED_ON.has(kind)) return kind;
  const side = attribute(markup, "turn", "side");
  if (side === undefined || !TURN_SIDES.has(side)) return undefined;
  if (kind === "ON_RAMP" || kind === "OFF_RAMP") return `RAMP_${side}`;
  if (kind === "FORK") return `FORK_${side}`;
  if (kind === "UTURN") return `UTURN_${side}`;
  return kind === "TURN" ? turn(side, attribute(markup, "turn", "type")) : undefined;
}

function turn(side: string, type: string | undefined): string | undefined {
  if (type === undefined) return `TURN_${side}`;
  if (TURN_SHARPNESS.has(type)) return `TURN_${type}_${side}`;
  // "靠左继续沿…行驶": the road parts and the way keeps to one side.
  return type === "KEEP" ? `FORK_${side}` : undefined;
}

function fromSentence(instruction: string | undefined): string | undefined {
  if (instruction === undefined) return undefined;
  return TURN_SENTENCES.find(([sentence]) => sentence.test(instruction))?.[1];
}

function attribute(markup: string, element: string, name: string): string | undefined {
  const tag = new RegExp(`<${element}\\b[^>]*>`).exec(markup)?.[0];
  return tag === undefined ? undefined : new RegExp(`\\b${name}='([A-Z_]+)'`).exec(tag)?.[1];
}
