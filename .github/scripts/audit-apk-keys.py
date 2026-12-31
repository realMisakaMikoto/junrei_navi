#!/usr/bin/env python3
"""Reject private-key markers except three literal headers in pinned Map SDK binaries."""
import hashlib
import re
import sys
import zipfile


# com.baidu.lbsyun:BaiduMapSDK_Map:9.0.4, unmodified jni/<abi> entries from Maven Central.
# AAR SHA-256 e8c6b0ae215e77e98a22bcc7fc7c248874cfe0652290f7556196c8c92d640751.
# Review the publisher's archive again when upgrading. Never learn these hashes from an APK.
MAP_BINARIES = {
    "lib/arm64-v8a/libBaiduMapSDK_map_v9_0_0.so": "26a63377b1182bd3c550d53a141e51d61a53c4678cf28a7df5556d182eb3afee",
    "lib/armeabi-v7a/libBaiduMapSDK_map_v9_0_0.so": "9a177225c643d29d0feb94255f7e66ad17011f8b8287e116ff20c588bafa57e2",
    "lib/x86/libBaiduMapSDK_map_v9_0_0.so": "bc7c4a38b5515ecec69d5d515ff246d4f73c680a2761f60f33645339bfa1efc3",
    "lib/x86_64/libBaiduMapSDK_map_v9_0_0.so": "01afffe30374500bfc2deb108d88b420e845bd61fe170b4f81dbde73a168e3c6",
}
MARKER = re.compile(rb"BEGIN (?:[A-Z0-9]+ )?PRIVATE KEY")
HEADERS = [b"BEGIN ENCRYPTED PRIVATE KEY", b"BEGIN PRIVATE KEY", b"BEGIN RSA PRIVATE KEY"]


def check_entry(name, data):
    expected = MAP_BINARIES.get(name)
    if expected is None:
        if MARKER.search(data):
            raise ValueError("Forbidden private-key marker in APK")
        return
    if hashlib.sha256(data).hexdigest() != expected:
        raise ValueError("Map library differs from the reviewed SDK binary")
    if (sorted(MARKER.findall(data)) != HEADERS
            or any(b"\0-----" + label + b"-----\0" not in data for label in HEADERS)):
        raise ValueError("Unexpected private-key data in map library")


def check_apk(path):
    with zipfile.ZipFile(path) as apk:
        seen = set()
        for entry in apk.infolist():
            if entry.filename in seen:
                raise ValueError("Duplicate APK entry")
            seen.add(entry.filename)
            check_entry(entry.filename, apk.read(entry))


if __name__ == "__main__":
    try:
        check_apk(sys.argv[1])
    except ValueError as error:
        sys.exit(str(error))
