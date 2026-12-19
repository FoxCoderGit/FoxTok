"""Three controlled native launches: runtime 6 -> confirmed 5; rules 5 -> confirmed 3.
Precondition: beta runtime 5 and beta-rules-3 confirmed, runtime 6/rules 5 staged but not launched.
"""
import time,json,re
from android_ui import adb,tap,dump,capture,ROOT

def trial():
    adb('shell','am','force-stop','com.zhiliaoapp.musically')
    adb('shell','am','start','-W','-a','android.intent.action.MAIN','-c','android.intent.category.LAUNCHER','-n','com.zhiliaoapp.musically/com.ss.android.ugc.aweme.splash.SplashActivity')
    time.sleep(12)
    adb('shell','am','force-stop','com.zhiliaoapp.musically')
    adb('shell','input','keyevent','3');adb('shell','am','start','-W','-n','com.zhiliaoapp.musically/dev.foxtok.app.MainActivity')
    tap('Обзор');tap('Обновления')
    return ' '.join(n.get('text','') for n in dump().iter('node'))

first=trial()
assert '6 · API 1' in first and 'Выполняется' in first and re.search(r'Активные правила\s+beta-rules-5',first),first
capture('android-trial-engine6.png')
second=trial();assert '6 · API 1' in second and 'Выполняется' in second,second
third=trial()
assert '5 · API 1' in third and 'Выполнен откат' in third and re.search(r'Активные правила\s+beta-rules-3',third),third
assert 'versionCode=1 ' in adb('shell','dumpsys','package','dev.foxtok.app').decode()
capture('android-automatic-rollback-final.png')
(ROOT/'artifacts/rollback-final-evidence.json').write_text(json.dumps({'installedBootstrap':1,'first':first,'second':second,'recovered':third,'method':'three controlled launches, first two interrupted before 15-second confirmation; final compiled namespaces verified'},ensure_ascii=False,indent=2),encoding='utf-8')
print('Final native dual rollback passed: runtime 6 -> 5; rules 5 -> 3; bootstrap stayed at 1',flush=True)
