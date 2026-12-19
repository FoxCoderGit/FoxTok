"""Verify an explicitly connected phone without changing consent, system settings, or account data."""
import argparse, hashlib, io, json, os, pathlib, re, subprocess, sys, time, xml.etree.ElementTree as ET, zipfile
if sys.flags.optimize:
    raise SystemExit("APK verification requires Python assertions")
ROOT = pathlib.Path(__file__).resolve().parent.parent
p = argparse.ArgumentParser()
p.add_argument('--serial', required=True)
p.add_argument('--apk', type=pathlib.Path, required=True)
p.add_argument('--runtime', type=int, help="Expected active OTA version, defaults to the embedded runtime")
a = p.parse_args()
assert re.fullmatch(r'[A-Za-z0-9_-]+', a.serial)
match = re.fullmatch(r'FoxTok-(\d+\.\d+\.\d+)\.apk', a.apk.name)
if not match:
    p.error('Use a versioned FoxTok single APK')
version = match.group(1)
prefix = ('emulator-smoke-' if a.serial.startswith('emulator-') else 'phone-smoke-') + version
with zipfile.ZipFile(a.apk) as outer:
    module, = [n for n in outer.namelist() if n.startswith('assets/lspatch/modules/') and n.endswith('.apk')]
    with zipfile.ZipFile(io.BytesIO(outer.read(module))) as inner:
        bundled = int(inner.read('assets/bundled-runtime-version.txt'))
runtime = bundled if a.runtime is None else a.runtime
assert runtime > 0
def adb(*args): return subprocess.check_output(['adb', '-s', a.serial, *args], timeout=45)
def dump():
    path = '/sdcard/foxtok-phone-' + str(os.getpid()) + '.xml'
    try:
        for _ in range(5):
            adb('shell', 'rm', '-f', path)
            if b'dumped to:' in adb('shell', 'uiautomator', 'dump', path):
                return ET.fromstring(adb('shell', 'cat', path).decode())
            time.sleep(.5)
        raise AssertionError('No Android UI during transition')
    finally: adb('shell', 'rm', '-f', path)
def tap(label):
    tree = dump()
    nodes = [n for n in tree.iter('node') if n.get('text') == label]
    assert nodes, 'Missing FoxTok label: ' + label
    x1,y1,x2,y2 = map(int, re.findall(r'\d+', nodes[-1].get('bounds')))
    adb('shell', 'input', 'tap', str((x1+x2)//2), str((y1+y2)//2))
def texts(): return [n.get('text') for n in dump().iter('node') if n.get('text')]
def capture(name):
    focus = adb('shell', 'dumpsys', 'window').decode(errors='replace')
    assert any('mCurrentFocus=' in line and 'dev.foxtok.app.MainActivity' in line
               for line in focus.splitlines()), 'Only capture foreground FoxTok settings'
    path = ROOT/'artifacts/screenshots'/name
    path.parent.mkdir(exist_ok=True, parents=True)
    path.write_bytes(adb('exec-out', 'screencap', '-p'))

paths = adb('shell', 'pm', 'path', 'com.zhiliaoapp.musically').decode().splitlines()
assert len(paths) == 1 and paths[0].startswith('package:/data/app/')
installed_path = paths[0].removeprefix('package:')
assert re.fullmatch(r'/data/app/[A-Za-z0-9_~=/+.-]+/base\.apk', installed_path)
actual = adb('shell', 'sha256sum', installed_path).decode().split()[0]
with pathlib.Path(a.apk).open('rb') as f: expected = hashlib.file_digest(f, 'sha256').hexdigest()
assert actual == expected, 'Installed bytes differ'
adb('shell', 'am', 'start', '-n', 'com.zhiliaoapp.musically/dev.foxtok.app.MainActivity')
until = time.monotonic() + 30
while time.monotonic() < until:
    if 'Обзор' in texts(): break
    time.sleep(1)
else: raise AssertionError('FoxTok settings did not appear')
capture(f'{prefix}-settings.png')
tap('Обзор'); time.sleep(1); tap('Открыть TikTok')
until = time.monotonic() + 90
foreground = None
while time.monotonic() < until:
    focus = adb('shell', 'dumpsys', 'window').decode(errors='replace')
    host = next((line.strip() for line in focus.splitlines() if 'mCurrentFocus=' in line and
                 'com.zhiliaoapp.musically/' in line and 'dev.foxtok.app.' not in line), None)
    if not host:
        foreground = None
    elif foreground is None or foreground[0] != host:
        foreground = (host, time.monotonic())
    elif time.monotonic() - foreground[1] >= 32:
        break
    time.sleep(2)
else:
    raise AssertionError('TikTok did not retain foreground focus long enough for the engine trial')
adb('shell', 'am', 'start', '-n', 'com.zhiliaoapp.musically/dev.foxtok.app.MainActivity')
time.sleep(2); tap('Обновления'); time.sleep(1)
for _ in range(4):
    visible = texts()
    if f'{runtime} · API 2' in visible and version in visible:
        break
    assert 'Обновления' in visible and 'Не загружен' not in visible, 'Engine unavailable'
    adb('shell', 'input', 'swipe', '540', '540', '540', '1790', '300')
else:
    raise AssertionError('Expected version and engine not visible on the updates screen')
capture(f'{prefix}-updates.png')
for _ in range(12):
    if 'Проверка запуска' in visible and 'Подтверждена' in visible:
        break
    assert 'Выполняется' not in visible and 'Выполнен откат' not in visible, 'Engine trial not confirmed'
    adb('shell', 'input', 'swipe', '550', '1800', '550', '950', '320')
    visible = texts()
else:
    raise AssertionError('No confirmed trial status')
capture(f'{prefix}-confirmed.png')
# Only FoxTok settings are inspected; no TikTok feed/account/message UI is saved.
evidence = {'apkSha256': actual, 'version': version, 'runtime': runtime, 'api': 2,
    'emulator': a.serial.startswith('emulator-'), 'bundled': bundled, 'confirmed': True,
    'settingsOpened': True, 'consentChanged': False, 'systemSettingsChanged': False, 'userDataCleared': False}
(ROOT/f'artifacts/{prefix}-evidence.json').write_text(json.dumps(evidence, indent=2), encoding='utf-8')
print(f'Verified installed APK, FoxTok {version} settings and runtime {runtime}/API 2.', flush=True)
