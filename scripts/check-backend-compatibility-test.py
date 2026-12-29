#!/usr/bin/env python3
"""Offline regressions for the internal APK backend compatibility check."""

from email.message import Message
import importlib.util
import io
import json
from pathlib import Path
import unittest
from unittest.mock import patch
import urllib.error

spec = importlib.util.spec_from_file_location(
    "compatibility", Path(__file__).with_name("check-backend-compatibility.py")
)
compat = importlib.util.module_from_spec(spec)
spec.loader.exec_module(compat)

PROVIDERS = ("google", "amap", "transitous")
POLICY = {
    "apiVersion": "3", "regionDataVersion": "test-regions-1", "minimumAppVersion": "0.2.5",
    "providers": dict.fromkeys(PROVIDERS, "enabled"),
    "clientSources": {"baiduRoutes": True, "baiduPlaces": False, "chelaile": True},
}
HEALTH = dict.fromkeys(("database", "regionData", *PROVIDERS), "ok")


class Response(io.BytesIO):
    def __init__(self, payload, content_type="application/json"):
        super().__init__(json.dumps(payload).encode())
        self.status = 200
        self.headers = Message()
        self.headers["Content-Type"] = content_type


class CompatibilityTest(unittest.TestCase):
    def test_ready_backend_uses_only_unauthenticated_bootstrap_endpoints(self):
        with patch.object(compat.urllib.request, "build_opener") as factory:
            factory.return_value.open.side_effect = [Response(POLICY), Response(HEALTH)]
            compat.check_backend("https://test.invalid/internal", "test-regions-1", "0.2.5")
            requests = [call.args[0] for call in factory.return_value.open.call_args_list]
        self.assertEqual([r.full_url for r in requests], [
            "https://test.invalid/internal/v3/policy", "https://test.invalid/internal/v3/health",
        ])
        self.assertTrue(all(r.get_method() == "GET" and not r.has_header("Authorization") for r in requests))

    def test_missing_v3_blocks_before_route_calls_without_leaking_body(self):
        with patch.object(compat.urllib.request, "build_opener") as factory:
            factory.return_value.open.side_effect = urllib.error.HTTPError(
                "https://test.invalid/private", 404, "sensitive-response", {}, None,
            )
            with self.assertRaises(compat.CompatibilityError) as raised:
                compat.check_backend("https://test.invalid", "test-regions-1", "0.2.5")
            self.assertEqual(factory.return_value.open.call_count, 1)
        self.assertIn("v3 endpoint is missing", str(raised.exception))
        self.assertNotIn("sensitive-response", str(raised.exception))
        self.assertNotIn("test.invalid", str(raised.exception))

    def test_incompatible_or_disabled_policy_is_rejected(self):
        mutations = [
            {"apiVersion": "2"}, {"regionDataVersion": "other"},
            {"minimumAppVersion": "0.2.6"}, {"minimumAppVersion": "0.2.5-rc.1"},
            *({"providers": POLICY["providers"] | {provider: "disabled"}} for provider in PROVIDERS),
        ]
        for mutation in mutations:
            with self.subTest(mutation=mutation), self.assertRaises(compat.CompatibilityError):
                compat.validate_policy(POLICY | mutation, "test-regions-1", "0.2.5")

    def test_legacy_switches_must_remain_explicit_in_both_phases(self):
        for phase in ("enabled", "disabled"):
            flags = POLICY["clientSources"] | {"baiduRoutes": phase == "enabled"}
            policy = POLICY | {"providers": POLICY["providers"] | {"amap": phase}, "clientSources": flags}
            self.assertEqual("ok" if phase == "enabled" else "retired",
                             compat.validate_policy(policy, "test-regions-1", "0.2.5"))
            with self.assertRaises(compat.CompatibilityError):
                compat.validate_policy({k: v for k, v in policy.items() if k != "clientSources"}, "test-regions-1", "0.2.5")
            for key in flags:
                for bad in ({k: v for k, v in flags.items() if k != key}, flags | {key: 0}, flags | {key: "false"}):
                    with self.subTest(phase=phase, key=key, bad=bad), self.assertRaises(compat.CompatibilityError):
                        compat.validate_policy(policy | {"clientSources": bad}, "test-regions-1", "0.2.5")

    def test_unhealthy_backend_is_rejected_even_with_enabled_policy(self):
        for key in HEALTH:
            with self.subTest(key=key), patch.object(compat.urllib.request, "build_opener") as factory:
                factory.return_value.open.side_effect = [Response(POLICY), Response(HEALTH | {key: "unavailable"})]
                with self.assertRaises(compat.CompatibilityError):
                    compat.check_backend("https://test.invalid", "test-regions-1", "0.2.5")

    def test_retirement_requires_both_explicit_health_and_a_complete_policy(self):
        policy = POLICY | {"providers": POLICY["providers"] | {"amap": "disabled"},
                           "clientSources": {"baiduRoutes": False, "baiduPlaces": True, "chelaile": True}}
        health = HEALTH | {"amap": "retired"}

        def check(p, h):
            with patch.object(compat.urllib.request, "build_opener") as factory:
                factory.return_value.open.side_effect = [Response(p), Response(h)]
                compat.check_backend("https://test.invalid", "test-regions-1", "0.2.5")

        check(policy, health)
        for bad_policy in [
            POLICY, policy | {"providers": {"google": "enabled", "transitous": "enabled"}},
            policy | {"clientSources": {"baiduRoutes": True}},
            policy | {"clientSources": {}},
        ]:
            with self.assertRaises(compat.CompatibilityError):
                check(bad_policy, health)
        for key in HEALTH:
            with self.assertRaises(compat.CompatibilityError):
                check(policy, health | {key: "unavailable"})
        with self.assertRaises(compat.CompatibilityError):
            check(policy, HEALTH)

    def test_redirects_insecure_urls_html_and_oversize_metadata_are_rejected(self):
        with self.assertRaises(compat.CompatibilityError):
            compat.NoRedirect().redirect_request(None, None, 302, "", {}, "https://elsewhere.invalid")
        for url in ("http://test.invalid", "https://user:secret@test.invalid", "https://test.invalid/../v2", "https://test.invalid?token=secret"):
            with self.subTest(url=url), self.assertRaises(compat.CompatibilityError):
                compat.validated_base_url(url)
        for response in (Response(POLICY, "text/html"), Response({"padding": "x" * 16384})):
            with patch.object(compat.urllib.request, "build_opener") as factory:
                factory.return_value.open.return_value = response
                with self.assertRaises(compat.CompatibilityError):
                    compat.check_backend("https://test.invalid", "test-regions-1", "0.2.5")


if __name__ == "__main__":
    unittest.main()
