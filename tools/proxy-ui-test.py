"""Exercise app-only proxy on the isolated emulator. Never relay requests or read destinations."""
import json
import re
import socketserver
import threading
import time
from android_ui import adb, capture, dump, ROOT, SERIAL, tap

pkg = 'com.zhiliaoapp.musically'
act = pkg + '/dev.foxtok.app.MainActivity'
address = '10.0.2.2:18841'
switch = 'Использовать прокси'
restart = 'Перезапустить TikTok для применения'
counts = {'HTTP': 0, 'SOCKS5': 0}
lock = threading.Lock()


class Sink(socketserver.BaseRequestHandler):
    def handle(self):
        self.request.settimeout(3)
        try:
            # Only the protocol prefix. Close every connection without negotiating or forwarding.
            first = self.request.recv(1)
            if first == b'\x05':
                with lock:
                    counts['SOCKS5'] += 1
                self.request.sendall(b'\x05\xff')
            elif first == b'C' and self.request.recv(7) == b'ONNECT ':
                with lock:
                    counts['HTTP'] += 1
                self.request.sendall(b'HTTP/1.1 503 Unavailable\r\nConnection: close\r\nContent-Length: 0\r\n\r\n')
        except OSError:
            return


def labels():
    return [n.get('text') for n in dump().iter('node') if n.get('text')]


def hide_keyboard():
    time.sleep(.7)
    if b'mInputShown=true' in adb('shell', 'dumpsys', 'input_method'):
        adb('shell', 'input', 'keyevent', 'KEYCODE_BACK')
        time.sleep(.6)


def reveal(label, down=True):
    for _ in range(14):
        if label in labels():
            return
        start, end = ('1800', '920') if down else ('600', '1700')
        adb('shell', 'input', 'swipe', '530', start, '530', end, '350')
    raise AssertionError(label)


def checked():
    for n in dump().iter('node'):
        if n.get('checkable') == 'true' and any(c.get('text') == switch for c in n.iter('node')):
            return n.get('checked') == 'true'
    raise AssertionError('Missing proxy switch')


def panel():
    adb('shell', 'am', 'start', '-W', '-n', act)
    hide_keyboard()
    tap('Настройки')
    hide_keyboard()
    if 'Сбросить' in labels():
        tap('Сбросить')
    if switch not in labels():
        reveal('Прокси')
        tap('Прокси')
    assert switch in labels()


def edit_address(value):
    tap('Адрес прокси')
    field = next(n for n in dump().iter('node') if n.get('class') == 'android.widget.EditText')
    x1, y1, x2, y2 = map(int, re.findall(r'\d+', field.get('bounds')))
    adb('shell', 'input', 'tap', str((x1+x2)//2), str((y1+y2)//2))
    time.sleep(.7)
    adb('shell', 'input', 'keyevent', 'KEYCODE_MOVE_END')
    adb('shell', 'input', 'keyevent', *(['KEYCODE_DEL'] * (len(address) + 2)))
    if value:
        adb('shell', 'input', 'text', value)
    adb('shell', 'input', 'keyevent', 'KEYCODE_BACK')
    time.sleep(.5)
    tap('Сохранить')
    hide_keyboard()


def protocol(value):
    tap('Протокол прокси')
    capture('proxy-options.png')
    tap(value)
    tap('Сохранить')


def run(value):
    hide_keyboard()
    reveal(restart)
    capture('proxy-' + value + '.png')
    old = adb('shell', 'pidof ' + pkg + ' || true').strip()
    before = counts[value]
    tap(restart)
    deadline = time.monotonic() + 45
    restarted = False
    while time.monotonic() < deadline:
        time.sleep(2)
        current = adb('shell', 'pidof ' + pkg + ' || true').strip()
        if current and current != old:
            restarted = True
        if restarted and counts[value] > before:
            break
    with lock:
        observed = counts[value] - before
    print(value, observed, 'restarted', restarted, flush=True)
    (ROOT / 'artifacts' / ('proxy-' + value + '.json')).write_text(json.dumps(dict(
        serial=SERIAL, protocol=value, handshakes=observed, restarted=restarted, relayed=False
    ), indent=2), encoding='utf8')
    assert restarted, 'Restart did not run'
    return observed


with socketserver.ThreadingTCPServer(('127.0.0.1', 18841), Sink) as server:
    threading.Thread(target=server.serve_forever, daemon=True).start()
    panel()
    initial = labels()
    assert address in initial or (not checked() and any('proxy.example.org:8080' in x for x in initial)), 'Use an empty proxy profile'
    results = {}
    try:
        if 'SOCKS5' in initial:
            protocol('HTTP')
        if address not in initial:
            edit_address(address)
        assert address in labels()
        if checked():
            tap(switch)
        tap(switch)
        assert checked()
        results['HTTP'] = run('HTTP')
        panel()
        protocol('SOCKS5')
        results['SOCKS5'] = run('SOCKS5')
    finally:
        panel()
        if checked():
            tap(switch)
        if 'SOCKS5' in labels():
            protocol('HTTP')
        if address in labels():
            edit_address('')
        assert not checked() and address not in labels()
        capture('proxy-restored.png')
        hide_keyboard()
        reveal(restart)
        tap(restart)
        time.sleep(30)
        server.shutdown()
    (ROOT/'artifacts/proxy-probe.json').write_text(json.dumps(dict(serial=SERIAL, handshakes=results,
        relayed=False, settingsRestored=True), indent=2), encoding='utf8')
    assert results['HTTP'] and results['SOCKS5'], results
