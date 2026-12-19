"""Check download settings on an emulator profile with default export settings."""
from android_ui import adb, capture, dump, tap, ROOT
import argparse
import subprocess
import sys
import time

parser = argparse.ArgumentParser()
parser.add_argument('--clean', action='store_true', help='Also verify the clean save toggle on engine 43+')
parser.add_argument('--probe', action='store_true', help='Check the native builder with the toggle on, off, and restored')
args = parser.parse_args()
if args.probe:
    args.clean = True
clean = 'Скачивать без водяного знака'
pkg = 'com.zhiliaoapp.musically'
activity = pkg + '/dev.foxtok.app.MainActivity'
cover = 'Обложка из первого кадра'
quality = 'Качество JPEG'
names = 'Имена файлов'
prefix = 'Начало имени файла'


def labels():
    return [n.get('text') for n in dump().iter('node') if n.get('text')]


def reveal(label, down=True):
    for _ in range(12):
        rows = labels()
        if label in rows:
            return rows
        start, end = ('1800', '990') if down else ('600', '1770')
        adb('shell', 'input', 'swipe', '550', start, '550', end, '340')
    raise AssertionError((label, rows))


def back():
    reveal('Все разделы', False)
    tap('Все разделы')


def settings():
    tap('Настройки')
    reveal('Загрузки')
    tap('Загрузки')
    if args.clean:
        assert state(clean)
    else:
        assert 'Копия видео' in labels(), labels()


def state(label):
    for node in dump().iter('node'):
        if node.get('checkable') == 'true' and any(n.get('text') == label for n in node.iter('node')):
            return node.get('checked') == 'true'
    raise AssertionError('Missing switch ' + label)


def screen(name):
    time.sleep(.4)
    capture(('downloads-clean-' if args.clean else 'downloads-') + name + '.png')


def builder_check(enabled):
    assert state(clean) == enabled
    cmd = [sys.executable, str(ROOT / 'tools/download-request-test.py')]
    if not enabled:
        cmd.append('--ordinary')
    try:
        subprocess.run(cmd, check=True)
    finally:
        # Android finishes the target package when the instrumentation exits.
        open_downloads()
    assert state(clean) == enabled


def open_downloads():
    adb('shell', 'am', 'start', '-W', '-n', activity)
    tap('Настройки')
    if clean in labels():
        return
    if 'Все разделы' in labels():
        back()
    reveal('Загрузки')
    tap('Загрузки')


if args.probe:
    open_downloads()
    builder_check(True)
    screen('probe-on')
    try:
        tap(clean)
        builder_check(False)
        screen('probe-off')
    finally:
        if not state(clean):
            tap(clean)
    builder_check(True)
    screen('probe-restored')
    back()
    print('Native save request verified with toggle on, off and restored.')
    sys.exit(0)


original = adb('shell', 'settings', 'get', 'system', 'font_scale').decode().strip()
try:
    adb('shell', 'am', 'start', '-W', '-n', activity)
    for theme in ['Eclipse', 'AMOLED', 'Monet']:
        tap('Обзор')
        tap(theme)
        settings()
        screen(theme)
        if args.clean and theme == 'Eclipse':
            assert not state('Копия видео')
            tap(clean)
            assert not state(clean)
            screen('disabled')
            back()
            tap('Поиск по настройкам')
            adb('shell', 'input', 'text', 'watermark')
            adb('shell', 'input', 'keyevent', '4')
            assert not state(clean)
            screen('search')
            tap(clean)
            assert state(clean)
            tap('Сбросить')
            reveal('Загрузки')
            tap('Загрузки')
            assert state(clean) and not state('Копия видео')
        assert 'Зависит от настройки «' + cover + '»' in reveal('Зависит от настройки «' + cover + '»')
        if theme == 'Monet':
            reveal(cover, False)
            tap(cover)
            reveal('90 %')
            tap(quality)
            screen('slider')
            tap('Отмена')
            reveal(cover, False)
            tap(cover)
            reveal(names)
            tap(names)
            screen('name')
            tap('Свой текст, дата и время')
            tap('Сохранить')
            reveal(prefix)
            screen('custom')
            tap(prefix)
            assert 'Сохранить' in labels()
            screen('prefix')
            tap('Отмена')
            reveal(names, False)
            tap(names)
            tap('FoxTok, дата и время')
            tap('Сохранить')
            reveal('Зависит от настройки «Имена файлов»')
        back()
        print(theme, 'passed', flush=True)
    adb('shell', 'settings', 'put', 'system', 'font_scale', '1.5')
    time.sleep(2)
    adb('shell', 'am', 'start', '-W', '-n', activity)
    settings()
    screen('large')
    reveal(names)
    tap(names)
    assert 'Свой текст, дата и время' in labels()
    screen('large-name')
    tap('Отмена')
    back()
    print('150% passed')
finally:
    adb('shell', 'settings', 'put', 'system', 'font_scale', original)
