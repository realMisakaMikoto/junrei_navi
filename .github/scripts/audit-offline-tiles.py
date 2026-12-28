#!/usr/bin/env python3
"""Limit the offline tile origin in APKs to the exact literals used by OpenMapTiles."""
import re
import sys
import zipfile

HOST = b"tiles.openfreemap.org"
ORIGIN = b"https://" + HOST
# These ASCII strings are short enough for a one-byte length in a DEX string_data_item.
EXPECTED = tuple(bytes([len(value)]) + value + b"\0" for value in (ORIGIN, ORIGIN + b"/", ORIGIN + b"/planet"))


def check_entry(name, data):
    if re.fullmatch(r"classes(?:[1-9][0-9]*)?\.dex", name) and data.startswith(b"dex\n"):
        for literal in EXPECTED:
            data = data.replace(literal, b"")
    if HOST in data.lower():
        raise ValueError("Unexpected OpenFreeMap address in APK")


if __name__ == "__main__":
    with zipfile.ZipFile(sys.argv[1]) as archive:
        for entry in archive.infolist():
            check_entry(entry.filename, archive.read(entry))
