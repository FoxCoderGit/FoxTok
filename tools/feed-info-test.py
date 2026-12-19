"""Exercise native feed overlay size, input pass-through and timeout on the test emulator."""
import os
import pathlib
import re
import subprocess
import tempfile
import time
import zipfile
from android_ui import ROOT, adb, capture, dump

SDK = pathlib.Path(os.environ['LOCALAPPDATA']) / 'Android/Sdk'
TOOLS = SDK / 'build-tools/36.0.0'
ANDROID = SDK / 'platforms/android-36/android.jar'
PACKAGE = 'dev.foxtok.feedprobe'


def build(*args):
    subprocess.run(list(map(str, args)), check=True)


with tempfile.TemporaryDirectory() as tmp:
    work = pathlib.Path(tmp)
    manifest = work / 'AndroidManifest.xml'
    manifest.write_text(f"""<manifest xmlns:android="http://schemas.android.com/apk/res/android" package="{PACKAGE}">
        <uses-sdk android:minSdkVersion="28" android:targetSdkVersion="36"/>
        <application android:theme="@android:style/Theme.Material.NoActionBar">
        <activity android:name="dev.foxtok.runtime.FeedInfoProbe" android:exported="true"
            android:configChanges="orientation|screenLayout|screenSize|smallestScreenSize"
            android:supportsPictureInPicture="true"/>
        </application></manifest>""", encoding='utf-8')
    build('javac', '-encoding', 'UTF-8', '-classpath', ANDROID, '-d', work,
          ROOT / 'android/runtime/src/main/java/dev/foxtok/runtime/FeedInfo.java',
          ROOT / 'android/engine/src/main/java/dev/foxtok/bootstrap/HookBridge.java',
          ROOT / 'android/runtime/src/main/java/dev/foxtok/runtime/CommentPanel.java',
          ROOT / 'android/runtime/src/main/java/dev/foxtok/runtime/FeedPip.java',
          ROOT / 'tools/fixtures/FeedInfoProbe.java')
    build(TOOLS / 'd8.bat', '--lib', ANDROID, '--min-api', 28, '--output', work, *work.rglob('*.class'))
    apk = work / 'probe.apk'
    raw = work / 'res/raw'
    raw.mkdir(parents=True)
    build('ffmpeg', '-loglevel', 'error', '-f', 'lavfi', '-i', 'testsrc2=size=360x640:rate=24',
          '-t', 30, '-c:v', 'libx264', '-preset', 'ultrafast', '-pix_fmt', 'yuv420p', raw / 'pattern.mp4')
    build(TOOLS / 'aapt.exe', 'package', '-f', '-M', manifest, '-S', work/'res', '-I', ANDROID, '-F', apk)
    with zipfile.ZipFile(apk, 'a') as archive:
        archive.write(work / 'classes.dex', 'classes.dex')
    build(TOOLS / 'apksigner.bat', 'sign', '--ks', pathlib.Path.home() / '.android/debug.keystore',
          '--ks-pass', 'pass:android', apk)
    assert b'Success' in adb('install', '-r', '--no-incremental', str(apk))


def visible():
    return ' '.join(n.get('text','') + n.get('content-desc','') for n in dump().iter('node'))


original = adb('shell', 'settings', 'get', 'system', 'font_scale').decode().strip()
try:
    for scale in ['1.0', '1.5']:
        adb('shell', 'settings', 'put', 'system', 'font_scale', scale)
        time.sleep(1)
        adb('shell', 'am', 'start', '-S', '-W', '-n', PACKAGE + '/dev.foxtok.runtime.FeedInfoProbe')
        time.sleep(.5)
        capture(f'feed-info-{scale}.png')
        content = visible()
        assert all(s in content for s in ['12345678901', 'JP', '4321', '210']), content
        adb('shell', 'input', 'tap', '540', '340')
        assert 'tap received' in visible()
        time.sleep(7)
        assert '12345678901' not in visible()
        print('Overlay passed at', scale)
    adb('shell', 'am', 'start', '-S', '-W', '-n', PACKAGE + '/dev.foxtok.runtime.FeedInfoProbe',
        '--ez', 'panel', 'true')
    assert 'expanded' in visible()
    print('Comment panel and weighted content filled available height')
    adb('shell', 'am', 'start', '-S', '-W', '-n', PACKAGE + '/dev.foxtok.runtime.FeedInfoProbe',
        '--ez', 'pip', 'true')
    time.sleep(1)
    assert 'test video ready' in visible()
    pid = adb('shell', 'pidof', PACKAGE).decode().strip()
    adb('shell', 'input', 'keyevent', 'KEYCODE_HOME')
    time.sleep(4)
    capture('feed-pip-probe.png')
    log = adb('logcat', '-d', '--pid', pid, '-s', 'FoxTokPipProbe:I').decode()
    (ROOT/'artifacts/feed-pip-probe.txt').write_text(log, encoding='utf8')
    result = re.search(r'requested=true active=true playing=true before=(\d+) after=(\d+)', log)
    assert result and int(result[2]) > int(result[1]) + 500, log
    print('PiP playback advanced in the test activity', result.groups())
finally:
    adb('shell', 'am', 'force-stop', PACKAGE)
    if original == 'null':
        adb('shell', 'settings', 'delete', 'system', 'font_scale')
    else:
        adb('shell', 'settings', 'put', 'system', 'font_scale', original)
