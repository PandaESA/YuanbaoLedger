"""Validate a repeated ledger session trace and summarize timing, heaps and PSS."""

import argparse
import json
from collections import Counter
from pathlib import Path
from statistics import median


PHASES = ("detail", "chart", "budget", "monthReport", "png", "csv")
MEMORY = ("managedBytes", "nativeBytes", "pssKiB")
PEAK_FIELDS = ("managedPeakBytes", "nativePeakBytes", "pssPeakKiB")


def summarize(trace):
    events = [json.loads(line) for line in trace.read_bytes().splitlines() if line.strip()]
    if not events:
        raise ValueError("Session trace is empty")
    by_kind = Counter(event["event"] for event in events)
    configuration = events[0]
    rounds = [event for event in events if event["event"] == "round"]
    idle = [event for event in events if event["event"] == "idleAtHome"]
    cleanup = events[-1]
    if (
        configuration["event"] != "configuration"
        or cleanup["event"] != "cleanup"
        or by_kind["verified"] != 1
        or len({event["pid"] for event in events}) != 1
        or len(rounds) != configuration["rounds"]
        or not idle
        or idle[-1]["waitedMs"] != configuration["idleMs"]
    ):
        raise ValueError("Incomplete session, incorrect idle interval or process changed")
    if not all(cleanup[key] for key in ("originalDataPreserved", "selectionRestored", "exportCacheRestoredByApp")):
        raise ValueError("Cleanup or original data verification failed")
    verified = next(event for event in events if event["event"] == "verified")
    fixture = next(event for event in events if event["event"] == "fixture")
    if not verified["sameProcess"] or verified["csvRowsVerified"] != fixture["rows"]:
        raise ValueError("Fixture or export verification is incomplete")
    before_cache = configuration["originalExportCache"]
    for number, sample in enumerate(rounds, 1):
        phases = sample["phases"]
        if (
            sample["round"] != number
            or tuple(phase["phase"] for phase in phases) != PHASES
            or sample["cacheAfterCancel"] != before_cache
            or any(phase["elapsedMs"] <= 0 or phase["heapSamples"] <= 0 or phase["pssSamplesDuring"] <= 0 for phase in phases)
        ):
            raise ValueError(f"Missing phase, sampled readings or cache cleanup in round {number}")
        for export in phases[-2:]:
            if export["snapshotBytes"] <= 0 or export["cacheAtPicker"] != {
                "files": before_cache["files"] + 1, "bytes": before_cache["bytes"] + export["snapshotBytes"]
            }:
                raise ValueError(f"Unexpected export cache in round {number}")
    if any(event["exportCache"] != before_cache for event in [*idle, cleanup]):
        raise ValueError("Export cache changed during idle or cleanup")

    def event(kind):
        return next(row for row in events if row["event"] == kind)

    def memory(row):
        return {key: row[key] for key in MEMORY}

    def medians(rows):
        return {key: median(row[key] for row in rows) for key in MEMORY}

    def phase_stats(index):
        rows = [item["phases"][index] for item in rounds]
        return {
            "elapsedMedianMs": median(row["elapsedMs"] for row in rows),
            "first": {key: rows[0][key] for key in PEAK_FIELDS},
            "peak": {key: max(row[key] for row in rows) for key in PEAK_FIELDS},
        }

    # Use disjoint early and late windows and exclude the first round from the early window.
    window = min(5, (len(rounds) - 1) // 2)
    stats = {
        "rounds": len(rounds),
        "phaseSamples": len(rounds) * len(PHASES),
        "workSpanMs": rounds[-1]["sinceStartMs"] - event("initialSelection")["sinceStartMs"],
        "firstRoundWorkMs": rounds[0]["workMs"],
        "subsequentRoundMedianWorkMs": median(row["workMs"] for row in rounds[1:]),
        "beforeFixture": memory(event("beforeFixture")),
        "firstLedgerSelection": memory(event("initialSelection")["after"]),
        "firstRoundReturnedHome": memory(rounds[0]["returnedHome"]),
        "comparisonRoundsPerWindow": window,
        "lastRoundReturnedHome": memory(rounds[-1]["returnedHome"]),
        "afterIdle": memory(idle[-1]),
        "afterFixtureCleanup": memory(cleanup),
        "phases": {phase: phase_stats(index) for index, phase in enumerate(PHASES)},
        "snapshotBytes": {item["phase"]: item["snapshotBytes"] for item in rounds[0]["phases"][-2:]},
    }
    if window:
        stats["earlyBeforeRound"] = medians([row["phases"][0]["before"] for row in rounds[1:1 + window]])
        stats["lateBeforeRound"] = medians([row["phases"][0]["before"] for row in rounds[-window:]])
    return stats


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("trace", type=Path)
    args = parser.parse_args()
    print(json.dumps(summarize(args.trace), indent=2))


if __name__ == "__main__":
    main()
