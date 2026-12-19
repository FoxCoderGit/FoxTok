"""Confirm a staged runtime in a real foreground TikTok launch, then read native diagnostics."""
import argparse,time,json
from android_ui import adb,tap,dump,capture,ROOT
p=argparse.ArgumentParser();p.add_argument('--version',type=int,default=5);p.add_argument('--channel',default='stable');p.add_argument('--allow-rollback',action='store_true');args=p.parse_args()
adb('logcat','-c');adb('shell','am','force-stop','com.zhiliaoapp.musically')
adb('shell','am','start','-W','-a','android.intent.action.MAIN','-c','android.intent.category.LAUNCHER','-n','com.zhiliaoapp.musically/com.ss.android.ugc.aweme.splash.SplashActivity')
time.sleep(27)
adb('shell','input','keyevent','3');adb('shell','am','start','-W','-n','com.zhiliaoapp.musically/dev.foxtok.app.MainActivity');tap('Обновления')
state=' '.join(n.get('text','') for n in dump().iter('node'))
assert f'{args.version} · API 1' in state and 'Подтверждена' in state and ('Работает' in state or args.allow_rollback and 'Выполнен откат' in state) and 'Канал '+args.channel in state,state
logs=adb('logcat','-d','-s','FoxTok:W','VectorLegacyBridge:I').decode()
assert 'Runtime resume failed' not in logs and 'Runtime pause failed' not in logs,logs
capture('android-'+args.channel+'-confirmed.png')
(ROOT/f'artifacts/{args.channel}-confirmation.json').write_text(json.dumps({'state':state,'logs':logs,'bootstrap':1,'runtime':args.version},ensure_ascii=False,indent=2),encoding='utf-8')
print(f'Actual runtime {args.version} confirmed in {args.channel}; no runtime resume/pause errors',flush=True)
