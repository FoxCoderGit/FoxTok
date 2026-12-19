"""Exercise the real Android download/verify/stage UI; run from a UTF-8 file, not shell-encoded source."""
import time
from android_ui import tap,dump,capture
def text():return ' '.join(n.get('text','') for n in dump().iter('node'))
tap('Обновления')
deadline=time.monotonic()+60
while time.monotonic()<deadline:
    current=text()
    if 'Проверяем…' not in current and 'Применить обновление движка' in current:break
    time.sleep(1)
else:raise AssertionError(current)
tap('Применить обновление движка')
deadline=time.monotonic()+150
while time.monotonic()<deadline:
    current=text()
    if 'Движок проверен и готов.' in current and 'Применить обновление движка' not in current:
        capture('android-engine-staged.png');print('Verified signed engine downloaded and staged through the actual Android UI',flush=True);break
    if 'Проверяем…' not in current and ('не прошло проверку' in current or 'Не удалось загрузить' in current):raise AssertionError(current)
    time.sleep(1)
else:raise AssertionError(current)
