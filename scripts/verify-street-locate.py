"""Release smoke test on a disposable, pre-authorized AVD. No install, grants or screenshots."""

import argparse
import hashlib
from pathlib import Path
import re
import subprocess
import time
from xml.etree import ElementTree

PACKAGE = "cn.anitabi.navigator"
FIELD = PACKAGE + ".baidutest"
# Authored Shanghai fixture. The caller supplies mock providers on the disposable AVD.
POINTS = ("31.23500,121.48300", "31.23521,121.48308", "31.23489,121.48322")


def require(value, message):
    if not value:
        raise RuntimeError(message)


def run(adb, serial, *args):
    result = subprocess.run([adb, "-s", serial, *map(str, args)], capture_output=True, timeout=20)
    require(result.returncode == 0, "ADB operation failed. Check the dedicated AVD.")
    return result.stdout.decode("utf-8", errors="replace").strip()


def check_device(call, serial, avd, apk, package=PACKAGE, *, need_location=True):
    require(re.fullmatch(r"emulator-[0-9]+", serial), "Emulator only")
    require(re.fullmatch(r"junrei-weak-position-[a-z0-9-]+-37", avd), "Use a dedicated weak-position AVD")
    require(call("emu", "avd", "name").splitlines()[:1] == [avd], "Wrong AVD")
    require(call("shell", "getprop", "ro.kernel.qemu") == "1", "Not a virtual device")
    require(call("shell", "getprop", "ro.build.version.sdk") == "37", "API 37 required")
    installed = call("shell", "pm", "path", package)
    require(re.fullmatch(r"package:/data/app/[a-zA-Z0-9.=_/~-]+/base.apk", installed), "Check package")
    digest = hashlib.sha256()
    with apk.open("rb") as stream:
        for part in iter(lambda: stream.read(1024 * 1024), b""):
            digest.update(part)
    actual = call("shell", "sha256sum", installed.removeprefix("package:"))
    require(actual.split()[:1] == [digest.hexdigest()], "Installed APK differs from release candidate")
    if need_location:
        permissions = call("shell", "dumpsys", "package", package)
        require("android.permission.ACCESS_FINE_LOCATION: granted=true" in permissions, "Confirm location on the AVD")
    return digest.hexdigest()


def street_nodes(xml, package=PACKAGE):
    start, end = xml.find("<?xml"), xml.find("</hierarchy>")
    require(0 <= start < end, "No foreground UI")
    root = ElementTree.fromstring(xml[start:end + len("</hierarchy>")])
    nodes = [node for node in root.iter("node") if node.get("package") == package]
    words = [node.get("text") or node.get("content-desc", "") for node in nodes]
    require(any(s.startswith("百度地图 ·") for s in words), "Baidu attribution absent")
    require(not any(s in ("重试街道图", "重试地图切换", "重新载入地图", "Mapbox") for s in words), "Fallback visible")
    return list(zip(nodes, words))


def locate_button(xml, package=PACKAGE):
    nodes = street_nodes(xml, package)
    buttons = [node for node, word in nodes if word == "定位" and node.get("enabled") == "true"]
    require(len(buttons) == 1, "Open discovery with the Locate button visible")
    bounds = re.fullmatch(r"\[(\d+),(\d+)\]\[(\d+),(\d+)\]", buttons[0].get("bounds", ""))
    require(bounds, "Missing button bounds")
    x, y, right, bottom = map(int, bounds.groups())
    return (x + right) // 2, (y + bottom) // 2


def street_view(dump, package=PACKAGE):
    require(re.search(r"(?m)^\s*ACTIVITY " + re.escape(package) + "/", dump), "Discovery is not foreground")
    matches = re.findall(r"(?m)^\s*com\.baidu\.mapapi\.map\.TextureMapView\{([a-f0-9]+) V\.E", dump)
    require(len(matches) == 1, "The street view lost input or disappeared")
    return matches[0]


def activity(dump, package):
    active = re.findall(r"(?m)^\s*ACTIVITY " + re.escape(package) +
                        r"/\S+ ([0-9a-f]+) pid=(\d+)\b", dump)
    require(len(active) == 1, "Expected one foreground Activity")
    return active[0]


def resumed_package(dump):
    # Android 17 can include the stopped Activity below the launcher in "activity top".
    match = re.search(r"(?m)^\s*topResumedActivity=ActivityRecord\{[^\n]*?\bu\d+\s+([^/\s]+)/", dump)
    require(match, "Could not identify the resumed app")
    return match[1]


def home_returns(call, package, label):
    """Only view readiness is timed. The separate live suite measures presented route pixels."""
    def check_page():
        nodes = street_nodes(call("exec-out", "uiautomator", "dump", "/dev/tty"), package)
        require(label and any(label in word for _, word in nodes), "Test page or selected card missing")

    def top():
        return call("shell", "dumpsys", "activity", "top")

    check_page()
    before = top()
    original = activity(before, package)
    texture = street_view(before, package)
    elapsed = []
    for _ in range(3):
        call("shell", "input", "keyevent", "KEYCODE_HOME")
        time.sleep(1)
        resumed = resumed_package(call("shell", "dumpsys", "activity", "activities"))
        require(resumed != package, "Home did not leave app")
        start = time.monotonic()
        call("shell", "am", "start", "--activity-single-top", "-a", "android.intent.action.MAIN",
             "-c", "android.intent.category.LAUNCHER", "-n", package + "/" + PACKAGE + ".MainActivity")
        while True:
            dump = top()
            try:
                current = activity(dump, package)
                street = street_view(dump, package)
            except RuntimeError:
                require(time.monotonic() - start < 15, "No enabled map after Home")
                time.sleep(.04)
                continue
            require(current == original, "The task reopened on a different Activity or process")
            require(street == texture, "A new street view replaced the paused view")
            elapsed.append(round((time.monotonic() - start) * 1000))
            break
        check_page()
        require(street_view(top(), package) == texture, "Renderer replaced after resume")
    return elapsed


def exercise(call, package=PACKAGE):
    def button():
        return locate_button(call("exec-out", "uiautomator", "dump", "/dev/tty"), package)

    def current(stage):
        try:
            return street_view(call("shell", "dumpsys", "activity", "top"), package)
        except RuntimeError as error:
            raise RuntimeError(f"{stage}: {error}") from None

    def inject(point, accuracy):
        for source in ("gps", "network"):
            out = call("shell", "cmd", "location", "providers", "set-test-provider-location",
                       source, "--location", point, "--accuracy", accuracy)
            require(not out, "Configure the test providers on the disposable AVD first")

    button()
    owner = current("before test")
    samples = 0
    for index, point in enumerate(POINTS):
        inject(point, 900)
        x, y = button()
        require(current("before drag") == owner, "Unexpected renderer before gesture")
        # Short drag in the visible map, followed by a tap on the actual UI control.
        call("shell", "input", "swipe", x // 2, y * 2 // 3, x * 3 // 5, y * 2 // 3, 280)
        time.sleep(1)
        x, y = button()
        require(current("after drag") == owner, "Renderer changed during drag")
        call("shell", "input", "tap", x, y)
        start = time.monotonic()
        updates = 0
        while time.monotonic() - start < 6:
            require(current(f"after Locate {index + 1}, sample {samples + 1}") == owner, "Locate replaced the street view")
            samples += 1
            if updates < 4 and time.monotonic() - start >= updates + 1:
                inject(POINTS[(index + updates) % len(POINTS)], (650, 2600, 1050, 900)[updates])
                updates += 1
            time.sleep(.1)
        require(updates == 4, "AVD too slow for the requested samples")
        button()
    require(current("after test") == owner, "Final street view changed")
    return samples


def main():
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument("--adb", default="adb")
    cli.add_argument("--serial", required=True)
    cli.add_argument("--avd", required=True)
    cli.add_argument("--apk", type=Path, required=True)
    cli.add_argument("--reviewed-map", action="store_true", required=True)
    cli.add_argument("--field-test", action="store_true", help="Check the full app signed for the separate device test")
    cli.add_argument("--return-page", help="Check three Home returns using a visible synthetic page label, without location")
    args = cli.parse_args()
    package = FIELD if args.field_test else PACKAGE
    def call(*parameters):
        return run(args.adb, args.serial, *parameters)

    try:
        digest = check_device(call, args.serial, args.avd, args.apk, package, need_location=args.return_page is None)
        if args.return_page is not None:
            elapsed = home_returns(call, package, args.return_page)
            print(f"OK sha256={digest} home=3 same_activity=3 same_street=3 enabled_ms={elapsed}")
            return
        count = exercise(call, package)
    except RuntimeError as error:
        raise SystemExit(str(error)) from None
    except (OSError, ElementTree.ParseError, subprocess.TimeoutExpired):
        raise SystemExit("Could not verify the isolated AVD or APK") from None
    print(f"OK sha256={digest} gestures=3 locate=3 fixes=15 same_view_samples={count}")


if __name__ == "__main__":
    main()
