#!/usr/bin/env python3
"""Regression tests for the signed Android artifact checks. No account or device needed."""
import importlib.util
import struct
from pathlib import Path
import sys
import unittest

sys.dont_write_bytecode = True
spec = importlib.util.spec_from_file_location("baidu_audit", Path(__file__).with_name("audit-baidu-sdk.py"))
audit = importlib.util.module_from_spec(spec)
spec.loader.exec_module(audit)

KEY = '<meta-data android:name="com.baidu.lbsapi.API_KEY" android:value="' + 'x' * 32 + '"/>'
SERVICE = '<service android:name="com.baidu.location.f" android:exported="false"/>'
MANIFEST = (
    '<manifest xmlns:android="http://schemas.android.com/apk/res/android" package="cn.anitabi.navigator">'
    '<application>' + KEY + SERVICE + '</application></manifest>'
)
DEBUG = MANIFEST.replace("<application>", '<application android:debuggable="true">').replace("x" * 32, "")
LAB = DEBUG.replace("cn.anitabi.navigator", "cn.anitabi.navigator.baidutest")


class AuditTests(unittest.TestCase):
    def test_installed_streets_require_the_right_role_and_real_hosts(self):
        network = ('<uses-permission android:name="android.permission.INTERNET"/>'
                   '<uses-permission android:name="android.permission.ACCESS_NETWORK_STATE"/>')
        classes = audit.REQUIRED | audit.APP_MAPS
        for source, role, other in ((MANIFEST, "streetRelease", "streetDebug"), (DEBUG, "streetDebug", "streetRelease")):
            xml = source.replace("</manifest>", network + "</manifest>")
            audit.verify(xml, classes, role)
            for wrong in (other, "debug", "release", "basemapLive", "basemap"):
                with self.assertRaises(ValueError):
                    audit.verify(xml, classes, wrong)
            for missing in audit.APP_MAPS:
                with self.assertRaises(ValueError):
                    audit.verify(xml, classes - {missing}, role)
            for extra in audit.NAV_CLASSES | {audit.LAB_ACTIVITY, "Lcn/anitabi/navigator/ui/basemap/StudyMap;",
                                              "Lcom/baidu/navisdk/foo/Route;"}:
                with self.assertRaises(ValueError):
                    audit.verify(xml, classes | {extra}, role)
            for extra in ('<provider android:name="com.baidu.Startup"/>', '<activity android:name=".ui.basemap.BasemapActivity"/>'):
                with self.assertRaises(ValueError):
                    audit.verify(xml.replace(SERVICE, SERVICE + extra), classes, role)
            with self.assertRaises(ValueError):
                audit.verify(source, classes, role)

    def test_field_package_keeps_the_real_app_and_must_never_pass_as_a_release_or_map_lab(self):
        main = '<activity android:name="cn.anitabi.navigator.MainActivity"/>'
        nav = '<service android:name="cn.anitabi.navigator.navigation.NavigationService"/>'
        network = "".join(f'<uses-permission android:name="android.permission.{name}"/>' for name in
                          ("INTERNET", "ACCESS_NETWORK_STATE", "ACCESS_FINE_LOCATION", "ACCESS_COARSE_LOCATION"))
        xml = MANIFEST.replace("cn.anitabi.navigator", "cn.anitabi.navigator.baidutest")
        xml = xml.replace("<application>", network + "<application>" + main + nav)
        classes = audit.REQUIRED | audit.APP_MAPS
        audit.verify(xml, classes, "fieldTest")
        for wrong in set(audit.VARIANTS) - {"fieldTest"}:
            with self.assertRaises(ValueError):
                audit.verify(xml, classes, wrong)
        provider = '<provider android:name="com.google.firebase.provider.FirebaseInitProvider"/>'
        for broken in (xml.replace(".baidutest", ""), xml.replace(main, ""), xml.replace(nav, ""),
                       xml.replace("ACCESS_FINE_LOCATION", "ACCESS_BACKGROUND_LOCATION"),
                       xml.replace(nav, nav + provider), xml.replace(KEY, "")):
            with self.assertRaises(ValueError):
                audit.verify(broken, classes, "fieldTest")

    def test_installed_streets_need_native_sdk_and_one_reviewed_region_in_release(self):
        base = ["lib/arm64-v8a/libBaiduMapSDK_base_v9.so"]
        maps = base + ["lib/arm64-v8a/libBaiduMapSDK_map_v9.so"]
        audit.verify_libraries(maps + [audit.REGION], False, street=True, require_region=True)
        audit.verify_libraries(maps, False, street=True)
        for files in (maps, base + [audit.REGION], maps + [audit.REGION, audit.REGION],
                      maps + [audit.REGION, "lib/arm64-v8a/libapp_BaiduNaviApplib.so"]):
            with self.assertRaises(ValueError):
                audit.verify_libraries(files, False, street=True, require_region=True)

    def test_live_test_is_isolated_from_both_other_apk_roles(self):
        internet = '<uses-permission android:name="android.permission.INTERNET"/>'
        network = '<uses-permission android:name="android.permission.ACCESS_NETWORK_STATE"/>'
        xml = LAB.replace(SERVICE, "").replace("</manifest>", internet + network + "</manifest>")
        classes = audit.REQUIRED | audit.MAP_CLASSES | {audit.LIVE_GATE}
        audit.verify(xml, classes, "basemapLive")
        for alternate in (xml.replace(internet, ""), xml.replace(network, ""),
                          xml.replace("</application>", SERVICE + "</application>"),
                          xml.replace("</application>", '<service android:name="cn.anitabi.navigator.navigation.NavigationService"/></application>'),
                          xml.replace("</application>", '<receiver android:name="cn.anitabi.navigator.navigation.NavigationRestoreReceiver"/></application>'),
                          xml.replace(".baidutest", ""), xml.replace("true", "false")):
            with self.assertRaises(ValueError):
                audit.verify(alternate, classes, "basemapLive")
        for role in ("basemap", "debug", "release"):
            with self.assertRaises(ValueError):
                audit.verify(xml, classes, role)
        with self.assertRaises(ValueError):
            audit.verify(xml, classes - {audit.LIVE_GATE}, "basemapLive")
        for item in audit.NAV_CLASSES:
            with self.assertRaises(ValueError):
                audit.verify(xml, classes | {item}, "basemapLive")
            with self.assertRaises(ValueError):
                audit.verify(DEBUG, audit.REQUIRED | {item}, "debug")
        for permission in ("ACCESS_FINE_LOCATION", "ACCESS_COARSE_LOCATION", "ACCESS_BACKGROUND_LOCATION",
                           "SYSTEM_ALERT_WINDOW", "CAMERA", "POST_NOTIFICATIONS", "FOREGROUND_SERVICE",
                           "REQUEST_INSTALL_PACKAGES", "FOREGROUND_SERVICE_LOCATION", "CHANGE_WIFI_STATE"):
            extra = f'<uses-permission-sdk-23 android:name="android.permission.{permission}"/>'
            with self.assertRaises(ValueError):
                audit.verify(xml.replace("</manifest>", extra + "</manifest>"), classes, "basemapLive")

    def test_offline_lab_has_its_own_role_no_implicit_release_bypass(self):
        lab = audit.REQUIRED | audit.MAP_CLASSES
        audit.verify(DEBUG, audit.REQUIRED, "debug")
        audit.verify(LAB, lab, "basemap")
        for xml, classes, role in ((DEBUG, audit.REQUIRED, "release"), (MANIFEST, lab, "release"),
                                   (LAB, lab, "debug"), (DEBUG, lab, "basemap"),
                                   (LAB.replace("true", "false"), lab, "basemap"),
                                   (LAB.replace(KEY.replace("x" * 32, ""), ""), lab, "basemap")):
            with self.assertRaises(ValueError):
                audit.verify(xml, classes, role)
        for entry in audit.MAP_CLASSES:
            with self.assertRaises(ValueError):
                audit.verify(LAB, lab - {entry}, "basemap")
            with self.assertRaises(ValueError):
                audit.verify(DEBUG, audit.REQUIRED | {entry}, "debug")

    def test_page_hosts_and_switches_never_ship_in_ordinary_apks(self):
        for name in ("RoutePages", "DiscoveryPages", "PageControls", "AppMapsKt", "BaiduStreetSurface", "DeviceTrial"):
            descriptor = f"Lcn/anitabi/navigator/ui/basemap/{name};"
            for manifest, variant in ((MANIFEST, "release"), (DEBUG, "debug")):
                with self.assertRaises(ValueError):
                    audit.verify(manifest, audit.REQUIRED | {descriptor}, variant)

    def test_lab_rejects_network_location_and_initializers(self):
        for permission in ("INTERNET", "ACCESS_FINE_LOCATION", "ACCESS_COARSE_LOCATION",
                           "ACCESS_BACKGROUND_LOCATION", "REQUEST_INSTALL_PACKAGES",
                           "SYSTEM_ALERT_WINDOW", "MANAGE_OVERLAY_PERMISSION", "CHANGE_WIFI_STATE", "RECEIVE_BOOT_COMPLETED"):
            for tag in ("uses-permission", "uses-permission-sdk-23"):
                extra = f'<{tag} android:name="android.permission.{permission}"/>'
                with self.assertRaises(ValueError):
                    audit.verify(LAB.replace("</manifest>", extra + "</manifest>"), audit.REQUIRED | audit.MAP_CLASSES, "basemap")
        for provider in ("com.google.firebase.provider.FirebaseInitProvider", "com.baidu.Startup"):
            with self.assertRaises(ValueError):
                audit.verify(LAB.replace(SERVICE, SERVICE + f'<provider android:name="{provider}"/>'),
                             audit.REQUIRED | audit.MAP_CLASSES, "basemap")

    def test_map_library_limited_to_lab_and_covers_every_base_abi(self):
        base = [f"lib/{abi}/libBaiduMapSDK_base_v9_0_0.so" for abi in ("arm64-v8a", "x86_64")]
        maps = [name.replace("_base_", "_map_") for name in base]
        installed = base + [f"lib/{abi}/{lib}" for abi in ("arm64-v8a", "x86_64")
                            for lib in ("libmaplibre.so", "liblocSDK8b.so")]
        audit.verify_libraries(installed, False)
        for missing in installed:
            with self.assertRaises(ValueError):
                audit.verify_libraries([name for name in installed if name != missing], False)
        with self.assertRaises(ValueError):
            audit.verify_libraries(installed, False, require_region=True)
        audit.verify_libraries(installed + [audit.REGION], False, require_region=True)
        audit.verify_libraries(base + maps, True)
        for files, lab in (([], True), (installed + maps, False), (base + maps[:1], True), (base, True)):
            with self.assertRaises(ValueError):
                audit.verify_libraries(files, lab)

    def test_live_map_rejects_every_native_navigation_library(self):
        base = ["lib/arm64-v8a/libBaiduMapSDK_base_v9.so"]
        maps = base + ["lib/arm64-v8a/libBaiduMapSDK_map_v9.so"]
        audit.verify_libraries(maps + [audit.REGION], True, True)
        for lib in ("BaiduMapSDK_map_for_bikenavi_v9", "BaiduMapSDK_map_for_navi_v9", "app_BaiduNaviApplib"):
            with self.assertRaises(ValueError):
                audit.verify_libraries(maps + [f"lib/arm64-v8a/lib{lib}.so"], True, True)

    def test_elf_alignment_is_not_zip_alignment(self):
        elf = bytearray(176)
        elf[:6] = b"\x7fELF\x02\x01"
        struct.pack_into("<Q", elf, 32, 64)
        struct.pack_into("<HH", elf, 54, 56, 2)
        for offset in (64, 120):
            struct.pack_into("<I", elf, offset, 1)
            struct.pack_into("<Q", elf, offset + 48, 16384)
        self.assertTrue(audit.supports_16k(elf))
        struct.pack_into("<Q", elf, 168, 4096)
        self.assertFalse(audit.supports_16k(elf))
        self.assertFalse(audit.supports_16k(elf[:64]))

    def test_synthetic_lab_must_not_include_the_routing_asset(self):
        base = ["lib/arm64-v8a/libBaiduMapSDK_base_9.so"]
        data = ["assets/approved_regions/territory_regions_v1.json"]
        audit.verify_libraries(base + data + ["lib/arm64-v8a/libmaplibre.so", "lib/arm64-v8a/liblocSDK8b.so"], False)
        with self.assertRaises(ValueError):
            audit.verify_libraries(base + ["lib/arm64-v8a/libBaiduMapSDK_map_9.so"] + data, True)

    def test_matching_package_required_sdk_and_nonexported_service(self):
        audit.verify(MANIFEST, audit.REQUIRED)

    def test_missing_ambiguous_or_mistyped_keys_never_printed(self):
        for entry in ("", KEY + KEY, KEY.replace('x' * 32, 'x' * 15)):
            with self.assertRaises(ValueError) as caught:
                audit.verify(MANIFEST.replace(KEY, entry), audit.REQUIRED)
            self.assertNotIn("xxxx", str(caught.exception))

    def test_wrong_app_or_location_service(self):
        for entry in (MANIFEST.replace("cn.anitabi.navigator", "test"),
                      MANIFEST.replace(SERVICE, ""),
                      MANIFEST.replace("false", "true"),
                      MANIFEST.replace("exported", "enabled"),
                      MANIFEST.replace(SERVICE, SERVICE + '<service android:name="com.amap.api.location.Service"/>')):
            with self.assertRaises(ValueError):
                audit.verify(entry, audit.REQUIRED)

    def test_rejects_old_or_missing_classes(self):
        for item in audit.REQUIRED:
            with self.assertRaises(ValueError):
                audit.verify(MANIFEST, audit.REQUIRED - {item})
        for prefix in audit.FORBIDDEN:
            with self.assertRaises(ValueError):
                audit.verify(MANIFEST, audit.REQUIRED | {prefix + "Client;"})


if __name__ == "__main__":
    unittest.main()
