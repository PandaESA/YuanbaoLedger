"""Exercise cache, staging, URI, and task invalidation on the named test AVD."""

import argparse
import csv
from datetime import datetime, timedelta, timezone
import hashlib
import io
import json
import os
from pathlib import Path
import re
import shlex
import subprocess
import sys
import time

from verify_csv_process_restore import CsvAudit
from verify_export_generation_restore import Gate
from verify_export_write_restore import CHECKPOINTS, CONTROL, PACKAGE, WriteAudit, png_dimensions

MAIN = PACKAGE + '/.MainActivity'
DOWNLOADS = '/sdcard/Download'
FORMATS = {
    'csv': ('数据导出', '账单已导出', '临时CSV已失效，请重新导出', '导出失败，目标文件可能不完整，请重新导出'),
    'backup': ('导出账本备份 CSV', '账本备份已导出', '临时CSV已失效，请重新导出', '导出失败，目标文件可能不完整，请重新导出'),
    'png': ('保存图片', '报告图片已保存', '临时报告已失效，请重新导出', '保存失败，目标文件可能不完整，请重新导出'),
}


def digest(data):
    return hashlib.sha256(data).hexdigest()


class ExpiryAudit(WriteAudit):
    def enter(self, format):
        self.shell('am start -W -n ' + MAIN)
        label, inventory = ('发现', '发现列表') if format == 'png' else ('我的', '我的列表')
        for _ in range(12):
            if self.find(self.tree(), description=inventory) is not None:
                break
            self.tap(self.node(description=label))
            time.sleep(.4)
        self.node(description=inventory)
        if format == 'png':
            self.tap(self.node(text='账单'))
            self.confirm_populated_report()
            self.scroll_to_export()
        else:
            self.tap(self.node(text='设置'))
            self.node(description='设置列表')
        self.node(text=FORMATS[format][0])

    def names(self, directory):
        return set(self.shell(f'run-as {PACKAGE} ls -1 {directory}').splitlines())

    def snapshot(self, format):
        folder = 'cache/monthly_reports' if format == 'png' else 'cache/csv_exports'
        pattern = r'monthly-[\w.-]+\.png' if format == 'png' else r'ledger-[\w.-]+\.csv'
        self.shell(f'run-as {PACKAGE} mkdir -p {folder}')
        before = self.names(folder)
        self.tap(self.node(text=FORMATS[format][0]))
        self.picker()
        path = self.owned_file(folder, before, pattern)
        data = self.adb('exec-out', 'run-as', PACKAGE, 'cat', path)
        self.check_format(format, data)
        return path, data

    def check_format(self, format, data):
        if format == 'png':
            return png_dimensions(data)
        rows = list(csv.reader(io.StringIO(data.decode('utf-8'), newline='')))
        notes = {'月报测试餐饮', '月报测试交通', '月报测试收入'}
        if format == 'backup':
            assert rows[0] == ['元宝记账CSV', 'v2']
            assert rows[1][0] == '账本' and rows[1][2] == self.report_fixture.fixture['ledgerName']
            bills = [r for r in rows if r[0] == '账单']
            assert len(bills) == 3 and {r[4] for r in bills} == notes
        else:
            assert rows[0] == ['日期', '类型', '类别', '金额', '备注']
            assert len(rows) == 4 and {r[4] for r in rows[1:]} == notes
        return {'rows': 3}

    def save_button(self):
        return self.wait('native save button', lambda: next((n for n in self.tree().iter('node')
                         if n.get('resource-id') == 'android:id/button1' and n.get('enabled') == 'true'), None))

    def export_download(self, format):
        before = set(self.shell('ls -1 ' + DOWNLOADS).splitlines())
        source, data = self.snapshot(format)
        self.select_downloads()
        self.tap(self.save_button())
        self.node(text=FORMATS[format][1])
        names = set(self.shell('ls -1 ' + DOWNLOADS).splitlines()) - before
        assert len(names) == 1, names
        name = names.pop()
        assert '/' not in name and '\\' not in name and name.endswith('.png' if format == 'png' else '.csv')
        remote = DOWNLOADS + '/' + name
        self.owned_downloads.add(remote)
        self.baselines[format] = (remote, data)
        self.wait('finished source removed', lambda: self.cache_missing(source))
        self.check_baselines()
        return {'filename': name, 'bytes': len(data), 'sha256': digest(data), **self.check_format(format, data)}

    def check_baselines(self):
        result = {}
        for format, (remote, expected) in self.baselines.items():
            local = self.output / f'completed-{format}.sample'
            self.adb('pull', remote, str(local))
            data = local.read_bytes()
            assert data == expected, f'Previously completed {format} changed'
            self.check_format(format, data)
            result[format] = digest(data)
        return result

    def new_document(self, before):
        added = [doc for doc in self.documents() if doc['id'] not in before]
        assert len(added) == 1, added
        return added[0]

    def write_picker_snapshot(self, format, source, data):
        before = {doc['id'] for doc in self.documents()}
        self.save_to_provider()
        self.node(text=FORMATS[format][1])
        document = self.new_document(before)
        self.wait('descriptor released', lambda: self.document(document['id'])['active'] == 0)
        self.same_bytes(self.document(document['id']), data, digest(data))
        self.wait('private snapshot removed', lambda: self.cache_missing(source))
        return {'bytes': len(data), 'sha256': digest(data)}

    def retry(self, format):
        self.control('reset')
        source, data = self.snapshot(format)
        return self.write_picker_snapshot(format, source, data)

    def trim(self, format):
        print(f'{format}: Android cache trim with the system picker open.', flush=True)
        self.control('reset')
        source, data = self.snapshot(format)
        picker = self.resumed_activity()
        assert picker and 'documentsui/' in picker['component']
        self.shell('pm trim-caches 1099511627776 internal')
        self.wait('Android trimmed the pending snapshot', lambda: self.cache_missing(source))
        assert self.resumed_activity() == picker
        previous_docs = {doc['id'] for doc in self.documents()}
        self.save_to_provider()
        feedback = FORMATS[format][2]
        self.node(text=feedback)
        document = self.new_document(previous_docs)
        assert document['opens'] == 0 and document['size'] == 0
        self.screenshot(format + '-cache-trim')
        return {'phase': 'cache_trim', 'picker': picker, 'removed_snapshot_sha256': digest(data),
                'feedback': feedback, 'target_deleted': document['deleted'], 'target_bytes': document['size'],
                'retry': self.retry(format), 'completed_sha256': self.check_baselines()}

    def revoke(self, format):
        print(f'{format}: revoke the native picker write grant before opening the destination.', flush=True)
        self.control('reset')
        self.shell(f'run-as {PACKAGE} mkdir -p {CHECKPOINTS}')
        ids = {doc['id'] for doc in self.documents()}
        before = self.names(CHECKPOINTS)
        pid = self.pid()
        assert re.fullmatch(r'\d+', pid)
        gate = Gate(self, pid, self.write_line, format + '-revoke',
                    PACKAGE + '.ui.ExportDocumentWriter', 'writeNewDocument')
        try:
            gate.wait('ARMED')
            source, data = self.snapshot(format)
            self.save_to_provider()
            event = gate.wait('PAUSED|')
            document = self.new_document(ids)
            assert document['opens'] == 0 and document['size'] == 0
            checkpoint = self.owned_file(CHECKPOINTS, before, r'[0-9a-f]{64}\.json')
            assert self.checkpoint(checkpoint, document) == 'WRITING'
            result = self.shell(f'content call --uri {CONTROL} --method revoke --arg ' + shlex.quote(document['id']))
            assert 'writeGrantedBefore=true' in result and 'writeGrantedAfter=false' in result, result
        finally:
            gate.close()
        feedback = FORMATS[format][3]
        self.node(text=feedback)
        assert self.checkpoint(checkpoint, document) == 'INCOMPLETE'
        assert self.document(document['id'])['opens'] == 0
        self.wait('revoked URI source cleaned', lambda: self.cache_missing(source))
        self.screenshot(format + '-revoked-uri')
        return {'phase': 'uri_revoked', 'breakpoint': event, 'write_grant_before': True, 'write_grant_after': False,
                'opens': 0, 'feedback': feedback, 'retry': self.retry(format), 'completed_sha256': self.check_baselines()}

    def recent_tasks(self):
        output = self.shell('dumpsys activity recents')
        return [int(match[1]) for row in output.splitlines()
                if (match := re.search(r'^\s*\*?\s*Recent #\d+: .*?#(\d+)\b', row))
                and 'com.google.android.apps.nexuslauncher/' not in row and '.FallbackHome' not in row]

    def remove_task(self, task):
        self.shell('input keyevent KEYCODE_APP_SWITCH')
        self.wait('Pixel system overview focused',
                  lambda: any('mCurrentFocus' in row and 'nexuslauncher' in row
                              for row in self.shell('dumpsys window windows').splitlines()))
        tasks = self.recent_tasks()
        assert tasks and tasks[0] == task['task'], tasks
        size = re.findall(r'(\d+)x(\d+)', self.shell('wm size'))[-1]
        width, height = map(int, size)
        self.shell(f'input swipe {width // 2} {height // 2} {width // 2} {height // 12} 350')
        self.wait('task removed from Android recents', lambda: task['task'] not in self.recent_tasks())

    def discard_and_expire(self, format):
        print(f'{format}: discard the Android task and retry with an eight-day staging file.', flush=True)
        self.control('reset')
        task = self.resumed_activity()
        assert task and task['component'] == MAIN
        source, data = self.snapshot(format)
        picker = self.resumed_activity()
        assert picker and 'documentsui/' in picker['component'] and picker['task'] == task['task']
        expired, fresh = source + '.expired.part', source + '.fresh.part'
        self.owned_snapshots.update((expired, fresh))
        for staging in (expired, fresh):
            self.shell(f'run-as {PACKAGE} cp {shlex.quote(source)} {shlex.quote(staging)}')
        now = int(self.shell('date +%s'))
        old = (datetime.fromtimestamp(now, timezone.utc) - timedelta(days=8)).strftime('%Y-%m-%dT%H:%M:%SZ')
        self.shell(f'run-as {PACKAGE} touch -d {old} {shlex.quote(expired)}')
        age = now - int(self.shell(f'run-as {PACKAGE} stat -c %Y {shlex.quote(expired)}'))
        assert age > 7 * 24 * 60 * 60
        ids = {doc['id'] for doc in self.documents()}
        self.remove_task(task)
        assert ids == {doc['id'] for doc in self.documents()}, 'Removing the task created a destination'
        self.enter(format)
        new_task = self.resumed_activity()
        assert new_task and new_task['component'] == MAIN and new_task['task'] != task['task']
        assert self.find(self.tree(), text=FORMATS[format][1]) is None
        assert not self.cache_missing(expired), 'Staging was removed before the generation policy could run'
        retry_source, retry_data = self.snapshot(format)
        assert retry_source != source and self.cache_missing(expired)
        assert self.adb('exec-out', 'run-as', PACKAGE, 'cat', fresh) == data
        saved = self.write_picker_snapshot(format, retry_source, retry_data)
        completed = self.check_baselines()
        return [
            {'phase': 'task_removed', 'old_task': task, 'new_task': new_task,
             'old_task_gone': True, 'old_picker_reopened': False, 'no_destination_created_by_old_task': True,
             'retry': saved, 'completed_sha256': completed},
            {'phase': 'staging_expired', 'age_seconds': age, 'expired_removed': True,
             'fresh_stage_unchanged': True, 'retry': saved, 'completed_sha256': completed},
        ]

    def run(self):
        avd = self.adb('emu', 'avd', 'name').decode().splitlines()[0]
        assert self.args.serial.startswith('emulator-') and avd == self.args.expected_avd
        assert self.shell('getprop sys.boot_completed') == '1'
        repo = Path(__file__).resolve().parents[1]
        writer = repo / 'app/src/main/java/com/yuanbao/ledger/ui/ExportDocumentWriter.kt'
        self.write_line = next(i for i, line in enumerate(writer.read_text(encoding='utf-8').splitlines(), 1)
                               if 'context.contentResolver.openOutputStream(uri, "wt")' in line)
        self.classes = self.output / 'classes'
        self.classes.mkdir(exist_ok=True)
        subprocess.run([str(self.args.javac), '--add-modules', 'jdk.jdi', '-d', str(self.classes),
                        str(repo / 'tools/LedgerGenerationGate.java')], check=True)
        assert not self.documents(), 'Use an isolated AVD with an unused test provider'
        self.baselines = {}
        self.report_fixture = CsvAudit(self.args)
        reports = {}
        try:
            with self.report_fixture.seeded_fixture('report'):
                for format in self.args.formats:
                    self.shell('am force-stop ' + PACKAGE)  # Separate formats only, never the task-removal check.
                    self.enter(format)
                    baseline = self.export_download(format)
                    cases = [self.trim(format), self.revoke(format), *self.discard_and_expire(format)]
                    reports[format] = {'baseline': baseline, 'cases': cases}
                    print(f'{format}: all four invalidation checks passed.', flush=True)
        except Exception:
            self.screenshot('failure')
            (self.output / 'partial-results.json').write_text(json.dumps(reports, ensure_ascii=False, indent=2) + '\n',
                                                              encoding='utf-8')
            raise
        finally:
            try:
                self.control('reset')
                assert not self.documents()
            finally:
                self.clean_temporary_files()
        result = {'timestamp': datetime.now(timezone.utc).isoformat(),
                  'avd': avd, 'serial': self.args.serial, 'api': self.shell('getprop ro.build.version.sdk'),
                  'report_fixture': self.report_fixture.fixture, 'fixture_cleanup': self.report_fixture.fixture_cleanup,
                  'formats': reports, 'passed': True}
        (self.output / 'results.json').write_text(json.dumps(result, ensure_ascii=False, indent=2) + '\n', encoding='utf-8')


if __name__ == '__main__':
    sys.stdout.reconfigure(encoding='utf-8')
    sys.stderr.reconfigure(encoding='utf-8')
    jdk = Path(os.environ['JAVA_HOME'])
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--serial', required=True)
    parser.add_argument('--expected-avd', required=True)
    parser.add_argument('--adb', type=Path, default=Path(r'C:\Android\Sdk\platform-tools\adb.exe'))
    parser.add_argument('--java', type=Path, default=jdk / 'bin/java.exe')
    parser.add_argument('--javac', type=Path, default=jdk / 'bin/javac.exe')
    parser.add_argument('--output', type=Path, required=True)
    parser.add_argument('--formats', nargs='+', choices=tuple(FORMATS), default=tuple(FORMATS))
    ExpiryAudit(parser.parse_args()).run()
