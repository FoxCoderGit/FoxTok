"""Regression for a restart targeting an already running task with a TikTok popup."""
from android_ui import adb, dump, capture, tap, ROOT, SERIAL
import json
import time

pkg = 'com.zhiliaoapp.musically'
activity = pkg + '/dev.foxtok.app.MainActivity'
setting = 'Скрыть магазин'
restart = 'Перезапустить TikTok для применения'
prefix = 'restart-' + SERIAL


def pid():
    return adb('shell', 'pidof ' + pkg + ' || true').decode().strip()


def checked():
    for n in dump().iter('node'):
        if n.get('checkable') == 'true' and any(c.get('text') == setting for c in n.iter('node')):
            return n.get('checked') == 'true'
    raise AssertionError('Missing navigation switch')


def reveal(title, down=True):
    for _ in range(12):
        nodes = dump().iter('node')
        if any(n.get('text') == title for n in nodes):
            return
        start, end = ('1800', '1060') if down else ('580', '1800')
        adb('shell', 'input', 'swipe', '550', start, '550', end, '300')
    raise AssertionError(title)


def host_has_focus():
    windows = adb('shell', 'dumpsys', 'window').decode(errors='replace').splitlines()
    return any('mCurrentFocus=' in line and pkg + '/' in line and 'dev.foxtok.app.' not in line for line in windows)


before = pid()
assert before, 'Launch and confirm TikTok before this test'
path = adb('shell', 'pm', 'path', pkg).decode().strip().removeprefix('package:')
sha = adb('shell', 'sha256sum', path).decode().split()[0]
adb('shell', 'am', 'start', '-W', '-n', activity)
tap('Настройки')
reveal('Навигация')
tap('Навигация')
initial = checked()
tap(setting)
assert checked() != initial
tap(setting)
assert checked() == initial
reveal(restart)
capture(prefix + '-before.png')
tap(restart)
start = time.monotonic()
stable = None
while time.monotonic() - start < 95:
    time.sleep(1)
    now = pid()
    if now and now != before and host_has_focus():
        if stable is None:
            stable = (now, time.monotonic())
        assert now == stable[0], 'Host process ended during restart'
        if time.monotonic() - stable[1] >= 30:
            break
    elif stable:
        raise AssertionError('TikTok lost focus after restart')
else:
    raise AssertionError('TikTok did not open after applying settings')
duration = round(time.monotonic() - stable[1], 1)
adb('shell', 'am', 'start', '-W', '-n', activity)
tap('Обновления')
reveal('Проверка запуска')
assert any(n.get('text') == 'Подтверждена' for n in dump().iter('node'))
capture(prefix + '-after.png')
assert pid() == stable[0]
result = dict(sha256=sha, serial=SERIAL, oldPid=before, newPid=stable[0], foregroundSeconds=duration,
              settingRestored=True, trialConfirmed=True)
(ROOT/'artifacts'/f'{prefix}.json').write_text(json.dumps(result, indent=2), encoding='utf8')
print(result)
