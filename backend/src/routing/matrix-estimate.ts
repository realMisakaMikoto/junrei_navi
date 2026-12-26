import type { MatrixRequest, NormalizedMatrix } from "../contract.js";
import { estimatedStretch } from "../geo/pace.js";

/**
 * A matrix worked out from straight lines, for when none can be measured. The app only uses it to
 * put the stops in order; the way between them is planned separately. It is all estimates or none,
 * since a measured pair would look longer than an estimated one across a river or a hill.
 */
export function estimateMatrix({ coordinates, mode }: MatrixRequest): NormalizedMatrix {
  const elements = coordinates.flatMap((origin, originIndex) =>
    coordinates.map((destination, destinationIndex) => ({
      originIndex,
      destinationIndex,
      status: "OK" as const,
      ...estimatedStretch(origin, destination, mode),
    })));
  return { elements };
}
