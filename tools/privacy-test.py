"""Verify real Android consent and deletion against a read-only audit of our own server DB.
SSH auditing avoids consuming another interactive login rate-limit slot during QA.
"""
import json,time,shlex
from android_ui import adb,tap,dump,capture,ROOT
from deploy import connect,run

def text():return ' '.join(n.get('text','') for n in dump().iter('node'))
def reveal(label):
    for _ in range(5):
        if any(n.get('text')==label for n in dump().iter('node')):return
        adb('shell','input','swipe','550','1800','550','800','350')
    raise AssertionError(label)

c=connect()
try:
    def audit():
        code="const{DatabaseSync}=require('node:sqlite');const d=new DatabaseSync('/state/foxtok.sqlite',{readOnly:true});console.log(JSON.stringify({total:d.prepare('SELECT COUNT(*) n FROM installs').get().n,events:d.prepare('SELECT COUNT(*) n FROM events').get().n,versions:d.prepare('SELECT engine,channel FROM installs').all()}));d.close();"
        return json.loads(run(c,'docker exec foxtok-api node -e '+shlex.quote(code)))
    adb('shell','am','start','-W','-n','com.zhiliaoapp.musically/dev.foxtok.app.MainActivity');tap('Обновления');stable=text()
    assert '5 · API 1' in stable and 'Подтверждена' in stable and 'Работает' in stable,stable
    before=audit()
    tap('Настройки');reveal('Добровольная аналитика');tap('Добровольная аналитика')
    assert 'Помочь улучшить FoxTok?' in text()
    capture('android-consent-dialog.png');tap('Разрешить')
    until=time.monotonic()+45
    while time.monotonic()<until:
        enabled=audit()
        if enabled['total']==before['total']+1:break
        time.sleep(1)
    else:raise AssertionError(enabled)
    assert {'engine':5,'channel':'stable'} in enabled['versions'],enabled
    capture('android-consent-enabled.png')
    reveal('Добровольная аналитика');tap('Добровольная аналитика')
    until=time.monotonic()+45
    while time.monotonic()<until:
        after=audit()
        if after['total']==before['total'] and after['events']==before['events']:break
        time.sleep(1)
    else:raise AssertionError(after)
    capture('android-consent-erased.png')
    (ROOT/'artifacts/native-final-evidence.json').write_text(json.dumps({'installedBootstrap':1,'loadedRuntime':5,'stableStatus':stable,'privacy':{'before':before,'consented':enabled,'erased':after}},ensure_ascii=False,indent=2),encoding='utf-8')
    tap('Обзор');print('Real consent: baseline -> baseline + 1 -> baseline; existing user data preserved',flush=True)
finally:c.close()
