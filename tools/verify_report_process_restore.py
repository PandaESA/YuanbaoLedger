"""Exercise report restoration across actual background-process death on a dedicated AVD.

Requires an already installed debug APK, adb, and Python 3. No database writes or
app-data reset. Force-stop is used only before each case, never for the death check.
"""
import argparse
from datetime import datetime, timezone
import hashlib
import json
from pathlib import Path
import re
import shlex
import shutil
import struct
import subprocess
import time
import xml.etree.ElementTree as ET

PACKAGE = 'com.yuanbao.ledger'


class Audit:
    def __init__(self, args):
        self.args = args
        self.output = args.output.resolve()
        self.output.mkdir(parents=True, exist_ok=True)
        self.tag = datetime.now().strftime('%Y%m%d-%H%M%S-%f')
        self.remote_xml = f'/sdcard/ledger-report-{self.tag}.xml'
        self.owned_downloads = set()
        self.owned_snapshots = set()

    def adb(self, *args, check=True):
        result = subprocess.run([str(self.args.adb), '-s', self.args.serial, *args], capture_output=True, timeout=40)
        if check and result.returncode:
            raise RuntimeError(result.stderr.decode(errors='replace') or result.stdout.decode(errors='replace'))
        return result.stdout

    def shell(self, command):
        return self.adb('shell', command).decode('utf-8').strip()

    def tree(self):
        for _ in range(4):
            output = self.shell('uiautomator dump --compressed ' + shlex.quote(self.remote_xml))
            if 'dumped to:' in output:
                return ET.fromstring(self.shell('cat ' + shlex.quote(self.remote_xml)))
            time.sleep(.5)
        raise AssertionError('No fresh accessibility dump: ' + output)

    def wait(self, description, predicate, timeout=30):
        end = time.monotonic() + timeout
        while time.monotonic() < end:
            result = predicate()
            if result is not False and result is not None:
                return result
            time.sleep(.3)
        raise AssertionError('Timed out: ' + description)

    @staticmethod
    def find(tree, text=None, description=None):
        return next((n for n in tree.iter('node') if
                     (text is None or n.get('text') == text) and
                     (description is None or n.get('content-desc') == description)), None)

    def node(self, text=None, description=None):
        def locate():
            node = self.find(self.tree(), text, description)
            return node if node is not None else False
        return self.wait(text or description, locate)

    def tap(self, node):
        left, top, right, bottom = map(int, re.findall(r'\d+', node.get('bounds')))
        assert right > left and bottom > top
        self.shell(f'input tap {(left + right) // 2} {(top + bottom) // 2}')

    def picker(self):
        return self.wait('DocumentsUI', lambda: any(n.get('package', '').endswith('documentsui') for n in self.tree().iter('node')))

    def select_downloads(self):
        names = ('Downloads', '下载', '下载内容')

        def roots(tree):
            return next((n for n in tree.iter('node') if n.get('resource-id', '').endswith(':id/roots_list')), None)

        def root_toggle():
            return next((n for n in self.tree().iter('node')
                         if n.get('content-desc') in ('Show roots', '显示根目录')), None)

        def downloads_row():
            drawer = roots(self.tree())
            return next((n for n in drawer.iter('node') if n.get('text') in names), None) if drawer is not None else None

        def selected():
            tree = self.tree()
            return roots(tree) is None and any(n.get('text') in names for n in tree.iter('node'))

        # DocumentsUI can remember a different provider from an earlier export test.
        if selected():
            return
        self.tap(self.wait('storage navigation', root_toggle))
        for attempt in range(2):
            self.tap(self.wait('Downloads in the storage drawer', downloads_row))
            try:
                self.wait('Downloads selected', selected, timeout=5)
                return
            except AssertionError:
                if attempt == 1 or roots(self.tree()) is None:
                    raise

    def screenshot(self, name):
        (self.output / (name + '.png')).write_bytes(self.adb('exec-out', 'screencap', '-p'))

    def resumed_activity(self):
        dump = self.shell('dumpsys activity activities')
        records = re.findall(
            r'^\s*(?:m?ResumedActivity|topResumedActivity)[:=]\s*ActivityRecord\{(\w+) u\d+ (\S+) t(\d+)',
            dump, re.M,
        )
        if records:
            record, component, task = records[-1]
            return {'record': record, 'component': component, 'task': int(task)}

    def stopped_with_state(self):
        dump = self.shell('dumpsys activity activities')
        match = re.search(r'\* Hist[^\n]*' + re.escape(PACKAGE) + r'/\.MainActivity[^\n]*\n(.*?)(?=\n\s*\* Hist|\Z)', dump, re.S)
        return bool(match and 'state=STOPPED' in match[1] and re.search(r'\b(?:mHaveState|haveState)=true\b', match[1]))

    def pid(self):
        return self.shell('pidof ' + PACKAGE + ' || true')

    def kill_background(self, fallback=False):
        self.wait('caller stopped with saved task state', self.stopped_with_state)
        old_pid = self.pid()
        assert re.fullmatch(r'\d+', old_pid), old_pid
        self.shell('am kill ' + PACKAGE)
        method = 'am kill'
        try:
            self.wait('application PID gone after am kill', lambda: not self.pid(), timeout=8)
        except AssertionError:
            assert fallback and self.pid() == old_pid
            assert self.stopped_with_state()
            self.shell(f'run-as {PACKAGE} kill -9 {old_pid}')
            self.wait('application PID gone after SIGKILL', lambda: not self.pid(), timeout=8)
            method = 'run-as SIGKILL'
        return old_pid, method

    def report_snapshots(self):
        return set(self.shell(f'run-as {PACKAGE} ls cache/monthly_reports').splitlines())

    def clean_temporary_files(self):
        for remote in self.owned_downloads | {self.remote_xml}:
            self.shell('rm -f ' + shlex.quote(remote))
        for source in self.owned_snapshots:
            self.shell(f'run-as {PACKAGE} rm -f ' + shlex.quote(source))

    def scroll_to_export(self):
        for _ in range(24):
            tree = self.tree()
            node = self.find(tree, text='保存图片')
            if node is not None and node.get('enabled') == 'true':
                return node
            pane = self.find(tree, description='单月报告列表')
            assert pane is not None, 'Report scroll pane is missing'
            left, top, right, bottom = map(int, re.findall(r'\d+', pane.get('bounds')))
            x, height = (left + right) // 2, bottom - top
            self.shell(f'input swipe {x} {top + int(height * .8)} {x} {top + int(height * .2)} 350')
        raise AssertionError('Export actions did not become available')

    def cancel_picker(self):
        if 'mInputShown=true' in self.shell('dumpsys input_method'):
            self.shell('input keyevent KEYCODE_BACK')
            self.wait('keyboard hidden', lambda: 'mInputShown=true' not in self.shell('dumpsys input_method'))
        self.shell('input keyevent KEYCODE_BACK')
        # Cold restoration can take seconds. A second back could dismiss the restored report.
        self.wait('DocumentsUI closed', lambda: not any(n.get('package', '').endswith('documentsui') for n in self.tree().iter('node')))

    def case(self, mode):
        print('Running ' + mode + ': rotate picker, kill background process, then return result.', flush=True)
        self.shell('settings put system user_rotation 0')
        self.shell('am force-stop ' + PACKAGE)  # Case setup; does not stand in for background-process death.
        self.shell('am start -W -n ' + PACKAGE + '/.MainActivity')
        for _ in range(12):
            if self.find(self.tree(), description='发现列表') is not None:
                break
            self.tap(self.node(description='发现'))
            time.sleep(.6)
        self.node(description='发现列表')
        self.tap(self.node(text='账单'))
        self.tap(self.node(description='上一个月账单'))
        year, current_month = map(int, self.shell('date +%Y-%m').split('-'))
        month = f'{year - 1}-12' if current_month == 1 else f'{year}-{current_month - 1:02}'
        self.node(text=f'{int(month[-2:])}月账单')
        self.shell(f'run-as {PACKAGE} mkdir -p cache/monthly_reports')
        before = self.report_snapshots()
        self.tap(self.scroll_to_export())
        self.picker()
        pending = self.report_snapshots() - before
        assert len(pending) == 1, pending
        source = 'cache/monthly_reports/' + pending.pop()
        assert re.fullmatch(r'cache/monthly_reports/monthly-' + month + r'-[\w-]+\.png', source)
        self.owned_snapshots.add(source)
        original_hash = self.shell(f'run-as {PACKAGE} sha256sum ' + shlex.quote(source)).split()[0]
        self.select_downloads()
        self.shell('settings put system user_rotation 1')
        self.wait('landscape DocumentsUI', lambda: self._is_landscape())
        self.screenshot(mode + '-picker-landscape')
        edit = self.wait('filename field', lambda: next((n for n in self.tree().iter('node') if n.get('class') == 'android.widget.EditText'), False))
        self.tap(edit)
        marker = 'ledger-lifecycle-' + self.tag + '-' + mode
        self.shell('input text _' + marker + '.png')
        # Landscape IME can cover the Save button without appearing in the app hierarchy.
        if 'mInputShown=true' in self.shell('dumpsys input_method'):
            self.shell('input keyevent KEYCODE_BACK')
        self.wait('keyboard hidden', lambda: 'mInputShown=true' not in self.shell('dumpsys input_method'))
        self.picker()
        edit = next(n for n in self.tree().iter('node') if n.get('class') == 'android.widget.EditText')
        filename = edit.get('text')
        if not filename.lower().endswith('.png'):
            filename += '.png'
        assert marker in filename
        assert '/' not in filename and '\\' not in filename
        remote = '/sdcard/Download/' + filename
        assert filename not in self.shell('ls -1 /sdcard/Download').splitlines()
        self.owned_downloads.add(remote)
        picker = self.resumed_activity()
        assert picker and 'documentsui/' in picker['component'], picker
        old_pid, method = self.kill_background()
        assert self.resumed_activity() == picker, 'DocumentsUI task changed during process death'
        if mode == 'save':
            tree = self.tree()
            save = next((n for n in tree.iter('node') if n.get('resource-id') == 'android:id/button1' and n.get('enabled') == 'true'), None)
            if save is None:
                save = self.find(tree, text='SAVE')
                if save is None:
                    save = self.find(tree, text='保存')
            assert save is not None
            self.tap(save)
            self.node(text='报告图片已保存')
        else:
            self.cancel_picker()
            self.node(text='已取消保存')
        new_pid = self.pid()
        assert re.fullmatch(r'\d+', new_pid) and new_pid != old_pid
        self.node(text=f'{int(month[-2:])}月账单')
        for label in ('保存图片', '分享报告'):
            assert self.node(text=label).get('enabled') == 'true'
        assert not (self.report_snapshots() - before), 'Temporary PNG or duplicate remains after return'
        self.screenshot(mode + '-restored-report')
        result = {'mode': mode, 'month': month, 'pid_before': old_pid, 'pid_after': new_pid,
                  'kill_method': method, 'original_task': picker, 'same_system_task': True,
                  'stopped_with_saved_state': True, 'old_pid_disappeared': True,
                  'pending_png_sha256': original_hash, 'pending_png_removed': True, 'scroll_and_route_restored': True,
                  'buttons_enabled': True}
        if mode == 'save':
            saved = self.output / 'saved-report.png'
            self.adb('pull', remote, str(saved))
            data = saved.read_bytes()
            assert data[:8] == b'\x89PNG\r\n\x1a\n'
            assert struct.unpack('>I', data[16:20])[0] == 1080
            assert hashlib.sha256(data).hexdigest() == original_hash
            result.update(saved_png_sha256=original_hash, saved_png_bytes=len(data), destination_created=True)
        else:
            assert filename not in self.shell('ls -1 /sdcard/Download').splitlines()
            result['destination_created'] = False
        print(json.dumps(result, ensure_ascii=False), flush=True)
        return result

    def _is_landscape(self):
        screen = next(self.tree().iter('node'))
        left, top, right, bottom = map(int, re.findall(r'\d+', screen.get('bounds')))
        return right - left > bottom - top

    def run(self):
        avd = self.adb('emu', 'avd', 'name').decode().splitlines()[0].strip()
        assert self.args.serial.startswith('emulator-') and avd == self.args.expected_avd, (self.args.serial, avd)
        settings = {key: self.shell('settings get system ' + key) for key in ('accelerometer_rotation', 'user_rotation')}
        try:
            self.shell('settings put system accelerometer_rotation 0')
            results = [self.case(mode) for mode in ('save', 'cancel')]
            report = {'timestamp': datetime.now(timezone.utc).isoformat(), 'avd': avd, 'serial': self.args.serial,
                      'api': self.shell('getprop ro.build.version.sdk'), 'cases': results, 'passed': True}
            (self.output / 'results.json').write_text(json.dumps(report, ensure_ascii=False, indent=2) + '\n', encoding='utf-8')
        except Exception:
            self.screenshot('failure')
            (self.output / 'failure.xml').write_bytes(ET.tostring(self.tree(), encoding='utf-8'))
            raise
        finally:
            try:
                for key, value in settings.items():
                    self.shell('settings delete system ' + key if value == 'null' else 'settings put system ' + key + ' ' + value)
            finally:
                self.clean_temporary_files()


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--serial', required=True)
    parser.add_argument('--expected-avd', default='AndroidLedger_Visual_1114')
    parser.add_argument('--adb', type=Path, default=shutil.which('adb') or r'C:\Android\Sdk\platform-tools\adb.exe')
    parser.add_argument('--output', type=Path, default=Path(__file__).resolve().parents[1] / 'app/build/reports/export-lifecycle')
    Audit(parser.parse_args()).run()
