"""Exercise actual write-time process death against the independent test documents provider.

Install both debug APKs. Only the named dedicated AVD is accepted. Fixture files
belong to the test APK; no database reset or user-document cleanup is performed.
"""
import argparse
from contextlib import nullcontext
from datetime import datetime, timezone
import hashlib
import json
from pathlib import Path
import re
import shlex
import shutil
import struct
import sys
import time
import traceback
import xml.etree.ElementTree as ET
from verify_csv_process_restore import BACKUP_ACTION, BACKUP_SAVED, CsvAudit
from verify_report_process_restore import Audit, PACKAGE

CONTROL = 'content://com.yuanbao.ledger.test.export-control'
PROVIDER_PROCESS = 'com.yuanbao.ledger.test:export_documents'
CHECKPOINTS = 'no_backup/export-writes'


def png_dimensions(data):
    assert data.startswith(b'\x89PNG\r\n\x1a\n\x00\x00\x00\rIHDR')
    assert data.endswith(b'\x00\x00\x00\x00IEND\xaeB\x60\x82')
    width, height = struct.unpack_from('>II', data, 16)
    assert width == 1080 and height > 0
    return {'width': width, 'height': height}


class WriteAudit(Audit):
    csv_fixture = None
    report_fixture = None

    def csv_fixture_scope(self):
        assert 'csv' in self.args.formats, 'The CSV fixture requires --formats csv'
        self.csv_fixture = CsvAudit(self.args)
        if self.args.ledger_backup:
            assert self.args.formats == ['csv'], 'The v2 backup audit requires only --formats csv'
            return self.csv_fixture.seeded_fixture('backup')
        return self.csv_fixture.paged_fixture()

    def export_action(self, format):
        if format == 'png':
            return '保存图片'
        return BACKUP_ACTION if self.args.ledger_backup else '数据导出'

    def saved_feedback(self, format):
        if format == 'png':
            return '报告图片已保存'
        return BACKUP_SAVED if self.args.ledger_backup else '账单已导出'

    def control(self, method, arg=None, abort=False):
        command = 'content call --uri ' + CONTROL + ' --method ' + shlex.quote(method)
        if arg is not None:
            command += ' --arg ' + shlex.quote(arg)
        if abort:
            command += ' --extra abort:b:true'
        result = self.shell(command)
        assert 'json=' in result, result

    def documents(self):
        output = self.shell('content query --uri ' + CONTROL)
        return json.loads(output.split('json=', 1)[1])['documents']

    def document(self, identity):
        return next(d for d in self.documents() if d['id'] == identity)

    def choose_root(self, title):
        def drawer(tree):
            return next((n for n in tree.iter('node') if n.get('resource-id', '').endswith(':id/roots_list')), None)

        def selected():
            tree = self.tree()
            return drawer(tree) is None and self.find(tree, text=title) is not None

        def entry():
            roots = drawer(self.tree())
            return self.find(roots, text=title) if roots is not None else None

        if selected():
            return
        tree = self.tree()
        toggle = self.find(tree, description='Show roots')
        if toggle is None:
            toggle = self.find(tree, description='显示根目录')
        assert toggle is not None, 'Missing storage navigation'
        self.tap(toggle)
        self.tap(self.wait('storage root ' + title, entry))
        self.wait('test document provider selected', selected)

    def save_to_provider(self):
        self.choose_root('Ledger test exports')
        button = self.wait('save button', lambda: next((n for n in self.tree().iter('node')
                           if n.get('resource-id') == 'android:id/button1' and n.get('enabled') == 'true'), None))
        self.tap(button)

    def confirm_populated_report(self):
        fixture = self.report_fixture.fixture
        income = fixture['incomeInFen']
        expense = fixture['expenseInFen']
        month = int(fixture['month'].split('-')[1])
        amounts = {f'¥{amount // 100}.{amount % 100:02d}' for amount in (income, expense, income - expense)}
        expected = {fixture['ledgerName'], f'{month}月账单'} | amounts
        self.wait('selected report fixture and totals', lambda: expected <= {n.get('text') for n in self.tree().iter('node')})

    def open_export(self, format):
        self.shell('am force-stop ' + PACKAGE)  # Setup only, never the process-death check.
        self.shell('am start -W -n ' + PACKAGE + '/.MainActivity')
        label = '我的' if format == 'csv' else '发现'
        inventory = '我的列表' if format == 'csv' else '发现列表'
        for _ in range(12):
            if self.find(self.tree(), description=inventory) is not None:
                break
            self.tap(self.node(description=label))
            time.sleep(.5)
        self.node(description=inventory)
        if format == 'csv':
            self.tap(self.node(text='设置'))
            self.node(description='设置列表')
            self.tap(self.node(text=self.export_action(format)))
        else:
            self.tap(self.node(text='账单'))
            if self.report_fixture is not None:
                self.confirm_populated_report()
            self.tap(self.scroll_to_export())
        self.picker()

    def cache_missing(self, source):
        test = 'test ! -e ' + shlex.quote(source) + '; echo $?'
        return self.shell(f'run-as {PACKAGE} sh -c ' + shlex.quote(test)) == '0'

    def owned_file(self, directory, before, pattern):
        added = set(self.shell(f'run-as {PACKAGE} ls ' + directory).splitlines()) - before
        assert len(added) == 1, added
        name = added.pop()
        assert re.fullmatch(pattern, name), name
        path = f'{directory}/{name}'
        self.owned_snapshots.add(path)
        return path

    def checkpoint(self, path, target):
        value = json.loads(self.shell(f'run-as {PACKAGE} cat ' + shlex.quote(path)))
        assert value['version'] == 1 and value['destination'] == target['uri'], value
        return value['result']

    def same_bytes(self, target, original, source_hash):
        assert target['exists'] and not target['deleted'] and target['active'] == 0, target
        assert target['size'] == len(original) and target['sha256'] == source_hash, target
        assert re.fullmatch(r'doc-[0-9a-f-]+', target['id'])
        data = self.adb('exec-out', 'run-as', PACKAGE + '.test', 'cat', 'files/export-fixtures/' + target['id'])
        assert data == original, 'Provider file differs from the snapshot read before process death'

    def retry(self, format, action, success, original, source_hash, old_document, directory):
        before = set(self.shell(f'run-as {PACKAGE} ls ' + directory).splitlines())
        checkpoints = set(self.shell(f'run-as {PACKAGE} ls ' + CHECKPOINTS).splitlines())
        self.tap(self.node(text=action))
        self.picker()
        pattern = r'ledger-[\w.-]+\.csv' if format == 'csv' else r'monthly-[\w.-]+\.png'
        source = self.owned_file(directory, before, pattern)
        assert self.adb('exec-out', 'run-as', PACKAGE, 'cat', source) == original
        self.save_to_provider()
        self.node(text=success)
        self.wait('retry source cleaned', lambda: self.cache_missing(source))
        targets = [target for target in self.documents() if target['id'] != old_document['id']]
        assert len(targets) == 1
        target = targets[0]
        checkpoint = self.owned_file(CHECKPOINTS, checkpoints, r'[0-9a-f]{64}\.json')
        assert self.checkpoint(checkpoint, target) == 'SUCCESS'
        self.same_bytes(target, original, source_hash)
        assert target['opens'] == target['releases'] == 1
        assert self.document(old_document['id']) == old_document
        assert self.node(text=action).get('enabled') == 'true'
        return target

    def case(self, format, mode):
        print(f'Writing {format}/{mode}', flush=True)
        self.shell('settings put system user_rotation 0')
        self.control('reset')
        self.control('arm', 'pause')
        directory = 'cache/csv_exports' if format == 'csv' else 'cache/monthly_reports'
        # Track only the new snapshot; stale cache files are never removed by this script.
        self.shell(f'run-as {PACKAGE} mkdir -p {directory}')
        self.shell(f'run-as {PACKAGE} mkdir -p {CHECKPOINTS}')
        before = set(self.shell(f'run-as {PACKAGE} ls {directory}').splitlines())
        checkpoints = set(self.shell(f'run-as {PACKAGE} ls {CHECKPOINTS}').splitlines())
        self.open_export(format)
        pattern = r'ledger-[\w.-]+\.csv' if format == 'csv' else r'monthly-[\w.-]+\.png'
        report = self.report_fixture.fixture if format == 'png' and self.report_fixture is not None else None
        if report is not None:
            pattern = r'monthly-' + re.escape(report['month']) + r'-[\w.-]+\.png'
        source = self.owned_file(directory, before, pattern)
        original = self.adb('exec-out', 'run-as', PACKAGE, 'cat', source)
        source_size = len(original)
        source_hash = hashlib.sha256(original).hexdigest()
        rows = self.csv_fixture.validate_csv(original) if format == 'csv' and self.csv_fixture is not None else None
        image = png_dimensions(original) if format == 'png' else None
        if report is not None:
            rows = report['rows']
        self.save_to_provider()
        def blocked():
            docs = self.documents()
            return docs[0] if len(docs) == 1 and docs[0]['blocked'] else False
        partial = self.wait('provider holds a real partial write', blocked)
        identity = partial['id']
        assert 0 < partial['size'] < source_size, (partial, source_size)
        assert partial['active'] == partial['opens'] == 1 and partial['writes'] == 1, partial
        checkpoint = self.owned_file(CHECKPOINTS, checkpoints, r'[0-9a-f]{64}\.json')
        assert self.checkpoint(checkpoint, partial) == 'WRITING'
        self.node(text='正在保存…')
        self.screenshot(f'{format}-{mode}-blocked')
        task = self.resumed_activity()
        assert task and task['component'] == PACKAGE + '/.MainActivity', task
        old_pid = self.pid()
        provider_pid = self.shell('pidof ' + PROVIDER_PROCESS)
        assert re.fullmatch(r'\d+', old_pid) and re.fullmatch(r'\d+', provider_pid) and old_pid != provider_pid
        app_uid = self.shell(f'run-as {PACKAGE} id -u')
        provider_uid = self.shell(f'run-as {PACKAGE}.test id -u')
        assert app_uid.isdecimal() and provider_uid.isdecimal() and app_uid != provider_uid
        self.shell('input keyevent KEYCODE_HOME')
        self.wait('app is background', lambda: (self.resumed_activity() or task)['component'] != task['component'])
        self.wait('MainActivity stopped with saved task state', self.stopped_with_state)
        if mode in ('completed', 'failed'):
            self.control('release', identity, abort=mode == 'failed')
            self.wait('writer finished while app remains stopped', lambda: self.cache_missing(source))
        kill_method = 'am kill'
        self.shell('am kill ' + PACKAGE)
        # Recent top-activity grace can make am kill a no-op. SIGKILL under the
        # debug app's own UID kills that exact process without force-stopping its task.
        if self.pid():
            assert self.pid() == old_pid
            kill_method = 'run-as SIGKILL'
            self.shell(f'run-as {PACKAGE} kill -9 {old_pid}')
        if mode in ('interrupted', 'missing'):
            # A FUSE write may keep the dying task visible until the provider replies.
            # Release only after am kill has signalled it; never force-stop this task.
            self.control('release', identity, abort=True)
        self.wait('target process terminated', lambda: not self.pid(), timeout=15)
        assert self.shell('pidof ' + PROVIDER_PROCESS) == provider_pid
        if mode in ('interrupted', 'missing'):
            self.wait('old descriptor released', lambda: self.document(identity)['active'] == 0)
            if mode == 'missing':
                self.shell(f'run-as {PACKAGE} rm ' + shlex.quote(source))  # Exactly this test's private snapshot.
        checkpoint_at_death = self.checkpoint(checkpoint, partial)
        assert checkpoint_at_death == {'completed': 'SUCCESS', 'failed': 'FAILED'}.get(mode, 'WRITING')
        assert self.cache_missing(source) == (mode != 'interrupted')
        self.shell('am start -W --activity-reorder-to-front -n ' + PACKAGE + '/.MainActivity')
        self.wait('original application task resumed', lambda: self.resumed_activity() == task)
        action = self.export_action(format)
        success = self.saved_feedback(format)
        failure = '导出失败，请重试' if format == 'csv' else '保存失败，请重试'
        expected = success if mode in ('interrupted', 'completed') else failure
        self.node(text=expected)
        new_pid = self.pid()
        assert re.fullmatch(r'\d+', new_pid) and new_pid != old_pid
        self.node(description='设置列表' if format == 'csv' else '单月报告列表')
        self.wait('private snapshot cleaned', lambda: self.cache_missing(source))
        self.wait('provider descriptor closed', lambda: self.document(identity)['active'] == 0)
        result = self.document(identity)
        if mode in ('interrupted', 'completed'):
            self.same_bytes(result, original, source_hash)
        else:
            assert result['deleted'] and not result['exists'], result
        assert result['opens'] == result['releases'] == (2 if mode == 'interrupted' else 1), result
        outcome = self.checkpoint(checkpoint, partial)
        assert outcome == ('SUCCESS' if mode in ('interrupted', 'completed') else 'FAILED')
        assert self.node(text=action).get('enabled') == 'true'
        self.screenshot(f'{format}-{mode}-restored')
        retried = self.retry(format, action, success, original, source_hash, result, directory) if mode in ('failed', 'missing') else None
        evidence = {'format': 'v2 backup' if format == 'csv' and self.args.ledger_backup else format,
                    'mode': mode, 'pid_before': old_pid, 'pid_after': new_pid, 'provider_pid': provider_pid, 'kill_method': kill_method, 'stopped_with_saved_state': True,
                    'task': task, 'same_task': True, 'old_pid_disappeared': True, 'app_uid': int(app_uid), 'provider_uid': int(provider_uid),
                    'checkpoint_at_death': checkpoint_at_death, 'checkpoint_after_restore': outcome,
                    'source_sha256': source_hash, 'source_bytes': source_size, 'partial_bytes': partial['size'],
                    'data_rows': rows, 'image': image, 'target': result, 'retry_target': retried, 'snapshot_removed': True,
                    'feedback': expected, 'export_button_enabled': True, 'passed': True}
        print(json.dumps(evidence, ensure_ascii=False), flush=True)
        return evidence

    def run(self):
        avd = self.adb('emu', 'avd', 'name').decode().splitlines()[0].strip()
        assert self.args.serial.startswith('emulator-') and avd == self.args.expected_avd
        settings = {key: self.shell('settings get system ' + key) for key in ('accelerometer_rotation', 'user_rotation')}
        cases = []
        fixture_scope = nullcontext()
        if self.args.paged_fixture or self.args.ledger_backup:
            fixture_scope = self.csv_fixture_scope()
        elif self.args.populated_report:
            assert 'png' in self.args.formats, 'The populated report fixture requires PNG'
            self.report_fixture = CsvAudit(self.args)
            fixture_scope = self.report_fixture.seeded_fixture('report')
        try:
            with fixture_scope:
                self.shell('settings put system accelerometer_rotation 0')
                try:
                    for format in self.args.formats:
                        for mode in self.args.modes:
                            cases.append(self.case(format, mode))
                except Exception:
                    traceback.print_exc()
                    (self.output / 'failure-processes.txt').write_text(
                        self.shell('dumpsys activity processes'), encoding='utf-8')
                    self.screenshot('failure')
                    (self.output / 'failure.xml').write_bytes(ET.tostring(self.tree(), encoding='utf-8'))
                    raise
                finally:
                    # Fixture cleanup runs its own instrumentation in the app's process.
                    self.control('release', abort=True)
        finally:
            try:
                self.control('reset')
                assert not self.documents(), 'Test provider cleanup left documents'
            finally:
                try:
                    for key, value in settings.items():
                        self.shell('settings delete system ' + key if value == 'null' else 'settings put system ' + key + ' ' + value)
                finally:
                    self.clean_temporary_files()
        results = {'timestamp': datetime.now(timezone.utc).isoformat(), 'avd': avd, 'serial': self.args.serial,
                   'api': self.shell('getprop ro.build.version.sdk'), 'cases': cases, 'passed': True}
        if self.csv_fixture is not None:
            results.update(fixture=self.csv_fixture.fixture, fixture_cleanup=self.csv_fixture.fixture_cleanup)
        if self.report_fixture is not None:
            results.update(report_fixture=self.report_fixture.fixture, report_fixture_cleanup=self.report_fixture.fixture_cleanup)
        (self.output / 'results.json').write_text(json.dumps(results, ensure_ascii=False, indent=2) + '\n', encoding='utf-8')


if __name__ == '__main__':
    sys.stdout.reconfigure(encoding='utf-8'); sys.stderr.reconfigure(encoding='utf-8')
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--serial', required=True)
    parser.add_argument('--expected-avd', default='AndroidLedger_Visual_1114')
    parser.add_argument('--adb', type=Path, default=shutil.which('adb') or r'C:\Android\Sdk\platform-tools\adb.exe')
    parser.add_argument('--output', type=Path, default=Path(__file__).resolve().parents[1] / 'app/build/reports/export-write-interruption')
    parser.add_argument('--formats', nargs='+', choices=['csv','png'], default=['csv','png'])
    parser.add_argument('--modes', nargs='+', choices=['interrupted','completed','failed','missing'], default=['interrupted','completed','failed','missing'])
    fixtures = parser.add_mutually_exclusive_group()
    fixtures.add_argument('--paged-fixture', action='store_true', help='Seed the same isolated paged ledger used by the CSV picker audit.')
    fixtures.add_argument('--populated-report', action='store_true', help='Seed month-report income and expenses in an isolated ledger.')
    fixtures.add_argument('--ledger-backup', action='store_true', help='Exercise the v2 backup action with an isolated ledger (use --formats csv).')
    WriteAudit(parser.parse_args()).run()
