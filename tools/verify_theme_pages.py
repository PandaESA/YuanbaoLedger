"""Select a theme in the app, restart it, and capture the application page inventory."""

import argparse
import hashlib
import json
from pathlib import Path
import re
import shlex
import struct
import subprocess
import time
import uuid
import xml.etree.ElementTree as ET


APP = "com.yuanbao.ledger"
RUNNER = f"{APP}.test/androidx.test.runner.AndroidJUnitRunner"
THEMES = {
    "gold": ("元宝黄", "FFD83D"),
    "purple": ("紫色", "6750A4"),
    "blue": ("蓝色", "1565C0"),
    "green": ("绿色", "2E7D32"),
    "orange": ("橙色", "E65100"),
    "pink": ("粉色", "AD1457"),
    "baby-pink": ("Baby Pink", "F4C2C2"),
    "mint": ("薄荷绿", "B9E6D0"),
    "mist-blue": ("雾霾蓝", "BDD7EE"),
    "lavender": ("薰衣草紫", "D9CCFA"),
}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--adb", required=True)
    parser.add_argument("--serial", required=True)
    parser.add_argument("--avd", required=True)
    parser.add_argument("--app", type=Path, required=True)
    parser.add_argument("--test", type=Path, required=True)
    parser.add_argument("--output", type=Path, required=True)
    parser.add_argument("--themes", nargs="+", choices=THEMES, default=list(THEMES))
    args = parser.parse_args()

    def adb(*command, timeout=30, check=True):
        return subprocess.run(
            [args.adb, "-s", args.serial, *command], timeout=timeout, check=check,
            stdout=subprocess.PIPE, stderr=subprocess.STDOUT,
        ).stdout

    def instrument(test_class, arguments, expected, path):
        command = ["am", "instrument", "-w", "-r", "-e", "class", f"{APP}.{test_class}"]
        for key, value in arguments.items():
            command.extend(("-e", key, value))
        output = adb("shell", shlex.join([*command, RUNNER]), timeout=540, check=False)
        path.write_bytes(output)
        passed = len(re.findall(rb"^INSTRUMENTATION_STATUS_CODE: 0\s*$", output, re.MULTILINE))
        plural = "test" if expected == 1 else "tests"
        return passed == expected and f"OK ({expected} {plural})".encode() in output

    if not args.serial.startswith("emulator-"):
        raise ValueError("Use a dedicated emulator with synthetic ledger data")
    name = adb("shell", "getprop", "ro.boot.qemu.avd_name").decode().strip()
    if name != args.avd:
        raise ValueError(f"Expected {args.avd}, found {name}")
    api = int(adb("shell", "getprop", "ro.build.version.sdk"))
    if api < 29:
        raise ValueError("The audit screenshots use MediaStore on Android 10 or later")
    if adb("shell", "getprop", "sys.boot_completed").strip() != b"1":
        raise RuntimeError("The emulator is still booting")
    args.output.mkdir(parents=True, exist_ok=True)
    for apk in (args.app, args.test):
        print(adb("install", "-r", "-t", str(apk), timeout=90).decode().strip(), flush=True)
    adb("shell", "input", "keyevent", "KEYCODE_WAKEUP")
    adb("shell", "wm", "dismiss-keyguard")
    adb("shell", "input", "keyevent", "KEYCODE_HOME")

    prefs = adb("exec-out", "run-as", APP, "cat", "shared_prefs/yuanbao-settings.xml", check=False)
    original = "FFFFD83D"
    if prefs.lstrip().startswith(b"<?xml"):
        theme = ET.fromstring(prefs).find("long[@name='theme_color']")
        if theme is not None:
            original = f"{int(theme.attrib['value']):08X}"
    report = {
        "api": api, "avd": name,
        "display": {metric: adb("shell", "wm", metric).decode().strip() for metric in ("size", "density")},
        "font_scale": adb("shell", "settings", "get", "system", "font_scale").decode().strip(),
        "app_sha256": hashlib.sha256(args.app.read_bytes()).hexdigest(),
        "test_sha256": hashlib.sha256(args.test.read_bytes()).hexdigest(),
        "themes": {},
    }
    token = uuid.uuid4().hex[:8]
    documents = []
    try:
        fixtures = Path(__file__).resolve().parent / "fixtures" / "large_font_import"
        for kind in ("bills", "backup"):
            path = f"/sdcard/Download/00-lf-{token}-{kind}.csv"
            documents.append(path)
            adb("push", str(fixtures / f"{kind}.csv"), path)
            adb("shell", "am", "broadcast", "-a", "android.intent.action.MEDIA_SCANNER_SCAN_FILE", "-d", f"file://{path}")
        for slug in args.themes:
            adb("shell", "input", "keyevent", "KEYCODE_HOME")
            for _ in range(20):
                focus = adb("shell", "dumpsys", "window").decode(errors="replace")
                if any("LauncherActivity" in line or "nexuslauncher" in line for line in focus.splitlines()
                       if "mCurrentFocus=" in line):
                    break
                time.sleep(0.5)
            else:
                raise RuntimeError(f"The dedicated emulator launcher has no window focus before {slug}")
            label, color = THEMES[slug]
            output = args.output / slug
            output.mkdir(exist_ok=True)
            capture_label = f"theme-{token}-{slug}"
            settings = {"auditThemeName": label, "auditThemeColor": f"FF{color}", "auditLabel": capture_label, "auditCsvToken": token}
            selected = instrument("ThemePickerUiTest#chooseThemeForPageAudit", settings, 1, output / "selection.log")
            adb("shell", "am", "force-stop", APP)
            restarted = not adb("shell", "pidof", APP, check=False).strip()
            passed = selected and restarted and instrument(
                "PageVisualAuditTest", {**settings, "annotation": f"{APP}.ThemePageAudit"}, 4, output / "pages.log"
            )
            capture_path = f"/sdcard/Pictures/AndroidLedgerVisual/{capture_label}"
            files = adb("shell", "ls", capture_path, check=False).decode().splitlines()
            if any(name.endswith(".png") for name in files):
                adb("pull", capture_path, str(output), timeout=180)
            frames = {}
            for png in sorted((output / capture_label).glob("*.png")):
                body = png.read_bytes()
                if not body.startswith(b"\x89PNG\r\n\x1a\n"):
                    raise ValueError(f"Invalid screenshot {png}")
                width, height = struct.unpack(">II", body[16:24])
                frames[png.stem] = {"sha256": hashlib.sha256(body).hexdigest(), "width": width, "height": height}
            report["themes"][slug] = {
                "label": label, "color": f"#{color}", "selected_in_ui": selected,
                "stopped_before_page_audit": restarted, "page_tests_passed": passed,
                "directory": capture_label, "screenshots": frames,
            }
            print(f"{slug}: {'passed' if passed else 'failed'}, {len(frames)} screenshots", flush=True)
    finally:
        for path in documents:
            adb("shell", "rm", "-f", path)
            adb("shell", "am", "broadcast", "-a", "android.intent.action.MEDIA_SCANNER_SCAN_FILE", "-d", f"file://{path}")
        report["theme_restored"] = instrument(
            "ThemePickerUiTest#restoreThemeAfterPageAudit", {"restoreAuditTheme": original}, 1,
            args.output / "restore.log",
        )
        (args.output / "validation.json").write_text(json.dumps(report, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")
    return 0 if report["theme_restored"] and all(result["page_tests_passed"] for result in report["themes"].values()) else 1


if __name__ == "__main__":
    raise SystemExit(main())
