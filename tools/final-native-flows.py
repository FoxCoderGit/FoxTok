"""Stable channel, independently loaded runtime, and real opt-in/erasure verification."""
import time,json,re
from android_ui import adb,tap,dump,capture,ROOT
from publish import session,request

def text():return ' '.join(n.get('text','') for n in dump().iter('node'))
def visible(label):return any(n.get('text')==label for n in dump().iter('node'))
def reveal(label):
    for _ in range(5):
        if visible(label):return
        adb('shell','input','swipe','550','1800','550','800','350')
    raise AssertionError(label)
def wait_idle():
    until=time.monotonic()+60
    while time.monotonic()<until:
        s=text()
        if 'Проверяем…' not in s:return s
    raise AssertionError(s)

adb('shell','am','start','-W','-n','com.zhiliaoapp.musically/dev.foxtok.app.MainActivity')
tap('Настройки');reveal('Канал обновлений');tap('Канал обновлений');tap('Stable · стабильные релизы')
tap('Обновления');wait_idle()
tap('Применить обновление движка')
until=time.monotonic()+90
while time.monotonic()<until:
    s=text()
    if 'Движок проверен и готов.' in s and 'Применить обновление движка' not in s:break
    if 'Не удалось загрузить' in s or 'не прошло проверку' in s:raise AssertionError(s)
else:raise AssertionError(s)
capture('android-stable-engine-staged.png')
adb('shell','am','force-stop','com.zhiliaoapp.musically')
adb('shell','monkey','-p','com.zhiliaoapp.musically','-c','android.intent.category.LAUNCHER','1')
time.sleep(26)
adb('shell','input','keyevent','3');adb('shell','am','start','-W','-n','com.zhiliaoapp.musically/dev.foxtok.app.MainActivity')
tap('Обновления');s=text()
assert '2 · API 1' in s and 'Подтверждена' in s and re.search(r'Активные правила\s+rules-1',s) and 'Работает' in s,s
capture('android-stable-confirmed.png')
op,csrf=session()
def overview():return request(op,csrf,'/api/admin/overview',method='GET')
before=overview();assert before['counts']['total']==0,before['counts']
tap('Настройки');reveal('Добровольная аналитика');tap('Добровольная аналитика')
assert 'Помочь улучшить FoxTok?' in text()
capture('android-consent-dialog.png');tap('Разрешить')
until=time.monotonic()+50
while time.monotonic()<until:
    enabled=overview()
    if enabled['counts']['total']==1:break
    time.sleep(1)
else:raise AssertionError(enabled['counts'])
assert enabled['installs'][0]['engine']==2 and enabled['installs'][0]['channel']=='stable',enabled['installs']
capture('android-consent-enabled.png')
reveal('Добровольная аналитика');tap('Добровольная аналитика')
until=time.monotonic()+50
while time.monotonic()<until:
    after=overview()
    if after['counts']['total']==0 and not after['series']:break
    time.sleep(1)
else:raise AssertionError(after['counts'])
capture('android-consent-erased.png')
(ROOT/'artifacts/native-final-evidence.json').write_text(json.dumps({'stableStatus':s,'privacy':{'before':before['counts'],'consented':enabled['counts'],'erased':after['counts'],'dailyEventsAfterErasure':after['series']},'installedBootstrap':1,'loadedRuntime':2},ensure_ascii=False,indent=2),encoding='utf-8')
tap('Обзор')
print('Stable runtime 2 confirmed; real consent registration and cascading erasure verified',flush=True)
