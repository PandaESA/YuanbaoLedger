"""Summarize recorded samples without turning a Debug emulator baseline into a device SLA."""
import argparse
import csv
import json
import math
from pathlib import Path
import statistics


def percentile(values, fraction):
    return sorted(values)[max(0, math.ceil(len(values) * fraction) - 1)] if values else None


def main(args):
    source = json.loads(args.input.read_text(encoding='utf-8'))
    assert source['passed'] and all(run['passed'] and run['originalDataUnchanged'] and run['originalSelectionRestored'] for run in source['runs'])
    groups = {}
    for run in source['runs']:
        for item in run['measurements']:
            groups.setdefault((item['dataset'], item['phase']), []).append(item)
    rows = []
    for (dataset, phase), samples in sorted(groups.items()):
        times = [item['elapsedMs'] for item in samples]
        frames = [value for item in samples if item['frames'] for value in item['frames']['totalDurationMs']]
        missed = sum(item['frames']['missedDeadline'] for item in samples if item['frames'])
        rows.append(dict(dataset=dataset, phase=phase, samples=len(samples),
            medianMs=round(statistics.median(times), 3), p95Ms=round(percentile(times, .95), 3),
            minMs=round(min(times), 3), maxMs=round(max(times), 3),
            maxManagedMiB=round(max(item['sampledPeakManagedBytes'] for item in samples) / 1048576, 3),
            maxNativeMiB=round(max(item['sampledPeakNativeBytes'] for item in samples) / 1048576, 3),
            maxPssMiB=round(max(max(item['before']['pssKiB'], item['after']['pssKiB']) for item in samples) / 1024, 3),
            frameSamples=len(frames), frameP95Ms=round(percentile(frames, .95), 3) if frames else None,
            windowFramesMissedDeadline=missed,
            frameCallbackReportsDropped=sum(item['frames']['callbackReportsDropped'] for item in samples if item['frames'])))
    args.output.mkdir(parents=True, exist_ok=True)
    with (args.output / 'summary.csv').open('w', encoding='utf-8-sig', newline='') as stream:
        writer = csv.DictWriter(stream, fieldnames=list(rows[0])); writer.writeheader(); writer.writerows(rows)
    report = dict(passed=True, runs=len(source['runs']), measurements=sum(len(run['measurements']) for run in source['runs']),
        environment=source['environment'], apkSha256=source['apkSha256'], testApkSha256=source['testApkSha256'],
        datasetDescriptions=source['runs'][0]['datasets'], rows=rows,
        limits=['Debug instrumented emulator, warm app/database, not a Release/device SLA',
                'Median/p95 across finite samples, not a statistical confidence interval',
                'Managed/native heap peaks are 20ms sampled lower bounds; PSS is before/after only',
                'FrameMetrics samples span observed app/dialog windows; exclude first-draw frames; not FPS',
                'CSV validation and PNG decoding occur outside the timed operation',
                'Direct LazyColumn tail jump measures composition/access, not traversal of every row'])
    (args.output / 'summary.json').write_text(json.dumps(report, ensure_ascii=False, indent=2) + '\n', encoding='utf-8')
    lines = ['| Dataset | Operation | n | Median ms | p95 ms | Peak managed MiB | Max PSS MiB |',
             '| --- | --- | ---: | ---: | ---: | ---: | ---: |']
    for row in rows:
        lines.append(f"| {row['dataset']} | {row['phase']} | {row['samples']} | {row['medianMs']} | {row['p95Ms']} | {row['maxManagedMiB']} | {row['maxPssMiB']} |")
    (args.output / 'summary.md').write_text('\n'.join(lines) + '\n', encoding='utf-8')
    print(json.dumps(dict(runs=report['runs'], measurements=report['measurements'], groups=len(rows)), indent=2))


if __name__ == '__main__':
    root = Path(__file__).resolve().parents[1]
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--input', type=Path, default=root / 'docs/large-ledger-performance/raw/results.json')
    parser.add_argument('--output', type=Path, default=root / 'docs/large-ledger-performance')
    main(parser.parse_args())
