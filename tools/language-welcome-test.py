"""Read only the empty TikTok birthday prompt on an unregistered test emulator."""
import argparse
import re
import time
from android_ui import SERIAL, adb, capture, dump

parser = argparse.ArgumentParser()
patterns = {
    'ru': r'дат[ауы] (?:вашего )?рождения|день рождения|когда вы родились',
    'en': r'birthdate|date of birth|birthday',
    'de': r'geburtstag|geburtsdatum|geboren',
    'tr': r'doğum tarihin|doğum gün',
    'es': r'fecha de nacimiento|cumpleaños',
    'fr': r'date de naissance|anniversaire',
    'uk': r'дат[ауыі] (?:вашого )?народження|день народження|коли ви народилися'
}
parser.add_argument('language', choices=patterns)
args = parser.parse_args()
if not __debug__ or not SERIAL.startswith('emulator-'):
    raise SystemExit('Use an isolated Android emulator and enable assertions')
assert adb('shell', 'getprop', 'ro.kernel.qemu').strip() == b'1'
package = 'com.zhiliaoapp.musically'
output = adb('shell', 'am', 'start', '-W', '-a', 'android.intent.action.MAIN',
             '-c', 'android.intent.category.LAUNCHER', '-n',
             package + '/com.ss.android.ugc.aweme.splash.SplashActivity')
assert b'Status: ok' in output
pid = adb('shell', 'pidof', package).strip()
target = re.compile(patterns[args.language], re.I)
deadline = time.monotonic() + 48
while time.monotonic() < deadline:
    time.sleep(2)
    focus = adb('shell', 'dumpsys', 'window').decode(errors='replace')
    if not any('mCurrentFocus=' in line and package + '/' in line for line in focus.splitlines()):
        continue
    try:
        nodes = list(dump().iter('node'))
    except AssertionError:
        continue
    if not any(node.get('package') == package and target.search(node.get('text', '')) for node in nodes):
        continue
    assert adb('shell', 'pidof', package).strip() == pid
    capture('language-welcome-' + args.language + '.png')
    print('Localized TikTok onboarding confirmed', SERIAL, args.language)
    break
else:
    raise AssertionError('Expected public birthday prompt not found. No onboarding action was taken.')
