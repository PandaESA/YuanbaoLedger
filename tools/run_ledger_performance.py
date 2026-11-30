"""Run the opt-in Android large-ledger harness on the existing dedicated emulator.

Build both APKs with -PperformanceBaseline=true first. Only synthetic ledgers are
inserted; the harness verifies/restores the original business rows and selection.
"""
import argparse
from datetime import datetime, timezone
import hashlib
import json
from pathlib import Path
import subprocess
import time

PACKAGE = 'com.yuanbao.ledger'
CLASS = PACKAGE + '.LargeLedgerPerformanceTest'


def main(args):
    output = args.output.resolve()
    output.mkdir(parents=True, exist_ok=True)

    def adb(*values, timeout=60):
        return subprocess.check_output([str(args.adb), '-s', args.serial, *values], timeout=timeout)

    avd = adb('emu', 'avd', 'name').decode().splitlines()[0].strip()
    assert args.serial.startswith('emulator-') and avd == args.expected_avd, (args.serial, avd)
    for apk in (args.apk, args.test_apk):
        assert apk.is_file(), apk
        print(adb('install', '-r', str(apk)).decode().strip(), flush=True)
    runs = []
    for index in range(1, args.runs + 1):
        label = f'run{index}'
        print('Measuring ' + label, flush=True)
        adb('shell', 'am', 'force-stop', PACKAGE)
        log = output / f'{label}-instrumentation.txt'
        with log.open('wb') as stream:
            process = subprocess.Popen([str(args.adb), '-s', args.serial, 'shell', 'am', 'instrument', '-w', '-r',
                '-e', 'class', CLASS, '-e', 'baselineRun', label, '-e', 'baselineRepeats', str(args.repeats),
                PACKAGE + '.test/androidx.test.runner.AndroidJUnitRunner'], stdout=stream, stderr=subprocess.STDOUT)
            deadline = time.monotonic() + 1800
            while process.poll() is None:
                if time.monotonic() > deadline:
                    process.terminate()
                    raise TimeoutError('Performance instrumentation exceeded 30 minutes; inspect the device before retrying')
                time.sleep(1)
        remote = f'files/performance-baseline/{label}.json'
        data = adb('exec-out', 'run-as', PACKAGE, 'cat', remote)
        (output / f'{label}.json').write_bytes(data)
        result = json.loads(data)
        assert process.returncode == 0 and 'OK (1 test)' in log.read_text(encoding='utf-8', errors='replace'), log
        assert result.get('passed') and result.get('originalDataUnchanged') and result.get('originalSelectionRestored'), result
        assert result.get('harnessVersion') == 2, 'Use the final harness with verification outside timed navigation'
        assert len(result['datasets']) == 4 and all(item['rows'] >= 1000 for item in result['datasets'])
        runs.append(result)
        print(label + ': passed, ' + str(len(result['measurements'])) + ' samples; original data preserved', flush=True)
    environment = {name: adb('shell', *command).decode().strip() for name, command in {
        'size': ['wm', 'size'], 'density': ['wm', 'density'], 'fontScale': ['settings', 'get', 'system', 'font_scale'],
        'sdk': ['getprop', 'ro.build.version.sdk'], 'webview': ['dumpsys', 'webviewupdate']}.items()}
    report = dict(timestamp=datetime.now(timezone.utc).isoformat(), avd=avd, serial=args.serial,
        apkSha256=hashlib.sha256(args.apk.read_bytes()).hexdigest(),
        testApkSha256=hashlib.sha256(args.test_apk.read_bytes()).hexdigest(),
        environment=environment, runs=runs, passed=True)
    (output / 'results.json').write_text(json.dumps(report, ensure_ascii=False, indent=2) + '\n', encoding='utf-8')


if __name__ == '__main__':
    root = Path(__file__).resolve().parents[1]
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--serial', required=True)
    parser.add_argument('--expected-avd', default='AndroidLedger_Visual_1114')
    parser.add_argument('--adb', type=Path, default=Path(r'C:\Android\Sdk\platform-tools\adb.exe'))
    parser.add_argument('--apk', type=Path, required=True)
    parser.add_argument('--test-apk', type=Path, required=True)
    parser.add_argument('--output', type=Path, default=root / 'docs/large-ledger-performance/raw')
    parser.add_argument('--runs', type=int, choices=range(1, 6), default=3)
    parser.add_argument('--repeats', type=int, choices=range(1, 11), default=5)
    main(parser.parse_args())
