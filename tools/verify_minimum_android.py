"""Verify the untouched first-use flow of the Debug APK on a fresh API 26 AVD."""

import argparse
from contextlib import closing
from datetime import date
import hashlib
import json
from pathlib import Path
import re
import sqlite3
import tempfile
import time

from verify_report_process_restore import Audit, PACKAGE


AVD = "AndroidLedger_Minimum_API26"
DATABASE = "yuanbao-ledger.db"
SAVED_MEMO = "offline-api26"
DISCARDED_MEMO = "discard-api26"


def offline(audit):
    connectivity = audit.shell("dumpsys connectivity")
    return re.search(r"^\s*Active default network:\s*none\s*$", connectivity, re.M | re.I) is not None


def read_database(audit):
    names = set(audit.shell(f"run-as {PACKAGE} ls databases").splitlines())
    with tempfile.TemporaryDirectory() as snapshot:
        database = Path(snapshot) / DATABASE
        for name in (DATABASE, DATABASE + "-wal"):
            if name in names:
                (database.parent / name).write_bytes(audit.adb("exec-out", "run-as", PACKAGE, "cat", "databases/" + name))
        with closing(sqlite3.connect(database.as_uri() + "?mode=ro", uri=True)) as connection:
            version = connection.execute("PRAGMA user_version").fetchone()[0]
            ledgers = connection.execute("SELECT id, name, currencyCode, isSelected FROM ledgers").fetchall()
            bills = connection.execute(
                """SELECT t.ledgerId, c.name, t.type, t.amountInFen, t.occurredAt, t.note
                   FROM transactions AS t JOIN categories AS c ON c.id = t.categoryId"""
            ).fetchall()
        return version, ledgers, bills


def exercise(audit, report):
    empty_message = "这个月还没有账单，点击底部“记账”开始记录。"

    def tap(text=None, description=None):
        audit.tap(audit.node(text=text, description=description))

    def press_back():
        audit.shell("input keyevent KEYCODE_BACK")

    def start():
        output = audit.shell(f"am start -W -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -n {PACKAGE}/.MainActivity")
        assert "Status: ok" in output, output
        pid = audit.wait("App process started", lambda: audit.pid() or None)
        assert pid.isdecimal(), pid
        completion = re.compile(rf"YuanbaoStartup\(\s*{pid}\): Startup completed: (\w+)")
        match = audit.wait(
            "Startup completion for the new process",
            lambda: completion.search(audit.shell("logcat -d -b main -v brief -s YuanbaoStartup:D")),
        )
        # Compose can report the ledger while the 220 ms startup overlay is still covering it.
        time.sleep(0.35)
        return int(pid), match[1]

    def keyboard_visible():
        return "mInputShown=true" in audit.shell("dumpsys input_method")

    def enter_memo(value):
        tap(description="编辑记账备注")
        field = audit.wait(
            "Memo field",
            lambda: next((n for n in audit.tree().iter("node") if n.get("class") == "android.widget.EditText"), None),
        )
        if not keyboard_visible():
            audit.tap(field)
        audit.wait("Android IME visible", keyboard_visible)
        audit.shell(f"input text {value}")
        audit.node(text=value)
        audit.wait("Android IME still visible", keyboard_visible)

    def button(resource_id):
        return audit.wait(
            resource_id,
            lambda: next((n for n in audit.tree().iter("node") if n.get("resource-id") == resource_id), None),
        )

    installed_path = audit.adb("shell", "pm", "path", PACKAGE, check=False)
    assert b"package:" not in installed_path, "Use an emulator without an existing AndroidLedger install"
    if not offline(audit):
        settings = audit.shell("am start -W -a android.settings.AIRPLANE_MODE_SETTINGS")
        assert "Status: ok" in settings, settings
        airplane = button("android:id/switch_widget")
        assert airplane.get("checkable") == "true" and airplane.get("checked") == "false"
        audit.tap(airplane)
    audit.wait("No active default network before install", lambda: offline(audit))
    report["no_network_before_install"] = True

    installed = audit.adb("install", str(audit.args.app)).decode()
    assert "Success" in installed, installed
    package = audit.shell(f"dumpsys package {PACKAGE}")
    assert re.search(r"\bminSdk=26\s+targetSdk=35\b", package), "Unexpected APK manifest SDK levels"
    report["install_passed"] = True
    first_pid, first_startup = start()
    report["first_startup"] = first_startup
    audit.node(text=empty_message)
    audit.node(text="个人")
    audit.screenshot("01-first-ledger")
    report["first_launch_offline"] = offline(audit)
    assert report["first_launch_offline"]

    tap(description="记账")
    tap(text="餐饮")
    for key in ("1", "2", ".", "3", "4"):
        tap(text=key)

    tap(description="选择记账日期")
    button("android:id/button1")
    audit.screenshot("02-native-date-picker")
    press_back()
    audit.node(description="选择记账日期")
    audit.node(text="今天")
    report["native_date_back_preserved_date"] = True

    today = date.fromisoformat(audit.shell("date +%Y-%m-%d"))
    selected = today.replace(day=16 if today.day == 15 else 15)
    tap(description="选择记账日期")
    button("android:id/button1")
    day = audit.wait(
        "Current month day cell",
        lambda: next((n for n in audit.tree().iter("node") if n.get("text") == str(selected.day)
                      and str(today.year) in n.get("content-desc", "") and n.get("enabled") == "true"), None),
    )
    audit.tap(day)
    audit.tap(button("android:id/button1"))
    audit.node(text=selected.strftime("%m/%d"))
    report["native_date_selected"] = selected.isoformat()

    enter_memo(DISCARDED_MEMO)
    audit.screenshot("03-ime-cancel")
    cancel = audit.node(text="取消")
    left, top, right, bottom = map(int, re.findall(r"\d+", cancel.get("bounds")))
    # The older Gboard's first-use Search tip can cover the left edge of this label.
    assert right > left and bottom > top
    audit.shell(f"input tap {right - max(2, (right - left) // 10)} {(top + bottom) // 2}")
    audit.node(description="编辑记账备注")
    audit.node(text="点击填写备注")
    audit.wait("IME hidden after cancel", lambda: not keyboard_visible())
    report["ime_cancel_discarded_draft"] = True

    enter_memo(SAVED_MEMO)
    audit.screenshot("04-ime-complete")
    tap(description="保存备注")
    audit.node(description="编辑记账备注")
    audit.wait("IME hidden after completion", lambda: not keyboard_visible())
    report["ime_completion_kept_memo"] = True

    tap(description="保存账单")
    audit.node(text=SAVED_MEMO)
    audit.node(text="−¥12.34")
    audit.screenshot("05-saved-transaction")
    assert offline(audit)

    audit.shell(f"am force-stop {PACKAGE}")
    audit.wait("First app process ended", lambda: not audit.pid())
    version, ledgers, bills = read_database(audit)
    assert version == 8, version
    assert len(ledgers) == 1 and ledgers[0][1:] == ("个人", "CNY", 1), ledgers
    assert bills == [(ledgers[0][0], "餐饮", "EXPENSE", 1234, selected.isoformat(), SAVED_MEMO)], bills
    report["database"] = {"schema_version": version, "ledgers": len(ledgers), "selected_ledger": "个人", "currency": "CNY",
                          "bills": len(bills), "category": "餐饮", "type": "EXPENSE", "amount_in_fen": 1234,
                          "date": selected.isoformat(), "note": SAVED_MEMO}

    second_pid, second_startup = start()
    report["second_startup"] = second_startup
    audit.node(text="个人")
    audit.node(text=SAVED_MEMO)
    audit.node(text="−¥12.34")
    day_heading = selected.strftime("%m月%d日") + "  " + ("星期一", "星期二", "星期三", "星期四", "星期五", "星期六", "星期日")[selected.weekday()]
    audit.node(text=day_heading)
    assert second_pid != first_pid, (first_pid, second_pid)
    report["first_pid"] = first_pid
    report["second_pid"] = second_pid
    report["reopened_offline"] = offline(audit)
    assert report["reopened_offline"]
    audit.screenshot("06-reopened-transaction")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--adb", default="adb")
    parser.add_argument("--serial", required=True)
    parser.add_argument("--app", type=Path, required=True)
    parser.add_argument("--output", type=Path, required=True)
    args = parser.parse_args()
    if not args.serial.startswith("emulator-"):
        parser.error(f"Use a fresh {AVD} emulator")
    audit = Audit(args)
    api = audit.shell("getprop ro.build.version.sdk")
    avd = audit.shell("getprop ro.kernel.qemu.avd_name")
    if api != "26" or avd != AVD or audit.shell("getprop sys.boot_completed") != "1":
        parser.error(f"Expected booted {AVD} at API 26, found {avd!r} at API {api!r}")
    report = {
        "device": {"avd": avd, "api": int(api), "release": audit.shell("getprop ro.build.version.release"),
                   "build": audit.shell("getprop ro.build.id"), "abi": audit.shell("getprop ro.product.cpu.abi"),
                   "size": audit.shell("wm size"), "density": audit.shell("wm density")},
        "app_sha256": hashlib.sha256(args.app.read_bytes()).hexdigest(),
        "passed": False,
    }
    try:
        exercise(audit, report)
        report["passed"] = True
    finally:
        audit.clean_temporary_files()
        report["screenshots"] = {
            path.name: hashlib.sha256(path.read_bytes()).hexdigest() for path in sorted(audit.output.glob("*.png"))
        }
        (audit.output / "validation.json").write_text(json.dumps(report, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")
    print(f"API 26 verification passed. Evidence: {audit.output}")


if __name__ == "__main__":
    main()
