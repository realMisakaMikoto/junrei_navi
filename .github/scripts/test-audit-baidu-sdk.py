#!/usr/bin/env python3
"""Regression tests for the signed Android artifact checks. No account or device needed."""
import importlib.util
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
        for name in ("RoutePages", "DiscoveryPages", "PageControls"):
            descriptor = f"Lcn/anitabi/navigator/ui/basemap/{name};"
            self.assertIn(descriptor, audit.MAP_CLASSES)
            for manifest, variant in ((MANIFEST, "release"), (DEBUG, "debug")):
                with self.assertRaises(ValueError):
                    audit.verify(manifest, audit.REQUIRED | {descriptor}, variant)

    def test_lab_rejects_network_location_and_initializers(self):
        for permission in ("INTERNET", "ACCESS_FINE_LOCATION", "ACCESS_COARSE_LOCATION",
                           "ACCESS_BACKGROUND_LOCATION", "REQUEST_INSTALL_PACKAGES"):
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
        audit.verify_libraries(base, False)
        audit.verify_libraries(base + maps, True)
        for files, lab in (([], True), (base + maps, False), (base + maps[:1], True), (base, True)):
            with self.assertRaises(ValueError):
                audit.verify_libraries(files, lab)

    def test_synthetic_lab_must_not_include_the_routing_asset(self):
        base = ["lib/arm64-v8a/libBaiduMapSDK_base_9.so"]
        data = ["assets/approved_regions/territory_regions_v1.json"]
        audit.verify_libraries(base + data, False)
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
