"""Run with python -m unittest discover -s site/deploy (Python 3.11+)."""
import hashlib
import importlib.util
import json
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch

spec = importlib.util.spec_from_file_location("mirror", Path(__file__).with_name("sync-release.py"))
mirror = importlib.util.module_from_spec(spec)
spec.loader.exec_module(mirror)


class MirrorTest(unittest.TestCase):
    def test_bad_or_older_release_cannot_replace_a_verified_manifest(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            work = root / "stage"
            work.mkdir()
            apk = b"x" * 1024**2
            tag = "v1.2.3"
            payload = apk
            prerelease = False

            digest = hashlib.sha256(apk).hexdigest()
            downloads = []

            def fetch(url, target, limit):
                if url.endswith(".apk"):
                    downloads.append(url)
                    target.write_bytes(payload)
                    return
                name = f"anitabi-{tag}.apk"
                asset = dict(name=name, size=len(apk), state="uploaded",
                             digest="sha256:" + digest,
                             browser_download_url=f"https://github.com/{mirror.REPO}/releases/download/{tag}/{name}")
                target.write_text(json.dumps(dict(tag_name=tag, draft=False, prerelease=prerelease, assets=[asset])))

            with patch.object(mirror, "PUBLIC", root), patch.object(mirror, "fetch", fetch):
                mirror.sync(work)
                current = root / "latest.json"
                expected = current.read_bytes()
                published = root / f"anitabi-{tag}.apk"
                # The timer must not repeatedly transfer an identical release.
                mirror.sync(work)
                self.assertEqual(1, len(downloads))
                self.assertEqual(f"{digest}  {published.name}\n", published.with_name(published.name + ".sha256").read_text())
                # Refuse a changed artifact under an already published version, even with a matching new digest.
                payload = b"y" * len(apk)
                digest = hashlib.sha256(payload).hexdigest()
                with self.assertRaises(ValueError):
                    mirror.sync(work)
                self.assertEqual(1, len(downloads))
                self.assertEqual(apk, published.read_bytes())
                self.assertEqual(expected, current.read_bytes())
                digest = hashlib.sha256(apk).hexdigest()
                for tag, prerelease in [("v1.2.4", False), ("v1.2.5", True), ("v1.2.2", False)]:
                    payload = b"y" * len(apk)
                    with self.assertRaises(ValueError):
                        mirror.sync(work)
                    self.assertEqual(expected, current.read_bytes())
                    self.assertFalse((root / f"anitabi-{tag}.apk").exists())
                tag, payload = "v1.2.4", apk
                mirror.sync(work)
                self.assertEqual(tag, json.loads(current.read_bytes())["tag_name"])
