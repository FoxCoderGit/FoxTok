"""Exercise the comment editor choices on a dedicated emulator with confirmed engine 45."""
import argparse
import subprocess
import sys
import time
from android_ui import adb, capture, dump, tap, ROOT

parser = argparse.ArgumentParser()
parser.add_argument('--start', choices=['default', 'extended', 'hidden', 'restored', 'large'], default='default')
args = parser.parse_args()
activity = 'com.zhiliaoapp.musically/dev.foxtok.app.MainActivity'
length = 'Длина комментария'
photo = 'Фото в комментариях'
sticker = 'Стикеры в комментариях'
standard = 'Как в TikTok'


def rows():
    return [n.get('text') for n in dump().iter('node') if n.get('text')]


def reveal(label, down=True):
    for _ in range(10):
        labels = rows()
        if label in labels:
            return
        start, end = ('1700', '1080') if down else ('600', '1820')
        adb('shell', 'input', 'swipe', '530', start, '530', end, '250')
    raise AssertionError((label, labels))


def open_editor(theme):
    adb('shell', 'am', 'start', '-W', '-n', activity)
    tap('Обзор')
    reveal(theme)
    tap(theme)
    tap('Настройки')
    if 'Все разделы' in rows():
        tap('Все разделы')
    reveal('Комментарии')
    tap('Комментарии')
    reveal(length)
    assert photo in rows()


def set_choice(label, value, shot):
    reveal(label)
    tap(label)
    assert value in rows(), (label, value, rows())
    tap(value)
    capture('editor-' + shot + '.png')
    tap('Сохранить')
    visible = rows()
    assert label in visible and value in visible, (label, value, visible)


def probe(variant):
    subprocess.run([sys.executable, str(ROOT / 'tools/download-request-test.py'), '--editor', variant], check=True)


cases = [
    ('extended', 'Eclipse', '4 000 символов', 'Показывать'),
    ('hidden', 'AMOLED', '10 000 символов', 'Скрывать'),
    ('restored', 'Monet', standard, standard)
]
scale = adb('shell', 'settings', 'get', 'system', 'font_scale').decode().strip()
try:
    if args.start == 'default':
        probe('default')
    skip = ['default', 'extended', 'hidden', 'restored', 'large'].index(args.start)
    for index, (variant, theme, chars, entry) in enumerate(cases, 1):
        if index < skip:
            continue
        open_editor(theme)
        set_choice(length, chars, variant + '-limit')
        set_choice(photo, entry, variant + '-photo')
        set_choice(sticker, entry, variant + '-sticker')
        capture('editor-' + theme + '.png')
        probe(variant)
        print(theme, variant, 'passed', flush=True)
    adb('shell', 'settings', 'put', 'system', 'font_scale', '1.5')
    time.sleep(2)
    open_editor('Monet')
    capture('editor-large.png')
    tap(length)
    assert all(value in rows() for value in [standard, '4 000 символов', '10 000 символов'])
    capture('editor-large-limit.png')
    tap('Отмена')
    print('150% passed', flush=True)
finally:
    adb('shell', 'settings', 'put', 'system', 'font_scale', scale)
