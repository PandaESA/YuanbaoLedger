"""Audit the real PNG chooser across background-process death on the dedicated AVD.

Install debug and androidTest APKs first. The test APK supplies a receiving UID;
no third-party app, network service, database reset, or user-document write is used.
"""
import argparse
from datetime import datetime, timezone
import json
from pathlib import Path
import re
import shlex
import shutil
import time
import xml.etree.ElementTree as ET
from verify_export_write_restore import WriteAudit, PACKAGE

CONTROL = 'content://com.yuanbao.ledger.test.share-control'
RECEIVER = 'com.yuanbao.ledger.test:share_receiver'


class ShareAudit(WriteAudit):
    def control(self, method, arg=None):
        command = 'content call --uri ' + CONTROL + ' --method ' + shlex.quote(method)
        if arg is not None:
            command += ' --arg ' + shlex.quote(arg)
        response = self.shell(command)
        assert 'json=' in response, response
        return json.JSONDecoder().raw_decode(response.split('json=', 1)[1])[0]

    def chooser(self):
        # The native accessibility tree can include offscreen targets, whereas
        # uiautomator's compressed dump only exposes visible rows. Expand and
        # scroll the real sheet before tapping a target from its visible bounds.
        for _ in range(10):
            tree = self.tree()
            if self.find(tree, text='Ledger PNG receiver') is not None:
                return True
            screen = next(tree.iter('node'))
            left, top, right, bottom = map(int, re.findall(r'\d+', screen.get('bounds')))
            if any(n.get('package') == 'com.android.intentresolver' for n in tree.iter('node')):
                self.shell(f'input swipe {(left + right) // 2} {int(bottom * .65)} {(left + right) // 2} {int(bottom * .2)} 400')
            time.sleep(.3)
        raise AssertionError('Local receiving target not visible in the system chooser')

    def digest(self, source):
        return self.shell(f'run-as {PACKAGE} sha256sum ' + shlex.quote(source)).split()[0]

    def chooser_task(self):
        task = self.resumed_activity()
        return task if task and task['component'].endswith(('ChooserActivity', 'ChooserActivityLauncher')) else None

    def restored(self, month):
        self.node(description='单月报告列表')
        self.node(text=f'{int(month[-2:])}月账单')
        self.scroll_to_export()
        for label in ('分享报告', '保存图片'):
            assert self.node(text=label).get('enabled') == 'true'
        time.sleep(1)
        assert self.find(self.tree(), text='Ledger PNG receiver') is None, 'Chooser reopened unexpectedly'

    def assert_received(self, source, digest, receiver_pid):
        result = self.control('state')
        assert result['pid'] == int(receiver_pid)
        assert result['launches'] == 1 and result['clipMatches'], result
        assert result['action'] == 'android.intent.action.SEND' and result['mime'] == 'image/png'
        assert result['readGranted'] and result['readable'] and result['writeDenied']
        assert not result['writeGranted'] and result['flags'] & 2 == 0
        assert result['sha256'] == digest and result['width'] == 1080 and result['height'] > 2500
        assert result['bytes'] == int(self.shell(f'run-as {PACKAGE} stat -c %s ' + shlex.quote(source)))
        app_uid = int(re.search(r'uid=(\d+)', self.shell(f'run-as {PACKAGE} id')).group(1))
        assert result['uid'] != app_uid
        return result

    def case(self, mode):
        print('Sharing PNG: ' + mode, flush=True)
        self.control('reset')
        self.shell('settings put system user_rotation 0')
        self.shell('am force-stop ' + PACKAGE)  # Setup only; never the lifecycle death check.
        # Clear only this app's old task during setup, including a chooser left
        # open by an interrupted previous audit. Never clear the recovery task.
        self.shell('am start -W -f 0x10008000 -n ' + PACKAGE + '/.MainActivity')
        for _ in range(12):
            if self.find(self.tree(), description='发现列表') is not None:
                break
            self.tap(self.node(description='发现'))
            time.sleep(.5)
        self.node(description='发现列表')
        self.tap(self.node(text='账单'))
        self.node(description='单月报告列表')
        self.tap(self.node(description='上一个月账单'))
        year, current = map(int, self.shell('date +%Y-%m').split('-'))
        month = f'{year - 1}-12' if current == 1 else f'{year}-{current - 1:02}'
        self.scroll_to_export()
        self.shell(f'run-as {PACKAGE} mkdir -p cache/monthly_reports')
        before = self.report_snapshots()
        self.tap(self.node(text='分享报告'))
        self.chooser()
        added = self.report_snapshots() - before
        assert len(added) == 1, added
        source = 'cache/monthly_reports/' + added.pop()
        assert re.fullmatch(r'cache/monthly_reports/monthly-' + month + r'-[\w-]+\.png', source), source
        self.owned_snapshots.add(source)
        digest = self.digest(source)
        uri = 'content://com.yuanbao.ledger.report-files/monthly_reports/' + source.rsplit('/', 1)[1]
        initial = self.control('probe', uri)
        assert not initial['readable'] and not initial['readGranted'] and initial['writeDenied']
        self.shell('settings put system user_rotation 1')
        self.wait('landscape chooser', self._is_landscape)
        self.wait('system chooser in landscape', self.chooser_task)
        self.screenshot(mode + '-chooser-landscape')
        # On some system images the compact landscape sheet clips receiver labels.
        self.shell('settings put system user_rotation 0')
        self.wait('portrait chooser', lambda: not self._is_landscape())
        self.chooser()
        self.screenshot(mode + '-chooser')
        print(mode + ': chooser rotated; immutable source verified', flush=True)
        received_before = None
        receiver_pid = self.shell('pidof ' + RECEIVER)
        if mode == 'receiver-return':
            self.tap(self.node(text='Ledger PNG receiver'))
            self.node(text='Finish receiver')
            received_before = self.assert_received(source, digest, receiver_pid)
            self.screenshot(mode + '-before-death')
        task = self.resumed_activity()
        assert task is not None
        component = task['component']
        if mode == 'receiver-return':
            assert component.endswith('/com.yuanbao.ledger.testing.ShareReceiverActivity'), task
        else:
            assert task == self.chooser_task(), task
        # A translucent chooser only pauses its visible caller, without saving
        # task state. Cover the task with Settings (without changing a setting)
        # to make Android stop/save both Activities. Home would close the sheet.
        covered = not self.stopped_with_state()
        if covered:
            self.shell('am start -W -a android.settings.SETTINGS')
        old_pid, method = self.kill_background(fallback=True)
        print(mode + ': original application PID gone', flush=True)
        assert self.shell('pidof ' + RECEIVER) == receiver_pid
        # Reveal the original task by closing the temporary opaque cover. Never
        # launch a new MainActivity or construct a replacement share Intent.
        if covered:
            self.shell('input keyevent KEYCODE_BACK')
        self.wait('original chooser or receiver task resumed', lambda: self.resumed_activity() == task)
        received_after = None
        if mode == 'chooser-cancel':
            self.chooser()
            self.shell('input keyevent KEYCODE_BACK')
            assert self.control('state').get('launches', 0) == 0
        else:
            if mode == 'chooser-receive':
                self.chooser()
                self.tap(self.node(text='Ledger PNG receiver'))
            self.node(text='Finish receiver')
            # Read again from the independent UID, opening a new FileProvider FD
            # after its hosting process died, rather than trusting cached bytes.
            probe = self.control('probe', uri)
            assert probe['readable'] and probe['sha256'] == digest and probe['writeDenied']
            received_after = self.assert_received(source, digest, receiver_pid)
            self.screenshot(mode + '-received')
            self.tap(self.node(text='Finish receiver'))
        self.restored(month)
        new_pid = self.pid()
        assert re.fullmatch(r'\d+', new_pid) and old_pid != new_pid
        assert self.report_snapshots() - before == {source.rsplit('/', 1)[1]}, 'Unexpected duplicate generation'
        assert self.digest(source) == digest
        expired = self.control('probe', uri)
        assert not expired['readable'] and not expired['readGranted'] and expired['writeDenied'], expired
        self.screenshot(mode + '-restored')
        result = dict(mode=mode, month=month, pid_before=old_pid, pid_after=new_pid,
                      receiver_pid=receiver_pid, kill_method=method, source_sha256=digest,
                      stopped_with_saved_state=True, old_pid_disappeared=True, opaque_settings_cover=covered,
                      original_task=task, same_system_task=True, received_before=received_before,
                      received_after=received_after, permission_after_return=expired,
                      no_duplicate_generation_or_chooser=True, buttons_enabled=True, passed=True)
        # Remove only this audit's snapshot after all receiving activities finish.
        self.shell(f'run-as {PACKAGE} rm ' + shlex.quote(source))
        assert not (self.report_snapshots() - before)
        result['audit_snapshot_removed_after_grant_check'] = True
        print(json.dumps(result, ensure_ascii=False), flush=True)
        return result

    def run(self):
        avd = self.adb('emu', 'avd', 'name').decode().splitlines()[0].strip()
        assert self.args.serial.startswith('emulator-') and avd == self.args.expected_avd
        settings = {key: self.shell('settings get system ' + key) for key in ('accelerometer_rotation', 'user_rotation')}
        try:
            self.shell('settings put system accelerometer_rotation 0')
            results = [self.case(mode) for mode in ('chooser-cancel', 'chooser-receive', 'receiver-return')]
            report = dict(timestamp=datetime.now(timezone.utc).isoformat(), avd=avd, serial=self.args.serial,
                          api=self.shell('getprop ro.build.version.sdk'), cases=results, passed=True)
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
    parser.add_argument('--output', type=Path, default=Path(__file__).resolve().parents[1] / 'app/build/reports/share-lifecycle')
    ShareAudit(parser.parse_args()).run()
