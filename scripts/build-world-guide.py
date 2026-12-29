"""Prepare worldwide proximity labels and rail/lodging search, separate from Japan's OSM data."""
import argparse
from collections import defaultdict
import gzip
from io import TextIOWrapper
import json
import math
from pathlib import Path
import struct
from urllib.request import Request, urlopen
from zipfile import ZipFile

from pack_destinations import pack


def rows(path):
    with ZipFile(path) as z, TextIOWrapper(z.open(path.stem + ".txt"), encoding="utf-8") as stream:
        for row in stream:
            yield row.split("\t")


def build_names(path, output):
    # One packed array per quarter-degree cell. Reader only decodes a winning name.
    buckets = defaultdict(list)
    for row in rows(path):
        lat, lon = (round(float(x) * 10000) for x in row[4:6])
        y, x = (lat + 900000) // 2500, (lon + 1800000) // 2500
        name = row[1].encode("utf-8")
        if 0 < len(name) < 256:
            buckets[y * 10000 + x].append(struct.pack(">HHB", lat % 2500, lon % 2500, len(name)) + name)
    body = [struct.pack(">4sI", b"JGN1", len(buckets))]
    for tile, members in sorted(buckets.items()):
        data = b"".join(sorted(members))
        body += [struct.pack(">II", tile, len(data)), data]
    output.joinpath("nearby.bin").write_bytes(gzip.compress(b"".join(body), mtime=0))
    print(f"{sum(map(len, buckets.values()))} populated places", flush=True)


def service_cells():
    # Choose broad service regions. No content, names, identifiers or coordinates from the
    # discovery feed are copied to the output, which contains only original GeoNames fields.
    req = Request("https://www.anitabi.cn/d/g.json", headers={
        "User-Agent": "AnitabiNavigator/0.6.2 (https://github.com/realMisakaMikoto)",
    })
    with urlopen(req, timeout=60) as stream:
        if stream.url != req.full_url:
            raise ValueError("unexpected discovery URL")
        subjects, _, version = json.load(stream)
    print(f"Service region selection from public discovery generation {version}", flush=True)
    cells = set()
    for row in subjects:
        for i in range(0, len(row[12]), 4):
            a, b = row[12][i+1:i+3]
            for lat in range(math.floor(a*4)-1, math.floor(a*4)+2):
                for lon in range(math.floor(b*4)-1, math.floor(b*4)+2):
                    cells.add((lat, lon))
    return cells


def build_destinations(path, output):
    cells = service_cells()
    selected = []
    for row in rows(path):
        code = row[7]
        if code not in ("RSTN", "RSTP", "HTL") or row[8] == "JP" or len(row[1]) > 96:
            continue
        a, b = map(float, row[4:6])
        if (math.floor(a*4), math.floor(b*4)) not in cells:
            continue
        kind = "H" if code == "HTL" else "S"
        selected.append((round(a*100000), round(b*100000), "g"+row[0], kind, row[1], "", row[2]))
    pack(selected, output)
    count = sum(row[3] == "S" for row in selected)
    print(f"{count} rail destinations, {len(selected)-count} accommodation records", flush=True)


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("cities500", type=Path)
    parser.add_argument("countries", type=Path)
    parser.add_argument("--output", type=Path, default=Path("app/src/main/assets/places/world"))
    args = parser.parse_args()
    args.output.mkdir(parents=True, exist_ok=True)
    build_names(args.cities500, args.output)
    build_destinations(args.countries, args.output)
