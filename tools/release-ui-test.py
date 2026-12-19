from android_ui import ROOT, SERIAL, adb, capture, dump, tap
import argparse
import time
import json
parser = argparse.ArgumentParser(description="Verify a release after its first confirmed launch")
parser.add_argument('--runtime', type=int, required=True)
parser.add_argument('--quality', default='До 720p', help='Existing quality label expected after upgrade')
parser.add_argument('--since', required=True, help='Android log start, MM-DD HH:MM:SS.mmm')
parser.add_argument('--metadata', default='artifacts/single-apk-0.2.11.json')
args = parser.parse_args()
prefix = 'release' + str(args.runtime)
pkg='com.zhiliaoapp.musically'
act=pkg+'/dev.foxtok.app.MainActivity'
path=adb("shell","pm","path",pkg).decode().splitlines()
assert len(path)==1
sha=adb('shell','sha256sum',path[0][8:]).decode().split()[0]
assert sha==json.loads((ROOT/args.metadata).read_text())['sha256']
def click(x,y):
 adb('shell','input','tap',str(x),str(y))
 time.sleep(.85)
def screen(name):
 time.sleep(.5)
 capture(prefix+'-'+name+'.png')
def labels():return [n.get('text') for n in dump().iter('node') if n.get('text')]
def reveal(label, down=True):
 for _ in range(10):
  if label in labels():return
  start,end=('1800','950') if down else ('620','1770')
  adb('shell','input','swipe','550',start,'550',end,'340')
 raise AssertionError('Missing '+label)
def back_to_menu():
 reveal('Все разделы',False)
 tap('Все разделы')
def check_background(name):
 reveal('Фоновое воспроизведение')
 tap('Фоновое воспроизведение')
 assert 'Для одного ролика' in labels()
 screen(name+'-background')
 tap('Отмена')
original=adb('shell','settings','get','system','font_scale').decode().strip()
try:
 for theme in ['AMOLED','Eclipse','Monet']:
  click(168,2267)
  tap(theme)
  screen(theme+'-home')
  click(528,2265)
  screen(theme+'-menu')
  if theme=='Monet':
   tap('Сведения о видео')
   screen('info')
   tap('Время показа')
   screen('info-slider')
   tap('Отмена')
   tap('Все разделы')
   tap('Комментарии')
   screen('comments')
   if args.runtime >= 37:
    assert "Копировать без имени автора" in labels()
   tap('Скрывать по словам')
   screen('comment-words')
   tap('Отмена')
   tap('Все разделы')
  tap('Плеер')
  screen(theme+'-player')
  found=labels()
  assert args.quality in found and 'Скорость воспроизведения' in found,found
  if args.runtime >= 36:
   adb('shell','input','swipe','550','1800','550','970','300')
   assert "Продолжать после прокрутки" in labels()
   if args.runtime >= 37:
    assert "Картинка в картинке" in labels()
   screen(theme+'-resume')
  if args.runtime >= 38:
   check_background(theme)
  back_to_menu()
  if args.runtime >= 39 and theme == 'Monet':
   for category, label, name in [
    ('Лента','Не обновлять ленту автоматически','refresh'),
    ('Приватность','Запретить P2P для LIVE','relay'),
    ('Публикации','Запрашивать HD при публикации','upload')]:
    reveal(category)
    tap(category)
    reveal(label)
    screen(name)
    back_to_menu()
 adb('shell','settings','put','system','font_scale','1.5')
 time.sleep(3)
 adb('shell','am','start','-W','-n',act)
 tap('Настройки')
 screen('large-menu')
 tap('Плеер')
 screen('large-player')
 tap('Качество видео')
 screen('large-quality')
 tap('Отмена')
 if args.runtime >= 38:
  check_background('large')
finally:
 if original=='null':adb('shell','settings','delete','system','font_scale')
 else:adb('shell','settings','put','system','font_scale',original)
 time.sleep(2)
events=adb('logcat','-d','-b','events').decode().splitlines()
issues=[l for l in events if l[:18]>=args.since and pkg in l and ('am_crash' in l or 'am_anr' in l)]
(ROOT/f'artifacts/{prefix}-evidence.json').write_text(json.dumps({'sha256':sha,'apks':len(path),'themes':['AMOLED','Eclipse','Monet'],'fontScale':1.5,'retainedQuality':args.quality,'issues':issues,'serial':SERIAL},indent=2))
print('Visual captures ready',issues)
if issues:
 raise AssertionError("Host crash or ANR during the observation window")
