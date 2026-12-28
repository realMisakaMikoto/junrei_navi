#!/usr/bin/env python3
"""Locate one audited APK pair for a pre-booted emulator in this workflow run."""

import json
import os
import subprocess
import time

APK_NAMES = ("anitabi-debug", "anitabi-debug-tests")


def list_items(endpoint, key):
    run = f"repos/{os.environ['GITHUB_REPOSITORY']}/actions/runs/{os.environ['GITHUB_RUN_ID']}"
    for attempt in range(3):
        try:
            data = subprocess.check_output(
                ["gh", "api", "--paginate", "--slurp", f"{run}/{endpoint}?per_page=100"],
                text=True, timeout=30,
            )
            return [item for page in json.loads(data) for item in page[key]]
        except (subprocess.CalledProcessError, subprocess.TimeoutExpired):
            if attempt == 2:
                raise
            time.sleep(3)


def wait_for_build():
    # A partial rerun lists inherited jobs with their original timestamps.
    # Use only this attempt's job list, even if an earlier build succeeded.
    endpoint = f"attempts/{os.environ['GITHUB_RUN_ATTEMPT']}/jobs"
    # The workflow bounds this step to the build's 30-minute timeout.
    while True:
        jobs = [job for job in list_items(endpoint, "jobs") if job["name"] == "build-apks"]
        if len(jobs) > 1:
            raise SystemExit("Ambiguous build-apks job")
        if jobs and jobs[0]["status"] == "completed":
            build = jobs[0]
            if build["conclusion"] != "success":
                raise SystemExit(f"build-apks ended with {build['conclusion']}")
            return build
        time.sleep(10)


def find_pair(build, artifacts):
    # A full rerun can leave several artifacts with each name under the same
    # run ID. The aggregate check also compares these IDs to the upload outputs.
    ids = []
    for name in APK_NAMES:
        matches = [
            a for a in artifacts
            if a["name"] == name and build["started_at"] <= a["created_at"] <= build["completed_at"]
        ]
        if len(matches) > 1 or (matches and matches[0]["expired"]):
            raise SystemExit(f"{name} is ambiguous or expired. Re-run all jobs.")
        if not matches:
            return None
        ids.append(str(matches[0]["id"]))
    return ",".join(ids)


def wait_for_apks():
    build = wait_for_build()
    for attempt in range(3):
        if attempt:
            time.sleep(5)  # Allow for artifact listing delay after the upload.
        pair = find_pair(build, list_items("artifacts", "artifacts"))
        if pair:
            return pair
    raise SystemExit("Missing matching APKs. Re-run all jobs to build a fresh pair.")


if __name__ == "__main__":
    print(wait_for_apks())
