"""Verify real Android Emulator fold and unfold transitions on a dedicated Pixel Fold AVD."""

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
CLASS = f"{APP}.FoldableUiTest"
POSTURES = {"fold": ("CLOSED", "1080x2092"), "unfold": ("OPENED", "2208x1840")}
SETTINGS = {
    ("system", "font_scale"): "1.5",
    ("secure", "show_ime_with_hard_keyboard"): "1",
}


def read_evidence(adb, folder, output, result):
    names = adb("shell", "run-as", APP, "ls", folder, check=False).decode().splitlines()
    for name in ("request", "request.tmp", "response"):
        if name in names:
            adb("shell", "run-as", APP, "rm", f"{folder}/{name}")
    for name in names:
        if not re.fullmatch(r"[a-zA-Z-]+\.(png|tsv)", name):
            continue
        path = f"{folder}/{name}"
        data = adb("exec-out", "run-as", APP, "cat", path)
        (output / name).write_bytes(data)
        if name.endswith(".png"):
            if not data.startswith(b"\x89PNG\r\n\x1a\n"):
                raise ValueError(f"Invalid screenshot {name}")
            width, height = struct.unpack(">II", data[16:24])
            result["screenshots"][name] = {
                "size_px": [width, height],
                "sha256": hashlib.sha256(data).hexdigest(),
            }
        else:
            for line in data.decode().splitlines():
                point, display_id, width, height, dp_width, dp_height, smallest = line.split("\t")
                result["windows"].setdefault(name[:-4], {})[point] = {
                    "logical_display_id": int(display_id), "bounds_px": [int(width), int(height)],
                    "size_dp": [int(dp_width), int(dp_height)], "smallest_width_dp": int(smallest),
                }
        adb("shell", "run-as", APP, "rm", path)
    adb("shell", "run-as", APP, "rmdir", folder, check=False)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--adb", required=True)
    parser.add_argument("--serial", required=True)
    parser.add_argument("--avd", required=True)
    parser.add_argument("--app", type=Path, required=True)
    parser.add_argument("--test", type=Path, required=True)
    parser.add_argument("--output", type=Path, required=True)
    parser.add_argument("--method", help="Run one named test")
    args = parser.parse_args()

    base = [args.adb, "-s", args.serial]

    def adb(*command, timeout=30, check=True):
        return subprocess.run(base + list(command), timeout=timeout, stdout=subprocess.PIPE,
                              stderr=subprocess.STDOUT, check=check).stdout

    def setting(namespace, key):
        return adb("shell", "settings", "get", namespace, key).decode().strip()

    def current_posture():
        status = adb("shell", "cmd", "device_state", "state").decode()
        match = re.search(r"^Committed state: .*name='([A-Z_]+)'", status, re.MULTILINE)
        return match.group(1) if match else None

    def display_size():
        return adb("shell", "wm", "size").decode().strip()

    def unlock_test_screen():
        adb("shell", "input", "keyevent", "KEYCODE_WAKEUP")
        adb("shell", "wm", "dismiss-keyguard")
        deadline = time.monotonic() + 8
        while time.monotonic() < deadline:
            status = adb("shell", "dumpsys", "window").decode(errors="replace")
            if "mScreenOnFully=true" in status and "inputRestricted=false" in status:
                return
            time.sleep(0.25)
        raise RuntimeError("The dedicated AVD did not wake and dismiss its swipe lock")

    def change_posture(command):
        posture, size = POSTURES[command]
        reply = adb("emu", command).decode().strip()
        if reply != "OK":
            raise RuntimeError(f"Emulator rejected {command}: {reply}")
        deadline = time.monotonic() + 20
        while time.monotonic() < deadline:
            if current_posture() == posture and display_size() == f"Physical size: {size}":
                return {"posture": posture, "active_physical_size": size}
            time.sleep(0.25)
        raise RuntimeError(f"{command} did not activate the {size} display")

    if (not args.serial.startswith("emulator-")
            or adb("shell", "getprop", "ro.boot.qemu.avd_name").decode().strip() != args.avd
            or adb("shell", "getprop", "ro.build.version.sdk").strip() != b"37"
            or adb("shell", "getprop", "sys.boot_completed").strip() != b"1"):
        parser.error("Use a dedicated, booted Android 17 emulator with the named AVD")
    if args.method and not re.fullmatch(r"[A-Za-z][A-Za-z0-9]+", args.method):
        parser.error("Invalid method name")
    initial_state = current_posture()
    initial_command = next((command for command, (pose, _) in POSTURES.items() if pose == initial_state), None)
    if initial_command is None or display_size() != f"Physical size: {POSTURES[initial_command][1]}":
        parser.error("Use an open or closed Pixel Fold profile without a wm size override")
    original = {key: setting(*key) for key in SETTINGS}

    token = f"fold-{uuid.uuid4().hex[:8]}"
    folder = f"files/fold-audit/{token}"
    target = f"{CLASS}#{args.method}" if args.method else CLASS
    expected = 1 if args.method else 4
    result = {
        "api": 37, "device": "Pixel Fold", "font_scale": 1.5,
        "fold_lock_behavior": setting("system", "fold_lock_behavior_setting"),
        "app_sha256": hashlib.sha256(args.app.read_bytes()).hexdigest(),
        "test_sha256": hashlib.sha256(args.test.read_bytes()).hexdigest(),
        "posture_requests": [], "windows": {}, "screenshots": {},
    }
    args.output.mkdir(parents=True, exist_ok=True)
    for apk in (args.app, args.test):
        print(adb("install", "-r", str(apk), timeout=100).decode().strip(), flush=True)
    log = args.output / "instrumentation.log"
    try:
        for (namespace, key), value in SETTINGS.items():
            adb("shell", "settings", "put", namespace, key, value)
        unlock_test_screen()
        with log.open("wb") as stream, subprocess.Popen(
            base + ["shell", "am", "instrument", "-w", "-r", "-e", "class", target,
                    "-e", "foldAudit", token, RUNNER], stdout=stream, stderr=subprocess.STDOUT,
        ) as runner:
            last = None
            deadline = time.monotonic() + 480
            try:
                while runner.poll() is None:
                    if time.monotonic() >= deadline:
                        raise TimeoutError("Foldable instrumentation did not finish")
                    data = adb("shell", "run-as", APP, "cat", f"{folder}/request", check=False)
                    request = re.fullmatch(rb"([A-Za-z0-9]+-[0-9]+)\t(fold|unfold)\s*", data)
                    if request and request[1] != last:
                        last = request[1]
                        identifier, command = (field.decode() for field in request.groups())
                        state = change_posture(command)
                        # Give the fold-triggered keyguard time to attach to the new active display.
                        time.sleep(0.6)
                        unlock_test_screen()
                        result["posture_requests"].append({"test": identifier.rsplit("-", 1)[0], **state})
                        print(f"{identifier}: {state['posture']} {state['active_physical_size']}", flush=True)
                        adb("shell", f"run-as {APP} sh -c 'echo {identifier} > {folder}/response'")
                    time.sleep(0.2)
            finally:
                if runner.poll() is None:
                    runner.kill()
        report = log.read_bytes()
        result["passed"] = len(re.findall(rb"^INSTRUMENTATION_STATUS_CODE: 0\s*$", report, re.MULTILINE))
        result["success"] = runner.returncode == 0 and result["passed"] == expected and (
            f"OK ({expected} test".encode() in report
        )
    finally:
        try:
            read_evidence(adb, folder, args.output, result)
        finally:
            adb("shell", "am", "force-stop", TEST)
            adb("shell", "am", "force-stop", APP)
            for (namespace, key), value in reversed(list(original.items())):
                if value == "null":
                    adb("shell", "settings", "delete", namespace, key)
                else:
                    adb("shell", "settings", "put", namespace, key, value)
            change_posture(initial_command)
            for _ in range(12):
                result["settings_restored"] = all(setting(*key) == value for key, value in original.items())
                if result["settings_restored"]:
                    break
                time.sleep(0.25)
            result["posture_restored"] = current_posture() == initial_state
            (args.output / "validation.json").write_text(json.dumps(result, indent=2) + "\n", encoding="utf-8")
    print(f"{result['passed']}/{expected} passed, restored={result['settings_restored'] and result['posture_restored']}")
    return 0 if result["success"] and result["settings_restored"] and result["posture_restored"] else 1


if __name__ == "__main__":
    raise SystemExit(main())
