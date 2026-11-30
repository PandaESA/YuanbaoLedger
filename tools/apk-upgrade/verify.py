"""Run the in-place upgrade probe on a fresh, dedicated Android emulator."""

import argparse
import hashlib
import json
import os
import re
import sqlite3
import subprocess
import tempfile
import time
import xml.etree.ElementTree as ET
from contextlib import closing
from dataclasses import dataclass
from pathlib import Path


PACKAGE = "com.yuanbao.ledger"
PROBE = f"{PACKAGE}.ApkUpgradeProbe"
RUNNER = f"{PACKAGE}.test/androidx.test.runner.AndroidJUnitRunner"
DATABASE = "yuanbao-ledger.db"
TABLES = {
    "ledgers": "id",
    "categories": "id",
    "transactions": "id",
    "memo_history": "id",
    "budgets": "id",
    "assets": "id",
    "asset_snapshots": "id",
    "csv_import_batches": "ledgerId, fingerprint",
}


def require(condition, message):
    if not condition:
        raise RuntimeError(message)


def call(*command):
    result = subprocess.run(command, capture_output=True, timeout=90)
    if result.returncode != 0:
        output = (result.stdout + result.stderr).decode("utf-8", errors="replace")
        raise RuntimeError(f"Command failed ({result.returncode}): {command}\n{output}")
    return result


@dataclass
class Snapshot:
    room_version: int
    rows: dict
    sequences: list
    preferences: bytes

    def digest(self):
        content = json.dumps([self.room_version, self.rows, self.sequences], ensure_ascii=False, sort_keys=True)
        return hashlib.sha256(content.encode("utf-8")).hexdigest()


class Device:
    def __init__(self, adb, serial):
        self.command = (adb, "-s", serial)

    def text(self, *args):
        return call(*self.command, *args).stdout.decode("utf-8").strip()

    def guest(self, *args):
        return self.text("shell", *args)

    def app_file(self, path):
        return call(*self.command, "exec-out", "run-as", PACKAGE, "cat", path).stdout

    def install(self, apk, *flags):
        result = self.text("install", *flags, apk)
        require(result.splitlines()[-1:] == ["Success"], f"Install failed: {result}")

    def installed(self):
        info = self.guest("dumpsys", "package", PACKAGE)
        details = {}
        for field in ("versionCode", "firstInstallTime", "userId", "dataDir"):
            match = re.search(rf"^\s*{field}=([^\r\n]+)", info, re.MULTILINE)
            require(match, f"Package metadata missing {field}")
            details[field] = match[1].strip()
        details["versionCode"] = int(details["versionCode"].split()[0])
        return details

    def run_probe(self, method):
        output = self.guest("am", "instrument", "-w", "-r", "-e", "class", f"{PROBE}#{method}", RUNNER)
        require("OK (1 test)" in output and f"test={method}" in output, output)
        print(f"PASS {method}", flush=True)

    def snapshot(self, work_dir):
        self.guest("am", "force-stop", PACKAGE)
        preferences = self.app_file("shared_prefs/yuanbao-settings.xml")
        with tempfile.TemporaryDirectory(dir=work_dir) as temporary:
            database = Path(temporary) / DATABASE
            database.write_bytes(self.app_file(f"databases/{DATABASE}"))
            wal = DATABASE + "-wal"
            if wal in self.guest("run-as", PACKAGE, "ls", "-1", "databases").splitlines():
                database.with_name(wal).write_bytes(self.app_file(f"databases/{wal}"))
            with closing(sqlite3.connect(database.as_uri() + "?mode=ro", uri=True)) as db:
                require(db.execute("PRAGMA integrity_check").fetchall() == [("ok",)], "Database integrity check failed")
                require(not db.execute("PRAGMA foreign_key_check").fetchall(), "Invalid database foreign keys")
                version = db.execute("PRAGMA user_version").fetchone()[0]
                sequences = db.execute("SELECT name, seq FROM sqlite_sequence ORDER BY name").fetchall()
                rows = {table: db.execute(f'SELECT * FROM "{table}" ORDER BY {order}').fetchall()
                        for table, order in TABLES.items()}
        return Snapshot(version, rows, sequences, preferences)

    def check_home(self, note, amount):
        self.guest("input", "keyevent", "KEYCODE_WAKEUP")
        self.guest("wm", "dismiss-keyguard")
        result = self.guest("am", "start", "-W", "-n", f"{PACKAGE}/.MainActivity")
        require("Status: ok" in result, result)
        expected = ("明细", "覆盖安装验收", note, amount)
        xml_path = "/sdcard/apk-upgrade-window.xml"
        labels = []
        deadline = time.monotonic() + 40
        while time.monotonic() < deadline:
            if "dumped to" in self.guest("uiautomator", "dump", xml_path):
                window = ET.fromstring(self.text("exec-out", "cat", xml_path))
                labels = [node.get(attr, "") for node in window.iter("node") if node.get("package") == PACKAGE
                          for attr in ("text", "content-desc")]
                if all(any(label in value for value in labels) for label in expected):
                    return True
            time.sleep(1)
        raise RuntimeError(f"Home did not show {expected}: {[text for text in labels if text]}")


def apk_metadata(apk, tools):
    windows = os.name == "nt"
    aapt = tools / ("aapt.exe" if windows else "aapt")
    apksigner = tools / ("apksigner.bat" if windows else "apksigner")
    badging = call(aapt, "dump", "badging", apk).stdout.decode("utf-8", errors="replace")
    signature = call(apksigner, "verify", "--print-certs", apk).stdout.decode("utf-8", errors="replace")
    package = re.search(r"^package: name='([^']+)' versionCode='(\d+)' versionName='([^']+)'", badging, re.MULTILINE)
    certificates = re.findall(r"certificate SHA-256 digest: ([a-fA-F0-9]{64})", signature)
    require(package and len(certificates) == 1, f"Unexpected APK metadata for {apk.name}")
    return {"applicationId": package[1], "versionCode": int(package[2]), "versionName": package[3],
            "signerSha256": certificates[0].lower(), "apkSha256": hashlib.sha256(apk.read_bytes()).hexdigest()}


def arguments():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--sdk", type=Path, default=os.environ.get("ANDROID_HOME") or os.environ.get("ANDROID_SDK_ROOT"))
    parser.add_argument("--build-tools", default="35.0.0")
    parser.add_argument("--serial", required=True)
    parser.add_argument("--avd", required=True, help="Exact name of the dedicated, clean emulator")
    for flag in ("old-apk", "old-test-apk", "candidate-apk", "candidate-test-apk", "output"):
        parser.add_argument(f"--{flag}", required=True, type=Path)
    parser.add_argument("--old-commit", required=True)
    parser.add_argument("--candidate-commit", required=True)
    args = parser.parse_args()
    if args.sdk is None:
        parser.error("Pass --sdk or set ANDROID_HOME")
    return args


def main():
    args = arguments()
    args.output = args.output.resolve()
    args.output.parent.mkdir(parents=True, exist_ok=True)
    tools = args.sdk / "build-tools" / args.build_tools
    adb = args.sdk / "platform-tools" / ("adb.exe" if os.name == "nt" else "adb")
    device = Device(adb, args.serial)
    require(args.serial.startswith("emulator-") and device.guest("getprop", "ro.kernel.qemu.avd_name") == args.avd,
            "This probe needs the named, dedicated emulator")
    require(device.guest("getprop", "sys.boot_completed") == "1", "The emulator is still booting")
    packages = device.guest("pm", "list", "packages", PACKAGE).splitlines()
    require(f"package:{PACKAGE}" not in packages and f"package:{PACKAGE}.test" not in packages,
            "The emulator already has the app or its test package installed")

    old_apk = apk_metadata(args.old_apk, tools)
    candidate_apk = apk_metadata(args.candidate_apk, tools)
    require(old_apk["applicationId"] == candidate_apk["applicationId"] == PACKAGE, "Application ID changed")
    require(old_apk["signerSha256"] == candidate_apk["signerSha256"], "Signing certificates differ")
    require(old_apk["versionCode"] < candidate_apk["versionCode"], "Candidate versionCode must increase")

    device.install(args.old_apk)
    device.install(args.old_test_apk, "-t")
    device.run_probe("seedOldInstall")
    old_home = device.check_home("覆盖安装保留账单", "123.45")
    old_install = device.installed()
    before = device.snapshot(args.output.parent)
    require(before.room_version == 8 and all(before.rows.values()), "The v8 fixture is incomplete")
    require(len(before.rows["ledgers"]) == 2 and len(before.rows["csv_import_batches"]) == 1,
            "Expected two ledgers and one imported CSV batch")
    saved_prefs = {item.attrib["name"]: item.get("value", item.text) for item in ET.fromstring(before.preferences)}
    require(saved_prefs.get("default_transaction_type") == "INCOME" and saved_prefs.get("theme_color") == str(0xFFF4C2C2),
            "The old app did not save the fixture preferences")

    device.install(args.candidate_apk, "-r")
    candidate_install = device.installed()
    require(old_install["versionCode"] == old_apk["versionCode"] and
            candidate_install["versionCode"] == candidate_apk["versionCode"], "Installed versions do not match the APKs")
    identity_fields = ("firstInstallTime", "userId", "dataDir")
    for field in identity_fields:
        require(old_install[field] == candidate_install[field], f"The install changed {field}")
    installed = device.snapshot(args.output.parent)
    require(installed == before, "Data changed during package replacement")
    upgraded_home = device.check_home("覆盖安装保留账单", "123.45")
    launched = device.snapshot(args.output.parent)
    require(launched == before, "Data changed when the candidate first opened it")
    device.install(args.candidate_test_apk, "-r", "-t")
    device.run_probe("rejectsPreviouslyImportedFile")
    rejected = device.snapshot(args.output.parent)
    require(rejected == before, "A rejected import changed the original data")

    device.run_probe("writesOnUpdatedInstall")
    new_home = device.check_home("覆盖后新增账单", "9.87")
    device.guest("am", "force-stop", PACKAGE)
    device.run_probe("readsNewWritesAfterReopen")
    final = device.snapshot(args.output.parent)
    additions = {"transactions": 2, "memo_history": 2, "budgets": 1,
                 "assets": 1, "asset_snapshots": 1, "csv_import_batches": 1}
    for table, original in before.rows.items():
        current = final.rows[table]
        require(set(original) <= set(current), f"Existing rows changed in {table}")
        require(len(current) == len(original) + additions.get(table, 0), f"Unexpected number of rows in {table}")
    require(final.room_version == 8 and final.preferences == before.preferences, "Room version or preferences changed")

    report = {
        "oldApk": {"sourceCommit": args.old_commit, **old_apk},
        "candidateApk": {"sourceCommit": args.candidate_commit, **candidate_apk},
        "emulator": {"avd": args.avd, "android": device.guest("getprop", "ro.build.version.release"),
                     "api": int(device.guest("getprop", "ro.build.version.sdk")),
                     "build": device.guest("getprop", "ro.build.version.incremental")},
        "replacement": "adb install -r",
        "preservedInstallFields": list(identity_fields),
        "roomVersions": [before.room_version, final.room_version],
        "oldRowCounts": {table: len(rows) for table, rows in before.rows.items()},
        "rowCountsAfterNewWrites": {table: len(rows) for table, rows in final.rows.items()},
        "snapshotsSha256": {"beforeUpgrade": before.digest(), "afterInstall": installed.digest(),
                            "afterFirstLaunch": launched.digest(), "afterRejectedRepeatImport": rejected.digest(),
                            "afterNewWrites": final.digest()},
        "preservedPreferences": saved_prefs,
        "visibleOnHome": {"beforeUpgrade": old_home, "afterUpgrade": upgraded_home, "newBillAfterUpgrade": new_home},
        "integrityAndForeignKeys": "passed",
        "probesPassed": ["seedOldInstall", "rejectsPreviouslyImportedFile", "writesOnUpdatedInstall", "readsNewWritesAfterReopen"],
    }
    args.output.write_text(json.dumps(report, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    print(f"Upgrade verified. Report: {args.output}")


if __name__ == "__main__":
    main()
