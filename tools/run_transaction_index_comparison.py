"""Compare Room transaction indexes on an isolated fixture in the dedicated emulator."""

import argparse
from datetime import datetime, timezone
import hashlib
import json
from pathlib import Path
import statistics
import subprocess

PACKAGE = 'com.yuanbao.ledger'
TEST_CLASS = PACKAGE + '.TransactionIndexPerformanceTest'
REPORT_FILE = 'files/transaction-index-comparison.json'
OPERATIONS = (
    'all', 'month', 'year', 'yearSummaries', 'dayCounts',
    'insertBatch', 'updateDateBatch', 'deleteBatch',
)
ARMS = ('current', 'candidate', 'additive')


def summarize(pairs):
    summaries = []
    for size in (10_000, 50_000):
        dataset = [pair for pair in pairs if pair['rows'] == size]
        assert [pair['pair'] for pair in dataset] == [1, 2, 3]
        operations = {}
        for operation in OPERATIONS:
            paired_ratios = {arm: [] for arm in ARMS[1:]}
            arm_samples = {arm: [] for arm in ARMS}
            for pair in dataset:
                grouped = {arm: {sample['iteration']: sample['elapsedMs'] for sample in pair['samples']
                                if sample['arm'] == arm and sample['operation'] == operation}
                           for arm in arm_samples}
                count = 6 if operation.endswith('Batch') else 4
                assert all(set(values) == set(range(count)) for values in grouped.values())
                for arm, values in grouped.items():
                    arm_samples[arm].extend(values.values())
                for arm, ratios in paired_ratios.items():
                    ratios.extend(grouped[arm][i] / grouped['current'][i] for i in range(count))
            operations[operation] = {'currentMedianMs': round(statistics.median(arm_samples['current']), 3)}
            for arm, ratios in paired_ratios.items():
                operations[operation][arm] = {
                    'pairedSamples': len(ratios),
                    'medianMs': round(statistics.median(arm_samples[arm]), 3),
                    'medianPairedChangePercent': round(100 * (statistics.median(ratios) - 1), 1),
                    'fasterPairs': sum(ratio < 1 for ratio in ratios),
                }
        index_costs = {}
        for arm in ARMS[1:]:
            space = {key: round(statistics.median(pair['spaces'][arm][key] - pair['spaces']['current'][key]
                                                 for pair in dataset))
                     for key in ('totalBytes', 'usedPageBytes', 'freePageBytes')}
            index_costs[arm] = {
                'medianSpaceDeltaBytes': space,
                'indexChangeMedianMs': round(statistics.median(pair['indexChanges'][arm]['ms'] for pair in dataset), 3),
                'indexChangeMedianWalBytes': round(statistics.median(pair['indexChanges'][arm]['walBytes'] for pair in dataset)),
            }
        summaries.append({'rows': size, 'operations': operations, 'indexCosts': index_costs})
    return summaries


def run(args):
    args.output.mkdir(parents=True, exist_ok=True)

    def adb(*command, timeout=60):
        return subprocess.check_output([str(args.adb), '-s', args.serial, *command], timeout=timeout)

    avd = adb('emu', 'avd', 'name').decode().splitlines()[0].strip()
    if not args.serial.startswith('emulator-') or avd != args.expected_avd:
        raise ValueError(f'Expected {args.expected_avd}, got {args.serial} ({avd})')
    for apk in (args.apk, args.test_apk):
        print(adb('install', '-r', str(apk)).decode().strip(), flush=True)
    log_path = args.output / 'instrumentation.txt'
    with log_path.open('wb') as log:
        process = subprocess.run([str(args.adb), '-s', args.serial, 'shell', 'am', 'instrument', '-w', '-r',
            '-e', 'class', TEST_CLASS, PACKAGE + '.test/androidx.test.runner.AndroidJUnitRunner'],
            stdout=log, stderr=subprocess.STDOUT, timeout=1200, check=False)
    if process.returncode or 'OK (1 test)' not in log_path.read_text(encoding='utf-8', errors='replace'):
        raise RuntimeError(f'Index comparison failed. See {log_path}')
    measurements = json.loads(adb('exec-out', 'run-as', PACKAGE, 'cat', REPORT_FILE))
    assert measurements['fixturesRemoved'] and len(measurements['pairs']) == 6
    report = dict(timestamp=datetime.now(timezone.utc).isoformat(), avd=avd, serial=args.serial,
                  apkSha256=hashlib.sha256(args.apk.read_bytes()).hexdigest(),
                  testApkSha256=hashlib.sha256(args.test_apk.read_bytes()).hexdigest(), **measurements)
    report['summary'] = summarize(measurements['pairs'])
    (args.output / 'results.json').write_text(json.dumps(report, ensure_ascii=False, indent=2) + '\n', encoding='utf-8')
    print(json.dumps(report['summary'], indent=2), flush=True)


if __name__ == '__main__':
    root = Path(__file__).resolve().parents[1]
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--serial', required=True)
    parser.add_argument('--expected-avd', default='AndroidLedger_Visual_1114')
    parser.add_argument('--adb', type=Path, default=Path(r'C:\Android\Sdk\platform-tools\adb.exe'))
    parser.add_argument('--apk', type=Path, required=True)
    parser.add_argument('--test-apk', type=Path, required=True)
    parser.add_argument('--output', type=Path, default=root / 'docs/transaction-index-comparison')
    run(parser.parse_args())
