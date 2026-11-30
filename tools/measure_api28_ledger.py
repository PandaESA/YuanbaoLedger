"""Run the opt-in ledger performance cases on a dedicated Android 9 emulator."""

import argparse
import json
import subprocess
import sys
import tempfile
from pathlib import Path


PACKAGE = "com.yuanbao.ledger"
RUNNER = f"{PACKAGE}.test/androidx.test.runner.AndroidJUnitRunner"
CASES = (
    ("chartReads", "ChartReadPerformanceTest#compareChartReads", "chart-read-backend.json", ()),
    ("chartNavigation", "ChartReadPerformanceTest#measureProductionChartNavigation", "chart-read-navigation.json", ()),
    ("monthReportReads", "MonthlyDetailPagingPerformanceTest#compareMonthlyDetail", "monthly-detail-paging.json", ()),
    ("monthReportNavigation", "MonthlyDetailPagingPerformanceTest#measureProductionMonthNavigation", "monthly-detail-navigation.json", ()),
    ("budgetReads", "BudgetReadPerformanceTest#compareBudgetReads", "budget-overview-backend.json", ()),
    ("budgetNavigation", "BudgetReadPerformanceTest#measureProductionBudgetNavigation", "budget-overview-navigation.json", ()),
    ("csvReadiness", "LargeLedgerPerformanceTest#measureCsvSnapshotReadiness", "csv-snapshot-readiness.json",
     ("-e", "baselineRun", "api28", "-e", "baselineRepeats", "6")),
    ("csvDenseReads", "CsvSnapshotReadPerformanceTest#compareProductionOnDenseDay", "csv-paged-dense.json", ()),
)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--adb", default="adb")
    parser.add_argument("--serial", required=True)
    parser.add_argument("--expected-avd", default="AndroidLedger_Index_API28")
    parser.add_argument("--output", type=Path, required=True)
    args = parser.parse_args()
    if not args.serial.startswith("emulator-"):
        parser.error("Use a dedicated emulator")

    def checked_output(command, timeout=180):
        process = subprocess.run(command, capture_output=True, encoding="utf-8", errors="replace", timeout=timeout)
        if process.returncode:
            raise RuntimeError(process.stdout + process.stderr)
        return process.stdout

    def adb(*command):
        return checked_output([args.adb, "-s", args.serial, *command])

    names = adb("emu", "avd", "name").splitlines()
    if not names:
        raise RuntimeError(f"Could not read emulator identity for {args.serial}")
    avd = names[0]
    if avd != args.expected_avd or adb("shell", "getprop", "ro.build.version.sdk").strip() != "28":
        raise RuntimeError(f"Expected API 28 on {args.expected_avd}, found {avd}")
    if adb("shell", "getprop", "sys.boot_completed").strip() != "1":
        raise RuntimeError("The emulator has not finished booting")
    report = {
        "device": {
            "avd": avd, "serial": args.serial, "api": 28,
            "model": adb("shell", "getprop", "ro.product.model").strip(),
            "build": adb("shell", "getprop", "ro.build.id").strip(),
            "display": adb("shell", "wm", "size").splitlines(),
            "density": adb("shell", "wm", "density").splitlines(),
            "fontScale": adb("shell", "settings", "get", "system", "font_scale").strip(),
        },
        "scenarios": {},
        "failures": [],
    }
    args.output.parent.mkdir(parents=True, exist_ok=True)

    def run(name, action):
        print(f"Running {name}", flush=True)
        try:
            report["scenarios"][name] = action()
        except (RuntimeError, ValueError, OSError, subprocess.TimeoutExpired) as error:
            report["failures"].append({"scenario": name, "error": str(error)})
            print(f"{name} failed: {error}", file=sys.stderr, flush=True)
        args.output.write_text(json.dumps(report, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")

    def detail_home():
        script = Path(__file__).with_name("measure_detail_home.py")
        with tempfile.TemporaryDirectory() as folder:
            output = Path(folder) / "home.json"
            checked_output([sys.executable, str(script), "--adb", args.adb, "--serial", args.serial,
                            "--expected-avd", avd, "--output", str(output)], timeout=900)
            return json.loads(output.read_bytes())

    def measure(test, filename, options):
        output = adb("shell", "am", "instrument", "-w", "-r", "-e", "class", f"{PACKAGE}.{test}", *options, RUNNER)
        if "OK (1 test)" not in output:
            raise RuntimeError(output)
        return json.loads(adb("exec-out", "run-as", PACKAGE, "cat", f"files/{filename}"))

    run("detailHome", detail_home)
    for name, test, filename, options in CASES:
        run(name, lambda: measure(test, filename, options))
    if report["failures"]:
        return 1
    print(f"Wrote {args.output}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
