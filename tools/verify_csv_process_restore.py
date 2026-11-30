"""Verify real CSV picker rotation and background-process restoration on the dedicated AVD."""
import argparse
from contextlib import contextmanager
import csv
import hashlib
import io
import json
from pathlib import Path
import re
import shutil
import sys
import time
from verify_report_process_restore import Audit, PACKAGE

FIXTURE_TEST = PACKAGE + '.CsvProcessRestoreFixture#manageFixture'
RUNNER = PACKAGE + '.test/androidx.test.runner.AndroidJUnitRunner'


class CsvAudit(Audit):
    fixture = None

    def manage_fixture(self, action, kind):
        output = self.adb(
            'shell', 'am', 'instrument', '-w', '-r', '-e', 'class', FIXTURE_TEST,
            '-e', 'csvProcessFixture', action, '-e', 'csvProcessTag', self.tag,
            '-e', 'exportFixtureKind', kind, RUNNER,
        ).decode('utf-8')
        matches = re.findall(r'^INSTRUMENTATION_RESULT: csvProcessFixture=(\{.*\})\r?$', output, re.M)
        assert len(matches) == 1 and 'OK (1 test)' in output, output
        return json.loads(matches[0])

    @contextmanager
    def seeded_fixture(self, kind):
        avd = self.adb('emu', 'avd', 'name').decode().splitlines()[0].strip()
        assert self.args.serial.startswith('emulator-') and avd == self.args.expected_avd, (self.args.serial, avd)
        try:
            self.fixture = self.manage_fixture('seed', kind)
            print(f"Prepared {self.fixture['rows']} {kind} fixture rows.", flush=True)
            yield
        finally:
            self.fixture_cleanup = self.manage_fixture('cleanup', kind)
            if self.fixture is not None:
                cleanup = self.fixture_cleanup
                assert cleanup['markerFound'] and cleanup['removedLedgers'] == 2, cleanup
                assert cleanup['restoredLedgerId'] == self.fixture['originalLedgerId'], cleanup

    def paged_fixture(self):
        return self.seeded_fixture('csv')

    def run(self):
        if not self.args.paged_fixture:
            return super().run()
        with self.paged_fixture():
            super().run()
        result_path = self.output / 'results.json'
        result = json.loads(result_path.read_text(encoding='utf-8'))
        result.update(fixture=self.fixture, fixture_cleanup=self.fixture_cleanup)
        result_path.write_text(json.dumps(result, ensure_ascii=False, indent=2) + '\n', encoding='utf-8')

    def snapshots(self):
        return set(self.shell(f'run-as {PACKAGE} ls cache/csv_exports').splitlines())

    def validate_csv(self, content):
        records = list(csv.reader(io.StringIO(content.decode('utf-8'), newline='')))
        assert records and records[0] == ['日期', '类型', '类别', '金额', '备注']
        rows = records[1:]
        assert all(len(row) == 5 for row in rows)
        if self.fixture is not None:
            page = self.fixture['pageSize']
            assert len(rows) == self.fixture['rows'] > 2 * page
            assert len(content) == self.fixture['bytes']
            assert hashlib.sha256(content).hexdigest() == self.fixture['sha256'], 'Paged CSV differs from the full-query reference'
            assert rows[page - 1][4] == f'账单-{page}'
            assert rows[page] == ['2026-01-01', '支出', '跨页支出', '12345678901234.56',
                                  f'账单-{page + 1},"跨页"\n第二行😀']
            assert rows[page * 2 - 1][4] == f'账单-{page * 2}'
            assert rows[page * 2][4] == f'账单-{page * 2 + 1}'
            assert [row[4] for row in rows[-2:]] == ['同日较早创建', '跨年较早账单']
            assert all(row[4] != '其他账本不得导出' for row in rows)
        return len(rows)

    def case(self, mode):
        print('Running CSV ' + mode + ': rotate picker, terminate background process, return result.', flush=True)
        self.shell('settings put system user_rotation 0')
        self.shell('am force-stop ' + PACKAGE)  # Setup only; actual process restoration uses am kill.
        self.shell('am start -W -n ' + PACKAGE + '/.MainActivity')
        for _ in range(12):
            if self.find(self.tree(), description='我的列表') is not None:
                break
            self.tap(self.node(description='我的'))
            time.sleep(.6)
        self.node(description='我的列表')
        self.tap(self.node(text='设置'))
        self.node(description='设置列表')
        self.shell(f'run-as {PACKAGE} mkdir -p cache/csv_exports')
        before = self.snapshots()
        self.tap(self.node(text='数据导出'))
        self.picker()
        pending = self.snapshots() - before
        assert len(pending) == 1, pending
        source = 'cache/csv_exports/' + pending.pop()
        assert re.fullmatch(r'cache/csv_exports/ledger-[\w-]+\.csv', source)
        self.owned_snapshots.add(source)
        original = self.adb('exec-out', 'run-as', PACKAGE, 'cat', source)
        original_hash = hashlib.sha256(original).hexdigest()
        rows = self.validate_csv(original)
        self.select_downloads()
        self.shell('settings put system user_rotation 1')
        self.wait('landscape CSV picker', self._is_landscape)
        self.screenshot(mode + '-picker-landscape')
        marker = 'ledger-csv-lifecycle-' + self.tag + '-' + mode
        edit = self.wait('filename', lambda: next((n for n in self.tree().iter('node') if n.get('class') == 'android.widget.EditText'), None))
        self.tap(edit)
        self.shell('input text _' + marker + '.csv')
        if 'mInputShown=true' in self.shell('dumpsys input_method'):
            self.shell('input keyevent KEYCODE_BACK')
        self.wait('keyboard hidden', lambda: 'mInputShown=true' not in self.shell('dumpsys input_method'))
        self.picker()
        edit = next(n for n in self.tree().iter('node') if n.get('class') == 'android.widget.EditText')
        filename = edit.get('text')
        if not filename.lower().endswith('.csv'):
            filename += '.csv'
        assert marker in filename
        assert '/' not in filename and '\\' not in filename
        assert filename not in self.shell('ls -1 /sdcard/Download').splitlines()
        remote = '/sdcard/Download/' + filename
        self.owned_downloads.add(remote)
        task = self.resumed_activity()
        assert task and 'documentsui/' in task['component'], task
        old_pid, method = self.kill_background()
        assert self.resumed_activity() == task, 'DocumentsUI task changed during the background process termination'
        if mode == 'save':
            save = self.wait('native save button', lambda: next((n for n in self.tree().iter('node')
                             if n.get('resource-id') == 'android:id/button1' and n.get('enabled') == 'true'), None))
            self.tap(save)
            self.node(text='账单已导出')
        else:
            self.cancel_picker()
            self.node(text='已取消导出')
        new_pid = self.pid()
        assert re.fullmatch(r'\d+', new_pid) and new_pid != old_pid
        self.node(description='设置列表')
        assert self.node(text='数据导出').get('enabled') == 'true'
        assert not (self.snapshots() - before), 'Temporary CSV or duplicate export remained after return'
        self.screenshot(mode + '-restored-settings')
        result = {'mode': mode, 'format': 'CSV', 'pid_before': old_pid, 'pid_after': new_pid,
                  'kill_method': method, 'original_task': task, 'same_system_task': True, 'old_pid_disappeared': True,
                  'stopped_with_saved_state': True, 'pending_csv_sha256': original_hash, 'pending_csv_removed': True,
                  'data_rows': rows, 'pending_csv_bytes': len(original), 'settings_and_feedback_visible': True,
                  'export_button_enabled': True}
        if mode == 'save':
            destination = self.output / 'saved-records.csv'
            self.adb('pull', remote, str(destination))
            data = destination.read_bytes()
            assert data == original, 'Downloads CSV bytes differ from the snapshot read before process death'
            result.update(saved_csv_sha256=hashlib.sha256(data).hexdigest(), saved_csv_bytes=len(data), destination_created=True)
        else:
            assert filename not in self.shell('ls -1 /sdcard/Download').splitlines()
            result['destination_created'] = False
        print(json.dumps(result, ensure_ascii=False), flush=True)
        return result


if __name__ == '__main__':
    sys.stdout.reconfigure(encoding='utf-8')
    sys.stderr.reconfigure(encoding='utf-8')
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--serial', required=True)
    parser.add_argument('--expected-avd', default='AndroidLedger_Visual_1114')
    parser.add_argument('--adb', type=Path, default=shutil.which('adb') or r'C:\Android\Sdk\platform-tools\adb.exe')
    parser.add_argument('--output', type=Path, default=Path(__file__).resolve().parents[1] / 'app/build/reports/csv-lifecycle')
    parser.add_argument('--paged-fixture', action='store_true', help='Seed and clean isolated ledgers using the installed androidTest APK.')
    CsvAudit(parser.parse_args()).run()
