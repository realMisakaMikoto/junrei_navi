#!/usr/bin/env python3
"""Check the assembled Android SDKs without writing the embedded AK or manifest to logs."""
import argparse
import importlib.util
import re
import subprocess
import sys
import xml.etree.ElementTree as ET
import zipfile
from pathlib import Path

sys.dont_write_bytecode = True
ANDROID = "{http://schemas.android.com/apk/res/android}"
REQUIRED = {
    "Lcom/baidu/location/LocationClient;",
    "Lcom/baidu/location/f;",
    "Lcom/baidu/mapapi/SDKInitializer;",
    "Lcom/baidu/mapapi/search/route/RoutePlanSearch;",
}
FORBIDDEN = ("Lcom/amap/", "Lcom/autonavi/aps/", "Lcom/loc/")


def verify(manifest, classes):
    root = ET.fromstring(manifest)
    if root.get("package") != "cn.anitabi.navigator":
        raise ValueError("Android package differs from the registered app")
    app = root.find("application")
    if app is None:
        raise ValueError("missing application")
    keys = [entry.get(ANDROID + "value", "") for entry in app.findall("meta-data")
            if entry.get(ANDROID + "name") == "com.baidu.lbsapi.API_KEY"]
    if len(keys) != 1 or not re.fullmatch(r"[A-Za-z0-9]{16,64}", keys[0]):
        raise ValueError("missing Android AK")
    services = [entry for entry in app.findall("service") if entry.get(ANDROID + "name") == "com.baidu.location.f"]
    if (len(services) != 1 or services[0].get(ANDROID + "exported") != "false"
            or services[0].get(ANDROID + "enabled") == "false"):
        raise ValueError("missing or exported location service")
    if any((node.get(ANDROID + "name") or "").startswith("com.amap.") for node in app.iter()):
        raise ValueError("legacy AMap manifest component")
    if REQUIRED - classes or any(name.startswith(FORBIDDEN) for name in classes):
        raise ValueError("unexpected SDK class set")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--apk", type=Path, required=True)
    parser.add_argument("--apkanalyzer", required=True)
    args = parser.parse_args()
    inspector = importlib.util.spec_from_file_location("dex_classes", Path(__file__).with_name("dex-classes.py"))
    reader = importlib.util.module_from_spec(inspector)
    inspector.loader.exec_module(reader)
    try:
        result = subprocess.run([args.apkanalyzer, "manifest", "print", str(args.apk)],
                                capture_output=True, timeout=120, check=True)
        with zipfile.ZipFile(args.apk) as apk:
            classes = set().union(*(reader.dex_classes(apk.read(name)) for name in apk.namelist()
                                    if re.fullmatch(r"classes\d*\.dex", name)))
        verify(result.stdout, classes)
    except (OSError, ValueError, ET.ParseError, zipfile.BadZipFile, subprocess.SubprocessError):
        print("Android SDK audit failed. Check AK metadata, service visibility and SDK classes.", file=sys.stderr)
        return 1
    print("Android SDK manifest and DEX audit passed")
    return 0


if __name__ == "__main__":
    sys.exit(main())
