import type { Coordinate } from "../contract.js";
import { gcj02ToWgs84, wgs84ToGcj02 } from "./gcj02.js";

/** A point in Baidu's web Mercator projection (BD09MC), in metres. */
export type MercatorPoint = Readonly<{ x: number; y: number }>;

const X_PI = (Math.PI * 3000.0) / 180.0;
const LLBAND = [75, 60, 45, 30, 15, 0] as const;
const MCBAND = [12_890_594.86, 8_362_377.87, 5_591_021.0, 3_481_989.83, 1_678_043.12, 0] as const;

// Public Baidu Web Mercator coefficient tables. Forward and inverse are independent empirical fits.
const LL2MC: readonly (readonly number[])[] = [
  [
    -0.0015702102444, 111_320.7020616939, 1_704_480_524_535_203, -10_338_987_376_042_340,
    26_112_667_856_603_880, -35_149_669_176_653_700, 26_595_700_718_403_920, -10_725_012_454_188_240,
    1_800_819_912_950_474, 82.5,
  ],
  [
    0.0008277824516172526, 111_320.7020463578, 647_795_574.6671607, -4_082_003_173.641316,
    10_774_905_663.51142, -15_171_875_531.51559, 12_053_065_338.62167, -5_124_939_663.577472,
    913_311_935.9512032, 67.5,
  ],
  [
    0.00337398766765, 111_320.7020202162, 4_481_351.045890365, -23_393_751.19931662,
    79_682_215.47186455, -115_964_993.2797253, 97_236_711.15602145, -43_661_946.33752821,
    8_477_230.501135234, 52.5,
  ],
  [
    0.00220636496208, 111_320.7020209128, 51_751.86112841131, 3_796_837.749470245,
    992_013.7397791013, -1_221_952.21711287, 1_340_652.697009075, -620_943.6990984312,
    144_416.9293806241, 37.5,
  ],
  [
    -0.0003441963504368392, 111_320.7020576856, 278.2353980772752, 2_485_758.690035394,
    6_070.750963243378, 54_821.18345352118, 9_540.606633304236, -2_710.55326746645,
    1_405.483844121726, 22.5,
  ],
  [
    -0.0003218135878613132, 111_320.7020701615, 0.00369383431289, 823_725.6402795718,
    0.46104986909093, 2_351.343141331292, 1.58060784298199, 8.77738589078284,
    0.37238884252424, 7.45,
  ],
];

const MC2LL: readonly (readonly number[])[] = [
  [
    1.410526172116255e-8, 8.98305509648872e-6, -1.9939833816331, 200.9824383106796,
    -187.2403703815547, 91.6087516669843, -23.38765649603339, 2.57121317296198,
    -0.03801003308653, 17_337_981.2,
  ],
  [
    -7.435856389565537e-9, 8.983055097726239e-6, -0.78625201886289, 96.32687599759846,
    -1.85204757529826, -59.36935905485877, 47.40033549296737, -16.50741931063887,
    2.28786674699375, 10_260_144.86,
  ],
  [
    -3.030883460898826e-8, 8.98305509983578e-6, 0.30071316287616, 59.74293618442277,
    7.357984074871, -25.38371002664745, 13.45380521110908, -3.29883767235584,
    0.32710905363475, 6_856_817.37,
  ],
  [
    -1.981981304930552e-8, 8.983055099779535e-6, 0.03278182852591, 40.31678527705744,
    0.65659298677277, -4.44255534477492, 0.85341911805263, 0.12923347998204,
    -0.04625736007561, 4_482_777.06,
  ],
  [
    3.09191371068437e-9, 8.983055096812155e-6, 0.00006995724062, 23.10934304144901,
    -0.00023663490511, -0.6321817810242, -0.00663494467273, 0.03430082397953,
    -0.00466043876332, 2_555_164.4,
  ],
  [
    2.890871144776878e-9, 0.000008983055095805407, -3.068298e-8, 7.47137025468032,
    -3.53937994e-6, -0.02145144861037, -1.234426596e-5, 0.00010322952773,
    -3.23890364e-6, 826_088.5,
  ],
];

/** GCJ-02 to BD-09; the shift is applied everywhere, as Baidu's own web client does. */
export function gcj02ToBd09(coordinate: Coordinate): Coordinate {
  assertCoordinate(coordinate);
  const x = coordinate.longitude;
  const y = coordinate.latitude;
  const z = Math.sqrt(x * x + y * y) + 0.00002 * Math.sin(y * X_PI);
  const theta = Math.atan2(y, x) + 0.000003 * Math.cos(x * X_PI);
  return checkedCoordinate(z * Math.sin(theta) + 0.006, z * Math.cos(theta) + 0.0065);
}

export function bd09ToGcj02(coordinate: Coordinate): Coordinate {
  assertCoordinate(coordinate);
  const x = coordinate.longitude - 0.0065;
  const y = coordinate.latitude - 0.006;
  const z = Math.sqrt(x * x + y * y) - 0.00002 * Math.sin(y * X_PI);
  const theta = Math.atan2(y, x) - 0.000003 * Math.cos(x * X_PI);
  return checkedCoordinate(z * Math.sin(theta), z * Math.cos(theta));
}

export function wgs84ToBd09(coordinate: Coordinate): Coordinate {
  assertCoordinate(coordinate);
  return gcj02ToBd09(wgs84ToGcj02(coordinate));
}

export function bd09ToWgs84(coordinate: Coordinate): Coordinate {
  assertCoordinate(coordinate);
  return gcj02ToWgs84(bd09ToGcj02(coordinate));
}

/** BD-09 latitude/longitude to Baidu Web Mercator metres. */
export function bd09ToBd09Mc(coordinate: Coordinate): MercatorPoint {
  assertCoordinate(coordinate);
  const row = bandRow(LLBAND, LL2MC, coordinate.latitude);
  const latitudeFactor = Math.abs(coordinate.latitude) / (row[9] ?? Number.NaN);
  const x = (row[0] ?? Number.NaN) + (row[1] ?? Number.NaN) * Math.abs(coordinate.longitude);
  const y = polynomial(row, latitudeFactor);
  return checkedMercator(
    coordinate.longitude < 0 ? -x : x,
    coordinate.latitude < 0 ? -y : y,
  );
}

/** Baidu Web Mercator metres to BD-09 latitude/longitude. */
export function bd09McToBd09(point: MercatorPoint): Coordinate {
  assertMercator(point);
  const row = bandRow(MCBAND, MC2LL, point.y);
  const longitude = (row[0] ?? Number.NaN) + (row[1] ?? Number.NaN) * Math.abs(point.x);
  const latitude = polynomial(row, Math.abs(point.y) / (row[9] ?? Number.NaN));
  return checkedCoordinate(
    point.y < 0 ? -latitude : latitude,
    point.x < 0 ? -longitude : longitude,
  );
}

export function wgs84ToBd09Mc(coordinate: Coordinate): MercatorPoint {
  return bd09ToBd09Mc(wgs84ToBd09(coordinate));
}

export function bd09McToWgs84(point: MercatorPoint): Coordinate {
  return bd09ToWgs84(bd09McToBd09(point));
}

function bandRow(
  bands: readonly number[],
  table: readonly (readonly number[])[],
  value: number,
): readonly number[] {
  const magnitude = Math.abs(value);
  for (let index = 0; index < bands.length; index += 1) {
    if (magnitude >= (bands[index] ?? Number.POSITIVE_INFINITY)) {
      const row = table[index];
      if (row !== undefined) return row;
    }
  }
  throw new RangeError("Coordinate is outside the Baidu projection bands");
}

/** `factors[0] + factors[1]·x + … + factors[6]·x⁶`, with the coefficients at [2..8]. */
function polynomial(row: readonly number[], x: number): number {
  let result = 0;
  let power = 1;
  for (let index = 2; index <= 8; index += 1) {
    result += (row[index] ?? Number.NaN) * power;
    power *= x;
  }
  return result;
}

function assertCoordinate(coordinate: Coordinate): void {
  if (
    !Number.isFinite(coordinate.latitude) ||
    !Number.isFinite(coordinate.longitude) ||
    Math.abs(coordinate.latitude) > 90 ||
    Math.abs(coordinate.longitude) > 180
  ) {
    throw new RangeError("Coordinate is outside the globe");
  }
}

function assertMercator(point: MercatorPoint): void {
  if (!Number.isFinite(point.x) || !Number.isFinite(point.y)) {
    throw new RangeError("Mercator point is not finite");
  }
}

function checkedCoordinate(latitude: number, longitude: number): Coordinate {
  if (
    !Number.isFinite(latitude) ||
    !Number.isFinite(longitude) ||
    Math.abs(latitude) > 90 ||
    Math.abs(longitude) > 180
  ) {
    throw new RangeError("Converted coordinate is outside the globe");
  }
  return { latitude, longitude };
}

function checkedMercator(x: number, y: number): MercatorPoint {
  if (!Number.isFinite(x) || !Number.isFinite(y)) {
    throw new RangeError("Converted Mercator point is not finite");
  }
  return { x, y };
}
