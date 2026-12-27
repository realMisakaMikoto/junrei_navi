#!/usr/bin/env python3
"""Checks which parts of the project a change gets tested."""

import subprocess
import unittest
from pathlib import Path

FOLDER = Path(__file__).resolve().parent
EVERYTHING = {"app", "backend", "site"}


def areas(*files: str) -> set[str]:
    answer = subprocess.run(
        ["bash", "changed-areas.sh"], cwd=FOLDER, input="".join(f"{name}\n" for name in files).encode(),
        check=True, capture_output=True,
    ).stdout.decode()
    return {line.split("=")[0] for line in answer.splitlines() if line.endswith("=true")}


class ChangedAreasTest(unittest.TestCase):
    def test_documents_need_no_tests(self) -> None:
        self.assertEqual(set(), areas("README.md", "docs/BUILD.md", "docs/a b.png", "backend/README.md", "site/README.md", "LICENSE"))

    def test_each_part_is_tested_by_itself(self) -> None:
        self.assertEqual({"backend"}, areas("backend/src/index.ts", "README.md"))
        self.assertEqual({"site"}, areas("site/content.json"))
        for name in ("app/build.gradle.kts", "build.gradle.kts", "gradle/libs.versions.toml", "scripts/measure-discovery.py"):
            self.assertEqual({"app"}, areas(name), name)
        self.assertEqual({"app", "backend"}, areas("app/src/main/a.kt", "backend/src/a.ts"))

    def test_what_is_packed_into_the_app_or_shared_is_tested(self) -> None:
        self.assertEqual({"app"}, areas("app/src/main/assets/notice.md"))
        self.assertEqual({"app", "backend"}, areas("app/src/test/resources/region/nearshore_TEST_ONLY.json"))

    def test_the_checks_themselves_and_unknown_files_get_everything_tested(self) -> None:
        for name in (".github/workflows/android-ci.yml", ".github/scripts/changed-areas.sh", ".gitattributes", "new/thing.txt"):
            self.assertEqual(EVERYTHING, areas(name), name)


if __name__ == "__main__":
    unittest.main()
