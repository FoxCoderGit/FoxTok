"""Exercise the signed preview setting and the detached native seek controller on a test emulator."""
import argparse
import subprocess
import sys
import time
from android_ui import ROOT, adb, capture, dump, tap

parser = argparse.ArgumentParser()
parser.add_argument('--start', choices=['auto', 'show', 'hide', 'restored', 'large'], default='auto')
args = parser.parse_args()
activity = 'com.zhiliaoapp.musically/dev.foxtok.app.MainActivity'
title = 'Кадр при перемотке'
options = ['Как в TikTok', 'Показывать при наличии кадров', 'Скрывать']


def rows():
    return [n.get('text') for n in dump().iter('node') if n.get('text')]


def reveal(label):
    for _ in range(8):
        visible = rows()
        if label in visible:
            return
        adb('shell', 'input', 'swipe', '530', '1720', '530', '1100', '280')
    raise AssertionError((label, visible))


def open_settings():
    adb('shell', 'am', 'start', '-W', '-n', activity)
    tap('Обзор')


def probe(mode):
    subprocess.run([sys.executable, str(ROOT / 'tools/download-request-test.py'), '--preview', mode], check=True)


steps = ['auto', 'show', 'hide', 'restored', 'large']
scale = adb('shell', 'settings', 'get', 'system', 'font_scale').decode().strip()
try:
    if args.start == 'auto':
        probe('auto')
    for index, theme in enumerate(['Eclipse', 'AMOLED', 'Monet']):
        if steps.index(args.start) > index + 1:
            continue
        open_settings()
        reveal(theme)
        tap(theme)
        tap('Настройки')
        tap('Поиск по настройкам')
        adb('shell', 'input', 'text', 'thumbnail')
        time.sleep(.5)
        adb('shell', 'input', 'keyevent', '4')
        visible = rows()
        assert title in visible and options[index] in visible, visible
        capture('seek-preview-' + theme + '.png')
        tap(title)
        visible = rows()
        assert all(value in visible for value in options), visible
        choice = options[(index+1) % len(options)]
        tap(choice)
        capture('seek-preview-' + theme + '-choice.png')
        tap('Сохранить')
        assert choice in rows()
        tap('Сбросить')
        probe(steps[index+1])
        print(theme, 'passed', flush=True)
    adb('shell', 'settings', 'put', 'system', 'font_scale', '1.5')
    time.sleep(2)
    open_settings()
    tap('Настройки')
    reveal('Плеер')
    tap('Плеер')
    reveal(title)
    capture('seek-preview-large.png')
    tap(title)
    visible = rows()
    assert all(value in visible for value in options) and 'Сохранить' in visible, visible
    capture('seek-preview-large-choice.png')
    tap('Отмена')
    print('150% passed', flush=True)
finally:
    adb('shell', 'settings', 'put', 'system', 'font_scale', scale)
