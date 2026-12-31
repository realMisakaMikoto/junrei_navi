#!/usr/bin/env python3
"""Synthetic APK controls exercise the role CLI and actual manifest/DEX verifier."""

import copy
import hashlib
import importlib.util
import io
import os
from pathlib import Path
import shutil
import subprocess
import sys
import tempfile
import unittest
import xml.etree.ElementTree as ET
import zipfile
from unittest.mock import patch

sys.dont_write_bytecode = True
DIRECTORY = Path(__file__).resolve().parent
spec = importlib.util.spec_from_file_location("discovery_role_fixtures", DIRECTORY / "test-audit-discovery-build.py")
fixtures = importlib.util.module_from_spec(spec)
spec.loader.exec_module(fixtures)
key_spec = importlib.util.spec_from_file_location("apk_keys", DIRECTORY / "audit-apk-keys.py")
keys = importlib.util.module_from_spec(key_spec)
key_spec.loader.exec_module(keys)
SOURCE_SHA = "a" * 40
REGION = b"TEST_ONLY_APPROVED_REGION"
REGION_SHA = hashlib.sha256(REGION).hexdigest()
REGION_PATH = "assets/approved_regions/territory_regions_v1.json"
BACKEND = "https://api.anitabi.afunnypersonlol0.site"
LOCALHOST = "https://localhost:18443/fixture/"
BASH = shutil.which("bash")


class ApkMarkerTest(unittest.TestCase):
    LIBRARY = "lib/arm64-v8a/libBaiduMapSDK_map_v9_0_0.so"
    HEADERS = (b"fixture\0-----BEGIN PRIVATE KEY-----\0-----BEGIN RSA PRIVATE KEY-----\0"
               b"-----BEGIN ENCRYPTED PRIVATE KEY-----\0")

    def test_only_the_reviewed_file_at_its_exact_path_may_hold_the_headers(self):
        self.assertIn(self.LIBRARY, keys.MAP_BINARIES)
        with self.assertRaises(ValueError):
            keys.check_entry(self.LIBRARY, self.HEADERS)
        with patch.dict(keys.MAP_BINARIES, {self.LIBRARY: hashlib.sha256(self.HEADERS).hexdigest()}):
            keys.check_entry(self.LIBRARY, self.HEADERS)
            for name, data in (("assets/title", self.HEADERS), ("classes.dex", self.HEADERS),
                               (self.LIBRARY.replace("arm64-v8a", "x86"), self.HEADERS),
                               (self.LIBRARY, self.HEADERS + b"changed"), (self.LIBRARY, b"replaced")):
                with self.subTest(name=name), self.assertRaises(ValueError):
                    keys.check_entry(name, data)

    def test_digest_alone_cannot_admit_a_payload_an_extra_marker_or_a_missing_terminator(self):
        for data in (self.HEADERS[:-1], self.HEADERS[:-1] + b"\nTEST_ONLY\0",
                     self.HEADERS * 2, self.HEADERS + b"BEGIN EC PRIVATE KEY"):
            with patch.dict(keys.MAP_BINARIES, {self.LIBRARY: hashlib.sha256(data).hexdigest()}):
                with self.assertRaises(ValueError):
                    keys.check_entry(self.LIBRARY, data)

    def test_no_general_exception_for_libraries_or_key_types(self):
        for kind in (b"", b"RSA ", b"EC ", b"OPENSSH ", b"ENCRYPTED "):
            with self.assertRaises(ValueError):
                keys.check_entry("lib/x86/other.so", b"BEGIN " + kind + b"PRIVATE KEY")

    def test_duplicate_entries_do_not_shadow_an_inspection(self):
        contents = io.BytesIO()
        with zipfile.ZipFile(contents, "w") as archive:
            archive.writestr("assets/data", b"first")
            with self.assertWarns(UserWarning):
                archive.writestr("assets/data", b"second")
        with self.assertRaises(ValueError):
            keys.check_apk(contents)


@unittest.skipUnless(BASH and os.name != "nt", "Run with Linux Python in CI or WSL for the SDK shell inspector")
class ApkRoleAuditTest(unittest.TestCase):
    def setUp(self):
        self.temporary = tempfile.TemporaryDirectory(prefix="anitabi-apk-role-")
        self.addCleanup(self.temporary.cleanup)
        self.root = Path(self.temporary.name)
        binary = self.root / "bin"
        inspector = self.root / "sdk/cmdline-tools/latest/bin/apkanalyzer"
        binary.mkdir()
        inspector.parent.mkdir(parents=True)
        decoder = self.root / "decode-manifest.py"
        decoder.write_text("import sys, zipfile\nassert sys.argv[1:3] == ['manifest', 'print']\n"
            "with zipfile.ZipFile(sys.argv[3]) as apk:\n    sys.stdout.buffer.write(apk.read('AndroidManifest.xml'))\n", encoding="ascii")
        inspector.write_text('#!/usr/bin/env bash\nexec "$TEST_PYTHON" "$TEST_DECODER" "$@"\n', encoding="ascii")
        python = binary / "python3"
        python.write_text('#!/usr/bin/env bash\nexec "$TEST_PYTHON" "$@"\n', encoding="ascii")
        inspector.chmod(0o755)
        python.chmod(0o755)
        self.environment = os.environ.copy()
        self.environment.update(ANDROID_HOME=(self.root / "sdk").as_posix(),
            TEST_PYTHON=Path(sys.executable).as_posix(), TEST_DECODER=decoder.as_posix(),
            PYTHONDONTWRITEBYTECODE="1",
            PATH=binary.as_posix() + os.pathsep + self.environment["PATH"])

    def apk(self, mode="measurement", manifest=None, classes=None, marker=LOCALHOST,
            region=True, extra=None):
        path = self.root / "synthetic.apk"
        document = fixtures.manifest(mode) if manifest is None else manifest
        definitions = fixtures.classes(mode) if classes is None else classes
        with zipfile.ZipFile(path, "w") as archive:
            archive.writestr("AndroidManifest.xml", ET.tostring(document))
            archive.writestr("classes.dex", fixtures.dex_fixture(definitions))
            archive.writestr("assets/endpoint.txt", marker)
            if region:
                archive.writestr(REGION_PATH, REGION)
            for name, value in (extra or {}).items():
                archive.writestr(name, value)
        return path

    def audit(self, path, arguments, code=0):
        result = subprocess.run([BASH, (DIRECTORY / "audit-apk.sh").as_posix(), path.as_posix(), *arguments],
            env=self.environment, capture_output=True, timeout=30)
        self.assertEqual(code, result.returncode, result.stderr.decode("utf-8", errors="replace"))
        return result.stdout.decode("utf-8", errors="replace")

    def measurement(self, path, code=0):
        return self.audit(path, [REGION_SHA, "--discovery-measurement", SOURCE_SHA], code)

    def test_default_one_and_two_argument_ordinary_controls_remain_unchanged(self):
        self.audit(self.apk("ordinary", marker=BACKEND), [])
        self.audit(self.apk("ordinary", marker=BACKEND), [REGION_SHA])
        self.audit(self.apk("ordinary"), [], 1)
        self.audit(self.apk("ordinary"), [REGION_SHA], 1)

    def test_offline_map_origin_only_in_the_app_dex(self):
        origin = b"https://tiles.openfreemap.org"

        def entry(address):
            return b"dex\n" + bytes([len(address)]) + address + b"\0"

        for suffix in (b"", b"/", b"/planet"):
            self.audit(self.apk("ordinary", marker=BACKEND, extra={"classes2.dex": entry(origin + suffix)}), [])
        for other in (b"http://tiles.openfreemap.org", origin + b"/styles/liberty", origin + b".example",
                      b"tiles.openfreemap.org", b"https://api.heigit.org"):
            self.audit(self.apk("ordinary", marker=BACKEND, extra={"classes2.dex": entry(other)}), [], 1)
        self.audit(self.apk("ordinary", marker=BACKEND, extra={"assets/tiles.txt": entry(origin)}), [], 1)

    def test_baidu_location_and_external_intents_are_allowed_but_embedded_amap_is_rejected(self):
        allowed = ("Lcom/baidu/location/LocationClient;", "Lcom/baidu/mapapi/search/route/RoutePlanSearch;",
                   "amapuri://route/plan/?", "com.autonavi.minimap", "AMAP")
        for name in allowed:
            with self.subTest(allowed=name):
                self.audit(self.apk("ordinary", marker=BACKEND, extra={"assets/classes.txt": name}), [])
        forbidden = ("Lcom/amap/api/location/AMapLocationClient;", "Lcom/amap/api/fence/GeoFence;",
            "Lcom/amap/location/support/handler/AmapLooper;", "Lcom/autonavi/aps/amapapi/model/AMapLocationServer;",
            "Lcom/loc/a;", "com.amap.api.location.APSService", "restapi.amap.com", "reqflag=pcmap",
            "api.map.baidu.com/routematrix", "Lcom/amap/api/maps/MapView;", "Lcom/amap/api/mapcore/util/a;", "Lcom/amap/api/navi/AMapNavi;",
            "Lcom/amap/api/services/route/RouteSearch;", "Lcom/amap/api/trace/LBSTraceClient;",
            "Lcom/autonavi/amap/mapcore/MapCore;", "Lcom/autonavi/ae/gmap/GLMapEngine;",
            "Lcom/autonavi/base/amap/mapcore/AeUtil;")
        for name in forbidden:
            with self.subTest(forbidden=name):
                self.audit(self.apk("ordinary", marker=BACKEND, extra={"assets/classes.txt": name}), [], 1)

    def test_measurement_requires_actual_role_proof_and_fixed_localhost_endpoint(self):
        output = self.measurement(self.apk())
        self.assertIn("Discovery APK manifest and DEX audit passed (measurement)", output)
        self.measurement(self.apk(marker=BACKEND), 1)
        self.measurement(self.apk(marker="http://localhost:18443/fixture/"), 1)
        self.measurement(self.apk("ordinary"), 1)

    def test_invalid_mode_arity_and_source_or_region_digest_fail_closed(self):
        path = self.apk()
        for arguments in ([REGION_SHA, "--discovery-measurement"],
                [REGION_SHA, "--unknown", SOURCE_SHA], [REGION_SHA, "--discovery-measurement", "invalid"],
                ["", "--discovery-measurement", SOURCE_SHA], ["invalid", "--discovery-measurement", SOURCE_SHA]):
            with self.subTest(arguments=arguments):
                self.audit(path, arguments, 2)

    def test_disabled_debuggable_unprotected_or_missing_manifest_roles_are_rejected(self):
        mutations = []
        root = fixtures.manifest("measurement")
        root.find("application").set(fixtures.A + "debuggable", "true")
        mutations.append(root)
        root = fixtures.manifest("measurement")
        root.find("application/profileable").set(fixtures.A + "shell", "false")
        mutations.append(root)
        for index in (0, 1):
            root = fixtures.manifest("measurement")
            root.find("application").findall("provider")[index].attrib.pop(fixtures.A + "permission")
            mutations.append(root)
            root = fixtures.manifest("measurement")
            app = root.find("application")
            app.remove(app.findall("provider")[index])
            mutations.append(root)
        for root in mutations:
            self.measurement(self.apk(manifest=copy.deepcopy(root)), 1)

    def test_each_required_class_needs_a_dex_definition_even_when_its_string_exists(self):
        for name in (fixtures.audit.MEASUREMENT, fixtures.audit.MEASUREMENT_PROVIDER, fixtures.audit.DIAGNOSTICS_PROVIDER):
            with self.subTest(name=name):
                self.measurement(self.apk(classes=fixtures.classes("measurement") - {fixtures.descriptor(name)}), 1)

    def test_forbidden_material_and_key_files_stay_forbidden_in_both_roles(self):
        for mode in ("ordinary", "measurement"):
            for extra in ({"assets/forbidden.txt": "BEGIN PRIVATE KEY"}, {"assets/test-only.key": "TEST_ONLY"},
                          {ApkMarkerTest.LIBRARY: ApkMarkerTest.HEADERS},
                          {"lib/x86/other.so": "BEGIN OPENSSH PRIVATE KEY"},
                          {"lib/x86/other.so": "api.map.baidu.com/geoconv"}):
                path = self.apk(mode, marker=BACKEND if mode == "ordinary" else LOCALHOST, extra=extra)
                if mode == "ordinary":
                    self.audit(path, [REGION_SHA], 1)
                else:
                    self.measurement(path, 1)

    def test_exact_protected_region_remains_required_for_measurement(self):
        self.measurement(self.apk(region=False), 1)
        self.audit(self.apk(), ["b" * 64, "--discovery-measurement", SOURCE_SHA], 1)


if __name__ == "__main__":
    unittest.main()
