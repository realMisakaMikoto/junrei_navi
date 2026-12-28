import { ApiError } from "../dist/errors.js";
import { CHELAILE_H5_LIMITS, ChelaileH5Client } from "../dist/transit-live/h5-client.js";
import { TransitLiveService } from "../dist/transit-live/service.js";
import { SourceGuard } from "../dist/web/source-guard.js";

// The interface of 车来了 is not published, so only asking it shows whether it can still be reached
// and read from here. One ride in each of two cities, between public stops. At night no bus runs:
// a ride that is found without a time still shows that everything was understood.
const RIDES = [
  ["Guangzhou", {
    lineName: "102路",
    departureStop: "财厅",
    arrivalStop: "文化公园",
    boarding: { latitude: 23.1276, longitude: 113.2662 },
    alighting: { latitude: 23.1048, longitude: 113.2523 },
  }],
  ["Changsha", {
    lineName: "156路",
    departureStop: "湖大德智园学生公寓",
    arrivalStop: "阳光地铁站",
    boarding: { latitude: 28.1655, longitude: 112.9405 },
    alighting: { latitude: 28.1535, longitude: 112.9345 },
  }],
];

let trouble;
const client = new ChelaileH5Client({
  guard: new SourceGuard({
    limits: CHELAILE_H5_LIMITS,
    onTrouble: (kind) => {
      trouble = kind;
    },
  }),
});

try {
  for (const [name, ride] of RIDES) {
    const startedAt = performance.now();
    const service = new TransitLiveService({ source: client });
    const match = await service.lookup(ride, {});
    if (match === undefined) throw new Error("NOT_FOUND");
    const { etaSeconds } = match;
    const result = etaSeconds === undefined ? "found, no bus on its way" : `next bus in ${etaSeconds} s`;
    console.log(`Transit live ${name}: OK, ${result} (${Math.round(performance.now() - startedAt)} ms)`);
  }
  console.log("Transit live smoke: PASS");
} catch (error) {
  const code = error instanceof ApiError ? error.code : error.message === "NOT_FOUND" ? "NOT_FOUND" : "UNEXPECTED_FAILURE";
  console.error(`Transit live smoke: FAIL (${trouble === undefined ? code : `${code}, ${trouble}`})`);
  process.exitCode = 1;
}
