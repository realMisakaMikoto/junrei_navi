#!/usr/bin/env python3
"""Check the emulator matrix and APK handoff without a runner or a GitHub token."""

import subprocess
import unittest
from unittest.mock import patch

import emulator_suites
import wait_for_apks


class EmulatorSuitesTest(unittest.TestCase):
    def test_every_selector_runs_once_per_device(self):
        rows = emulator_suites.matrix()["include"]
        expected = [selector for _, _, selector in emulator_suites.TESTS]
        self.assertEqual(len(expected), len(set(expected)))
        for device, suites in [
            ("android-8-api-26", ["ui", "navigation"]),
            ("android-17-api-37", ["ui", "flows", "navigation"]),
        ]:
            groups = [row for row in rows if row["device"] == device]
            self.assertCountEqual(suites, [group["suite"] for group in groups])
            self.assertCountEqual(expected, [s for group in groups for s in group["classes"].split(",")])
            # The next navigation step pulls files produced by this test.
            navigation = next(group for group in groups if group["suite"] == "navigation")
            self.assertIn(
                "cn.anitabi.navigator.data.repository.PlannerDraftCompletionInstrumentedTest",
                navigation["classes"].split(","),
            )


@patch.dict("os.environ", GITHUB_REPOSITORY="owner/repo", GITHUB_RUN_ID="123")
@patch("wait_for_apks.time.sleep")
class RunApiTest(unittest.TestCase):
    def test_reader_recovers_from_a_timeout_and_keeps_all_pages(self, sleep):
        responses = [subprocess.TimeoutExpired("gh", 30), '[{"jobs":[1]}, {"jobs":[2]}]']
        with patch("subprocess.check_output", side_effect=responses) as request:
            self.assertEqual([1, 2], wait_for_apks.list_items("attempts/2/jobs", "jobs"))
            self.assertEqual("repos/owner/repo/actions/runs/123/attempts/2/jobs?per_page=100",
                             request.call_args.args[0][-1])
        sleep.assert_called_once()

    def test_persistent_timeout_stops_polling(self, sleep):
        with patch("subprocess.check_output", side_effect=subprocess.TimeoutExpired("gh", 30)):
            with self.assertRaises(subprocess.TimeoutExpired):
                wait_for_apks.list_items("artifacts", "artifacts")
        self.assertEqual(2, sleep.call_count)


def artifact(name, number, timestamp, expired=False):
    return {"name": name, "id": number, "created_at": timestamp, "expired": expired}


class ApkHandoffTest(unittest.TestCase):
    build = dict(name="build-apks", status="completed", conclusion="success",
                 started_at="12:00", completed_at="12:05")
    app = artifact("anitabi-debug", 101, "12:03")
    tests = artifact("anitabi-debug-tests", 102, "12:04")

    def setUp(self):
        self.enterContext(patch.dict("os.environ", GITHUB_RUN_ATTEMPT="2"))
        self.enterContext(patch("wait_for_apks.time.sleep"))
        self.api = self.enterContext(patch("wait_for_apks.list_items"))

    def test_full_rerun_waits_for_new_build_and_both_uploads(self):
        old = [artifact("anitabi-debug", 1, "11:58"), artifact("anitabi-debug-tests", 2, "11:59")]
        self.api.side_effect = [
            [], [dict(self.build, status="in_progress")], [self.build],
            old + [self.app], old + [self.tests, self.app],
        ]
        self.assertEqual("101,102", wait_for_apks.wait_for_apks())
        self.assertEqual(("attempts/2/jobs", "jobs"), self.api.call_args_list[0].args)

    def test_partial_rerun_uses_inherited_successful_build(self):
        self.api.side_effect = [[self.build], [self.tests, self.app]]
        self.assertEqual("101,102", wait_for_apks.wait_for_apks())

    def test_failed_build_never_requests_artifacts(self):
        for conclusion in ("failure", "cancelled", "skipped", "timed_out"):
            with self.subTest(conclusion=conclusion):
                self.api.reset_mock()
                self.api.return_value = [dict(self.build, conclusion=conclusion)]
                with self.assertRaisesRegex(SystemExit, conclusion):
                    wait_for_apks.wait_for_apks()
                self.api.assert_called_once_with("attempts/2/jobs", "jobs")

    def test_missing_expired_or_duplicate_artifacts_fail_closed(self):
        for artifacts in ([self.app], [self.app, dict(self.tests, expired=True)],
                          [self.app, self.tests, dict(self.tests, id=103)]):
            with self.subTest(artifacts=artifacts):
                self.api.side_effect = [[self.build], artifacts, artifacts, artifacts]
                with self.assertRaisesRegex(SystemExit, "Re-run all jobs"):
                    wait_for_apks.wait_for_apks()


if __name__ == "__main__":
    unittest.main()
