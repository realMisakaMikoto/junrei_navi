// One-time online check of the Baidu web source. It never calls AMap and needs no credential.
// Run after `cd backend && npm run build`: `node scripts/baidu-live-smoke.mjs`.
const origin = { latitude: 39.9055, longitude: 116.3912 }; // Tiananmen, Beijing
const destination = { latitude: 39.9040, longitude: 116.4273 }; // Beijing Railway Station
const modes = ["WALK", "BICYCLE", "DRIVE", "TRANSIT"];

let activeMode = "LOAD";
try {
  const [{ BaiduWebClient }, { SourceGuard }, { ApiError }, { decodePolyline }] = await Promise.all([
    import(new URL("../backend/dist/web/baidu.js", import.meta.url).href),
    import(new URL("../backend/dist/web/source-guard.js", import.meta.url).href),
    import(new URL("../backend/dist/errors.js", import.meta.url).href),
    import(new URL("../backend/dist/geo/polyline.js", import.meta.url).href),
  ]);
  const guard = new SourceGuard({
    onTrouble: (trouble) => console.warn(`Baidu source status: ${trouble}`),
  });
  const client = new BaiduWebClient({ guard });

  for (const mode of modes) {
    activeMode = mode;
    const request = mode === "TRANSIT"
      ? { mode, locations: [origin, destination], departureTime: nextMorningInChina() }
      : { mode, locations: [origin, destination] };
    const started = performance.now();
    const route = mode === "TRANSIT"
      ? await client.transit(request, { timeoutMillis: 8_000 })
      : await client.road(request, { timeoutMillis: 8_000 });
    verify(route, mode, decodePolyline, ApiError);
    const elapsed = Math.round(performance.now() - started);
    const steps = route.legs.reduce((total, leg) => total + leg.steps.length, 0);
    console.log(
      `Baidu ${mode}: OK (${Math.round(route.distanceMeters)} m, ` +
      `${Math.round(route.durationSeconds)} s, ${steps} steps, ${elapsed} ms)`,
    );
  }
  console.log("Baidu live provider smoke: PASS");
} catch (error) {
  const reason = error instanceof Error ? `${error.name}: ${error.message}` : "UNEXPECTED_FAILURE";
  console.error(`Baidu live provider smoke: FAIL on ${activeMode} (${reason})`);
  if (activeMode === "LOAD") {
    console.error("Build the backend first: cd backend && npm run build");
  }
  process.exitCode = 1;
}

function verify(route, mode, decodePolyline, ApiError) {
  if (!(route.distanceMeters > 0) || !(route.durationSeconds > 0) || route.legs.length === 0) {
    throw new ApiError("NO_ROUTE");
  }
  const steps = route.legs.flatMap((leg) => leg.steps);
  if (steps.length === 0) throw new Error("the route has no steps");
  if (mode === "TRANSIT") {
    const rides = steps.filter((step) => step.travelMode === "TRANSIT");
    if (rides.length === 0) throw new Error("the transit route has no ride");
    if (rides.some((step) => !step.transit?.lineName)) throw new Error("a ride has no line name");
  }
  const shape = decodePolyline(route.encodedPolyline ?? "");
  if (shape.length < 2) throw new Error("the route has no real polyline");
}

/** 10:00 on the next UTC day, which is the same clock time in China. */
function nextMorningInChina() {
  const day = new Date(Date.now() + 24 * 60 * 60 * 1_000).toISOString().slice(0, 10);
  return `${day}T02:00:00.000Z`;
}
