// Makes the app's table of the colours that metro lines in China have on their signs. AMap names the
// lines but not their colours. Read once from OpenStreetMap, never while the app runs:
//
//   curl --data-urlencode "data@tools/line-colors.overpassql" -o lines.json https://overpass-api.de/api/interpreter
//   node tools/build-line-colors.mjs lines.json ../app/src/main/assets/transit/line_colors_cn.tsv
//
// The data is © OpenStreetMap contributors, available under the Open Database License.
import { readFileSync, writeFileSync } from "node:fs";

const SKIPPED_NETWORKS = /China Railway/;
/** Boxes this far apart in degrees belong to lines of different cities. */
const SAME_CITY_DEGREES = 0.5;
const NUMERALS = "一二三四五六七八九";
const SIMPLIFIED = new Map(Object.entries({
  鐵: "铁", 綫: "线", 線: "线", 東: "东", 灣: "湾", 將: "将", 軍: "军", 觀: "观", 島: "岛", 機: "机",
  場: "场", 馬: "马", 橫: "横", 輕: "轻", 電: "电", 車: "车", 貫: "贯", 號: "号", 義: "义", 軌: "轨", 門: "门",
}));

/** The same rules as `lineKey` in the app's ChineseLineColors.kt: what AMap and OpenStreetMap agree on. */
export function lineKey(name) {
  const text = [...name].map((sign) => SIMPLIFIED.get(sign) ?? sign).join("");
  const isTram = /电车|云巴/.test(text);
  const own = text.replace(/^.*?(?:地铁|轨道交通|市郊铁路|市域铁路|城际铁路|有轨电车|云巴|轻轨|轻铁|磁悬浮|港铁)\s*/, "");
  const numbered = /^([A-Z]{0,3}\d{1,3})(?![\d路])/.exec(own) ?? /([A-Z]{0,3}\d{1,3}|[A-Z]{2,4})\s*号?线/.exec(own);
  const written = /^([一二三四五六七八九])号线/.exec(own)?.[1];
  const key = numbered?.[1] ??
    (written === undefined ? /^([^线：:（(]{1,8})线/.exec(own)?.[1]?.trim() : String(NUMERALS.indexOf(written) + 1));
  if (key === undefined || key.length === 0) return undefined;
  return isTram ? `电车${key}` : key;
}

function cityOf(tags, name) {
  const operator = /^([\u4e00-\u9fff]{2,4}?)(?:市)?(?:地铁|轨道交通|市郊铁路|有轨电车|轻轨|云巴)/;
  return (operator.exec(tags.network ?? "") ?? operator.exec(name))?.[1] ?? "";
}

function readLine({ tags, bounds }) {
  const colour = /^#[0-9a-f]{6}$/i.exec(tags.colour ?? "")?.[0].toLowerCase();
  if (colour === undefined || bounds === undefined || SKIPPED_NETWORKS.test(tags.network ?? "")) return [];
  const name = tags["name:zh-Hans"] ?? tags["name:zh"] ?? tags.name ?? "";
  const byRef = /^[A-Z]{0,2}\d{1,3}$/.test(tags.ref ?? "") && lineKey(name) === undefined ? lineKey(`${name}${tags.ref}号线`) : undefined;
  const key = lineKey(name) ?? byRef;
  if (key === undefined) return [];
  const { minlat: south, minlon: west, maxlat: north, maxlon: east } = bounds;
  return [{ key, city: cityOf(tags, name), colours: [colour], south, west, north, east }];
}

const areNear = (a, b) =>
  a.south - b.north < SAME_CITY_DEGREES && b.south - a.north < SAME_CITY_DEGREES &&
  a.west - b.east < SAME_CITY_DEGREES && b.west - a.east < SAME_CITY_DEGREES;

const isSameLine = (a, b) =>
  a.key === b.key && areNear(a, b) &&
  (a.city === b.city || ((a.city === "" || b.city === "") && a.colours[0] === b.colours[0]));

/** Both directions and every short run of a line are one entry, as wide as all of them. */
function join(lines, line) {
  const index = lines.findIndex((known) => isSameLine(known, line));
  if (index < 0) return [...lines, line];
  const known = lines[index];
  const joined = {
    key: known.key,
    city: known.city || line.city,
    colours: [...known.colours, ...line.colours],
    south: Math.min(known.south, line.south),
    west: Math.min(known.west, line.west),
    north: Math.max(known.north, line.north),
    east: Math.max(known.east, line.east),
  };
  return lines.with(index, joined);
}

function mostCommon(values) {
  const counts = Map.groupBy(values, (value) => value);
  return [...counts].toSorted((a, b) => b[1].length - a[1].length)[0][0];
}

function build(source) {
  const lines = JSON.parse(source).elements.flatMap(readLine).reduce(join, []);
  const rows = lines.map((line) =>
    [line.key, line.city, mostCommon(line.colours), ...[line.south, line.west, line.north, line.east].map((edge) => edge.toFixed(2))]
      .join("\t"));
  const head = [
    "# Colours of metro and light rail lines in China. Made by backend/tools/build-line-colors.mjs; do not edit.",
    "# © OpenStreetMap contributors, Open Database License 1.0, https://www.openstreetmap.org/copyright",
    "# line\tcity\tcolour\tsouth\twest\tnorth\teast",
  ];
  return `${[...head, ...rows.toSorted()].join("\n")}\n`;
}

const [, , input, output] = process.argv;
if (input === undefined || output === undefined) throw new Error("Usage: build-line-colors.mjs <overpass.json> <table.tsv>");
writeFileSync(output, build(readFileSync(input, "utf8")));
