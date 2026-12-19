"""Check real window effects, their off state, and quick confirmed-runtime restarts."""
import time,json,re
from android_ui import adb,tap,dump,capture,ROOT

def toggle(label,wanted):
    tree=dump();parents={child:parent for parent in tree.iter() for child in parent}
    node=next(n for n in tree.iter('node') if n.get('text')==label)
    while node.get('checkable')!='true':node=parents[node]
    if (node.get('checked')=='true')!=wanted:tap(label)
def launch():
    adb('shell','am','force-stop','com.zhiliaoapp.musically')
    adb('shell','am','start','-W','-a','android.intent.action.MAIN','-c','android.intent.category.LAUNCHER','-n','com.zhiliaoapp.musically/com.ss.android.ugc.aweme.splash.SplashActivity')
    time.sleep(12)
def companion():
    adb('shell','input','keyevent','3');adb('shell','am','start','-W','-n','com.zhiliaoapp.musically/dev.foxtok.app.MainActivity')
    tap('Настройки')

companion();toggle('Модуль FoxTok',True);toggle('Не гасить экран',True);toggle('Полноэкранный просмотр',True)
launch()
if any(n.get('text')=='Got it' for n in dump().iter('node')):tap('Got it')
on=adb('shell','dumpsys','window').decode()
assert re.search(r'mHoldScreenWindow=Window\{[^\n]*com.zhiliaoapp.musically',on),on[-4000:]
for bar in ['statusBars','navigationBars']:
    assert re.search(r'InsetsSource id=\S+ type='+bar+r'[^\n]*visible=(true|false)',on)[1]=='false'
capture('android-host-immersive.png')
(ROOT/'artifacts/window-on.txt').write_text(on,encoding='utf-8')
companion();toggle('Не гасить экран',False);toggle('Полноэкранный просмотр',False)
launch();off=adb('shell','dumpsys','window').decode()
assert not re.search(r'mHoldScreenWindow=Window\{[^\n]*com.zhiliaoapp.musically',off),off[-4000:]
for bar in ['statusBars','navigationBars']:
    assert re.search(r'InsetsSource id=\S+ type='+bar+r'[^\n]*visible=(true|false)',off)[1]=='true'
capture('android-host-effects-off.png')
(ROOT/'artifacts/window-off.txt').write_text(off,encoding='utf-8')
companion();tap('Обновления');state=' '.join(n.get('text','') for n in dump().iter('node'))
assert '5 · API 1' in state and 'Подтверждена' in state and 'Работает' in state,state
capture('android-final-stable.png')
(ROOT/'artifacts/window-evidence.json').write_text(json.dumps({'keepAwakeOn':True,'keepAwakeOff':True,'confirmedAfterQuickRestarts':state,'screenshots':['android-host-immersive.png','android-host-effects-off.png']},ensure_ascii=False,indent=2),encoding='utf-8')
tap('Обзор');print('Real keep-awake on/off and confirmed runtime stability across quick restarts verified',flush=True)
