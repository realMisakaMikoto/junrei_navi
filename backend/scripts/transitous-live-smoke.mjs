import { DEFAULT_TRANSITOUS_USER_AGENT } from "../dist/config.js";
import { ApiError } from "../dist/errors.js";
import { TransitousClient } from "../dist/transitous/routes.js";

// /v3/health only reports that Transitous is switched on. This asks it for two real trips between
// public stations, so a blocked host or a changed API shows up before traffic is switched.
const fixtures = [
  {
    name: "Tokyo to Kamakura",
    locations: [
      { latitude: 35.6812, longitude: 139.7671 },
      { latitude: 35.319, longitude: 139.5505 },
    ],
  },
  {
    name: "Kyoto to Osaka",
    locations: [
      { latitude: 34.9858, longitude: 135.7588 },
      { latitude: 34.7025, longitude: 135.4959 },
    ],
  },
];

const client = new TransitousClient({
  userAgent: process.env.ANITABI_TRANSITOUS_USER_AGENT ?? DEFAULT_TRANSITOUS_USER_AGENT,
});

try {
  for (const { name, locations } of fixtures) {
    const route = await client.route({ mode: "TRANSIT", locations, departureTime: tomorrowMorningInJapan() });
    verifyRoute(route);
    console.log(`Transitous ${name}: OK`);
  }
  console.log("Transitous live provider smoke: PASS");
} catch (error) {
  console.error(`Transitous live provider smoke: FAIL (${error instanceof ApiError ? error.code : "UNEXPECTED_FAILURE"})`);
  process.exitCode = 1;
}

/** 10:00 in Japan on the next UTC day, when trains run whatever time this is started. */
function tomorrowMorningInJapan() {
  const day = new Date(Date.now() + 24 * 60 * 60 * 1_000).toISOString().slice(0, 10);
  return `${day}T01:00:00.000Z`;
}

function verifyRoute(route) {
  const steps = route.legs.flatMap((leg) => leg.steps);
  const rides = steps.filter((step) => step.travelMode === "TRANSIT" && step.transit !== undefined);
  if (!(route.durationSeconds > 0) || rides.length === 0) throw new ApiError("NO_ROUTE");
}
