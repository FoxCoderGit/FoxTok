"""Real emulator telemetry, audited read-only over SSH. Preserve all existing installations."""
import json, shlex, time
from android_ui import adb, tap, dump, capture, ROOT
from deploy import connect, run


def reveal(label):
    for _ in range(7):
        if any(n.get('text') == label for n in dump().iter('node')):
            return
        adb('shell', 'input', 'swipe', '550', '1800', '550', '800', '350')
    raise AssertionError('Missing setting: ' + label)


def wait_for(read, predicate, seconds=45):
    until = time.monotonic() + seconds
    while time.monotonic() < until:
        value = read()
        if predicate(value): return value
        time.sleep(1)
    raise AssertionError('Timed out waiting for telemetry state')


c = connect()
test_id = None
try:
    def audit():
        script = """const{DatabaseSync}=require('node:sqlite');const d=new DatabaseSync('/state/foxtok.sqlite',{readOnly:true});
        console.log(JSON.stringify(d.prepare(`SELECT i.id,c.version consentVersion,p.foreground,p.lastActive,
        COALESCE((SELECT SUM(totalMs) FROM usage_days WHERE installId=i.id),0) usageMs
        FROM installs i LEFT JOIN telemetry_consent c ON c.installId=i.id LEFT JOIN presence p ON p.installId=i.id`).all()));d.close();"""
        return json.loads(run(c, 'docker exec foxtok-api node -e ' + shlex.quote(script)))

    baseline = {r['id'] for r in audit()}
    adb('shell', 'am', 'start', '-W', '-n', 'com.zhiliaoapp.musically/dev.foxtok.app.MainActivity')
    labels = [n.get('text') for n in dump().iter('node')]
    if 'Без статистики' in labels: tap('Без статистики')
    tap('Настройки')
    if any(n.get('text') == 'Разделы настроек' for n in dump().iter('node')):
        reveal('Приватность'); tap('Приватность')
    reveal('Добровольная аналитика'); tap('Добровольная аналитика')
    capture('analytics-native-consent.png'); tap('Разрешить')
    rows = wait_for(audit, lambda values: len({r['id'] for r in values} - baseline) == 1)
    test_id = next(r['id'] for r in rows if r['id'] not in baseline)
    def own(): return next((r for r in audit() if r['id'] == test_id), None)
    first = wait_for(own, lambda r: r and r['consentVersion'] == 2 and r['foreground'] == 1)
    time.sleep(35)
    foreground = wait_for(own, lambda r: r['usageMs'] >= first['usageMs'] + 25000)
    capture('analytics-native-enabled.png')
    adb('shell', 'input', 'keyevent', '223')
    locked = wait_for(own, lambda r: r['foreground'] == 0)
    time.sleep(35)
    locked_after = own()
    assert locked_after['usageMs'] == locked['usageMs'], 'Locked-screen time must not count'
    adb('shell', 'input', 'keyevent', '224')
    adb('shell', 'wm', 'dismiss-keyguard')
    wait_for(own, lambda r: r['foreground'] == 1)
    adb('shell', 'input', 'keyevent', '3')
    background = wait_for(own, lambda r: r['foreground'] == 0)
    time.sleep(35)
    idle = own()
    assert idle['usageMs'] == background['usageMs'], 'Background time must not count'
    adb('shell', 'am', 'start', '-W', '-n', 'com.zhiliaoapp.musically/dev.foxtok.app.MainActivity')
    tap('Обзор'); reveal('Открыть TikTok'); tap('Открыть TikTok')
    host = wait_for(own, lambda r: r['foreground'] == 1)
    time.sleep(35)
    host_after = wait_for(own, lambda r: r['usageMs'] >= host['usageMs'] + 20000)
    adb('shell', 'am', 'start', '-W', '-n', 'com.zhiliaoapp.musically/dev.foxtok.app.MainActivity')
    tap('Настройки')
    if any(n.get('text') == 'Разделы настроек' for n in dump().iter('node')):
        reveal('Приватность'); tap('Приватность')
    reveal('Добровольная аналитика'); tap('Добровольная аналитика')
    wait_for(own, lambda r: r is None)
    after = audit()
    assert baseline <= {r['id'] for r in after}, 'Existing installations must be preserved'
    capture('analytics-native-erased.png')
    evidence = {'baselineInstallations': len(baseline), 'ownTestErased': True,
        'consentVersion': first['consentVersion'], 'foregroundMs': foreground['usageMs'],
        'backgroundDeltaMs': idle['usageMs'] - background['usageMs'],
        'lockedScreenDeltaMs': locked_after['usageMs'] - locked['usageMs'],
        'hostForegroundDeltaMs': host_after['usageMs'] - host['usageMs']}
    (ROOT / 'artifacts/analytics-native-evidence.json').write_text(json.dumps(evidence, indent=2), encoding='utf-8')
    print('Android analytics passed: explicit consent, active time, no background time, host bridge, scoped erasure.', flush=True)
finally:
    # Never delete by database mutation; the app's authenticated withdrawal owns erasure.
    c.close()
