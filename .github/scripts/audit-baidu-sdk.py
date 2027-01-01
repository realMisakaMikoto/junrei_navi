#!/usr/bin/env python3
"""Check the assembled Android SDKs without writing the embedded AK or manifest to logs."""
import argparse
import hashlib
import importlib.util
import re
import struct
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
MAP_SDK = {
    "Lcom/baidu/mapapi/map/BaiduMap;",
    "Lcom/baidu/mapapi/map/TextureMapView;",
    "Lcom/baidu/mapapi/utils/CoordinateConverter;",
}
LAB_ACTIVITY = "Lcn/anitabi/navigator/ui/basemap/BasemapActivity;"
MAP_CLASSES = MAP_SDK | {
    LAB_ACTIVITY,
    "Lcn/anitabi/navigator/ui/basemap/RoutePages;",
    "Lcn/anitabi/navigator/ui/basemap/DiscoveryPages;",
    "Lcn/anitabi/navigator/ui/basemap/PageControls;",
}
LAB_PREFIXES = ("Lcom/baidu/mapapi/map/", "Lcn/anitabi/navigator/ui/basemap/",
                "Lcom/baidu/mapapi/utils/CoordinateConverter")
NAV_CLASSES = {
    "Lcom/baidu/mapapi/walknavi/WalkNavigateHelper;",
    "Lcom/baidu/mapapi/bikenavi/BikeNavigateHelper;",
    "Lcom/baidu/navisdk/adapter/BaiduNaviManagerFactory;",
}
GPS = {"android.permission.ACCESS_COARSE_LOCATION", "android.permission.ACCESS_FINE_LOCATION"}
STREET_BUILDS = ("streetRelease", "streetDebug", "fieldTest")
VARIANTS = ("release", "debug", "basemap", "basemapLive") + STREET_BUILDS
LIVE_GATE = "Lcn/anitabi/navigator/ui/basemap/DeviceTrial;"
APP_MAPS = (MAP_CLASSES - {LAB_ACTIVITY}) | {LIVE_GATE, "Lcn/anitabi/navigator/ui/basemap/BaiduStreetSurface;"}
SAMPLE_CLASSES = tuple("Lcn/anitabi/navigator/ui/basemap/" + name for name in
                       ("BasemapActivity", "BasemapApplication", "SampleScene", "SampleStreet", "Study", "TrialWalk"))
VENDOR_NAVIGATION = ("Lcom/baidu/mapapi/walknavi/", "Lcom/baidu/mapapi/bikenavi/", "Lcom/baidu/navisdk/")
REGION = "assets/approved_regions/territory_regions_v1.json"
REGION_SHA = "a625c9511afe2d38389347b9e497b231e31f262930e9c5c45cedb201b23c1806"


def verify(manifest, classes, variant="release"):
    if variant not in VARIANTS:
        raise ValueError("unknown build")
    live = variant == "basemapLive"
    lab = live or variant == "basemap"
    root = ET.fromstring(manifest)
    if root.get("package") != ("cn.anitabi.navigator.baidutest" if lab or variant == "fieldTest" else "cn.anitabi.navigator"):
        raise ValueError("Android package differs from the registered app")
    app = root.find("application")
    if app is None:
        raise ValueError("missing application")
    keys = [entry.get(ANDROID + "value", "") for entry in app.findall("meta-data")
            if entry.get(ANDROID + "name") == "com.baidu.lbsapi.API_KEY"]
    debuggable = app.get(ANDROID + "debuggable") == "true"
    if debuggable != (variant not in ("release", "streetRelease", "fieldTest")):
        raise ValueError("wrong debug role")
    if len(keys) != 1 or not (re.fullmatch(r"[A-Za-z0-9]{16,64}", keys[0]) or debuggable and not keys[0]):
        raise ValueError("missing Android AK")
    services = [entry for entry in app.findall("service") if entry.get(ANDROID + "name") == "com.baidu.location.f"]
    if live and services:
        raise ValueError("unexpected location service in live map trial")
    if live and any((node.get(ANDROID + "name") or "").startswith("cn.anitabi.navigator.navigation.")
                    for node in app if node.tag in {"service", "receiver"}):
        raise ValueError("map trial must not start a navigation service or restore receiver")
    if not live and (len(services) != 1 or services[0].get(ANDROID + "exported") != "false"
            or services[0].get(ANDROID + "enabled") == "false"):
        raise ValueError("missing or exported location service")
    if any((node.get(ANDROID + "name") or "").startswith("com.amap.") for node in app.iter()):
        raise ValueError("legacy AMap manifest component")
    if REQUIRED - classes or any(name.startswith(FORBIDDEN) for name in classes):
        raise ValueError("unexpected SDK class set")
    if classes.intersection(NAV_CLASSES) or any(name.startswith(VENDOR_NAVIGATION) for name in classes):
        raise ValueError("unexpected vendor navigation SDK")
    if not lab and any((node.get(ANDROID + "name") or "").startswith(("cn.anitabi.navigator.ui.basemap.", ".ui.basemap."))
                       for node in app.iter()):
        raise ValueError("unexpected laboratory component")
    if any((node.get(ANDROID + "name") or "").startswith("com.baidu.") for node in app.findall("provider")):
        raise ValueError("unexpected vendor startup provider")
    if lab:
        if MAP_CLASSES - classes:
            raise ValueError("missing laboratory map classes")
        permissions = {node.get(ANDROID + "name") for node in root if node.tag.startswith("uses-permission")}
        if ("android.permission.INTERNET" in permissions) != live or (LIVE_GATE in classes) != live:
            raise ValueError("wrong network role or live trial gate")
        if live and ("android.permission.ACCESS_NETWORK_STATE" not in permissions or
                     "android.permission.POST_NOTIFICATIONS" in permissions or
                     "android.permission.FOREGROUND_SERVICE" in permissions or
                     permissions.intersection({"android.permission.FOREGROUND_SERVICE_LOCATION",
                                               "android.permission.CAMERA"})):
            raise ValueError("unexpected live test permissions")
        if (permissions.intersection(GPS) or permissions.intersection({
            "android.permission.ACCESS_BACKGROUND_LOCATION", "android.permission.REQUEST_INSTALL_PACKAGES",
            "android.permission.SYSTEM_ALERT_WINDOW", "android.permission.MANAGE_OVERLAY_PERMISSION",
            "android.permission.CHANGE_WIFI_STATE", "android.permission.RECEIVE_BOOT_COMPLETED",
        })):
            raise ValueError("map trials may not request location or installation privileges")
        if any((node.get(ANDROID + "name") or "").startswith(("com.google.firebase.", "com.baidu."))
               for node in app.findall("provider")):
            raise ValueError("unexpected SDK startup provider")
    elif variant in STREET_BUILDS:
        if APP_MAPS - classes or any(name.startswith(SAMPLE_CLASSES) for name in classes):
            raise ValueError("missing application maps or unexpected sample")
        permissions = {node.get(ANDROID + "name") for node in root if node.tag.startswith("uses-permission")}
        if not {"android.permission.INTERNET", "android.permission.ACCESS_NETWORK_STATE"} <= permissions:
            raise ValueError("missing network state checks")
        if variant == "fieldTest":
            def components(tag):
                return {node.get(ANDROID + "name") for node in app.findall(tag)}
            if ("cn.anitabi.navigator.MainActivity" not in components("activity")
                    or "cn.anitabi.navigator.navigation.NavigationService" not in components("service")
                    or not GPS <= permissions or "android.permission.ACCESS_BACKGROUND_LOCATION" in permissions
                    or "com.google.firebase.provider.FirebaseInitProvider" in components("provider")):
                raise ValueError("invalid field test components or permissions")
    elif any(name.startswith(LAB_PREFIXES) for name in classes):
        raise ValueError("street experiment in ordinary build")


def verify_libraries(files, lab, live=False, street=False, require_region=False):
    private = [f for f in files if f.startswith("assets/approved_regions/")]
    if lab and private and (not live or private != [REGION]):
        raise ValueError("unexpected region asset")
    if (require_region or street and private) and private != [REGION]:
        raise ValueError("unexpected or missing approved region asset")

    def abis(lib):
        return {match[1] for f in files if (match := re.fullmatch(r"lib/([^/]+)/" + lib, f))}
    base = abis(r"libBaiduMapSDK_base_.*\.so")
    maps = abis(r"libBaiduMapSDK_map_.*\.so")
    if not base or maps != (base if lab or street else set()):
        raise ValueError("unexpected Baidu native map library or ABI set")
    if not lab and not street and (abis(r"libmaplibre\.so") != base or abis(r"liblocSDK[\w.-]*\.so") != base):
        raise ValueError("MapLibre, Baidu location and search must cover the same ABIs")
    if abis(r"libapp_BaiduNaviApplib\.so") or abis(r"libBaiduMapSDK_map_for_[^/]*navi_.*\.so"):
        raise ValueError("unexpected native navigation library")


def supports_16k(blob):
    """Check ELF64 little-endian PT_LOAD segments separately from APK zip alignment."""
    if len(blob) < 64 or blob[:6] != b"\x7fELF\x02\x01":
        return False
    offset = struct.unpack_from("<Q", blob, 32)[0]
    size, count = struct.unpack_from("<HH", blob, 54)
    if size < 56 or offset + size * count > len(blob):
        return False
    alignments = [struct.unpack_from("<Q", blob, i + 48)[0] for i in range(offset, offset + size * count, size)
                  if struct.unpack_from("<I", blob, i)[0] == 1]
    return bool(alignments) and min(alignments) >= 16384


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--apk", type=Path, required=True)
    parser.add_argument("--apkanalyzer", required=True)
    parser.add_argument("--variant", choices=VARIANTS, default="release")
    parser.add_argument("--require-16k", action="store_true")
    args = parser.parse_args()
    inspector = importlib.util.spec_from_file_location("dex_classes", Path(__file__).with_name("dex-classes.py"))
    reader = importlib.util.module_from_spec(inspector)
    inspector.loader.exec_module(reader)
    try:
        result = subprocess.run([args.apkanalyzer, "manifest", "print", str(args.apk)],
                                capture_output=True, timeout=120, check=True)
        with zipfile.ZipFile(args.apk) as apk:
            live = args.variant == "basemapLive"
            street = args.variant in STREET_BUILDS
            verify_libraries(apk.namelist(), args.variant in ("basemap", "basemapLive"), live, street,
                             require_region=args.variant in ("release", "streetRelease", "fieldTest"))
            incompatible = [name for name in apk.namelist() if re.fullmatch(r"lib/(arm64-v8a|x86_64)/[\w.-]+\.so", name)
                            and not supports_16k(apk.read(name))]
            if incompatible:
                print("ELF 16 KiB check failed for " + ", ".join(incompatible), file=sys.stderr)
                if args.require_16k:
                    raise ValueError("not ready for 16 KiB devices")
            if (live or street or args.variant == "release") and REGION in apk.namelist() and hashlib.sha256(apk.read(REGION)).hexdigest() != REGION_SHA:
                raise ValueError("unreviewed region file")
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
