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


class AuditTests(unittest.TestCase):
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
