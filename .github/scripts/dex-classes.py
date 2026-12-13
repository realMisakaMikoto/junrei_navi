#!/usr/bin/env python3
"""Read the classes an APK's DEX files define, for the APK role audits."""

import struct


def dex_classes(data):
    """Return defined classes, not mere string/type references to absent classes."""
    if len(data) < 112 or not data.startswith(b"dex\n"):
        raise ValueError("APK contains invalid DEX data")

    def u32(offset):
        return struct.unpack_from("<I", data, offset)[0]

    string_count, strings_offset, type_count, types_offset = struct.unpack_from("<IIII", data, 56)
    class_count, classes_offset = struct.unpack_from("<II", data, 96)
    strings = []
    for index in range(string_count):
        offset = u32(strings_offset + index * 4)
        while data[offset] & 128:
            offset += 1
        offset += 1
        # JNI class descriptors use ASCII, which is identical in DEX MUTF-8.
        strings.append(data[offset:data.index(0, offset)].decode("utf-8", errors="replace"))
    types = [strings[u32(types_offset + index * 4)] for index in range(type_count)]
    return {types[u32(classes_offset + index * 32)] for index in range(class_count)}
