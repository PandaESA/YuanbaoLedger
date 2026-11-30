"""Measure report export memory and compare PNG bitmap cleanup paths on a dedicated emulator."""

import argparse
import json
import subprocess
from pathlib import Path
from statistics import median


PACKAGE = "com.yuanbao.ledger"
RUNNER = f"{PACKAGE}.test/androidx.test.runner.AndroidJUnitRunner"
MODES = ("browse", "csv", "png")
PNG_STAGES = ("BEFORE_BITMAP", "BITMAP_CREATED", "BEFORE_ENCODING", "ENCODED", "BEFORE_RECYCLE", "BITMAP_RECYCLED")
CANVAS_CLEANUPS = ("recycle", "detach")


def validate(run, mode, label):
    samples = run["samples"]
    if (
        run["mode"] != mode or run["run"] != label or len(samples) != 4
        or not run["verified"] or run["fixture"]["rows"] != 10_000
        or run["idle"][-1]["waitedMs"] != 30_000
        or not all(run["cleanup"][key] for key in ("originalDataPreserved", "originalSelectionRestored", "cacheRestored"))
    ):
        raise ValueError(f"Incomplete measurement: {label}")
    for index, sample in enumerate(samples, 1):
        action = sample["action"]
        if (
            sample["round"] != index or sample["cacheAfter"] != run["initialCache"]
            or action["pssSamplesDuring"] <= 0 or action["heapSamples"] <= 0
        ):
            raise ValueError(f"Incomplete round {index}: {label}")
        if mode == "browse" and "snapshotReady" in action:
            raise ValueError("Browsing control created an export")
        if mode != "browse" and (action["snapshotBytes"] <= 0 or "afterCancel" not in action):
            raise ValueError(f"Export evidence missing for {label}")
        if mode == "png":
            stages = action["renderer"]
            if (
                tuple(point["stage"] for point in stages) != PNG_STAGES
                or stages[1]["bitmapBytes"] != action["bitmapWidth"] * action["bitmapHeight"] * 4
                or not run["matchesUnobservedPng"]
            ):
                raise ValueError(f"PNG stage evidence missing for {label}")
    if mode == "csv" and run["csvRowsVerified"] != 10_000:
        raise ValueError(f"CSV content verification missing for {label}")


def summarize(runs):
    grouped = {mode: [run for run in runs if run["mode"] == mode] for mode in MODES}
    if any(len(group) != 3 for group in grouped.values()) or len({run["pid"] for run in runs}) != 9:
        raise ValueError("Each workload needs three independent app processes")
    for mode in ("csv", "png"):
        if len({run["snapshotSha256"] for run in grouped[mode]}) != 1:
            raise ValueError(f"{mode} snapshots changed across processes")

    results = {}
    for mode, group in grouped.items():
        first = [run["samples"][0]["action"] for run in group]
        warm = [sample["action"] for run in group for sample in run["samples"][1:]]
        stats = {}
        for label, actions in (("first", first), ("warm", warm)):
            stats[label] = {
                "samples": len(actions),
                "nativePeakIncreaseBytesMedian": median(x["nativePeakBytes"] - x["before"]["nativeBytes"] for x in actions),
                "pssPeakIncreaseKiBMedian": median(x["pssPeakKiB"] - x["before"]["pssKiB"] for x in actions),
            }
        stats["idlePssVsBeforeRoundsKiBMedian"] = median(
            run["idle"][-1]["pssKiB"] - run["beforeRounds"]["pssKiB"] for run in group
        )
        stats["idlePssVsLastHomeKiBMedian"] = median(
            run["idle"][-1]["pssKiB"] - run["samples"][-1]["returnedHome"]["pssKiB"] for run in group
        )
        if mode != "browse":
            stats["nativeAfterCancelVsBeforeBytesMedian"] = median(
                x["afterCancel"]["nativeBytes"] - x["before"]["nativeBytes"] for x in warm
            )
            stats["pssAfterCancelVsBeforeKiBMedian"] = median(
                x["afterCancel"]["pssKiB"] - x["before"]["pssKiB"] for x in warm
            )
            stats["readyMsMedian"] = median(x["readyMs"] for x in warm)
            stats["snapshotBytes"] = warm[0]["snapshotBytes"]
        if mode == "png":
            renderers = [x["renderer"] for x in warm]
            stats["bitmap"] = {
                "width": warm[0]["bitmapWidth"], "height": warm[0]["bitmapHeight"],
                "allocationBytes": renderers[0][1]["bitmapBytes"],
            }
            stats["stageDeltasFromBeforeBitmap"] = {
                stage: {
                    "nativeBytesMedian": median(points[i]["nativeBytes"] - points[0]["nativeBytes"] for points in renderers),
                    "pssKiBMedian": median(points[i]["pssKiB"] - points[0]["pssKiB"] for points in renderers),
                }
                for i, stage in enumerate(PNG_STAGES)
            }
        results[mode] = stats
    return results


def summarize_canvas_release(runs):
    grouped = {cleanup: [r for r in runs if r["canvasCleanup"] == cleanup] for cleanup in CANVAS_CLEANUPS}
    if any(len(group) != 4 for group in grouped.values()) or len({r["pid"] for r in runs}) != 8:
        raise ValueError("Each cleanup path needs four independent app processes")
    if len({(r["reportMonth"], r["achievementDate"], r["snapshotSha256"]) for r in runs}) != 1:
        raise ValueError("The cleanup paths must generate the same report bytes")

    results = {}
    for cleanup, group in grouped.items():
        first = [r["samples"][0]["action"] for r in group]
        warm = [sample["action"] for r in group for sample in r["samples"][1:]]
        stats = {}
        for label, actions in (("first", first), ("warm", warm)):
            stages = [a["renderer"] for a in actions]
            reclaimed = [p[-2]["nativeBytes"] - p[-1]["nativeBytes"] for p in stages]
            stats[label] = {
                "samples": len(actions),
                "nativePeakIncreaseBytesMedian": median(a["nativePeakBytes"] - a["before"]["nativeBytes"] for a in actions),
                "pssPeakIncreaseKiBMedian": median(a["pssPeakKiB"] - a["before"]["pssKiB"] for a in actions),
                "nativeReclaimedAtRecycleBytesMedian": median(reclaimed),
                "nativeReclaimedAtRecycleBytesRange": [min(reclaimed), max(reclaimed)],
                "nativeAfterRecycleVsBeforeBitmapBytesMedian": median(p[-1]["nativeBytes"] - p[0]["nativeBytes"] for p in stages),
                "pssAfterRecycleVsBeforeBitmapKiBMedian": median(p[-1]["pssKiB"] - p[0]["pssKiB"] for p in stages),
                "nativeAfterCancelVsBeforeActionBytesMedian": median(
                    a["afterCancel"]["nativeBytes"] - a["before"]["nativeBytes"] for a in actions
                ),
                "pssAfterCancelVsBeforeActionKiBMedian": median(
                    a["afterCancel"]["pssKiB"] - a["before"]["pssKiB"] for a in actions
                ),
                "readyMsMedian": median(a["readyMs"] for a in actions),
            }
        stats["idleNativeVsBeforeRoundsBytes"] = [
            r["idle"][-1]["nativeBytes"] - r["beforeRounds"]["nativeBytes"] for r in group
        ]
        stats["idlePssVsBeforeRoundsKiB"] = [r["idle"][-1]["pssKiB"] - r["beforeRounds"]["pssKiB"] for r in group]
        results[cleanup] = stats
    return results


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--adb", default="adb")
    parser.add_argument("--serial", required=True)
    parser.add_argument("--expected-avd", default="CsvReadClean")
    parser.add_argument("--output", required=True, type=Path)
    parser.add_argument("--canvas-release", action="store_true", help="compare recycling with and without detaching the Canvas")
    args = parser.parse_args()
    if not args.serial.startswith("emulator-"):
        parser.error("Use the dedicated emulator")

    def adb(*options, allow_failure=False):
        result = subprocess.run([args.adb, "-s", args.serial, *options], capture_output=True,
                                text=True, encoding="utf-8", errors="replace", timeout=180)
        if result.returncode and not allow_failure:
            raise RuntimeError(result.stdout + result.stderr)
        return result.stdout

    names = adb("emu", "avd", "name").splitlines()
    if (
        not names or names[0] != args.expected_avd or adb("shell", "getprop", "ro.build.version.sdk").strip() != "37"
        or adb("shell", "getprop", "sys.boot_completed").strip() != "1"
    ):
        raise RuntimeError("The dedicated API 37 emulator must be fully booted")
    adb("shell", "input", "keyevent", "KEYCODE_WAKEUP")
    adb("shell", "wm", "dismiss-keyguard")
    experiment = "canvas-release" if args.canvas_release else "workloads"
    report = {"experiment": experiment, "avd": names[0], "serial": args.serial, "runs": [], "failures": []}
    args.output.parent.mkdir(parents=True, exist_ok=True)

    def save():
        args.output.write_text(json.dumps(report, ensure_ascii=False, indent=2) + "\n", encoding="utf-8", newline="\n")

    if args.canvas_release:
        tasks = [
            (f"release-{block + 1}-{cleanup}", "png", cleanup)
            for block in range(4) for cleanup in (CANVAS_CLEANUPS if block % 2 == 0 else CANVAS_CLEANUPS[::-1])
        ]
    else:
        tasks = [
            (f"export-{block + 1}-{mode}", mode, "recycle")
            for block in range(3) for mode in MODES[block:] + MODES[:block]
        ]
    for label, mode, cleanup in tasks:
        print(f"Running {label}", flush=True)
        try:
            adb("shell", "am", "force-stop", PACKAGE)
            if adb("shell", "pidof", PACKAGE, allow_failure=True).strip():
                raise RuntimeError("Prior app process is still running")
            output = adb("shell", "am", "instrument", "-w", "-r", "-e", "class",
                         f"{PACKAGE}.LargeLedgerPerformanceTest#compareReportExportMemory",
                         "-e", "baselineRun", label, "-e", "exportMemoryMode", mode,
                         "-e", "exportMemoryCanvas", cleanup, RUNNER)
            if "OK (1 test)" not in output:
                raise RuntimeError(output)
            run = json.loads(adb("exec-out", "run-as", PACKAGE, "cat", f"files/report-export-memory-{label}.json"))
            validate(run, mode, label)
            if run["canvasCleanup"] != cleanup:
                raise ValueError(f"Unexpected cleanup path for {label}")
            report["runs"].append(run)
        except (RuntimeError, ValueError, OSError, subprocess.TimeoutExpired) as error:
            report["failures"].append({"run": label, "error": str(error)})
            print(f"{label}: {error}", flush=True)
        save()
    if report["failures"]:
        return 1
    summarize_experiment = summarize_canvas_release if args.canvas_release else summarize
    report["summary"] = summarize_experiment(report["runs"])
    save()
    print(f"Wrote {args.output}", flush=True)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
