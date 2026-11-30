"""Run opt-in CSV export comparisons on an explicitly identified Android emulator."""

import argparse
import hashlib
import json
import math
from pathlib import Path
import statistics
import subprocess

PACKAGE = "com.yuanbao.ledger"
CLASS = PACKAGE + ".CsvSnapshotReadPerformanceTest"
RUNNER = PACKAGE + ".test/androidx.test.runner.AndroidJUnitRunner"
METHODS = ("FULL_LIST", "CURSOR", "KEYSET")


def summarize(datasets):
    result = {}
    for rows in (10_000, 50_000):
        rounds = [dataset for dataset in datasets if dataset["rows"] == rows]
        assert [dataset["round"] for dataset in rounds] == [1, 2, 3]
        assert all(dataset["target"] == rounds[0]["target"] for dataset in rounds)
        all_samples = [sample for dataset in rounds for sample in dataset["samples"]]
        methods = {}
        for name in METHODS:
            samples = [sample for sample in all_samples if sample["method"] == name]
            assert len(samples) == 12
            elapsed = sorted(sample["elapsedMs"] for sample in samples)
            methods[name] = {
                "samples": len(samples),
                "medianMs": round(statistics.median(elapsed), 3),
                "p95Ms": round(elapsed[math.ceil(len(elapsed) * 0.95) - 1], 3),
                "medianHeapIncreaseMiB": round(statistics.median(
                    sample["combinedHeapDeltaBytes"] for sample in samples) / 2**20, 3),
                "maxHeapIncreaseMiB": round(max(
                    sample["combinedHeapDeltaBytes"] for sample in samples) / 2**20, 3),
            }
        result[str(rows)] = methods
    return result


def run(args):
    def adb(*command, timeout=60):
        return subprocess.check_output([str(args.adb), "-s", args.serial, *command], timeout=timeout)

    avd = adb("emu", "avd", "name").decode().splitlines()[0].strip()
    if not args.serial.startswith("emulator-") or avd != args.expected_avd:
        raise ValueError(f"Expected {args.expected_avd}, got {args.serial} ({avd})")
    print(adb("install", "-r", str(args.apk)).decode().strip(), flush=True)
    print(adb("install", "-r", str(args.test_apk)).decode().strip(), flush=True)
    args.output.mkdir(parents=True, exist_ok=True)
    metadata = {
        "avd": avd,
        "serial": args.serial,
        "apkSha256": hashlib.sha256(args.apk.read_bytes()).hexdigest(),
        "testApkSha256": hashlib.sha256(args.test_apk.read_bytes()).hexdigest(),
    }

    tests = {"csv-read-concurrency": "concurrentEditsKeepOneSnapshot"}
    if not args.concurrency_only:
        tests["csv-read-performance"] = "compareReads"
    for report, test in tests.items():
        log_path = args.output / f"{report}.txt"
        with log_path.open("wb") as log:
            process = subprocess.run([str(args.adb), "-s", args.serial, "shell", "am", "instrument",
                "-w", "-r", "-e", "class", f"{CLASS}#{test}", RUNNER],
                stdout=log, stderr=subprocess.STDOUT, timeout=900, check=False)
        if process.returncode or "OK (1 test)" not in log_path.read_text(encoding="utf-8", errors="replace"):
            raise RuntimeError(f"{test} failed. See {log_path}")
        data = json.loads(adb("exec-out", "run-as", PACKAGE, "cat", f"files/{report}.json"))
        if "datasets" in data:
            data["summary"] = summarize(data["datasets"])
            print(json.dumps(data["summary"], indent=2), flush=True)
        else:
            assert len(data["scenarios"]) == 5
            assert all((scenario["exported"] == scenario["before"]) == scenario["pinned"]
                       for scenario in data["scenarios"])
            print(f"{test}: API {data['api']}, five scenarios passed", flush=True)
        (args.output / f"{report}.json").write_text(
            json.dumps({**metadata, **data}, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--serial", required=True)
    parser.add_argument("--expected-avd", required=True)
    parser.add_argument("--adb", type=Path, default=Path(r"C:\Android\Sdk\platform-tools\adb.exe"))
    parser.add_argument("--apk", type=Path, required=True)
    parser.add_argument("--test-apk", type=Path, required=True)
    parser.add_argument("--output", type=Path, required=True)
    parser.add_argument("--concurrency-only", action="store_true")
    run(parser.parse_args())
