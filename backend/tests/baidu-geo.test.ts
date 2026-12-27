import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { test } from "node:test";
import type { Coordinate } from "../src/contract.js";
import {
  bd09McToBd09,
  bd09McToWgs84,
  bd09ToBd09Mc,
  bd09ToWgs84,
  wgs84ToBd09,
  wgs84ToBd09Mc,
} from "../src/geo/bd09.js";
import { haversineMeters } from "../src/geo/distance.js";
import { decodePolyline } from "../src/geo/polyline.js";
import {
  assertShapeMatchesDistance,
  decodeCompressedGeo,
  decodeCompressedLine,
  decodeCompressedShape,
  decodeLegacyGeo,
  decodeSpath,
  decodeSpathShape,
} from "../src/web/baidu-geometry.js";
import {
  baiduBikeManeuver,
  baiduDriveManeuver,
  baiduWalkManeuver,
  fromInstruction,
  geometricManeuver,
  maneuverForTurnDegrees,
  roadStepManeuver,
  signedTurnDegrees,
} from "../src/web/baidu-maneuver.js";
import { normalizeBaiduRoad } from "../src/web/baidu-road.js";
import { combineBaiduRoadRoutes } from "../src/web/baidu-road.js";
import { parseBaiduEnvelope } from "../src/web/baidu-request.js";
import { SourceFault } from "../src/web/source-guard.js";

const BEIJING: Coordinate = { latitude: 39.9042, longitude: 116.4074 };
const SHANGHAI: Coordinate = { latitude: 31.2304, longitude: 121.4737 };
const REFERENCE_BD09: Coordinate = { latitude: 39.856357, longitude: 116.322989 };
const BASE64 = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/";
const isChanged = (error: unknown): boolean => error instanceof SourceFault && error.kind === "changed";

const fixture = (name: string): any =>
  JSON.parse(readFileSync(new URL(`./fixtures/baidu-web/${name}.json`, import.meta.url), "utf8"));

test("BD-09 and BD09MC round-trip over China and match the public projection reference", () => {
  const mercator = bd09ToBd09Mc(REFERENCE_BD09);
  assert.ok(Math.abs(mercator.x - 12_949_156.80) < 0.5);
  assert.ok(Math.abs(mercator.y - 4_817_450.0) < 0.5);
  const backFromMc = bd09McToBd09({ x: 12_949_156.80, y: 4_817_450.0 });
  assert.ok(Math.abs(backFromMc.latitude - REFERENCE_BD09.latitude) < 1e-5);
  assert.ok(Math.abs(backFromMc.longitude - REFERENCE_BD09.longitude) < 1e-5);

  for (let latitude = 18; latitude <= 53; latitude += 5) {
    for (let longitude = 74; longitude <= 134; longitude += 6) {
      const wgs: Coordinate = { latitude: latitude + 0.123, longitude: longitude + 0.456 };
      const bd09 = wgs84ToBd09(wgs);
      const back = bd09ToWgs84(bd09);
      assert.ok(Math.abs(back.latitude - wgs.latitude) < 1e-6);
      assert.ok(Math.abs(back.longitude - wgs.longitude) < 1e-6);
      const projectedBack = bd09McToWgs84(wgs84ToBd09Mc(wgs));
      assert.ok(haversineMeters(projectedBack, wgs) < 0.5, `${latitude},${longitude}`);
    }
  }
  for (const landmark of [BEIJING, SHANGHAI]) {
    const projected = wgs84ToBd09Mc(landmark);
    assert.ok(projected.x > 12_000_000 && projected.x < 14_000_000);
    assert.ok(projected.y > 3_000_000 && projected.y < 5_000_000);
    assert.ok(haversineMeters(bd09McToWgs84(projected), landmark) < 0.5);
  }
  for (const invalid of [
    { latitude: Number.NaN, longitude: 116 },
    { latitude: 39, longitude: Number.POSITIVE_INFINITY },
    { latitude: 91, longitude: 116 },
  ]) {
    assert.throws(() => wgs84ToBd09Mc(invalid), RangeError);
  }
  assert.throws(() => bd09McToWgs84({ x: Number.NaN, y: 4_800_000 }), RangeError);
  assert.throws(() => bd09McToWgs84({ x: 12_900_000, y: 1e12 }), RangeError);
});

test("compressed geo decodes absolute, relative and wrapped deltas, and skips framing points", () => {
  const line = fixture("drive").content.steps[0].path as string;
  const all = decodeCompressedGeo(line);
  const shapeGeometry = decodeCompressedLine(line);
  assert.equal(all[0]?.x, 12_957_964.14);
  assert.equal(shapeGeometry.length, 3);
  assert.equal(shapeGeometry[0]?.x, 12_958_162.07);
  assert.ok(shapeGeometry[2]?.x === 12_957_966.39);
  const shape = decodeCompressedShape(line);
  assert.equal(shape.length, 3);
  assert.ok(Math.abs((shape[0]?.latitude ?? 0) - 39.906) < 0.01);
  assert.ok(Math.abs((shape[0]?.longitude ?? 0) - 116.389) < 0.02);
  assert.ok(haversineMeters(shape[0]!, shape[1]!) > 100);

  const absoluteX = encodeBase64Number(1_295_800_000, 6);
  const absoluteY = encodeBase64Number(482_500_000, 6);
  const wrappedX = encodeBase64Number((1 << 23) + 5_000, 4);
  const wrappedY = encodeBase64Number((1 << 23) + 2_500, 4);
  const forwardX = encodeBase64Number(3_000, 4);
  const forwardY = encodeBase64Number(4_000, 4);
  const encoded = `.=${absoluteX}${absoluteY};|.=${absoluteX}${absoluteY};|-=${absoluteX}${absoluteY}${wrappedX}${wrappedY}${forwardX}${forwardY};`;
  const points = decodeCompressedLine(encoded);
  assert.deepEqual(points, [
    { x: 12_958_000, y: 4_825_000 },
    { x: 12_957_950, y: 4_824_975 },
    { x: 12_957_980, y: 4_825_015 },
  ]);

  const spath = decodeSpath([0, 0, 0, 0, 2, 12_958_000, 4_825_000, 50, -25]);
  assert.deepEqual(spath, [
    { x: 12_958_000, y: 4_825_000 },
    { x: 12_958_050, y: 4_824_975 },
  ]);
  assert.equal(decodeSpathShape([0, 0, 0, 0, 2, 12_958_000, 4_825_000, 50, -25]).length, 2);
  for (const bad of [
    ".=AAAAAAAAAAAA;|.=AAAAAAAAAAAA;|-;",
    ".=not-base64;",
    "-=AAAAAAAAAAAA;",
    "",
  ]) {
    assert.throws(() => decodeCompressedShape(bad), isChanged, bad);
  }
  assert.throws(() => decodeSpath([1, 2, 3, 4, 2]), isChanged);
  assert.throws(() => decodeSpath([0, 0, 0, 0, 2, Number.NaN, 1, 2, 3]), isChanged);
});

test("walking spath and the old bsl plain geo both decode to Mercator points", () => {
  const walk = fixture("walk").content.routes[0].legs[0];
  const first = walk.steps[0];
  const points = decodeSpath(first.spath);
  assert.equal(points.length, 2);
  const shape = decodeSpathShape(first.spath);
  assert.equal(shape.length, 2);
  assert.ok(haversineMeters(shape[0]!, shape[1]!) > 10);

  assert.deepEqual(decodeLegacyGeo("1|0,0;10,10|12.50,34.25;"), [{ x: 12.5, y: 34.25 }]);
  assert.deepEqual(decodeLegacyGeo("2|0,0;10,10|1,2,3,4;5,6;"), [
    { x: 1, y: 2 },
    { x: 3, y: 4 },
    { x: 5, y: 6 },
  ]);
  assert.throws(() => decodeLegacyGeo("1|0,0|NaN,1;"), isChanged);
  assert.throws(() => decodeLegacyGeo("3|0,0|1,2;"), isChanged);
});

test("distance checks reject missing shapes, NaNs and lengths that contradict the line", () => {
  const shape = [
    { latitude: 39.9, longitude: 116.39 },
    { latitude: 39.9, longitude: 116.4 },
  ];
  assert.doesNotThrow(() => assertShapeMatchesDistance(shape, haversineMeters(shape[0]!, shape[1]!)));
  assert.throws(() => assertShapeMatchesDistance(shape, 5_000), isChanged);
  assert.throws(() => assertShapeMatchesDistance([], 500), isChanged);
  assert.throws(() => assertShapeMatchesDistance(shape, Number.NaN), isChanged);
  assert.throws(() => assertShapeMatchesDistance(shape, -1), isChanged);
  const short = [
    { latitude: 39.9, longitude: 116.39 },
    { latitude: 39.9001, longitude: 116.3901 },
  ];
  assert.throws(() => assertShapeMatchesDistance(short, 5_000), isChanged);
});

test("Baidu turn codes become project maneuver words, without guessing unknown turns", () => {
  assert.equal(baiduDriveManeuver(7, "左转进入前门东大街"), "TURN_LEFT");
  assert.equal(baiduDriveManeuver(9, "靠左"), "FORK_LEFT");
  assert.equal(baiduDriveManeuver(14, "进入环岛"), "ROUNDABOUT_LEFT");
  assert.equal(baiduDriveManeuver(15, "沿路行驶"), "FERRY");
  assert.equal(baiduDriveManeuver(16, "沿路行驶"), "FERRY");
  assert.equal(baiduDriveManeuver(17, "沿路行驶"), undefined);
  assert.equal(baiduDriveManeuver(18, "沿路行驶"), undefined);
  assert.equal(baiduDriveManeuver(1, "请直行"), "STRAIGHT");
  assert.equal(baiduDriveManeuver(99, "沿路行驶"), undefined);
  assert.equal(baiduDriveManeuver(undefined, "向右前方行驶"), "TURN_SLIGHT_RIGHT");

  assert.equal(baiduWalkManeuver(6, "走20米，左转"), "TURN_LEFT");
  assert.equal(baiduWalkManeuver(7, "走170米，左前方转"), "TURN_SLIGHT_LEFT");
  assert.equal(baiduWalkManeuver(3, "走20米，右转"), "TURN_RIGHT");
  assert.equal(baiduWalkManeuver(1, "走10米，直行"), "STRAIGHT");
  assert.equal(baiduWalkManeuver(27, "过马路右转"), "TURN_RIGHT");
  assert.equal(baiduWalkManeuver(0, "到达终点"), "DESTINATION");
  assert.equal(baiduWalkManeuver(0, "走20米"), undefined);

  assert.equal(baiduBikeManeuver(0, "骑行220米"), undefined);
  assert.equal(baiduBikeManeuver(6, "骑行140米"), undefined);
  assert.equal(baiduBikeManeuver(99, "右转进入辅路"), "TURN_RIGHT");
  assert.equal(fromInstruction("向正西方向出发，左转进入广场西侧路"), "TURN_LEFT");
  assert.equal(fromInstruction("过马路左前方转"), "TURN_SLIGHT_LEFT");
  assert.equal(fromInstruction(undefined), undefined);
});

test("signed turn degrees fall into the agreed straight/slight/turn/sharp/U-turn bins", () => {
  const cases: Array<readonly [number, string]> = [
    [0, "STRAIGHT"],
    [19.999, "STRAIGHT"],
    [-19.999, "STRAIGHT"],
    [20, "TURN_SLIGHT_LEFT"],
    [-20, "TURN_SLIGHT_RIGHT"],
    [44.999, "TURN_SLIGHT_LEFT"],
    [-44.999, "TURN_SLIGHT_RIGHT"],
    [45, "TURN_LEFT"],
    [-45, "TURN_RIGHT"],
    [119.999, "TURN_LEFT"],
    [-119.999, "TURN_RIGHT"],
    [120, "TURN_SHARP_LEFT"],
    [-120, "TURN_SHARP_RIGHT"],
    [159.999, "TURN_SHARP_LEFT"],
    [-159.999, "TURN_SHARP_RIGHT"],
    [160, "UTURN_LEFT"],
    [-160, "UTURN_RIGHT"],
    [180, "UTURN_LEFT"],
    [-180, "UTURN_RIGHT"],
  ];
  for (const [degrees, expected] of cases) {
    assert.equal(maneuverForTurnDegrees(degrees), expected, String(degrees));
  }
  assert.throws(() => maneuverForTurnDegrees(Number.NaN), RangeError);
});

test("polylines derive the strongest turn from the combined end/start window", () => {
  const origin = { latitude: 39, longitude: 116 };
  const point = (east: number, north: number): Coordinate => ({
    latitude: origin.latitude + north / 111_320,
    longitude: origin.longitude + east / (111_320 * Math.cos((origin.latitude * Math.PI) / 180)),
  });
  const east = [point(0, 0), point(100, 0)];
  const bearing = (degrees: number): Coordinate[] => {
    const radians = (degrees * Math.PI) / 180;
    return [point(100, 0), point(100 + 100 * Math.cos(radians), 100 * Math.sin(radians))];
  };
  const cases: Array<readonly [Coordinate[], string]> = [
    [bearing(0), "STRAIGHT"],
    [bearing(30), "TURN_SLIGHT_LEFT"],
    [bearing(-30), "TURN_SLIGHT_RIGHT"],
    [bearing(90), "TURN_LEFT"],
    [bearing(-90), "TURN_RIGHT"],
    [bearing(135), "TURN_SHARP_LEFT"],
    [bearing(-135), "TURN_SHARP_RIGHT"],
    [bearing(180), "UTURN_LEFT"],
    [bearing(190), "UTURN_RIGHT"],
  ];
  for (const [next, expected] of cases) {
    const angle = signedTurnDegrees(east, next);
    assert.ok(angle !== undefined);
    assert.equal(geometricManeuver(east, next), expected, String(angle));
  }

  // The real corner sits 10 m before the step boundary; the combined window must still find it.
  const tailTurn = [point(0, 0), point(90, 0), point(90, 10)];
  const headTurn = [point(90, 10), point(90, 20), point(120, 20)];
  assert.equal(geometricManeuver(tailTurn, headTurn), "TURN_LEFT");
  const earlyInPrevious = [point(0, 0), point(160, 0), point(160, 10), point(160, 20)];
  const nextHeadingNorth = [point(160, 20), point(160, 100)];
  assert.equal(geometricManeuver(earlyInPrevious, nextHeadingNorth), "TURN_LEFT");
  const cornerInNext = [point(0, 0), point(100, 0)];
  const nextTurns = [point(100, 0), point(100, 10), point(200, 10)];
  assert.equal(geometricManeuver(cornerInNext, nextTurns), "TURN_RIGHT");
  const sharpEnd = [point(0, 0), point(150, 0), point(150, -10)];
  const sharpNext = [point(150, -10), point(150, -100)];
  assert.equal(geometricManeuver(sharpEnd, sharpNext), "TURN_RIGHT");
  assert.equal(geometricManeuver([], [point(0, 0), point(0, 10)]), undefined);
  assert.equal(geometricManeuver([point(0, 0)], [point(0, 0), point(0, 10)]), undefined);
  assert.equal(geometricManeuver([point(0, 0), point(0.01, 0)], east), undefined);
});

test("step maneuvers prefer geometry, keep explicit special codes, arrive last and fall back when shapeless", () => {
  const origin = { latitude: 39, longitude: 116 };
  const point = (east: number, north: number): Coordinate => ({
    latitude: origin.latitude + north / 111_320,
    longitude: origin.longitude + east / (111_320 * Math.cos((origin.latitude * Math.PI) / 180)),
  });
  const east = [point(0, 0), point(100, 0)];
  const south = [point(100, 0), point(100, -100)];
  assert.equal(roadStepManeuver(0, 2, east, south, "TURN_LEFT"), "TURN_RIGHT");
  assert.equal(roadStepManeuver(0, 2, east, south, "ROUNDABOUT_LEFT"), "ROUNDABOUT_LEFT");
  assert.equal(roadStepManeuver(0, 2, east, south, "FERRY"), "FERRY");
  assert.equal(roadStepManeuver(1, 2, south, undefined, "TURN_LEFT"), "DESTINATION");
  assert.equal(roadStepManeuver(0, 2, [], south, "TURN_LEFT"), "TURN_LEFT");
  assert.equal(roadStepManeuver(0, 2, east, [], "TURN_LEFT"), "TURN_LEFT");
  assert.equal(roadStepManeuver(0, 2, [], south, undefined), undefined);
});

test("existing Baidu fixtures carry geometric maneuvers consistent with their returned polylines", () => {
  const expectedPrefix: Record<string, readonly string[]> = {
    walk: ["TURN_LEFT", "TURN_RIGHT", "TURN_SLIGHT_LEFT", "TURN_SLIGHT_RIGHT"],
    cycle: ["TURN_SLIGHT_RIGHT", "TURN_SLIGHT_RIGHT", "TURN_LEFT", "TURN_LEFT"],
    drive: ["TURN_LEFT", "TURN_LEFT", "STRAIGHT", "STRAIGHT", "TURN_LEFT"],
  };
  for (const [name, mode] of [["walk", "WALK"], ["cycle", "BICYCLE"], ["drive", "DRIVE"]] as const) {
    const route = normalizeBaiduRoad(parseBaiduEnvelope(JSON.stringify(fixture(name))), mode);
    const steps = route.legs[0]!.steps;
    assert.deepEqual(steps.slice(0, expectedPrefix[name]!.length).map((step) => step.maneuver), expectedPrefix[name]);
    assert.equal(steps.at(-1)?.maneuver, "DESTINATION");
    if (name === "drive") {
      assert.equal(steps[0]?.maneuver, "TURN_LEFT", "the 268°→176° corner inside step 0");
      assert.equal(steps[4]?.maneuver, "TURN_LEFT", "the 88°→333° corner inside step 4");
      assert.equal(steps[5]?.maneuver, "TURN_RIGHT", "the ~99° right corner at the end of step 5");
    }
    for (let index = 0; index + 1 < steps.length; index += 1) {
      const current = decodePolyline(steps[index]!.encodedPolyline ?? "");
      const next = decodePolyline(steps[index + 1]!.encodedPolyline ?? "");
      const degrees = signedTurnDegrees(current, next);
      assert.ok(degrees !== undefined, `${name} step ${index}`);
      assert.equal(steps[index]?.maneuver, maneuverForTurnDegrees(degrees), `${name} step ${index} ${degrees}`);
    }
  }
});

test("a real route with more than 20,000 points survives normalization and joining", () => {
  const segments = 20_000;
  const spath = [0, 0, 0, 0, 2, 12_958_160, 4_825_923];
  for (let index = 0; index < segments; index += 1) spath.push(5, 0);
  const distance = segments * 5;
  const payload = {
    result: { type: 31, error: 0, total: 1 },
    content: {
      routes: [{
        legs: [{
          distance,
          duration: 1_200,
          steps: [{ distance, duration: 1_200, instructions: "直行", spath, turn_type: 1 }],
        }],
      }],
    },
  };
  const route = normalizeBaiduRoad(parseBaiduEnvelope(JSON.stringify(payload)), "WALK");
  assert.equal(decodePolyline(route.encodedPolyline ?? "").length, segments + 1);
  assert.equal(route.legs[0]?.steps[0]?.maneuver, "DESTINATION");
  const joined = combineBaiduRoadRoutes([route, route]);
  assert.equal(joined.legs.length, 2);
  assert.equal(decodePolyline(joined.encodedPolyline ?? "").length, (segments + 1) * 2);
});

function encodeBase64Number(value: number, length: number): string {
  let remaining = value;
  let encoded = "";
  for (let index = 0; index < length; index += 1) {
    encoded += BASE64.charAt(remaining % 64);
    remaining = Math.floor(remaining / 64);
  }
  return encoded;
}
