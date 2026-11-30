"""Measure production detail home and an isolated data-path comparison on a dedicated AVD."""

import argparse
import json
import re
import subprocess
from pathlib import Path


PACKAGE = "com.yuanbao.ledger"
TEST_CLASS = f"{PACKAGE}.DetailHomePerformanceTest"
RUNNER = f"{PACKAGE}.test/androidx.test.runner.AndroidJUnitRunner"


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--adb", default="adb")
    parser.add_argument("--serial", required=True)
    parser.add_argument("--expected-avd", default="CsvReadClean")
    parser.add_argument("--output", type=Path, required=True)
    args = parser.parse_args()

    def adb(*command, allow_failure=False):
        result = subprocess.run(
            [args.adb, "-s", args.serial, *command],
            capture_output=True, text=True, encoding="utf-8", errors="replace", timeout=60,
        )
        if result.returncode and not allow_failure:
            raise RuntimeError(result.stdout + result.stderr)
        return result.stdout

    def instrument(test, *options):
        output = adb("shell", "am", "instrument", "-w", "-r", "-e", "class", f"{TEST_CLASS}#{test}",
                     *options, RUNNER)
        if "OK (1 test)" not in output:
            raise RuntimeError(output)

    def app_json(name):
        return json.loads(adb("exec-out", "run-as", PACKAGE, "cat", f"files/{name}"))

    def stop():
        adb("shell", "am", "force-stop", PACKAGE)
        if adb("shell", "pidof", PACKAGE, allow_failure=True).strip():
            raise RuntimeError("The prior app process is still running")

    def fixture_present():
        marker = "files/detail-home-fixture.json"
        return adb("shell", "run-as", PACKAGE, "ls", marker, allow_failure=True).strip() == marker

    def system_cold_launch():
        stop()
        output = adb("shell", "am", "start", "-W", "-n", f"{PACKAGE}/.MainActivity")
        reported_state = re.search(r"^LaunchState:\s+(\w+)", output, re.MULTILINE)
        # Android 9 does not print LaunchState. The verified stop and the new PID establish a process-cold launch.
        if "Status: ok" not in output or (
            reported_state.group(1) != "COLD" if reported_state else api != 28
        ):
            raise RuntimeError(output)
        return {
            "launchState": "COLD",
            "launchStateEvidence": "system-and-pid" if reported_state else "verified-stop-and-pid",
            "totalTimeMs": int(re.search(r"^TotalTime:\s+(\d+)", output, re.MULTILINE).group(1)),
            "waitTimeMs": int(re.search(r"^WaitTime:\s+(\d+)", output, re.MULTILINE).group(1)),
            "pid": int(adb("shell", "pidof", PACKAGE).strip()),
        }

    avd = adb("emu", "avd", "name").splitlines()[0]
    if avd != args.expected_avd:
        raise RuntimeError(f"Expected dedicated AVD {args.expected_avd}, found {avd}")
    if adb("shell", "getprop", "sys.boot_completed").strip() != "1":
        raise RuntimeError("The emulator has not completed booting")
    api = int(adb("shell", "getprop", "ro.build.version.sdk").strip())
    adb("shell", "input", "keyevent", "KEYCODE_WAKEUP")
    adb("shell", "wm", "dismiss-keyguard")
    if fixture_present():
        raise RuntimeError("Clean up the previous detail home fixture before starting a new run")

    args.output.parent.mkdir(parents=True, exist_ok=True)
    result = {
        "avd": avd,
        "api": api,
        "systemColdStarts": [],
        "instrumentedNavigation": [],
    }
    instrument("compareHomeReads")
    result["reads"] = app_json("detail-home-reads.json")
    stop()
    try:
        instrument("prepareHomeFixture")
        for round_number in range(1, 7):
            launch = system_cold_launch()
            stop()
            options = ("-e", "homeWarmActivity", "true") if api == 28 else ()
            instrument("measureColdHomeAndSwitches", "-e", "homeRun", str(round_number), *options)
            navigation = app_json(f"detail-home-navigation-{round_number}.json")
            if navigation["round"] != round_number or navigation["pid"] == launch["pid"]:
                raise RuntimeError("Unexpected sample or reused app process")
            if api == 28 and "warmActivityStartup" not in navigation:
                raise RuntimeError("Missing same-process activity restart")
            result["systemColdStarts"].append(launch)
            result["instrumentedNavigation"].append(navigation)
        pids = {sample["pid"] for sample in result["systemColdStarts"] + result["instrumentedNavigation"]}
        if len(pids) != 12 or not result["instrumentedNavigation"][-1]["immediateRecordVerified"]:
            raise RuntimeError("Cold process isolation or immediate record verification failed")
    finally:
        if fixture_present():
            stop()
            instrument("removeHomeFixture")
            result["dataProtection"] = app_json("detail-home-audit.json")
    args.output.write_text(json.dumps(result, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    print(f"Wrote {args.output}")


if __name__ == "__main__":
    main()
