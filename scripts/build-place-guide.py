"""Prepare separate, local place data from Geofabrik OSM extracts. See docs/PLACE_GUIDE.md."""
import argparse
import csv
import gzip
import json
import math
import struct
from collections import defaultdict

import numpy as np
from pathlib import Path

import osmium
import shapely
from osmium import filter as filters, osm

from pack_destinations import pack


def text(value):
    return " ".join((value or "").split())


def extract(source, cache):
    """Keep only public tags. Never include contributors, private addresses or Anitabi records."""
    factory = osmium.geom.WKBFactory()
    processor = (
        osmium.FileProcessor(str(source))
        .with_locations("sparse_mem_array")
        .with_areas(filters.KeyFilter("admin_level", "opening_hours", "tourism", "railway", "access", "photography"))
        .with_filter(filters.EntityFilter(osm.AREA | osm.NODE))
        .with_filter(filters.KeyFilter("admin_level", "opening_hours", "tourism", "railway", "access", "photography"))
    )
    with (cache / "areas.jsonl").open("w", encoding="utf-8") as areas, \
            (cache / "places.tsv").open("w", encoding="utf-8", newline="") as places:
        out = csv.writer(places, delimiter="\t", quoting=csv.QUOTE_NONE, quotechar=None, lineterminator="\n")
        for feature in processor:
            t = feature.tags
            name = text(t.get("name:ja") or t.get("name"))
            if not name or len(name) > 96:
                continue
            level = t.get("admin_level")
            boundary = feature.is_area() and t.get("boundary") == "administrative" and level in ("7", "8")
            rail = t.get("railway") in ("station", "halt") and t.get("access") not in ("private", "no")
            hotel = t.get("tourism") in ("hotel", "hostel", "guest_house", "motel", "ryokan")
            hours = text(t.get("opening_hours"))
            access = text(t.get("access"))
            photo = text(t.get("photography"))
            if not (boundary or rail or hotel or hours or photo or access in ("private", "no", "customers", "permit")):
                continue
            if feature.is_area():
                try:
                    shape = shapely.from_wkb(factory.create_multipolygon(feature))
                except (RuntimeError, ValueError):
                    continue
                if shape.is_empty:
                    continue
                if boundary:
                    if name.endswith(("市", "区", "町", "村")):
                        areas.write(json.dumps([int(level), name, feature.orig_id(), shape.wkb_hex]) + "\n")
                    continue
                center = shape.representative_point()
                lat, lon = center.y, center.x
                key = ("w" if feature.from_way() else "r") + str(feature.orig_id())
            else:
                lat, lon = feature.location.lat, feature.location.lon
                key = "n" + str(feature.id)
            if not (20 < lat < 46 and 122 < lon < 154):
                continue
            aliases = []
            if rail or hotel:
                for tag in ("name:en", "name:ja-Latn", "name:ja-Hira", "name:ja_rm", "name:ja_kana"):
                    value = text(t.get(tag))
                    if value and value != name and len(value) <= 96 and value not in aliases:
                        aliases.append(value)
            operator = text(t.get("operator:zh") or t.get("operator") or t.get("network"))[:72] if rail else ""
            out.writerow([round(lat * 100000), round(lon * 100000), key,
                          "S" if rail else "H" if hotel else "P", name, text(t.get("name:zh")),
                          hours[:220] if len(hours) <= 220 else "", access, photo, "|".join(aliases), operator])
    print("Finished extracting administrative areas and place tags.", flush=True)


def packed_text(value):
    data = value.encode("utf-8")
    return struct.pack(">H", len(data)) + data


def compress(data):
    return gzip.compress(data, compresslevel=9, mtime=0)


def build_boundaries(cache, output):
    """Clip into 0.05 degree cells. Offsets from each SW corner fit in a short."""
    names, cells = [], defaultdict(list)
    for line in (cache / "areas.jsonl").open(encoding="utf-8"):
        level, name, _, wkb = json.loads(line)
        feature = len(names)
        names.append(struct.pack(">B", level) + packed_text(name))
        shape = shapely.from_wkb(wkb)
        # Work separately on distant islands. Keep inner rings, revalidate any broken sources.
        for poly in shapely.get_parts(shape):
            if not poly.is_valid:
                poly = shapely.make_valid(poly)
            poly = poly.simplify(0.000035, preserve_topology=True)
            if poly.is_empty:
                continue
            x1, y1, x2, y2 = (math.floor(v * 20) for v in poly.bounds)
            x, y = np.meshgrid(np.arange(x1, x2 + 1), np.arange(y1, y2 + 1))
            x, y = x.ravel(), y.ravel()
            slices = shapely.intersection(poly, shapely.box(x / 20, y / 20, (x + 1) / 20, (y + 1) / 20))
            for i in np.where(shapely.area(slices) > 0)[0]:
                bucket = cells[int(y[i] * 10000 + x[i])]
                for part in shapely.get_parts(slices[i]):
                    if part.geom_type != "Polygon":
                        continue
                    rings = []
                    for ring in shapely.get_rings(part):
                        points = np.rint(shapely.get_coordinates(ring)[:-1] * 100000) - [x[i] * 5000, y[i] * 5000]
                        rings.append(struct.pack(">H", len(points)) + points.astype(">i2").tobytes())
                    bucket.append(struct.pack(">HH", feature, len(rings)) + b"".join(rings))
    body = [b"JPA1", struct.pack(">H", len(names)), *names, struct.pack(">I", len(cells))]
    for cell, parts in sorted(cells.items()):
        body.append(struct.pack(">IIH", cell, sum(map(len, parts)) + 2, len(parts)))
        body.extend(parts)
    output.joinpath("areas.bin").write_bytes(compress(b"".join(body)))
    print(f"{len(names)} areas, {len(cells)} cells", flush=True)


def build_places(cache, output):
    """Search only stations/lodging. Keep rule data in separately readable blocks for details."""
    destinations, rules = [], defaultdict(list)
    for line in (cache / "places.tsv").open(encoding="utf-8"):
        lat, lon, key, kind, name, zh, hours, access, photo, aliases, operator = line.rstrip("\n").split("\t")
        if kind != "P":
            destinations.append((lat, lon, key, kind, name, operator, zh, *aliases.split("|")))
        if hours or access or photo:
            rules[(int(lat) // 10000) * 10000 + int(lon) // 10000].append(line.rsplit("\t", 2)[0] + "\n")
    pack(destinations, output)
    with output.joinpath("rules.bin").open("wb") as stream:
        stream.write(struct.pack(">4sI", b"JPR1", len(rules)))
        for tile, rows in sorted(rules.items()):
            data = compress("".join(sorted(rows)).encode("utf-8"))
            stream.write(struct.pack(">II", tile, len(data)))
            stream.write(data)
    print(f"{len(destinations)} destinations, {sum(map(len, rules.values()))} rule entries", flush=True)


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("source", type=Path)
    parser.add_argument("cache", type=Path)
    parser.add_argument("--from-cache", action="store_true")
    parser.add_argument("--output", type=Path, default=Path("app/src/main/assets/places/jp"))
    args = parser.parse_args()
    args.cache.mkdir(exist_ok=True, parents=True)
    if not args.from_cache:
        extract(args.source, args.cache)
    args.output.mkdir(exist_ok=True, parents=True)
    build_places(args.cache, args.output)
    build_boundaries(args.cache, args.output)
