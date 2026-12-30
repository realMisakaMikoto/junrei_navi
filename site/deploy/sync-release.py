"""Pull only the verified public stable APK. Publish metadata last."""
import hashlib
import json
import os
from pathlib import Path
import re
import subprocess
import tempfile

REPO = "realMisakaMikoto/junrei_navi"
ROOT = Path("/srv/junrei")
PUBLIC = ROOT / "updates"


def fetch(url, target, limit):
    subprocess.run([
        "curl", "--fail", "--silent", "--show-error", "--location", "--proto", "=https",
        "--connect-timeout", "10", "--max-time", "240", "--max-filesize", str(limit),
        "--output", str(target), url,
    ], check=True)


def digest(path):
    with path.open("rb") as stream:
        return hashlib.file_digest(stream, "sha256").hexdigest()


def sync(work):
    metadata = work / "latest.json"
    fetch(f"https://api.github.com/repos/{REPO}/releases/latest", metadata, 1024**2)
    release = json.loads(metadata.read_bytes())
    tag = release["tag_name"]
    if release["draft"] or release["prerelease"] or not re.fullmatch(r"v\d{1,4}\.\d{1,4}\.\d{1,4}", tag):
        raise ValueError("Expected stable release")
    name = f"anitabi-{tag}.apk"
    asset, = [a for a in release["assets"] if a["name"] == name]
    url = f"https://github.com/{REPO}/releases/download/{tag}/{name}"
    if asset["browser_download_url"] != url or asset["state"] != "uploaded":
        raise ValueError("Unexpected asset")
    if not 1024**2 <= asset["size"] <= 200 * 1024**2 or not re.fullmatch(r"sha256:[a-f0-9]{64}", asset["digest"]):
        raise ValueError("Invalid artifact metadata")
    expected = asset["digest"][7:]
    current = PUBLIC / "latest.json"
    if current.exists():
        old = json.loads(current.read_bytes())
        if tuple(map(int, old["tag_name"][1:].split("."))) > tuple(map(int, tag[1:].split("."))):
            raise ValueError("Refusing rollback")
        if old["tag_name"] == tag and old["assets"][0]["digest"] != asset["digest"]:
            raise ValueError("Digest changed for an existing release")
    apk = PUBLIC / name
    if not apk.exists() or apk.stat().st_size != asset["size"] or digest(apk) != expected:
        tmp = work / name
        fetch(url, tmp, asset["size"])
        if tmp.stat().st_size != asset["size"] or digest(tmp) != expected:
            raise ValueError("APK verification failed")
        tmp.replace(apk)
    checksum = work / (name + ".sha256")
    checksum.write_text(f"{expected}  {name}\n")
    checksum.replace(PUBLIC / checksum.name)
    manifest = {"tag_name": tag, "assets": [{k: asset[k] for k in
                ("name", "size", "digest", "state", "browser_download_url")}]}
    metadata.write_text(json.dumps(manifest))
    if not current.exists() or current.read_bytes() != metadata.read_bytes():
        metadata.replace(current)


if __name__ == "__main__":
    os.umask(0o022)
    PUBLIC.mkdir(exist_ok=True)
    with tempfile.TemporaryDirectory(dir=PUBLIC / ".staging") as tmp:
        sync(Path(tmp))
