"""Exercise 0.2.6 category icons, navigation settings and search on an isolated emulator."""
import time
from android_ui import adb, capture, dump, tap

pkg = 'com.zhiliaoapp.musically'
activity = pkg + '/dev.foxtok.app.MainActivity'
shop = 'Скрыть магазин'


def reveal(label, down=True):
    for _ in range(12):
        tree = dump()
        if any(n.get('text') == label for n in tree.iter('node')):
            return tree
        start, end = ('1800', '990') if down else ('600', '1770')
        adb('shell', 'input', 'swipe', '550', start, '550', end, '340')
    raise AssertionError(label)


def state(label):
    for node in reveal(label).iter('node'):
        if node.get('checkable') == 'true' and any(n.get('text') == label for n in node.iter('node')):
            return node.get('checked') == 'true'
    raise AssertionError('Missing switch ' + label)


def open_tabs(theme):
    tap('Обзор')
    tap(theme)
    tap('Настройки')
    reveal('Навигация')
    capture(f'nav-{theme}-menu.png')
    tap('Навигация')
    assert not state(shop)
    capture(f'nav-{theme}.png')


def home():
    reveal('Все разделы', False)
    tap('Все разделы')


scale = adb('shell', 'settings', 'get', 'system', 'font_scale').decode().strip()
try:
    adb('shell', 'am', 'start', '-W', '-n', activity)
    for theme in ('Eclipse', 'AMOLED', 'Monet'):
        open_tabs(theme)
        if theme == 'Monet':
            tap(shop)
            assert state(shop)
            tap(shop)
            assert not state(shop)
            assert not state('Скрыть «Входящие»')
            capture('nav-bottom.png')
        home()
        print(theme, 'passed', flush=True)
    for query, label in [('m4a', 'Звук из видео'), ('nav-inbox', 'Скрыть «Входящие»')]:
        tap('Поиск по настройкам')
        adb('shell', 'input', 'text', query)
        adb('shell', 'input', 'keyevent', '4')
        assert not state(label)
        capture(f'nav-search-{query}.png')
        tap('Сбросить')
    adb('shell', 'settings', 'put', 'system', 'font_scale', '1.5')
    time.sleep(2)
    adb('shell', 'am', 'start', '-W', '-n', activity)
    tap('Настройки')
    reveal('Навигация')
    tap('Навигация')
    assert not state(shop)
    capture('nav-large.png')
    home()
    print('Search and large font passed')
finally:
    adb('shell', 'settings', 'put', 'system', 'font_scale', scale)
