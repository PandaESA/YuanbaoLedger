"""Exercise CSV imports across real Android background-process death on a dedicated AVD."""

import argparse
from contextlib import closing, contextmanager
import csv
from datetime import datetime, timezone
import hashlib
import io
import json
import os
from pathlib import Path
import re
import shlex
import sqlite3
import subprocess
import sys
import time
import xml.etree.ElementTree as ET
from tempfile import TemporaryDirectory

from verify_export_generation_restore import Gate
from verify_report_process_restore import Audit, PACKAGE

DATABASE = 'yuanbao-ledger.db'
MAIN = PACKAGE + '/.MainActivity'
IMPORT_LIST = 'CSV 导入内容'
PICK = '选择 CSV 文件'
CONFIRM = '确认导入'
REPLACE = '确认替换资产账户与历史'
DUPLICATE = '此文件已导入该账本。可选择其他账本或文件。'
RESELECT = '请核对目标账本并重新选择 CSV 文件。已导入的文件会提示重复。'
EXPENSE_NOTE = '回收, "餐饮"\n第二行'
INCOME_NOTE = '回收收入'
BILLS = (
    ('2026-11-17', '支出', '餐饮', '8.25', EXPENSE_NOTE),
    ('2026-11-18', '收入', '工资', '30.50', INCOME_NOTE),
)
GATES = {
    'reading': ('domain/TransactionCsvImport.kt', 'domain.TransactionCsvImportKt', 'readTransactionCsv',
                'if (header?.fields?.firstOrNull() == LEDGER_BACKUP_MARKER) {'),
    'writing': ('data/local/CsvImportDao_Impl.java', 'data.local.CsvImportDao_Impl', 'insertBatch',
                'return CoroutinesRoom.execute(__db, true, new Callable<Unit>() {'),
}


def csv_bytes(format):
    buffer = io.StringIO(newline='')
    writer = csv.writer(buffer, lineterminator='\n', quoting=csv.QUOTE_ALL)
    if format == 'bills':
        writer.writerow(('日期', '类型', '类别', '金额', '备注'))
        writer.writerows(BILLS)
    else:
        writer.writerows((
            ('元宝记账CSV', 'v2'), ('账本', 42, '合成来源账本', 'CNY', '备份备注', 'FF345678'),
            ('类别', 101, '支出', '备份差旅', 'A', 'true', 'false'),
            ('类别', 102, '收入', '备份报销', 'B', 'true', 'true'),
            ('账单', BILLS[0][0], 101, BILLS[0][3], EXPENSE_NOTE, 200, 201),
            ('账单', BILLS[1][0], 102, BILLS[1][3], INCOME_NOTE, 300, 301),
            ('资产账户', '新账户', 'ASSET', 'SAVINGS_CARD', '45.00', 202),
            ('资产快照', 203, '45.00', '0.00'),
            ('资产快照', 303, '46.00', '0.00'),
        ))
    return buffer.getvalue().encode('utf-8')


class ImportAudit(Audit):
    def fixture(self, action):
        runner = PACKAGE + '.test/androidx.test.runner.AndroidJUnitRunner'
        output = self.adb(
            'shell', 'am', 'instrument', '-w', '-r', '-e', 'class', PACKAGE + '.CsvImportProcessFixture',
            '-e', 'csvImportProcessAction', action, '-e', 'csvImportProcessTag', self.tag, runner
        ).decode('utf-8')
        result = re.search(r'^INSTRUMENTATION_RESULT: csvImportProcessFixture=(\{.*\})\r?$', output, re.M)
        assert result and 'OK (1 test)' in output, output
        return json.loads(result[1])

    def seek(self, predicate, description=IMPORT_LIST):
        for direction in (1, -1):
            previous = None
            for _ in range(6):
                tree = self.tree()
                match = predicate(tree)
                if match is not None:
                    return match
                container = self.find(tree, description=description)
                if container is None:
                    break
                viewport = ET.tostring(container)
                if viewport == previous:
                    break
                previous = viewport
                left, top, right, bottom = map(int, re.findall(r'\d+', container.get('bounds')))
                center = (left + right) // 2
                start, end = int(top + (bottom - top) * .82), int(top + (bottom - top) * .22)
                if direction == -1:
                    start, end = end, start
                self.shell(f'input swipe {center} {start} {center} {end} 330')
        raise AssertionError('Could not find a requested control in ' + description)

    def seek_text(self, label, description=IMPORT_LIST):
        return self.seek(lambda tree: self.find(tree, text=label), description)

    def target_control(self, tree, name):
        return next((node for node in tree.iter('node') if node.get('text', '').startswith(name + ' · ')), None)

    def see_destination(self, target):
        try:
            self.seek(lambda tree: self.target_control(tree, target['name']))
        except AssertionError as failure:
            fallback = self.find(self.tree(), text='目标账本')
            raise AssertionError(f'Selected target {target["name"]} was lost after process death '
                                 f'(target section visible: {fallback is not None})') from failure

    def open_import(self, target):
        # Start each format from the actual selected ledger. Only setup uses force-stop.
        self.shell('am force-stop ' + PACKAGE)
        self.shell('am start -W -n ' + MAIN)
        for _ in range(12):
            if self.find(self.tree(), description='我的列表') is not None:
                break
            self.tap(self.node(description='我的'))
            time.sleep(.4)
        self.node(description='我的列表')
        self.tap(self.node(text='设置'))
        self.tap(self.seek_text('导入 CSV', '设置列表'))
        self.node(description=IMPORT_LIST)
        previous = self.seek(lambda tree: self.target_control(tree, self.seed['selectedName']))
        self.tap(previous)
        self.tap(self.wait('explicit target menu item', lambda: self.target_control(self.tree(), target['name'])))
        self.see_destination(target)
        self.wait('choose file enabled', lambda: self.button_enabled(PICK))

    def button_enabled(self, label):
        tree = self.tree()
        node = self.find(tree, text=label)
        if node is None:
            return False
        parents = {child: parent for parent in tree.iter() for child in parent}
        while node.get('clickable') != 'true' and node in parents:
            node = parents[node]
        return node.get('enabled') == 'true'

    def choose_file(self, name, label=PICK):
        self.tap(self.seek_text(label))
        self.picker()
        self.open_file(name)

    def open_file(self, name):
        self.select_downloads()
        node = self.wait('test CSV in Downloads', lambda: self.find(self.tree(), text=name))
        self.tap(node)

    def verify_preview(self, target, format):
        self.seek(lambda tree: self.find(tree, text='2 笔账单') if self.find(tree, text='文件预览') is not None else None)
        if format == 'backup':
            self.seek_text('恢复到 · ' + target['name'])
            self.seek_text('1 个资产账户、2 条历史快照')
        else:
            self.see_destination(target)

    def verify_requires_consent(self):
        checkbox = self.seek(lambda tree: self.find(tree, description=REPLACE))
        assert checkbox.get('checked') == 'false' and not self.button_enabled(CONFIRM)
        self.tap(checkbox)
        self.wait('replace after explicit confirmation', lambda: self.button_enabled(CONFIRM))

    def read_state(self, target):
        # Read the real Room DB and its WAL without bringing up the application or holding a writer.
        remote = 'databases/' + DATABASE
        with TemporaryDirectory(dir=self.output) as folder:
            copy = Path(folder) / DATABASE
            content = self.adb('exec-out', 'run-as', PACKAGE, 'cat', remote)
            assert content.startswith(b'SQLite format 3\0'), 'Missing Room DB'
            copy.write_bytes(content)
            wal = self.adb('exec-out', 'run-as', PACKAGE, 'cat', remote + '-wal', check=False)
            if wal:
                assert wal[:4] in (b'\x37\x7f\x06\x82', b'\x37\x7f\x06\x83'), 'Invalid WAL'
                copy.with_name(DATABASE + '-wal').write_bytes(wal)
            with closing(sqlite3.connect(copy.as_uri() + '?mode=ro', uri=True)) as database:
                database.row_factory = sqlite3.Row
                ledgers = database.execute('SELECT id, name, isSelected FROM ledgers ORDER BY id').fetchall()
                state = {'ledgers': list(map(dict, ledgers))}
                for table in ('ledgers', 'transactions', 'categories', 'assets', 'asset_snapshots', 'memo_history', 'csv_import_batches'):
                    key = 'id' if table == 'ledgers' else 'ledgerId'
                    rows = database.execute(f'SELECT * FROM {table} WHERE {key} = ? ORDER BY rowid', (target['id'],))
                    state['target' if table == 'ledgers' else table] = list(map(dict, rows))
                state['selectedTransactions'] = [tuple(row) for row in database.execute(
                    'SELECT * FROM transactions WHERE ledgerId = ? ORDER BY id', (self.seed['selectedId'],))]
        return state

    def verify_committed(self, before, after, format, sha256):
        assert before['ledgers'] == after['ledgers']
        assert before['selectedTransactions'] == after['selectedTransactions']
        assert not before['transactions'] and not before['csv_import_batches']
        expected = [(825, EXPENSE_NOTE, 'EXPENSE', BILLS[0][0]), (3050, INCOME_NOTE, 'INCOME', BILLS[1][0])]
        actual = [(row['amountInFen'], row['note'], row['type'], row['occurredAt']) for row in after['transactions']]
        assert sorted(actual) == sorted(expected), actual
        assert [row['fingerprint'] for row in after['csv_import_batches']] == [sha256]
        assert {row['content'] for row in after['memo_history']} == {EXPENSE_NOTE, INCOME_NOTE}
        if format == 'bills':
            for table in ('target', 'assets', 'asset_snapshots', 'categories'):
                assert before[table] == after[table]
        else:
            ledger = after['target'][0]
            assert ledger == dict(before['target'][0], note='备份备注', coverColor=0xFF345678)
            source = [(200, 201), (300, 301)]
            assert sorted((row['createdAt'], row['updatedAt']) for row in after['transactions']) == source
            categories = {row['id']: row for row in after['categories']}
            actual = [(categories[row['categoryId']]['name'], categories[row['categoryId']]['isEnabled'])
                      for row in after['transactions']]
            assert sorted(actual) == sorted([('备份差旅', 0), ('备份报销', 1)])
            assert [(r['name'], r['balanceInFen'], r['accountType']) for r in after['assets']] == [('新账户', 4500, 'SAVINGS_CARD')]
            assert [(r['capturedAt'], r['totalAssetsInFen']) for r in after['asset_snapshots']] == [(203, 4500), (303, 4600)]

    def background_death(self, task, picker=None):
        if picker is None:
            self.shell('input keyevent KEYCODE_HOME')
        pid, method = self.kill_background(fallback=True)
        if picker is not None:
            assert self.resumed_activity() == picker, 'The system picker task changed'
        return {'pid_before': pid, 'kill_method': method, 'app_task': task, 'picker_task': picker}

    def resume_import(self, evidence, after_picker=False):
        if not after_picker:
            self.shell('am start -W --activity-reorder-to-front -n ' + MAIN)
        self.node(description=IMPORT_LIST)
        new_pid = self.pid()
        assert re.fullmatch(r'\d+', new_pid) and new_pid != evidence['pid_before']
        assert self.resumed_activity() == evidence['app_task'], 'A new activity task cannot satisfy recovery'
        evidence.update(pid_after=new_pid, same_app_task=True, old_pid_disappeared=True)

    def expect_reselection(self, target):
        self.wait('reselect after process death', lambda: self.button_enabled(PICK))
        self.seek_text(RESELECT)
        self.see_destination(target)
        assert self.find(self.tree(), text='文件预览') is None

    @contextmanager
    def pause_at(self, phase, format):
        file, class_name, method, marker = GATES[phase]
        source = ((self.generated if phase == 'writing' else self.source) / file).read_text(encoding='utf-8').splitlines()
        first = next(i for i, code in enumerate(source) if 'public Object insertBatch(' in code) if phase == 'writing' else 0
        line = next(i + 1 for i in range(first, len(source)) if source[i].strip() == marker)
        gate = Gate(self, self.pid(), line, f'{format}-{phase}', PACKAGE + '.' + class_name, method)
        try:
            gate.wait('ARMED')
            yield gate
        finally:
            gate.close()

    def audit(self, format):
        target = self.seed[format]
        content = csv_bytes(format)
        sha256 = hashlib.sha256(content).hexdigest()
        name = f'ledger-import-{format}-{self.tag}.csv'
        host = self.output / name
        host.write_bytes(content)
        remote = '/sdcard/Download/' + name
        self.owned_downloads.add(remote)
        self.adb('push', str(host), remote)
        self.shell('am broadcast -a android.intent.action.MEDIA_SCANNER_SCAN_FILE -d ' + shlex.quote('file://' + remote))
        self.open_import(target)
        initial = self.read_state(target)
        task = self.resumed_activity()
        assert task and task['component'] == MAIN
        self.tap(self.node(text=PICK))
        self.picker()
        picker = self.resumed_activity()
        assert picker and 'documentsui/' in picker['component']
        evidence = self.background_death(task, picker)
        self.open_file(name)
        self.resume_import(evidence, after_picker=True)
        self.verify_preview(target, format)
        assert self.read_state(target) == initial
        self.screenshot(format + '-picker-restored')
        cases = [dict(evidence, phase='picker', preview=True, database_unchanged=True)]
        if self.args.picker_only:
            return cases

        print(f'{format}: source picker recovered; pausing CSV read.', flush=True)
        with self.pause_at('reading', format) as gate:
            self.choose_file(name, '重新选择文件')
            event = gate.wait('PAUSED|')
            self.seek_text('正在读取并校验 CSV…')
            evidence = self.background_death(task)
        assert self.read_state(target) == initial
        self.resume_import(evidence)
        self.expect_reselection(target)
        self.screenshot(format + '-reading-reselect')
        self.choose_file(name)
        self.verify_preview(target, format)
        cases.append(dict(evidence, phase='reading', breakpoint=event, reselected=True, database_unchanged=True))

        if format == 'backup':
            self.verify_requires_consent()
        evidence = self.background_death(task)
        assert self.read_state(target) == initial
        self.resume_import(evidence)
        self.expect_reselection(target)
        self.choose_file(name)
        self.verify_preview(target, format)
        if format == 'backup':
            self.verify_requires_consent()
        cases.append(dict(evidence, phase='preview', reselected=True, database_unchanged=True,
                          replace_consent_required_again=format == 'backup'))

        print(f'{format}: preview reselected; pausing inside the Room write transaction.', flush=True)
        with self.pause_at('writing', format) as gate:
            self.tap(self.node(text=CONFIRM))
            event = gate.wait('PAUSED|')
            self.seek_text('正在导入数据…')
            evidence = self.background_death(task)
        assert self.read_state(target) == initial, 'Uncommitted import changed the on-disk database'
        self.resume_import(evidence)
        self.expect_reselection(target)
        self.choose_file(name)
        self.verify_preview(target, format)
        if format == 'backup':
            self.verify_requires_consent()
        cases.append(dict(evidence, phase='writing', breakpoint=event, transaction_rolled_back=True,
                          reselected=True, replace_consent_required_again=format == 'backup'))

        print(f'{format}: rollback verified; committing the retry before the final death.', flush=True)
        self.wait('confirm import enabled', lambda: self.button_enabled(CONFIRM))
        self.tap(self.node(text=CONFIRM))
        self.seek_text('导入完成')
        committed = self.read_state(target)
        self.verify_committed(initial, committed, format, sha256)
        evidence = self.background_death(task)
        assert self.read_state(target) == committed
        self.resume_import(evidence)
        self.expect_reselection(target)
        self.choose_file(name)
        self.verify_preview(target, format)
        self.seek_text(DUPLICATE)
        assert not self.button_enabled(CONFIRM)
        assert self.read_state(target) == committed
        self.screenshot(format + '-committed-deduplicated')
        cases.append(dict(evidence, phase='committed', completion_feedback_visible=True, source_sha256=sha256,
                          committed_rows=2, duplicate_rejected=True, committed_snapshot_unchanged=True))
        print(f'{format}: all five real process-death scenarios passed.', flush=True)
        return cases

    def run(self):
        avd = self.adb('emu', 'avd', 'name').decode().splitlines()[0]
        assert self.args.serial.startswith('emulator-') and avd == self.args.expected_avd, (self.args.serial, avd)
        repo = Path(__file__).resolve().parents[1]
        self.source = repo / 'app/src/main/java/com/yuanbao/ledger'
        self.generated = repo / 'app/build/generated/source/kapt/debug/com/yuanbao/ledger'
        self.classes = self.output / 'classes'
        self.classes.mkdir(exist_ok=True)
        subprocess.run([str(self.args.javac), '--add-modules', 'jdk.jdi', '-d', str(self.classes),
                        str(repo / 'tools/LedgerGenerationGate.java')], check=True)
        self.seed = self.fixture('seed')
        try:
            cases = {format: self.audit(format) for format in self.args.formats}
        except Exception:
            self.screenshot('failure')
            (self.output / 'failure.xml').write_bytes(ET.tostring(self.tree(), encoding='utf-8'))
            raise
        finally:
            try:
                cleanup = self.fixture('cleanup')
                assert cleanup['removedLedgers'] == 2 and cleanup['selectedId'] == self.seed['selectedId'], cleanup
            finally:
                self.clean_temporary_files()
        result = {'timestamp': datetime.now(timezone.utc).isoformat(), 'serial': self.args.serial, 'avd': avd,
                  'api': self.shell('getprop ro.build.version.sdk'), 'fixture': self.seed,
                  'fixture_cleanup': cleanup, 'cases': cases, 'passed': True}
        (self.output / 'results.json').write_text(json.dumps(result, ensure_ascii=False, indent=2) + '\n', encoding='utf-8')


if __name__ == '__main__':
    sys.stdout.reconfigure(encoding='utf-8')
    sys.stderr.reconfigure(encoding='utf-8')
    java_home = Path(os.environ['JAVA_HOME'])
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--serial', required=True)
    parser.add_argument('--expected-avd', required=True)
    parser.add_argument('--adb', type=Path, default=Path(r'C:\Android\Sdk\platform-tools\adb.exe'))
    parser.add_argument('--java', type=Path, default=java_home / 'bin/java.exe')
    parser.add_argument('--javac', type=Path, default=java_home / 'bin/javac.exe')
    parser.add_argument('--output', type=Path, required=True)
    parser.add_argument('--formats', nargs='+', choices=('bills', 'backup'), default=('bills', 'backup'))
    parser.add_argument('--picker-only', action='store_true', help='Only exercise receiving the original file picker result.')
    ImportAudit(parser.parse_args()).run()
