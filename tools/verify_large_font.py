"""Run the opt-in font-scale 2.0 checks on a dedicated AndroidLedger AVD."""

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
RUNNER = f"{TEST}/androidx.test.runner.AndroidJUnitRunner"
TEST_CLASS = f"{APP}.LargeFontUiTest"
SUITES = {"core": ("Core", 4), "finance": ("Finance", 3), "import": ("Import", 4), "remaining": ("Remaining", 5)}
IMPORT_FIXTURES = Path(__file__).resolve().parent / "fixtures" / "large_font_import"
PROFILES = {"portrait": "0", "landscape": "1"}
SETTINGS = (("system", "font_scale"), ("system", "accelerometer_rotation"), ("system", "user_rotation"))
CAPTURE = re.compile(r"[a-z-]+\.png")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--adb", required=True)
    parser.add_argument("--serial", required=True)
    parser.add_argument("--avd", required=True, help="Name of the dedicated test AVD to verify before changing settings")
    parser.add_argument("--app", type=Path, required=True)
    parser.add_argument("--test", type=Path, required=True)
    parser.add_argument("--output", type=Path, required=True)
    parser.add_argument("--profiles", choices=PROFILES, nargs="+", default=list(PROFILES))
    parser.add_argument("--suite", choices=SUITES, default="core")
    args = parser.parse_args()

    def adb(*command, timeout=30, check=True):
        return subprocess.run(
            [args.adb, "-s", args.serial, *command], timeout=timeout,
            stdout=subprocess.PIPE, stderr=subprocess.STDOUT, check=check,
        ).stdout

    assert args.serial.startswith("emulator-"), "This audit changes system settings on a dedicated emulator"
    actual_name = adb("emu", "avd", "name").decode().partition("\n")[0].strip()
    if not actual_name:
        # ADB can reach the guest even when the host console uses another account.
        actual_name = adb("shell", "getprop", "ro.boot.qemu.avd_name").decode().strip()
        if not actual_name:
            actual_name = adb("shell", "getprop", "ro.kernel.qemu.avd_name").decode().strip()
    assert actual_name == args.avd, f"Unexpected AVD: {actual_name}"
    api = int(adb("shell", "getprop", "ro.build.version.sdk"))
    fixed_rotation = (adb("shell", "wm", "fixed-to-user-rotation").decode().strip()
                      if api >= 30 else None)
    original = {
        (namespace, key): adb("shell", "settings", "get", namespace, key).decode().strip()
        for namespace, key in SETTINGS
    }
    result = {
        "api": api, "font_scale": 2.0, "suite": args.suite,
        "display": {
            "size": adb("shell", "wm", "size").decode().strip(),
            "density": adb("shell", "wm", "density").decode().strip(),
        },
        "app_sha256": hashlib.sha256(args.app.read_bytes()).hexdigest(),
        "test_sha256": hashlib.sha256(args.test.read_bytes()).hexdigest(),
        "profiles": {},
    }
    args.output.mkdir(parents=True, exist_ok=True)
    for apk in (args.app, args.test):
        print(adb("install", "-r", str(apk), timeout=90).decode().strip(), flush=True)
    annotation, expected = SUITES[args.suite]
    try:
        adb("shell", "settings", "put", "system", "font_scale", "2.0")
        adb("shell", "settings", "put", "system", "accelerometer_rotation", "0")
        if fixed_rotation is not None:
            assert fixed_rotation in {"default", "enabled", "disabled", "enabled_if_no_auto_rotation"}, fixed_rotation
            adb("shell", "wm", "fixed-to-user-rotation", "enabled")
        adb("shell", "input", "keyevent", "KEYCODE_WAKEUP")
        adb("shell", "wm", "dismiss-keyguard")
        for profile in args.profiles:
            token = f"api{api}-{profile}-{uuid.uuid4().hex[:8]}"
            document_token = token.rsplit("-", 1)[1]
            folder = f"files/large-font/{token}"
            destination = args.output / profile
            destination.mkdir(exist_ok=True)
            adb("shell", "am", "force-stop", APP)
            adb("shell", "settings", "put", "system", "user_rotation", PROFILES[profile])
            if fixed_rotation is not None:
                adb("shell", "wm", "user-rotation", "lock", PROFILES[profile])
            time.sleep(1)
            documents = []
            try:
                if args.suite == "import":
                    for kind in ("bills", "backup"):
                        source = IMPORT_FIXTURES / f"{kind}.csv"
                        path = f"/sdcard/Download/00-lf-{document_token}-{kind}.csv"
                        documents.append(path)
                        adb("push", str(source), path)
                        assert adb("exec-out", "cat", path) == source.read_bytes(), path
                        adb("shell", "am", "broadcast", "-a", "android.intent.action.MEDIA_SCANNER_SCAN_FILE", "-d", f"file://{path}")
                output = adb(
                    "shell", "am", "instrument", "-w", "-r", "-e", "class", TEST_CLASS,
                    "-e", "annotation", f"{APP}.LargeFont{annotation}",
                    "-e", "largeFontProfile", profile, "-e", "largeFontCapture", token,
                    "-e", "largeFontImportToken", document_token, RUNNER,
                    timeout=360, check=False,
                )
            finally:
                for path in documents:
                    adb("shell", "rm", "-f", path)
                    adb("shell", "am", "broadcast", "-a", "android.intent.action.MEDIA_SCANNER_SCAN_FILE", "-d", f"file://{path}")
            (destination / "instrumentation.log").write_bytes(output)
            passed = len(re.findall(rb"^INSTRUMENTATION_STATUS_CODE: 0\s*$", output, re.MULTILINE))
            success = passed == expected and f"OK ({expected} tests)".encode() in output
            images = {}
            names = adb("shell", "run-as", APP, "ls", folder, check=False).decode().splitlines()
            for name in (name for name in names if CAPTURE.fullmatch(name)):
                path = f"{folder}/{name}"
                image = adb("exec-out", "run-as", APP, "cat", path)
                assert image.startswith(b"\x89PNG\r\n\x1a\n"), name
                (destination / name).write_bytes(image)
                image_hash = hashlib.sha256(image).hexdigest()
                width, height = struct.unpack(">II", image[16:24])
                images[name] = {"sha256": image_hash, "width": width, "height": height}
                adb("shell", "run-as", APP, "rm", path)
            adb("shell", "run-as", APP, "rmdir", folder, check=False)
            result["profiles"][profile] = {"passed": passed, "success": success, "screenshots": images}
            print(f"API {api} {profile}: {passed}/{expected} passed, {len(images)} screenshots", flush=True)
    finally:
        if fixed_rotation is not None:
            adb("shell", "wm", "fixed-to-user-rotation", fixed_rotation)
        for (namespace, key), value in reversed(list(original.items())):
            if value == "null":
                adb("shell", "settings", "delete", namespace, key)
            else:
                adb("shell", "settings", "put", namespace, key, value)
        for _ in range(12):
            restored = {
                (namespace, key): adb("shell", "settings", "get", namespace, key).decode().strip()
                for namespace, key in SETTINGS
            }
            if restored == original:
                break
            time.sleep(0.25)
        result["settings_restored"] = restored == original
        if fixed_rotation is not None:
            result["settings_restored"] &= adb("shell", "wm", "fixed-to-user-rotation").decode().strip() == fixed_rotation
        if not result["settings_restored"]:
            print(f"Settings restore mismatch: expected {original}, got {restored}", flush=True)
        (args.output / "validation.json").write_text(json.dumps(result, indent=2) + "\n", encoding="utf-8")
    return 0 if result["settings_restored"] and all(p["success"] for p in result["profiles"].values()) else 1


if __name__ == "__main__":
    raise SystemExit(main())
