"""Visual QA for all native themes and increased system text. Uses the real emulator UI."""
from android_ui import adb,tap,dump,capture,ROOT
import json,time

def text():return ' '.join(n.get('text','') for n in dump().iter('node'))
def home():
    adb('shell','am','start','-n','com.zhiliaoapp.musically/dev.foxtok.app.MainActivity');tap('Обзор')
original_scale=adb('shell','settings','get','system','font_scale').decode().strip()
try:
    home()
    for key,label in [('eclipse','Eclipse'),('monet','Monet'),('amoled','AMOLED')]:
        tap(label);assert 'FoxTok' in text();capture('android-'+key+'.png')
        tap('Настройки');capture('android-settings-'+key+'.png');tap('Обзор')
    adb('shell','settings','put','system','font_scale','1.5')
    adb('shell','am','force-stop','com.zhiliaoapp.musically');home()
    time.sleep(5) # Let font relayout and the initial update snackbar finish before capture.
    capture('android-large-font.png');tap('Настройки');capture('android-settings-large-font.png')
    assert 'Поиск по настройкам' in text()
    # Search uses real text input and the actual filtering path.
    tap('Поиск по настройкам');adb('shell','input','text','no_such_setting');adb('shell','input','keyevent','4')
    time.sleep(5) # Wait for the Android 16 IME transition before reading compositor pixels.
    assert 'Ничего не найдено' in text();capture('android-search-empty.png')
    print('Native theme, text scaling and empty search flows passed',flush=True)
finally:
    adb('shell','settings','put','system','font_scale',original_scale if original_scale!='null' else '1.0')
    adb('shell','am','force-stop','com.zhiliaoapp.musically');home()
    # Restore the tested default theme. It is visible on the overview after resetting scale.
    tap('Eclipse')
