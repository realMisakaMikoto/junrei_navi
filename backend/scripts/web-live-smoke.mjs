import { ApiError } from "../dist/errors.js";
import { GoogleWebClient } from "../dist/web/google.js";
import { SourceGuard } from "../dist/web/source-guard.js";

// The interface behind the Google Maps page is not published, so only asking it shows whether it can
// still be reached and read from here. One request for each kind of trip, between public landmarks.
const TOKYO = { latitude: 35.681236, longitude: 139.767125 };
const PALACE = { latitude: 35.685175, longitude: 139.7528 };
const SHIBUYA = { latitude: 35.658034, longitude: 139.701636 };
const KAMAKURA = { latitude: 35.319, longitude: 139.5505 };
const CALL = { timeoutMillis: 10_000 };

let trouble;
const client = new GoogleWebClient({
  guard: new SourceGuard({
    onTrouble: (kind) => {
      trouble = kind;
    },
  }),
});
const morning = tomorrowMorningInJapan();
const trips = [
  ["walk", () => client.road({ mode: "WALK", locations: [TOKYO, PALACE, SHIBUYA] }, CALL), verifyRoad(2)],
  ["bicycle", () => client.road({ mode: "BICYCLE", locations: [TOKYO, PALACE] }, CALL), verifyRoad(1)],
  ["drive", () => client.road({ mode: "DRIVE", locations: [TOKYO, SHIBUYA] }, CALL), verifyRoad(1)],
  ["transit by departure", () => transit({ departureTime: morning }), verifyTransit],
  ["transit by arrival", () => transit({ arrivalTime: morning }), verifyTransit],
];

try {
  for (const [name, ask, verify] of trips) {
    const startedAt = performance.now();
    const route = await ask();
    verify(route);
    console.log(`Google web ${name}: OK (${Math.round(performance.now() - startedAt)} ms)`);
  }
  console.log("Google web live smoke: PASS");
} catch (error) {
  const code = error instanceof ApiError ? error.code : "UNEXPECTED_FAILURE";
  console.error(`Google web live smoke: FAIL (${trouble === undefined ? code : `${code}, ${trouble}`})`);
  process.exitCode = 1;
}

function transit(time) {
  return client.japanTransit({ mode: "TRANSIT", locations: [TOKYO, KAMAKURA], ...time }, CALL);
}

/** 10:00 in Japan on the next UTC day, when trains run whatever time this is started. */
function tomorrowMorningInJapan() {
  const day = new Date(Date.now() + 24 * 60 * 60 * 1_000).toISOString().slice(0, 10);
  return `${day}T01:00:00.000Z`;
}

function verifyRoad(legCount) {
  return (route) => {
    const steps = route.legs.flatMap((leg) => leg.steps);
    const isComplete = steps.every((step) => step.instruction !== undefined && step.encodedPolyline !== undefined);
    const hasTurns = steps.some((step) => step.maneuver !== undefined);
    if (route.legs.length !== legCount || !isComplete || !hasTurns) throw new ApiError("UPSTREAM_UNAVAILABLE");
  };
}

function verifyTransit(route) {
  const rides = route.legs.flatMap((leg) => leg.steps).flatMap((step) => step.transit ?? []);
  const isComplete = rides.every((ride) =>
    ride.lineName !== undefined && ride.vehicleType !== undefined && ride.departureTime !== undefined);
  if (rides.length === 0 || !isComplete) throw new ApiError("UPSTREAM_UNAVAILABLE");
}
