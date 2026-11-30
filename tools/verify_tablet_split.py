"""Run the Android 17 tablet and split-screen audit on a dedicated emulator."""

import argparse
import hashlib
import json
from pathlib import Path
import re
import struct
import subprocess
import time
import uuid


APP = "com.yuanbao.ledger"
TEST = f"{APP}.test"
CLASS = f"{APP}.TabletSplitUiTest"
RUNNER = f"{TEST}/androidx.test.runner.AndroidJUnitRunner"
SETTINGS = {
    ("system", "font_scale"): "1.5",
    ("system", "accelerometer_rotation"): "0",
    ("system", "user_rotation"): "1",
    ("secure", "show_ime_with_hard_keyboard"): "1",
}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--adb", required=True)
    parser.add_argument("--serial", required=True)
    parser.add_argument("--avd", required=True)
    parser.add_argument("--app", type=Path, required=True)
    parser.add_argument("--test", type=Path, required=True)
    parser.add_argument("--output", type=Path, required=True)
    parser.add_argument("--method", help="Run just one named method during diagnosis")
    args = parser.parse_args()

    def adb(*command, timeout=30, check=True):
        return subprocess.run([args.adb, "-s", args.serial, *command], timeout=timeout,
                              stdout=subprocess.PIPE, stderr=subprocess.STDOUT, check=check).stdout

    def setting(namespace, key):
        return adb("shell", "settings", "get", namespace, key).decode().strip()

    assert args.serial.startswith("emulator-"), "Use a dedicated emulator"
    assert adb("shell", "getprop", "ro.boot.qemu.avd_name").decode().strip() == args.avd, "Unexpected AVD"
    assert adb("shell", "getprop", "ro.build.version.sdk").strip() == b"37", "Android 17 is required"
    assert not args.method or re.fullmatch(r"[A-Za-z][A-Za-z0-9]+", args.method)
    initial_display = {key: adb("shell", "wm", key).decode().strip() for key in ("size", "density")}
    original = {(namespace, key): setting(namespace, key) for namespace, key in SETTINGS}
    rotation = adb("shell", "wm", "fixed-to-user-rotation").decode().strip()
    assert rotation in {"default", "enabled", "disabled", "enabled_if_no_auto_rotation"}
    token = f"tablet-{uuid.uuid4().hex[:8]}"
    folder = f"files/tablet-split/{token}"
    target = f"{CLASS}#{args.method}" if args.method else CLASS
    expected = 1 if args.method else 4
    result = {
        "api": 37, "orientation": "landscape", "font_scale": 1.5,
        "physical_profile": {"size": "1600x2560", "density": 320},
        "app_sha256": hashlib.sha256(args.app.read_bytes()).hexdigest(),
        "test_sha256": hashlib.sha256(args.test.read_bytes()).hexdigest(),
        "checkpoints": {}, "screenshots": {},
    }
    args.output.mkdir(parents=True, exist_ok=True)
    for apk in (args.app, args.test):
        print(adb("install", "-r", str(apk), timeout=90).decode().strip(), flush=True)
    try:
        adb("shell", "am", "force-stop", APP)
        adb("shell", "am", "force-stop", TEST)
        for (namespace, key), value in SETTINGS.items():
            adb("shell", "settings", "put", namespace, key, value)
        adb("shell", "wm", "size", "1600x2560")
        adb("shell", "wm", "density", "320")
        adb("shell", "wm", "fixed-to-user-rotation", "enabled")
        adb("shell", "wm", "user-rotation", "lock", "1")
        adb("shell", "input", "keyevent", "KEYCODE_WAKEUP")
        adb("shell", "wm", "dismiss-keyguard")
        time.sleep(1)
        output = adb("shell", "am", "instrument", "-w", "-r", "-e", "class", target,
                     "-e", "tabletSplitAudit", token, RUNNER, timeout=420, check=False)
        (args.output / "instrumentation.log").write_bytes(output)
        result["passed"] = len(re.findall(rb"^INSTRUMENTATION_STATUS_CODE: 0\s*$", output, re.MULTILINE))
        result["success"] = result["passed"] == expected and f"OK ({expected} test".encode() in output

        names = adb("shell", "run-as", APP, "ls", folder, check=False).decode().splitlines()
        for name in (name for name in names if re.fullmatch(r"[a-zA-Z-]+\.(png|tsv)", name)):
            path = f"{folder}/{name}"
            content = adb("exec-out", "run-as", APP, "cat", path)
            (args.output / name).write_bytes(content)
            if name.endswith(".png"):
                assert content.startswith(b"\x89PNG\r\n\x1a\n"), name
                width, height = struct.unpack(">II", content[16:24])
                result["screenshots"][name] = {"width": width, "height": height, "sha256": hashlib.sha256(content).hexdigest()}
            else:
                points = {}
                for line in content.decode().splitlines():
                    state, left, top, right, bottom, width_dp, smallest_dp, split = line.split("\t")
                    points[state] = {"bounds": [int(left), int(top), int(right), int(bottom)],
                                     "width_dp": int(width_dp), "smallest_width_dp": int(smallest_dp), "split_screen": split == "true"}
                result["checkpoints"][name[:-4]] = points
            adb("shell", "run-as", APP, "rm", path)
        adb("shell", "run-as", APP, "rmdir", folder, check=False)
    finally:
        adb("shell", "am", "force-stop", TEST)
        adb("shell", "am", "force-stop", APP)
        adb("shell", "wm", "fixed-to-user-rotation", rotation)
        for (namespace, key), value in reversed(list(original.items())):
            if value == "null":
                adb("shell", "settings", "delete", namespace, key)
            else:
                adb("shell", "settings", "put", namespace, key, value)
        for key, state in initial_display.items():
            override = re.search(r"Override \w+: ([0-9x]+)", state)
            adb("shell", "wm", key, override.group(1) if override else "reset")
        for _ in range(12):
            result["settings_restored"] = (
                all(setting(namespace, key) == value for (namespace, key), value in original.items()) and
                all(adb("shell", "wm", key).decode().strip() == state for key, state in initial_display.items()) and
                adb("shell", "wm", "fixed-to-user-rotation").decode().strip() == rotation
            )
            if result["settings_restored"]:
                break
            time.sleep(0.25)
        (args.output / "validation.json").write_text(json.dumps(result, indent=2) + "\n", encoding="utf-8")
    print(f"{result['passed']}/{expected} passed, {len(result['screenshots'])} screenshots, settings restored={result['settings_restored']}")
    return 0 if result["success"] and result["settings_restored"] else 1


if __name__ == "__main__":
    raise SystemExit(main())
