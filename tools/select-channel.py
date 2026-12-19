"""Select an update channel through the native UI; optionally stage its offered runtime."""
import argparse,runpy
from android_ui import tap,dump,adb,ROOT
p=argparse.ArgumentParser();p.add_argument('channel',choices=['stable','beta']);p.add_argument('--stage',action='store_true');a=p.parse_args()
tap('Настройки')
for _ in range(5):
    if any(n.get('text')=='Канал обновлений' for n in dump().iter('node')):break
    adb('shell','input','swipe','550','1800','550','800','350')
tap('Канал обновлений');tap('Beta · ранние обновления' if a.channel=='beta' else 'Stable · стабильные релизы');tap('Обновления')
if a.stage:runpy.run_path(str(ROOT/'tools/stage-engine-test.py'),run_name='__main__')
