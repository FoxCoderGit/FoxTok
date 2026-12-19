"""Confirm the signed language choice and host resources on an isolated Android emulator."""
import argparse
import re
import subprocess
import sys
import time
from android_ui import ROOT, adb, capture, dump, tap

activity = 'com.zhiliaoapp.musically/dev.foxtok.app.MainActivity'
title = 'Язык TikTok'
names = {'auto': 'Как в TikTok', 'ru': 'Русский', 'de': 'Deutsch', 'es': 'Español',
         'fr': 'Français', 'tr': 'Türkçe', 'uk': 'Українська', 'en': 'English', 'restored': 'Как в TikTok'}
parser = argparse.ArgumentParser()
parser.add_argument('--start', choices=[*names, 'large'], default='auto')
parser.add_argument('--stop-after', choices=list(names), default='restored')
parser.add_argument('--themes-only', action='store_true', help='Repeat one language per theme on the final APK')
parser.add_argument('--save-large', action='store_true', help='Also persist the last choice at 150% and restore it')
args = parser.parse_args()


def visible():
    return [n.get('text') for n in dump().iter('node') if n.get('text')]


def reveal(label, dialog=False):
    for _ in range(7):
        tree = dump()
        for node in tree.iter('node'):
            if node.get('text') != label:
                continue
            left, top, right, bottom = map(int, re.findall(r'\d+', node.get('bounds')))
            if bottom - top > (50 if dialog else 24):
                adb('shell', 'input', 'tap', str((left+right)//2), str((top+bottom)//2))
                time.sleep(.5)
                return
        start, end = ('1420', '1010') if dialog else ('1700', '1100')
        adb('shell', 'input', 'swipe', '540', start, '540', end, '300')
    raise AssertionError((label, visible()))


def probe(code):
    subprocess.run([sys.executable, str(ROOT / 'tools/download-request-test.py'), '--language', code], check=True)


def search():
    tap('Настройки')
    tap('Поиск по настройкам')
    adb('shell', 'input', 'text', 'locale')
    time.sleep(.5)
    adb('shell', 'input', 'keyevent', '4')


def select(code, theme):
    adb('shell', 'am', 'start', '-W', '-n', activity)
    if theme:
        tap('Обзор')
        reveal(theme)
    search()
    rows = visible()
    assert title in rows, rows
    capture('language-' + code + '-search.png')
    tap(title)
    reveal(names[code], dialog=True)
    capture('language-' + code + '-choice.png')
    tap('Сохранить')
    assert names[code] in visible()
    probe(code)
    print(code, 'passed', flush=True)


scale = adb('shell', 'settings', 'get', 'system', 'font_scale').decode().strip()
try:
    for code in list(names)[list(names).index(args.start) if args.start != 'large' else len(names):]:
        if args.themes_only and code not in ('auto', 'ru', 'de', 'es', 'restored'):
            continue
        if code == 'auto':
            probe('auto')
        else:
            select(code, {'ru': 'Eclipse', 'de': 'AMOLED', 'es': 'Monet'}.get(code))
        if code == args.stop_after and code != 'restored':
            sys.exit(0)
    adb('shell', 'settings', 'put', 'system', 'font_scale', '1.5')
    time.sleep(2)
    adb('shell', 'am', 'start', '-W', '-n', activity)
    search()
    assert title in visible()
    tap(title)
    capture('language-large-top.png')
    reveal(names['tr'], dialog=True)
    assert 'Отмена' in visible()
    capture('language-large-end.png')
    tap('Отмена')
    assert names['auto'] in visible()
    if args.save_large:
        tap(title)
        reveal(names['tr'], dialog=True)
        tap('Сохранить')
        assert names['tr'] in visible()
        capture('language-large-saved.png')
        probe('tr')
        select('restored', None)
    print('150% passed', flush=True)
finally:
    adb('shell', 'settings', 'put', 'system', 'font_scale', scale)
