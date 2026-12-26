// Makes the table of where Japan's railway stations are, from which a taxi can go on to a place that
// no train or bus reaches. Read once from OpenStreetMap, never while the server runs. The service
// wants to be told who asks, so name the client:
//
//   curl -A "<name>/<version>" --data-urlencode "data@tools/japan-stations.overpassql" -o stations.json https://overpass-api.de/api/interpreter
//   node tools/build-japan-stations.mjs stations.json src/routing/japan-stations.ts
//
// The data is © OpenStreetMap contributors, available under the Open Database License.
import { readFileSync, writeFileSync } from "node:fs";

/** Four decimals are about ten metres. */
const DECIMALS = 4;
/** The stations of several companies in one place are one station for a taxi. */
const SAME_PLACE_DEGREES = 0.002;

/**
 * Nobody gets on where trains only pass each other, or at the emergency stops of the Seikan tunnel
 * and in the museum above it. A cable car goes up a mountain and leads to no other place.
 */
const NOT_FOR_TRAVELLERS = /(信号場|定点)$|ケーブル|^(体験坑道|青函トンネル記念館)$/;

const isForTravellers = ({ tags }) =>
  !NOT_FOR_TRAVELLERS.test(tags.name ?? "") &&
  !["funicular", "miniature", "preserved"].includes(tags.station) &&
  !["private", "no"].includes(tags.access) &&
  !["tourism", "training", "freight"].includes(tags.usage) &&
  tags["railway:traffic_mode"] !== "freight" &&
  tags.funicular !== "yes" && tags.disused !== "yes" && tags.abandoned !== "yes";

function build({ elements, osm3s }) {
  const places = elements
    .filter(isForTravellers)
    .map(({ lat, lon, center }) => ({ lat: lat ?? center?.lat, lon: lon ?? center?.lon }))
    .filter(({ lat, lon }) => Number.isFinite(lat) && Number.isFinite(lon));
  const cell = ({ lat, lon }) => `${Math.round(lat / SAME_PLACE_DEGREES)},${Math.round(lon / SAME_PLACE_DEGREES)}`;
  const stations = [...new Map(places.map((place) => [cell(place), place])).values()]
    .toSorted((a, b) => a.lat - b.lat || a.lon - b.lon)
    .map(({ lat, lon }) => `${lat.toFixed(DECIMALS)},${lon.toFixed(DECIMALS)}`);
  return [
    "// Made by tools/build-japan-stations.mjs; do not edit.",
    `// © OpenStreetMap contributors, Open Database License. Read ${osm3s.timestamp_osm_base.slice(0, 10)}.`,
    "/** Latitude and longitude of each station, one to a line, from south to north. */",
    `export const JAPAN_STATIONS = \`${stations.join("\n")}\`;`,
    "",
  ].join("\n");
}

const [input, output] = process.argv.slice(2);
if (input === undefined || output === undefined) throw new Error("Usage: build-japan-stations.mjs <stations.json> <output.ts>");
writeFileSync(output, build(JSON.parse(readFileSync(input, "utf8"))));
