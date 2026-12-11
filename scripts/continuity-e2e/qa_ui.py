import os
import re
import subprocess
import time
import xml.etree.ElementTree as ET
from pathlib import Path

root_path = Path.cwd()
evidence = root_path / 'qa-evidence'
evidence.mkdir(exist_ok=True)
pkg = os.environ['HG_TEST_PACKAGE']
main_activity = pkg + '/com.abdownloadmanager.android.ui.MainActivity'

class Phone:
    def __init__(self, port):
        self.serial = 'emulator-' + str(port)

    def adb(self, *args, timeout=30):
        return subprocess.check_output(['adb', '-s', self.serial, *args], stderr=subprocess.STDOUT, timeout=timeout)

    def ui(self):
        path = '/data/local/tmp/hyperget-qa-view.xml'
        for _ in range(5):
            try:
                output = self.adb('shell',
                    f'rm -f {path}; uiautomator dump --compressed {path} && cat {path}', timeout=20)
                start = output.find(b'<?xml')
                if start >= 0:
                    xml = output[start:]
                    tree = ET.fromstring(xml)
                    (evidence / f'{self.serial}-ui.xml').write_bytes(xml)
                    return tree
            except (subprocess.SubprocessError, ET.ParseError):
                pass
            time.sleep(1)
        self.shot(f'{self.serial}-ui-not-ready')
        raise RuntimeError(f'{self.serial}: accessibility did not produce a view hierarchy')

    def wait(self, labels, seconds=45, contains=False):
        if isinstance(labels, str):
            labels = {labels}
        end = time.monotonic() + seconds
        while time.monotonic() < end:
            try:
                root = self.ui()
                for node in root.iter('node'):
                    if node.get('enabled') == 'false':
                        continue
                    values = [node.get(key, '') for key in ('text', 'content-desc')]
                    match = any(x in values for x in labels) if not contains else any(x in v for x in labels for v in values)
                    if match:
                        return node
            except (subprocess.SubprocessError, ET.ParseError):
                pass
            time.sleep(.5)
        raise RuntimeError(f'{self.serial}: UI element missing {labels}')

    def tap(self, item, seconds=45):
        node = self.wait(item, seconds) if isinstance(item, (str, set)) else item
        x1, y1, x2, y2 = map(int, re.findall(r'\d+', node.attrib['bounds']))
        self.adb('shell', 'input', 'tap', str((x1+x2)//2), str((y1+y2)//2))
        time.sleep(.55)

    def shot(self, name):
        path = evidence / f'{name}.png'
        remote = '/data/local/tmp/hyperget-qa-screen.png'
        errors = []
        for attempt in range(3):
            try:
                if attempt == 1:
                    # Avoid a blocked exec-out stream; capture on-device and pull.
                    self.adb('shell', 'screencap', '-p', remote, timeout=25)
                    self.adb('pull', remote, str(path), timeout=20)
                    data = path.read_bytes()
                else:
                    data = self.adb('exec-out', 'screencap', '-p', timeout=25)
                if not data.startswith(b'\x89PNG\r\n\x1a\n') or not data.endswith(b'IEND\xaeB\x60\x82'):
                    raise ValueError('incomplete PNG screenshot')
                path.write_bytes(data)
                return path
            except (subprocess.SubprocessError, OSError, ValueError) as exc:
                errors.append(str(exc))
                path.unlink(missing_ok=True)
                print(f'{self.serial}: screenshot {name}, attempt {attempt+1}: {exc}', flush=True)
                time.sleep(2)
        raise RuntimeError(f'{self.serial}: screenshot {name} failed: {errors}')

    def back(self):
        self.adb('shell', 'input', 'keyevent', '4')
        time.sleep(.5)

    def go_home(self):
        self.adb('shell', 'am', 'start', '-n', main_activity)
        time.sleep(1)

    def drawer(self):
        self.tap({'Menu', 'Main menu', 'Open menu', 'Open main menu', 'Open navigation menu'})

    def center(self):
        self.drawer()
        self.tap('Device transfer')

    def sha(self, path):
        return self.adb('shell', 'sha256sum', path).decode().split()[0]

def startup():
    for device, size in [(Phone(5554), '480x960'), (Phone(5556), '640x1024')]:
        print(device.serial, device.adb('shell', 'getprop', 'ro.build.version.sdk').decode().strip(), flush=True)
        device.adb('shell', 'input', 'keyevent', '82')
        device.adb('shell', 'wm', 'size', size)
        density = '160' if device.serial.endswith('5556') else '200'
        device.adb('shell', 'wm', 'density', density)
        for key in ('window_animation_scale', 'transition_animation_scale', 'animator_duration_scale'):
            device.adb('shell', 'settings', 'put', 'global', key, '0')
        print(device.adb('install', '-r', '-g', os.environ['HG_TEST_APK'], timeout=100).decode().strip())
        device.adb('shell', 'appops', 'set', '--uid', pkg, 'MANAGE_EXTERNAL_STORAGE', 'allow')
        device.adb('shell', 'settings', 'put', 'system', 'screen_off_timeout', '1200000')
        device.go_home()
        time.sleep(4)
        for step in range(12):
            labels = {node.get('text') or node.get('content-desc') for node in device.ui().iter('node')}
            if 'Menu' in labels:
                break
            for label in ("Let's Go", "Next", "Skip", "Allow", "Got it"):
                if label in labels:
                    device.tap(label)
                    break
            else:
                time.sleep(2)
        device.wait('Menu')
        device.shot(f'{device.serial}-first-launch')

if __name__ == '__main__':
    startup()
