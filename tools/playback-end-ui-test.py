"""Verify the signed choice field, persistence and search on a default test emulator."""
from android_ui import adb, capture, dump, tap
import time

activity = 'com.zhiliaoapp.musically/dev.foxtok.app.MainActivity'
title = 'После окончания видео'
options = ['Как в TikTok', 'Пауза вместо повтора', 'Следующий ролик']


def labels():
    return [n.get('text') for n in dump().iter('node') if n.get('text')]


def search():
    tap('Поиск по настройкам')
    adb('shell', 'input', 'text', 'autoscroll')
    time.sleep(.4)
    adb('shell', 'input', 'keyevent', '4')
    assert title in labels()


def choose(index, shot):
    tap(title)
    rows = labels()
    assert all(option in rows for option in options), rows
    tap(options[index])
    capture('player-end-' + shot + '.png')
    tap('Сохранить')
    assert options[index] in labels(), labels()


scale = adb('shell', 'settings', 'get', 'system', 'font_scale').decode().strip()
try:
    adb('shell', 'am', 'start', '-W', '-n', activity)
    for i, theme in enumerate(['Eclipse', 'AMOLED', 'Monet']):
        tap('Обзор')
        tap(theme)
        tap('Настройки')
        search()
        assert options[i] in labels(), labels()
        capture('player-end-' + theme + '.png')
        choose((i + 1) % 3, theme + '-choice')
        tap('Сбросить')
        print(theme, 'passed', flush=True)
    adb('shell', 'settings', 'put', 'system', 'font_scale', '1.5')
    time.sleep(2)
    adb('shell', 'am', 'start', '-W', '-n', activity)
    tap('Настройки')
    tap('Плеер')
    assert title in labels()
    capture('player-end-large.png')
    tap(title)
    rows = labels()
    assert all(option in rows for option in options)
    capture('player-end-large-choice.png')
    tap('Отмена')
    print('150% passed')
finally:
    adb('shell', 'settings', 'put', 'system', 'font_scale', scale)
