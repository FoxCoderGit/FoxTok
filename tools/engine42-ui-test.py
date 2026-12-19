"""Exercise the new signed rows and endpoint validation in the single 0.2.6 APK."""
from android_ui import adb, dump, tap, capture, ROOT
import json
import re
import time

pkg = 'com.zhiliaoapp.musically'
activity = pkg + '/dev.foxtok.app.MainActivity'
installed = adb('shell', 'pm', 'path', pkg).decode().strip().removeprefix('package:')
assert adb('shell', 'sha256sum', installed).decode().split()[0] == json.loads(
    (ROOT/'artifacts/single-apk-0.2.6.json').read_text())['sha256']


def labels():
    return [n.get('text') for n in dump().iter('node') if n.get('text')]


def reveal(label):
    for _ in range(10):
        if label in labels():
            return
        adb('shell', 'input', 'swipe', '520', '1800', '520', '990', '300')
    raise AssertionError(label)


def search(query, title):
    tap('Поиск по настройкам')
    adb('shell', 'input', 'text', query)
    time.sleep(.4)
    adb('shell', 'input', 'keyevent', 'KEYCODE_BACK')
    assert title in labels()
    capture('engine42-' + query + '.png')
    tap('Сбросить')


adb('shell', 'am', 'start', '-W', '-n', activity)
tap('Настройки')
search('comment-voice', 'Голосовые комментарии')
search('search-private', 'Поиск без персонализации')
reveal('Прокси')
tap('Прокси')
assert 'Зависит от настройки «Адрес прокси»' in labels()
capture('engine42-proxy.png')
tap('Адрес прокси')
node = next(n for n in dump().iter('node') if n.get('class') == 'android.widget.EditText')
x1, y1, x2, y2 = map(int, re.findall(r'\d+', node.get('bounds')))
adb('shell', 'input', 'tap', str((x1+x2)//2), str((y1+y2)//2))
time.sleep(1)
adb('shell', 'input', 'text', 'example.org:65536')
time.sleep(.5)
adb('shell', 'input', 'keyevent', 'KEYCODE_BACK')
assert any('65535' in row for row in labels())
capture('engine42-invalid-port.png')
tap('Отмена')
assert 'Зависит от настройки «Адрес прокси»' in labels()
print('Voice and search visible, unset proxy disabled, invalid port rejected, profile unchanged')
