"""Round-trip an actual app export through Windows Excel and audit native CSV imports."""

import argparse
import base64
from contextlib import closing
import csv
from datetime import datetime, timezone
from decimal import Decimal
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
from tempfile import TemporaryDirectory
import xml.etree.ElementTree as ET

from verify_csv_process_restore import CsvAudit
from verify_export_generation_restore import Gate
from verify_export_write_restore import CONTROL, PACKAGE, WriteAudit

HEADER = ['日期', '类型', '类别', '金额', '备注']
EXPENSE_NOTE = '差旅, "往返"\n第二行😀'
ROWS = [
    ['2026-11-17', '支出', '表格差旅', '12345678901234.56', EXPENSE_NOTE],
    ['2024-02-29', '收入', '表格报销', '30.50', '中文报销'],
]
DOWNLOADS = '/sdcard/Download'
IMPORT = 'CSV 导入内容'
PICK = '选择 CSV 文件'


def sha(data):
    return hashlib.sha256(data).hexdigest()


def csv_rows(data):
    return list(csv.reader(io.StringIO(data.decode('utf-8-sig'), newline=''), strict=True))


def encode(rows):
    text = io.StringIO(newline='')
    csv.writer(text, quoting=csv.QUOTE_ALL, lineterminator='\n').writerows(rows)
    return text.getvalue().encode('utf-8')


def broken_documents():
    v2 = [['元宝记账CSV', 'v2'],
          ['账本', 42, '外部备份', 'CNY', '原文件备注', 'FF334455'],
          ['类别', 101, '支出', '外部备份分类', '账', 'true', 'true'],
          ['账单', '2024-02-27', 101, '2.00', '前面有一条有效记录', 200, 210]]
    return [
        ('unknown-version', encode([['元宝记账CSV', 'v99'], *v2[1:]]), '不支持的账本备份版本'),
        ('missing-category', encode([*v2, ['账单', '2024-02-28', 999, '5.00', '缺少引用', 300, 301]]),
         '找不到账单对应的类别'),
        ('truncated-bills', encode([HEADER, ROWS[0]]) + '2024-02-29,收入,表格报销,3.10,"截断'.encode('utf-8'),
         '双引号未闭合'),
        ('truncated-backup', encode(v2) + '"资产账户","截断账户'.encode('utf-8'), '双引号未闭合'),
    ]


class CompatibilityAudit(WriteAudit):
    def seek(self, predicate, description=IMPORT):
        for direction in (1, -1):
            previous = None
            for _ in range(6):
                tree = self.tree()
                item = predicate(tree)
                if item is not None:
                    return item
                container = self.find(tree, description=description)
                if container is None:
                    break
                viewport = ET.tostring(container)
                if viewport == previous:
                    break
                previous = viewport
                left, top, right, bottom = map(int, re.findall(r'\d+', container.get('bounds')))
                middle = (left + right) // 2
                start, end = (int(top + (bottom - top) * fraction) for fraction in (.82, .22))
                if direction < 0:
                    start, end = end, start
                self.shell(f'input swipe {middle} {start} {middle} {end} 330')
        raise AssertionError('Control not found in ' + description)

    def seek_text(self, text, description=IMPORT):
        return self.seek(lambda tree: self.find(tree, text=text), description)

    def export_original(self, fixture):
        before = set(self.shell('ls -1 ' + DOWNLOADS).splitlines())
        self.open_export('csv')
        self.select_downloads()
        save = self.wait('native save button', lambda: next((n for n in self.tree().iter('node')
                         if n.get('resource-id') == 'android:id/button1' and n.get('enabled') == 'true'), None))
        self.tap(save)
        self.node(text='账单已导出')
        added = set(self.shell('ls -1 ' + DOWNLOADS).splitlines()) - before
        assert len(added) == 1, added
        name = added.pop()
        assert name.endswith('.csv') and '/' not in name and '\\' not in name
        remote = DOWNLOADS + '/' + name
        self.owned_downloads.add(remote)
        original = self.output / 'app-export.csv'
        self.adb('pull', remote, str(original))
        payload = original.read_bytes()
        assert sha(payload) == fixture['sha256'] and len(payload) == fixture['bytes']
        assert csv_rows(payload) == [HEADER, *ROWS]
        return original

    def excel_roundtrip(self, original):
        output = self.output / 'excel-utf8.csv'
        engine = subprocess.run([
            str(self.args.powershell), '-NoProfile', '-NonInteractive', '-ExecutionPolicy', 'Bypass',
            '-File', str(self.repo / 'tools/save_excel_csv_roundtrip.ps1'),
            '-InputCsv', str(original), '-OutputCsv', str(output),
        ], check=True, capture_output=True, text=True, encoding='utf-8', timeout=100)
        evidence = json.loads(engine.stdout.strip())
        assert evidence['engine'] == 'Microsoft Excel'
        assert evidence['cells'] == [HEADER, *ROWS], evidence
        data = output.read_bytes()
        assert csv_rows(data) == [HEADER, *ROWS]
        evidence.update(sourceSha256=sha(original.read_bytes()), savedSha256=sha(data),
                        savedBytes=len(data), utf8Bom=data.startswith(b'\xef\xbb\xbf'))
        return data, evidence

    def target_control(self, tree, name):
        return next((n for n in tree.iter('node') if n.get('text', '').startswith(name + ' · ')), None)

    def target_visible(self, name):
        return self.seek(lambda tree: self.target_control(tree, name))

    def enter_import(self, source, target):
        self.tap(self.seek_text('导入 CSV', '设置列表'))
        self.node(description=IMPORT)
        self.tap(self.target_visible(source))
        self.tap(self.wait('existing target menu item', lambda: self.target_control(self.tree(), target)))
        self.target_visible(target)
        self.node(text=PICK)

    def copy_external(self, label, data):
        name = f'ledger-compat-{label}-{self.tag}.csv'
        local = self.output / name
        local.write_bytes(data)
        remote = DOWNLOADS + '/' + name
        self.owned_downloads.add(remote)
        self.adb('push', str(local), remote)
        self.shell('am broadcast -a android.intent.action.MEDIA_SCANNER_SCAN_FILE -d ' + shlex.quote('file://' + remote))
        return name

    def select_external(self, name, provider=None):
        self.tap(self.node(text=PICK))
        self.picker()
        if provider is None:
            self.select_downloads()
        else:
            self.choose_root(provider)
        self.tap(self.node(text=name))
        self.node(description=IMPORT)

    def database(self, fixture):
        paths = ('ledgers', 'transactions', 'categories', 'memo_history', 'assets', 'asset_snapshots', 'budgets',
                 'csv_import_batches')
        remote = 'databases/yuanbao-ledger.db'
        with TemporaryDirectory(dir=self.output) as directory:
            copy = Path(directory) / Path(remote).name
            main = self.adb('exec-out', 'run-as', PACKAGE, 'cat', remote)
            assert main.startswith(b'SQLite format 3\0')
            copy.write_bytes(main)
            wal = self.adb('exec-out', 'run-as', PACKAGE, 'cat', remote + '-wal', check=False)
            if wal:
                assert wal[:4] in (b'\x37\x7f\x06\x82', b'\x37\x7f\x06\x83')
                copy.with_name(copy.name + '-wal').write_bytes(wal)
            with closing(sqlite3.connect(copy.as_uri() + '?mode=ro', uri=True)) as database:
                database.row_factory = sqlite3.Row
                state = {'ledgerIds': [r[0] for r in database.execute('SELECT id FROM ledgers ORDER BY id')]}
                for role, key in (('source', 'fixtureLedgerId'), ('target', 'targetLedgerId')):
                    state[role] = {}
                    for table in paths:
                        column = 'id' if table == 'ledgers' else 'ledgerId'
                        records = database.execute(
                            f'SELECT * FROM {table} WHERE {column} = ? ORDER BY rowid', (fixture[key],))
                        state[role][table] = list(map(dict, records))
        return state

    def verify_error(self, label, required, fixture, baseline):
        def find_error(tree):
            return next((n for n in tree.iter('node') if required in n.get('text', '')), None)
        feedback = self.seek(find_error).get('text')
        self.node(text=PICK)
        assert self.find(self.tree(), text='确认导入') is None
        self.target_visible(fixture['targetLedgerName'])
        assert self.database(fixture) == baseline, 'Invalid file changed data or the selected ledger'
        self.screenshot(label)
        return {'case': label, 'feedback': feedback, 'entire_batch_rejected': True, 'target_preserved': True}

    def verify_revoked_source(self, data, fixture, baseline):
        name = f'ledger-revoked-{self.tag}.csv'
        assert not self.documents()
        payload = base64.b64encode(data).decode('ascii')
        self.shell(f'content call --uri {CONTROL} --method csvSource --extra name:s:{name} --extra base64:s:{payload}')
        sources = self.documents()
        assert len(sources) == 1 and sources[0]['size'] == len(data) and sources[0]['sha256'] == sha(data), sources
        path = self.repo / 'app/src/main/java/com/yuanbao/ledger/ui/CsvImportViewModel.kt'
        line = next(i for i, code in enumerate(path.read_text(encoding='utf-8').splitlines(), 1)
                    if 'context.contentResolver.openInputStream(uri)' in code)
        pid = self.pid()
        assert re.fullmatch(r'\d+', pid)
        gate = Gate(self, pid, line, 'revoked-read', PACKAGE + '.ui.CsvImportViewModel$documentSelected$2',
                    'invokeSuspend')
        try:
            gate.wait('ARMED')
            self.select_external(name, provider='Ledger test exports')
            stopped = gate.wait('PAUSED|')
            grant = self.shell(f'content call --uri {CONTROL} --method revokeRead --arg ' + shlex.quote(sources[0]['id']))
            assert 'readGrantedBefore=true' in grant and 'readGrantedAfter=false' in grant, grant
        finally:
            gate.close()
        evidence = self.verify_error('revoked-read', '无法读取 CSV，请检查文件后重试', fixture, baseline)
        evidence.update(read_grant_before=True, read_grant_after=False, source_sha256=sha(data), breakpoint=stopped)
        return evidence

    def verify_import(self, data, fixture, baseline):
        name = self.copy_external('excel-utf8', data)
        self.select_external(name)
        self.seek_text('2 笔账单')
        self.target_visible(fixture['targetLedgerName'])
        ready = self.node(text='确认导入')
        self.tap(ready)
        self.seek_text('导入完成')
        after = self.database(fixture)
        assert after['ledgerIds'] == baseline['ledgerIds'] and after['source'] == baseline['source']
        target = after['target']
        initial = baseline['target']
        for table in ('ledgers', 'categories', 'assets', 'asset_snapshots', 'budgets'):
            assert target[table] == initial[table], table
        old_ids = {r['id'] for r in initial['transactions']}
        assert all(r in target['transactions'] for r in initial['transactions'])
        added = [r for r in target['transactions'] if r['id'] not in old_ids]
        categories = {r['id']: r['name'] for r in target['categories']}
        actual = sorted((r['occurredAt'], r['type'], categories[r['categoryId']], r['amountInFen'], r['note'])
                        for r in added)
        expected = sorted((date, 'EXPENSE' if kind == '支出' else 'INCOME', category,
                           int(Decimal(amount) * 100), note) for date, kind, category, amount, note in ROWS)
        assert actual == expected, actual
        assert [r['fingerprint'] for r in target['csv_import_batches']] == [sha(data)]
        assert {r['content'] for r in target['memo_history']} == {r[4] for r in ROWS}
        self.screenshot('excel-import-completed')
        return {'target_id': fixture['targetLedgerId'], 'target_name_preserved': True,
                'source_unchanged': True, 'original_target_bill_preserved': True,
                'added_rows': len(added), 'bills': actual, 'fingerprint': sha(data)}

    def run(self):
        avd = self.adb('emu', 'avd', 'name').decode().splitlines()[0]
        assert self.args.serial.startswith('emulator-') and avd == self.args.expected_avd
        assert self.shell('getprop sys.boot_completed') == '1'
        self.repo = Path(__file__).resolve().parents[1]
        self.classes = self.output / 'classes'
        self.classes.mkdir(exist_ok=True)
        subprocess.run([str(self.args.javac), '--add-modules', 'jdk.jdi', '-d', str(self.classes),
                        str(self.repo / 'tools/LedgerGenerationGate.java')], check=True)
        assert not self.documents(), 'Use an isolated AVD with an unused test provider'
        setup = CsvAudit(self.args)
        try:
            with setup.seeded_fixture('compatibility'):
                fixture = setup.fixture
                source = self.export_original(fixture)
                data, excel = self.excel_roundtrip(source)
                print('Native Excel round trip matched all five columns and two bills.', flush=True)
                self.enter_import(fixture['ledgerName'], fixture['targetLedgerName'])
                baseline = self.database(fixture)
                assert len(baseline['target']['transactions']) == 1 and not baseline['target']['csv_import_batches']
                failures = []
                for label, malformed, expected in broken_documents():
                    self.select_external(self.copy_external(label, malformed))
                    failures.append(self.verify_error(label, expected, fixture, baseline))
                    print(f'{label}: rejected with no database changes.', flush=True)
                failures.append(self.verify_revoked_source(data, fixture, baseline))
                print('Native picker read grant revoked. No database changes.', flush=True)
                imported = self.verify_import(data, fixture, baseline)
                print('Excel UTF-8 file imported into the selected existing ledger.', flush=True)
        except Exception:
            self.screenshot('failure')
            (self.output / 'failure.xml').write_bytes(ET.tostring(self.tree(), encoding='utf-8'))
            raise
        finally:
            try:
                self.control('reset')
                assert not self.documents()
            finally:
                self.clean_temporary_files()
        result = {'timestamp': datetime.now(timezone.utc).isoformat(), 'serial': self.args.serial, 'avd': avd,
                  'api': self.shell('getprop ro.build.version.sdk'), 'excel': excel, 'import': imported,
                  'rejected': failures, 'fixture': fixture, 'fixture_cleanup': setup.fixture_cleanup, 'passed': True}
        (self.output / 'results.json').write_text(json.dumps(result, ensure_ascii=False, indent=2) + '\n', encoding='utf-8')


if __name__ == '__main__':
    sys.stdout.reconfigure(encoding='utf-8')
    sys.stderr.reconfigure(encoding='utf-8')
    parser = argparse.ArgumentParser(description=__doc__)
    parser.set_defaults(ledger_backup=False)
    parser.add_argument('--serial', required=True)
    parser.add_argument('--expected-avd', required=True)
    parser.add_argument('--output', required=True, type=Path)
    parser.add_argument('--adb', type=Path, default=Path(r'C:\Android\Sdk\platform-tools\adb.exe'))
    parser.add_argument('--java', type=Path, default=Path(os.environ['JAVA_HOME']) / 'bin/java.exe')
    parser.add_argument('--javac', type=Path, default=Path(os.environ['JAVA_HOME']) / 'bin/javac.exe')
    parser.add_argument('--powershell', type=Path,
                        default=Path(os.environ['WINDIR']) / 'System32/WindowsPowerShell/v1.0/powershell.exe')
    CompatibilityAudit(parser.parse_args()).run()
