"""Repeat the same lifecycle on an emulator with the pinned original or a known FoxTok APK."""
import argparse
import hashlib
import json
from pathlib import Path
import re
import time
from android_ui import adb, capture, ROOT, SERIAL

pkg = "com.zhiliaoapp.musically"
core = json.loads((ROOT / 'docs/core-48.1.3.json').read_text(encoding='utf8'))
parser = argparse.ArgumentParser()
parser.add_argument('--fox-apk', type=Path)
parser.add_argument('--label')
parser.add_argument('--settings', action='store_true')
parser.add_argument('--runs', type=int, default=3)
parser.add_argument('--observe', type=int, default=42, help='Seconds to monitor after leaving TikTok')
args = parser.parse_args()
if args.fox_apk:
    if not args.label or not re.fullmatch(r'fox[a-z0-9-]{1,48}', args.label):
        parser.error('Choose a separate evidence label starting with fox')
    with args.fox_apk.open('rb') as fp:
        expected = hashlib.file_digest(fp, 'sha256').hexdigest()
    label = args.label
else:
    if args.settings or args.label:
        parser.error('Settings and custom labels are only for a FoxTok APK')
    expected = core['sha256']
    label = 'original4813'
if not 1 <= args.runs <= 10:
    parser.error('Choose 1 to 10 runs')
if not 2 <= args.observe <= 3600:
    parser.error('Choose 2 to 3600 seconds')
apk = adb('shell', 'pm', 'path', pkg).decode().strip().removeprefix('package:')
assert apk.startswith('/data/app/') and '\n' not in apk
assert adb('shell', 'sha256sum', apk).decode().split()[0] == expected


def pid():
    candidates = adb('shell', 'pidof ' + pkg + ' || true').decode().split()
    if len(candidates) <= 1:
        return candidates[0] if candidates else ''
    processes = adb('shell', 'dumpsys', 'activity', 'processes').decode(errors='replace')
    record = re.search(r'\*APP\* UID \d+ ProcessRecord\{\w+ (\d+):' + re.escape(pkg) + '/', processes)
    return record[1] if record and record[1] in candidates else ''


results = []
for attempt in range(1, args.runs + 1):
    adb('shell', 'am', 'force-stop', pkg)
    since = adb('shell', 'date', '+%m-%d_%H:%M:%S.000').decode().strip().replace('_', ' ')
    if attempt == 1:
        window = since
    start = time.monotonic()
    launch = adb('shell', 'am', 'start', '-W', '-a', 'android.intent.action.MAIN',
                 '-c', 'android.intent.category.LAUNCHER', '-n',
                 pkg + '/com.ss.android.ugc.aweme.splash.SplashActivity').decode()
    original = pid()
    if original:
        time.sleep(max(0, 34 - (time.monotonic() - start)))
        capture(f'{label}-launch-{attempt}.png')
        if args.settings:
            adb('shell', 'am', 'start', '-W', '-n', pkg + '/dev.foxtok.app.MainActivity')
        else:
            adb('shell', 'input', 'keyevent', 'KEYCODE_HOME')
        end = time.monotonic() + args.observe
        while time.monotonic() < end:
            time.sleep(max(0, min(2, end - time.monotonic())))
            if pid() != original:
                break
    same = bool(original and pid() == original)
    if not same:
        # Native crash reporting is asynchronous. Preserve the stack before the next run.
        time.sleep(8)
    events = adb('logcat', '-b', 'events', '-d').decode(errors='replace').splitlines()
    # am_crash for native crashes can record system_server's PID.
    failures = [line for line in events if line[:18] >= since and (',' + pkg + ',') in line
                and ('am_crash' in line or 'am_anr' in line)]
    results.append(dict(attempt=attempt, launch=launch, pid=original,
                        seconds=round(time.monotonic()-start, 1), survived=same, failures=failures))
    action = 'FoxTok settings' if args.settings else 'Home'
    evidence = dict(serial=SERIAL, sha256=expected, action=action + ' 34 seconds after launch', runs=results)
    (ROOT / f'artifacts/{label}-evidence.json').write_text(json.dumps(evidence, indent=2), encoding='utf8')
    print(attempt, original, same, failures, flush=True)
    if failures and any('am_crash' in event for event in failures):
        break
    if not original:
        raise RuntimeError("No TikTok process, check the emulator for a system dialog")
crash = adb('logcat', '-b', 'crash', '-d').decode(errors='replace').splitlines()
(ROOT / f'artifacts/{label}-crash.txt').write_text('\n'.join(
    line for line in crash if line[:18] >= window and any(k in line for k in ('libTTMachineCore', 'libndk_translation',
        'Guest architecture', 'Process uptime', 'Fatal signal', 'Cmdline: ' + pkg))), encoding='utf8')
if any(not run['survived'] or run['failures'] for run in results):
    raise SystemExit('Lifecycle test failed. See the recorded events and crash stack.')
