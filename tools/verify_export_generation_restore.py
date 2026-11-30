"""Verify actual process death while the debug APK generates private export snapshots.

Uses standard JDWP/JDI breakpoints on one worker thread; no app debug hook or
additional Android component is required. Install both debug APKs on the named AVD.
"""
import argparse
from contextlib import nullcontext
from datetime import datetime, timezone
import hashlib
import json
import os
from pathlib import Path
import queue
import re
import subprocess
import sys
import threading
import time
import traceback
import xml.etree.ElementTree as ET
from verify_csv_process_restore import CsvAudit
from verify_export_write_restore import CHECKPOINTS, WriteAudit, PACKAGE, PROVIDER_PROCESS, png_dimensions


class Gate:
    def __init__(self, audit, pid, line, label, type_name, method):
        self.audit = audit
        self.port = audit.adb('forward', 'tcp:0', 'jdwp:' + pid).decode().strip()
        self.lines = []; self.events = queue.Queue()
        self.log = (audit.output / (label + '-gate.log')).open('w', encoding='utf-8')
        self.process = subprocess.Popen([str(audit.args.java), '--add-modules', 'jdk.jdi', '-cp', str(audit.classes),
                                         'LedgerGenerationGate', self.port, str(line), type_name, method],
                                        stdin=subprocess.PIPE, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True, encoding='utf-8')
        def reader():
            for value in self.process.stdout:
                value = value.strip(); self.lines.append(value); self.log.write(value + '\n'); self.log.flush(); self.events.put(value)
        self.reader = threading.Thread(target=reader, daemon=True); self.reader.start()

    def wait(self, prefix):
        end = time.monotonic() + 35
        while time.monotonic() < end:
            try:
                line = self.events.get(timeout=.5)
                if line.startswith(prefix): return line
            except queue.Empty:
                if self.process.poll() is not None: break
        raise AssertionError('Missing debugger event ' + prefix + ': ' + repr(self.lines))

    def close(self):
        if self.process.stdin and not self.process.stdin.closed:
            try: self.process.stdin.write('continue\n'); self.process.stdin.flush(); self.process.stdin.close()
            except (BrokenPipeError, OSError): pass
        try: self.process.wait(timeout=12)
        except subprocess.TimeoutExpired: self.process.terminate(); self.process.wait(timeout=5)
        self.reader.join(timeout=2); self.log.close()
        self.audit.adb('forward', '--remove', 'tcp:' + self.port, check=False)
        assert self.process.returncode == 0, self.lines


class GenerationAudit(WriteAudit):
    def navigate(self, format):
        self.shell('am force-stop ' + PACKAGE)  # Setup only; task restoration never uses force-stop.
        self.shell('am start -W -n ' + PACKAGE + '/.MainActivity')
        section, inventory = ('我的','我的列表') if format == 'csv' else ('发现','发现列表')
        for _ in range(12):
            if self.find(self.tree(), description=inventory) is not None: break
            self.tap(self.node(description=section)); time.sleep(.4)
        self.node(description=inventory)
        if format == 'csv':
            self.tap(self.node(text='设置')); self.node(description='设置列表')
            return self.node(text=self.export_action(format))
        self.tap(self.node(text='账单'))
        if self.report_fixture is not None:
            self.confirm_populated_report()
        return self.scroll_to_export()

    def names(self, directory):
        return set(self.shell(f'run-as {PACKAGE} ls ' + directory).splitlines())

    def breakpoint(self, mode, paged_csv):
        if mode == 'partial' and paged_csv:
            source = self.source_root / 'data/local/TransactionCsvQueries.kt'
            type_name = PACKAGE + '.data.local.TransactionCsvQueriesKt'
            method, marker = 'writePages', 'val count = cursor.count'
        else:
            source = self.source_root / 'ui/ExportSnapshotFile.kt'
            type_name = PACKAGE + '.ui.ExportSnapshotFile'
            method = 'create'
            marker = 'producer(output)' if mode == 'early' else 'Os.rename(partial.path, file.path)'
        lines = source.read_text(encoding='utf-8').splitlines()
        line = next(index + 1 for index, text in enumerate(lines) if text.strip() == marker)
        return type_name, method, line

    def save_snapshot(self, format, original):
        self.shell(f'run-as {PACKAGE} mkdir -p {CHECKPOINTS}')
        before = self.names(CHECKPOINTS)
        self.save_to_provider()
        feedback = self.saved_feedback(format)
        self.node(text=feedback)
        docs = self.documents()
        assert len(docs) == 1, docs
        identity = docs[0]['id']
        self.wait('provider descriptor closed', lambda: self.document(identity)['active'] == 0)
        target = self.document(identity)
        assert target['opens'] == target['releases'] == 1, target
        self.same_bytes(target, original, hashlib.sha256(original).hexdigest())
        checkpoint = self.owned_file(CHECKPOINTS, before, r'[0-9a-f]{64}\.json')
        assert self.checkpoint(checkpoint, target) == 'SUCCESS'
        return feedback, target

    def case(self, format, mode):
        label = format + '-' + mode; print('Generating ' + label, flush=True)
        self.control('reset'); self.control('arm', 'normal')
        action = self.navigate(format)
        task = self.resumed_activity()
        assert task and task['component'] == PACKAGE + '/.MainActivity', task
        directory = 'cache/csv_exports' if format == 'csv' else 'cache/monthly_reports'
        self.shell(f'run-as {PACKAGE} mkdir -p ' + directory); before = self.names(directory)
        pid = self.pid()
        assert re.fullmatch(r'\d+', pid), pid
        provider_pid = self.shell('pidof ' + PROVIDER_PROCESS)
        assert re.fullmatch(r'\d+', provider_pid) and provider_pid != pid
        fixture_csv = format == 'csv' and self.csv_fixture is not None
        paged_csv = fixture_csv and not self.args.ledger_backup
        report = self.report_fixture.fixture if format == 'png' and self.report_fixture is not None else None
        type_name, method, line = self.breakpoint(mode, paged_csv)
        gate = Gate(self, pid, line, label, type_name, method)
        self.active_gate = gate
        gate.wait('ARMED'); self.tap(action); event = gate.wait('PAUSED|')
        added = self.names(directory) - before
        parts = [value for value in added if value.endswith('.part')]
        assert len(parts) == 1, added
        staging = directory + '/' + parts[0]; source = staging.removesuffix('.part')
        assert re.fullmatch(r'cache/(csv_exports/ledger-[\w.-]+\.csv|monthly_reports/monthly-[\w.-]+\.png)', source), source
        self.owned_snapshots.update((staging, source))
        if report is not None:
            assert Path(source).name.startswith(f"monthly-{report['month']}-"), source
        assert self.cache_missing(source)
        original = self.adb('exec-out', 'run-as', PACKAGE, 'cat', staging)
        size = len(original)
        assert (size == 0) if mode == 'early' else (size > 0), size
        original_hash = hashlib.sha256(original).hexdigest()
        image = png_dimensions(original) if report is not None and mode != 'early' else None
        if paged_csv and mode == 'partial':
            assert size < self.csv_fixture.fixture['bytes'], size
        if fixture_csv and size > 0 and (not paged_csv or mode == 'completed'):
            self.csv_fixture.validate_csv(original)
        self.node(text='正在生成CSV…' if format == 'csv' else '正在生成…')
        self.screenshot(label + '-generating')
        self.shell('input keyevent KEYCODE_HOME')
        self.wait('MainActivity stopped with saved generation state',self.stopped_with_state)
        if mode == 'completed':
            gate.close(); self.active_gate = None
            self.wait('snapshot published after background completion', lambda: not self.cache_missing(source) and self.cache_missing(staging))
            assert self.adb('exec-out', 'run-as', PACKAGE, 'cat', source) == original
        old_pid, kill_method = self.kill_background(fallback=True)
        assert old_pid == pid
        if self.active_gate is not None:
            gate.close(); self.active_gate = None
        assert self.shell('pidof ' + PROVIDER_PROCESS) == provider_pid
        if mode == 'completed':
            assert self.cache_missing(staging)
            assert self.adb('exec-out', 'run-as', PACKAGE, 'cat', source) == original
        else:
            assert self.cache_missing(source)
            assert self.adb('exec-out', 'run-as', PACKAGE, 'cat', staging) == original
        self.shell('am start -W --activity-reorder-to-front -n ' + PACKAGE + '/.MainActivity')
        if mode == 'completed':
            self.picker()
            picker = self.resumed_activity()
            assert picker and 'documentsui/' in picker['component'] and picker['task'] == task['task'], picker
            assert self.names(directory) - before == {Path(source).name}, 'Restoration regenerated a completed snapshot'
            feedback, target = self.save_snapshot(format, original)
        else:
            target = None
            feedback = 'CSV生成已中断，请重新导出' if format == 'csv' else '图片生成已中断，请重新导出'
            self.node(text=feedback)
        new_pid = self.pid()
        assert re.fullmatch(r'\d+', new_pid) and new_pid != pid
        assert self.resumed_activity() == task, 'Recovery must resume the original MainActivity record'
        self.node(description='设置列表' if format == 'csv' else '单月报告列表')
        self.wait('staging and snapshot removed',lambda: self.cache_missing(staging) and self.cache_missing(source))
        action = self.export_action(format)
        assert self.node(text=action).get('enabled') == 'true'
        self.screenshot(label + '-restored')
        retry = mode != 'completed'
        retry_target = None
        if retry:
            assert not self.documents(), 'Unpublished generation created a document'
            before_retry = self.names(directory)
            self.tap(self.node(text=action))
            self.picker()
            pattern = r'ledger-[\w.-]+\.csv' if format == 'csv' else r'monthly-[\w.-]+\.png'
            fresh_source = self.owned_file(directory, before_retry, pattern)
            assert fresh_source != source
            if fixture_csv or report is not None:
                fresh = self.adb('exec-out', 'run-as', PACKAGE, 'cat', fresh_source)
                if fixture_csv:
                    self.csv_fixture.validate_csv(fresh)
                    assert fresh.startswith(original), 'Retry changed the verified CSV prefix'
                else:
                    assert Path(fresh_source).name.startswith(f"monthly-{report['month']}-"), fresh_source
                    image = png_dimensions(fresh)
                    if mode == 'partial':
                        assert fresh == original, 'Retry changed the complete, unpublished PNG'
                _, retry_target = self.save_snapshot(format, fresh)
            else:
                self.cancel_picker()
                self.node(text='已取消导出' if format == 'csv' else '已取消保存')
            self.wait('retry snapshot removed',lambda: self.cache_missing(fresh_source))
        assert not (self.names(directory) - before), 'An audit snapshot was not removed'
        result = {'format':'v2 backup' if format == 'csv' and self.args.ledger_backup else format,
                  'mode':mode,'worker_event':event,'pid_before':pid,'pid_after':new_pid,'provider_pid':provider_pid,
                  'breakpoint': {'type': type_name, 'method': method, 'line': line}, 'original_task': task,
                  'kill_method':kill_method,'stopped_with_saved_state':True,'staging_bytes':size,'staging_sha256':original_hash,
                  'same_task': True, 'old_pid_disappeared': True,
                  'snapshot_published_before_kill':mode=='completed','feedback':feedback,
                  'retry_and_cancel_passed':retry and not fixture_csv and report is None,
                  'image':image, 'data_rows':report['rows'] if report is not None else None,
                  'retry_target': retry_target, 'own_cache_cleaned':True,'target':target,'passed':True}
        print(json.dumps(result,ensure_ascii=False),flush=True); return result

    def run(self):
        avd = self.adb('emu','avd','name').decode().splitlines()[0].strip()
        assert self.args.serial.startswith('emulator-') and avd==self.args.expected_avd
        repo = Path(__file__).resolve().parents[1]
        self.source_root = repo/'app/src/main/java/com/yuanbao/ledger'
        self.classes = self.output/'classes'; self.classes.mkdir(exist_ok=True)
        subprocess.run([str(self.args.javac),'--add-modules','jdk.jdi','-d',str(self.classes),str(repo/'tools/LedgerGenerationGate.java')],check=True)
        settings={key:self.shell('settings get system '+key) for key in ('accelerometer_rotation','user_rotation')}
        self.active_gate = None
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
                try:
                    self.shell('settings put system accelerometer_rotation 0')
                    self.shell('settings put system user_rotation 0')
                    for format in self.args.formats:
                        for mode in self.args.modes:
                            cases.append(self.case(format, mode))
                except Exception:
                    traceback.print_exc()
                    self.screenshot('failure')
                    (self.output/'failure.xml').write_bytes(ET.tostring(self.tree(), encoding='utf-8'))
                    raise
                finally:
                    if self.active_gate is not None:
                        self.active_gate.close()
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
        result = {'timestamp':datetime.now(timezone.utc).isoformat(),'avd':avd,'serial':self.args.serial,
                  'api': self.shell('getprop ro.build.version.sdk'), 'cases':cases,'passed':True}
        if self.csv_fixture is not None:
            result.update(fixture=self.csv_fixture.fixture, fixture_cleanup=self.csv_fixture.fixture_cleanup)
        if self.report_fixture is not None:
            result.update(report_fixture=self.report_fixture.fixture, report_fixture_cleanup=self.report_fixture.fixture_cleanup)
        (self.output/'results.json').write_text(json.dumps(result,ensure_ascii=False,indent=2)+'\n',encoding='utf-8')


if __name__=='__main__':
    sys.stdout.reconfigure(encoding='utf-8');sys.stderr.reconfigure(encoding='utf-8')
    jdk = Path(os.environ.get('JAVA_HOME',r'C:\Program Files\Eclipse Adoptium\jdk-17.0.20.101-hotspot'))
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--serial',required=True)
    parser.add_argument('--expected-avd',default='AndroidLedger_Visual_1114')
    parser.add_argument('--adb',type=Path,default=Path(r'C:\Android\Sdk\platform-tools\adb.exe'))
    parser.add_argument('--java',type=Path,default=jdk/'bin/java.exe');parser.add_argument('--javac',type=Path,default=jdk/'bin/javac.exe')
    parser.add_argument('--formats',nargs='+',choices=['csv','png'],default=['csv','png'])
    parser.add_argument('--modes',nargs='+',choices=['early','partial','completed'],default=['early','partial','completed'])
    fixtures = parser.add_mutually_exclusive_group()
    fixtures.add_argument('--paged-fixture', action='store_true', help='Use isolated cross-page records and pause CSV after its first page.')
    fixtures.add_argument('--populated-report', action='store_true', help='Use a month report with isolated income and expenses.')
    fixtures.add_argument('--ledger-backup', action='store_true', help='Exercise the v2 backup action with an isolated ledger (use --formats csv).')
    parser.add_argument('--output',type=Path,default=Path(__file__).resolve().parents[1]/'app/build/reports/export-generation-interruption')
    GenerationAudit(parser.parse_args()).run()
