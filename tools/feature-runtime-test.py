"""Verify actual injected hooks via native diagnostics inside the running TikTok process."""
import argparse, json, re, time
from android_ui import adb, tap, dump, capture, ROOT, SERIAL


def labels(): return [n.get('text', '') for n in dump().iter('node') if n.get('text')]


def reveal(label):
    for _ in range(12):
        if label in labels(): return
        adb('shell', 'input', 'swipe', '550', '1800', '550', '850', '350')
    raise AssertionError('Missing label: ' + label)


parser = argparse.ArgumentParser()
parser.add_argument('--running', action='store_true', help='Check the host already running on this emulator')
parser.add_argument('--runtime', type=int)
parser.add_argument('--label', help='Keep evidence for an additional emulator run separate')
args = parser.parse_args()
if args.label and not re.fullmatch('[a-z0-9][a-z0-9-]{0,47}', args.label):
    parser.error("Use a short label with letters, digits or dashes")
if not args.running:
    adb('shell', 'am', 'start', '-W', '-n', 'com.zhiliaoapp.musically/dev.foxtok.app.MainActivity')
    tap('Обзор'); reveal('Открыть TikTok'); tap('Открыть TikTok')
    time.sleep(30)
adb('shell', 'am', 'start', '-W', '-n', 'com.zhiliaoapp.musically/dev.foxtok.app.MainActivity')
tap('Обновления')
adb('shell', 'input', 'swipe', '550', '500', '550', '2000', '180')
if args.runtime:
    assert f'{args.runtime} · API 2' in labels(), labels()
prefix = f'runtime-{args.runtime}' if args.runtime else 'api2'
if args.label:
    prefix = f'{prefix}-{args.label}'
capture(f'{prefix}-components.png')
reveal('Проверить патчи')
def diagnostic_stamp(rows):
    return next((row for row in rows if row.startswith("Локальная проверка · ")), None)

previous = diagnostic_stamp(labels())
tap('Проверить патчи')
until = time.monotonic() + 30
while time.monotonic() < until:
    rows = labels()
    stamp = diagnostic_stamp(rows)
    if stamp and stamp != previous and 'feed-ad' in rows: break
    time.sleep(1)
else:
    capture(f'{prefix}-diagnostics-failure.png')
    raise AssertionError('No local diagnostic results: ' + repr(labels()))
capture(f'{prefix}-diagnostics.png')
seen = set()
expected = ['feed-ad', 'feed-ad-off', 'feed-words', 'feed-story', 'feed-duration', 'feed-region',
            'feed-author', 'sim-country', 'sim-operator', 'clipboard', 'contacts', 'installed-apps',
            'clean-links', 'browser-policy']
if args.runtime and args.runtime >= 30:
    expected.extend(['feed-live', 'feed-photos', 'feed-products', 'feed-tako',
                     'player-quality', 'player-bitrate', 'player-codec', 'player-auto', 'player-fallback'])
failed = set()
if args.runtime and args.runtime >= 31:
    expected.append('player-seek')
if args.runtime and args.runtime >= 34:
    expected.extend(['feed-seen', 'info-date', 'info-region', 'info-counts'])
if args.runtime and args.runtime >= 35:
    expected.extend(['comment-text', 'comment-find', 'comment-author'])
if args.runtime and args.runtime >= 36:
    expected.append('player-resume')
if args.runtime and args.runtime >= 37:
    expected.extend(['comment-copy', 'comment-copy-off'])
if args.runtime and args.runtime >= 38:
    expected.extend(['background-once', 'background-remember', 'background-auto', 'ttm-private', 'ttm-original'])
if args.runtime and args.runtime >= 39:
    expected.extend(['upload-hd','feed-no-refresh','privacy-relay','privacy-live-relay'])
if args.runtime and args.runtime >= 40:
    expected.extend(['export-scope', 'export-source'])
if args.runtime and args.runtime >= 41:
    expected.extend(['nav-top', 'nav-bottom', 'nav-original'])
if args.runtime and args.runtime >= 42:
    expected.extend(['search-private', 'comment-voice', 'proxy-http', 'proxy-socks5'])
if args.runtime and args.runtime >= 43:
    expected.extend('clean-' + case for case in
                    ['on', 'mask', 'off', 'denied', 'hidden', 'blocked', 'required', 'missing', 'same', 'share', 'mute', 'drm'])
if args.runtime and args.runtime >= 44:
    expected.extend(['end-auto', 'end-pause', 'end-next'])
if args.runtime and args.runtime >= 45:
    expected.extend(['comment-photo-show', 'comment-photo-hide', 'comment-sticker-show',
                     'comment-sticker-hide', 'comment-4000', 'comment-10000'])
if args.runtime and args.runtime >= 46:
    expected.extend('preview-' + case for case in ['show', 'hide', 'empty', 'stale', 'auto'])
if args.runtime and args.runtime >= 47:
    expected.extend('language-' + case for case in ['ru', 'en', 'auto'])
for page in range(20):
    visible = labels()
    capture(f'{prefix}-checks-{page}.png')
    for code, status in zip(visible, visible[1:]):
        if code in expected and status in ('Проверено', 'Не пройдено'):
            seen.add(code)
            if status == 'Не пройдено':
                failed.add(code)
    if len(seen) == len(expected): break
    adb('shell', 'input', 'swipe', '550', '1800', '550', '850', '650')
assert not failed and seen == set(expected), {'failed': sorted(failed), 'missing': sorted(set(expected) - seen)}
capture(f'{prefix}-diagnostics-privacy.png')
evidence = f'{prefix}-evidence.json' if args.runtime or args.label else 'feature-runtime-evidence.json'
paths = adb('shell', 'pm', 'path', 'com.zhiliaoapp.musically').decode().splitlines()
assert len(paths) == 1 and paths[0].startswith('package:/data/app/')
digest = adb('shell', 'sha256sum', paths[0][8:]).decode().split()[0]
assert re.fullmatch('[a-f0-9]{64}', digest)
(ROOT/'artifacts'/evidence).write_text(json.dumps({
    'serial': SERIAL, 'installedSha256': digest,
    'method': 'real native Binder command, model/framework calls in actual TikTok classloader with installed Xposed hooks',
    'runtime': args.runtime, 'checkedAt': stamp,
    'passed': sorted(seen), 'serverFeaturesTested': False,
}, indent=2), encoding='utf-8')
print(f'{len(seen)} local checks passed', flush=True)
