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
MAP_CLASSES = {
    "Lcom/baidu/mapapi/map/BaiduMap;",
    "Lcom/baidu/mapapi/map/TextureMapView;",
    "Lcom/baidu/mapapi/utils/CoordinateConverter;",
    "Lcn/anitabi/navigator/ui/basemap/BasemapActivity;",
    "Lcn/anitabi/navigator/ui/basemap/RoutePages;",
    "Lcn/anitabi/navigator/ui/basemap/DiscoveryPages;",
    "Lcn/anitabi/navigator/ui/basemap/PageControls;",
}
LAB_PREFIXES = ("Lcom/baidu/mapapi/map/", "Lcn/anitabi/navigator/ui/basemap/",
                "Lcom/baidu/mapapi/utils/CoordinateConverter")
VARIANTS = ("release", "debug", "basemap")


def verify(manifest, classes, variant="release"):
    if variant not in VARIANTS:
        raise ValueError("unknown build")
    lab = variant == "basemap"
    root = ET.fromstring(manifest)
    if root.get("package") != ("cn.anitabi.navigator.baidutest" if lab else "cn.anitabi.navigator"):
        raise ValueError("Android package differs from the registered app")
    app = root.find("application")
    if app is None:
        raise ValueError("missing application")
    keys = [entry.get(ANDROID + "value", "") for entry in app.findall("meta-data")
            if entry.get(ANDROID + "name") == "com.baidu.lbsapi.API_KEY"]
    debuggable = app.get(ANDROID + "debuggable") == "true"
    if debuggable != (variant != "release"):
        raise ValueError("wrong debug role")
    if len(keys) != 1 or not (re.fullmatch(r"[A-Za-z0-9]{16,64}", keys[0]) or debuggable and not keys[0]):
        raise ValueError("missing Android AK")
    services = [entry for entry in app.findall("service") if entry.get(ANDROID + "name") == "com.baidu.location.f"]
    if (len(services) != 1 or services[0].get(ANDROID + "exported") != "false"
            or services[0].get(ANDROID + "enabled") == "false"):
        raise ValueError("missing or exported location service")
    if any((node.get(ANDROID + "name") or "").startswith("com.amap.") for node in app.iter()):
        raise ValueError("legacy AMap manifest component")
    if REQUIRED - classes or any(name.startswith(FORBIDDEN) for name in classes):
        raise ValueError("unexpected SDK class set")
    if lab:
        if MAP_CLASSES - classes:
            raise ValueError("missing laboratory map classes")
        if any(node.get(ANDROID + "name") in {
            "android.permission.INTERNET", "android.permission.ACCESS_FINE_LOCATION",
            "android.permission.ACCESS_COARSE_LOCATION", "android.permission.ACCESS_BACKGROUND_LOCATION",
            "android.permission.REQUEST_INSTALL_PACKAGES",
        } for node in root if node.tag.startswith("uses-permission")):
            raise ValueError("the offline laboratory cannot use the network, location or package installer")
        if any((node.get(ANDROID + "name") or "").startswith(("com.google.firebase.", "com.baidu."))
               for node in app.findall("provider")):
            raise ValueError("unexpected SDK startup provider")
    elif any(name.startswith(LAB_PREFIXES) for name in classes):
        raise ValueError("street experiment in ordinary build")


def verify_libraries(files, lab):
    if lab and any(f.startswith("assets/approved_regions/") for f in files):
        raise ValueError("production routing region asset in synthetic sample")

    def abis(lib):
        return {match[1] for f in files if (match := re.fullmatch(r"lib/([^/]+)/" + lib, f))}
    base = abis(r"libBaiduMapSDK_base_.*\.so")
    maps = abis(r"libBaiduMapSDK_map_.*\.so")
    if not base or maps != (base if lab else set()):
        raise ValueError("unexpected Baidu native map library or ABI set")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--apk", type=Path, required=True)
    parser.add_argument("--apkanalyzer", required=True)
    parser.add_argument("--variant", choices=VARIANTS, default="release")
    args = parser.parse_args()
    inspector = importlib.util.spec_from_file_location("dex_classes", Path(__file__).with_name("dex-classes.py"))
    reader = importlib.util.module_from_spec(inspector)
    inspector.loader.exec_module(reader)
    try:
        result = subprocess.run([args.apkanalyzer, "manifest", "print", str(args.apk)],
                                capture_output=True, timeout=120, check=True)
        with zipfile.ZipFile(args.apk) as apk:
            verify_libraries(apk.namelist(), args.variant == "basemap")
            classes = set().union(*(reader.dex_classes(apk.read(name)) for name in apk.namelist()
                                    if re.fullmatch(r"classes\d*\.dex", name)))
        verify(result.stdout, classes, args.variant)
    except (OSError, ValueError, ET.ParseError, zipfile.BadZipFile, subprocess.SubprocessError):
        print("Android SDK audit failed. Check AK metadata, service visibility and SDK classes.", file=sys.stderr)
        return 1
    print("Android SDK manifest and DEX audit passed")
    return 0


if __name__ == "__main__":
    sys.exit(main())
