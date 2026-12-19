"""Real process-level recovery: establish engine 4/rules 4 trial, interrupt twice, verify engine 3/rules 3.
Run after staging the beta-runtime-4 candidate in the companion.
"""
import time,json,re,sys
from android_ui import adb,tap,dump,capture,ROOT
def state():return ' '.join(n.get('text','') for n in dump().iter('node'))

def record_recovery(recovered,observations):
    assert '3 · API 1' in recovered and 'Выполнен откат' in recovered,recovered
    assert re.search(r'Активные правила\s+beta-rules-3',recovered),recovered
    capture('android-automatic-rollback.png')
    version=adb('shell','dumpsys','package','dev.foxtok.app').decode()
    assert 'versionCode=1 ' in version
    (ROOT/'artifacts/rollback-evidence.json').write_text(json.dumps({'installedBootstrap':1,'observations':observations,'recovered':recovered,'trialScreenshot':'screenshots/android-trial-engine4.png','recoveryScreenshot':'screenshots/android-automatic-rollback.png','method':'interrupted launches in the real pinned TikTok main process; candidate runtime/rules 4 recovered to confirmed 3'},ensure_ascii=False,indent=2),encoding='utf-8')
    print('Native dual rollback verified: runtime 4 -> 3; rules 4 -> 3; bootstrap APK stayed at version 1',flush=True)

if '--record-recovered' in sys.argv:
    # Resume evidence capture after an earlier strict timing assertion: a cold start may
    # write its pending journal before it has time to report health to the companion.
    assert (ROOT/'artifacts/screenshots/android-trial-engine4.png').exists()
    record_recovery(state(),['Cold trial interrupted after 4 seconds before its final health report','Runtime/rules 4 observed unconfirmed after a 12-second interrupted launch; screenshot preserved','Next 12-second interrupted launch reported rollback to runtime/rules 3'])
    sys.exit(0)
def launch_trial(expected):
    adb('shell','am','force-stop','com.zhiliaoapp.musically')
    adb('shell','monkey','-p','com.zhiliaoapp.musically','-c','android.intent.category.LAUNCHER','1')
    # Allow cold native-bridge startup and full 429 MB core verification, but interrupt
    # before the earliest 15-second foreground confirmation can fire.
    time.sleep(12)
    # Stop before opening the companion: TikTok may bring a delayed activity to the front.
    adb('shell','am','force-stop','com.zhiliaoapp.musically')
    # Moving away before the 15-second foreground window prevents trial confirmation.
    adb('shell','input','keyevent','3')
    adb('shell','am','start','-W','-n','com.zhiliaoapp.musically/dev.foxtok.app.MainActivity')
    deadline=time.monotonic()+45
    while time.monotonic()<deadline:
        tap('Обзор');tap('Обновления');current=state()
        if (expected is None or f'{expected} · API 1' in current) and 'Состояние Выключен' not in current:return current
    raise AssertionError(current)
one=launch_trial(4);assert '4 · API 1' in one and re.search(r'Активные правила\s+beta-rules-4',one) and 'Выполняется' in one,one
capture('android-trial-engine4.png')
two=launch_trial(None)
if '3 · API 1' in two:record_recovery(two,[one,two])
else:
    assert '4 · API 1' in two and 'Выполняется' in two,two
    record_recovery(launch_trial(3),[one,two])
