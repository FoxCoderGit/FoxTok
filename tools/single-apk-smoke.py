"""Verify the actual one-package install, native UI, embedded runtime and original TikTok launch."""
import time,json,re
from android_ui import adb,tap,dump,capture,ROOT
PKG='com.zhiliaoapp.musically'
UI=PKG+'/dev.foxtok.app.MainActivity'
def text():return ' '.join(n.get('text','') for n in dump().iter('node'))
packages=adb('shell','pm','list','packages').decode().splitlines()
assert 'package:'+PKG in packages
assert 'package:dev.foxtok.app' not in packages and 'package:org.lsposed.lspatch' not in packages
adb('shell','am','force-stop',PKG);adb('logcat','-c');adb('shell','am','start','-W','-n',UI)
time.sleep(18)
home=text();assert 'Личный режим' in home and 'Открыть TikTok' in home,home
capture('android-single-home.png')
# Use the actual accessible toggle, accounting for its current value.
tree=dump();parents={child:parent for parent in tree.iter() for child in parent}
node=next(n for n in tree.iter('node') if n.get('text')=='Не гасить экран')
while node.get('checkable')!='true':node=parents[node]
if node.get('checked')!='true':tap('Не гасить экран')
tap('Открыть TikTok')
until=time.monotonic()+60
stable_since=None;stable_window=None
while time.monotonic()<until:
    windows=adb('shell','dumpsys','window').decode()
    focus=re.search(r'mCurrentFocus=Window\{([^\n]+)',windows)
    ready=focus and 'com.zhiliaoapp.musically/com.' in focus[1] and re.search(r'mHoldScreenWindow=Window\{[^\n]*com.zhiliaoapp.musically',windows)
    if ready:
        if stable_window!=focus[1]:stable_window=focus[1];stable_since=time.monotonic()
        if time.monotonic()-stable_since>=18:break
    else:stable_since=None;stable_window=None
    time.sleep(1)
else:raise AssertionError(windows[-3000:])
windows=adb('shell','dumpsys','window').decode()
assert re.search(r'mHoldScreenWindow=Window\{[^\n]*com.zhiliaoapp.musically',windows)
capture('android-single-tiktok.png')
adb('shell','am','start','-W','-n',UI);tap('Обновления');status=text()
assert '5 · API 1' in status and 'Подтверждена' in status and 'Работает' in status,status
capture('android-single-confirmed.png')
logs=adb('logcat','-d','-s','AndroidRuntime:E','FoxTok:W').decode()
assert 'FATAL EXCEPTION' not in logs and 'Runtime resume failed' not in logs and 'Runtime pause failed' not in logs,logs
apkpath=adb('shell','pm','path',PKG).decode().strip().split('package:',1)[1]
checksum=adb('shell','sha256sum',apkpath).decode().split()[0]
(ROOT/'artifacts/single-apk-smoke.json').write_text(json.dumps({'installedPackage':PKG,'externalManagerInstalled':False,'companionInstalled':False,'home':home,'status':status,'installedApkSha256':checksum,'keepAwakeApplied':True,'runtimeErrors':logs},ensure_ascii=False,indent=2),encoding='utf-8')
print('One APK verified: no manager/companion; native settings; pinned TikTok; confirmed runtime 5; real keep-awake',flush=True)
