"""Check real VideoView completion and the runtime's handler against an isolated feed fixture."""
import json
import os
from pathlib import Path
import subprocess
import tempfile
import time
import zipfile
from android_ui import ROOT, SERIAL, adb, capture, dump

SDK = Path(os.environ['LOCALAPPDATA']) / 'Android/Sdk'
TOOLS = SDK / 'build-tools/36.0.0'
ANDROID = SDK / 'platforms/android-36/android.jar'
PACKAGE = 'dev.foxtok.endprobe'
RUNTIME = ROOT / 'android/runtime/src/main/java/dev/foxtok/runtime'
ABI = ROOT / 'android/engine/src/main/java/dev/foxtok/bootstrap'
if not __debug__ or adb('shell', 'getprop', 'ro.kernel.qemu').strip() != b'1':
    raise SystemExit('An emulator and enabled assertions are required')


def run(*args):
    subprocess.run(list(map(str, args)), check=True)


with tempfile.TemporaryDirectory() as tmp:
    work = Path(tmp)
    manifest = work / 'AndroidManifest.xml'
    manifest.write_text(f"""<manifest xmlns:android="http://schemas.android.com/apk/res/android" package="{PACKAGE}">
        <uses-sdk android:minSdkVersion="28" android:targetSdkVersion="36"/>
        <application android:theme="@android:style/Theme.Material.NoActionBar">
        <activity android:name="dev.foxtok.runtime.FeedEndProbe" android:exported="true"/>
        </application></manifest>""", encoding='utf-8')
    run('javac', '-encoding', 'UTF-8', '-classpath', ANDROID, '-d', work, ABI/'HookBridge.java',
        ABI/'FeatureHost.java', RUNTIME/'FeedEnd.java', RUNTIME/'PlaybackEnd.java',
        RUNTIME/'FeedPip.java', ROOT/'tools/fixtures/FeedEndProbe.java')
    run(TOOLS/'d8.bat', '--lib', ANDROID, '--min-api', 28, '--output', work, *work.rglob('*.class'))
    raw = work/'res/raw'
    raw.mkdir(parents=True)
    for i, pattern in enumerate(['testsrc2', 'smptebars']):
        run('ffmpeg', '-v', 'error', '-f', 'lavfi', '-i', pattern+'=size=360x640:rate=24',
            '-t', 2, '-c:v', 'libx264', '-preset', 'ultrafast', '-pix_fmt', 'yuv420p', raw/f'clip{i}.mp4')
    apk = work/'probe.apk'
    run(TOOLS/'aapt.exe', 'package', '-f', '-M', manifest, '-S', work/'res', '-I', ANDROID, '-F', apk)
    with zipfile.ZipFile(apk, 'a') as archive:
        archive.write(work/'classes.dex', 'classes.dex')
    run(TOOLS/'apksigner.bat', 'sign', '--ks', Path.home()/'.android/debug.keystore',
        '--ks-pass', 'pass:android', apk)
    assert PACKAGE not in adb('shell', 'pm', 'list', 'packages', PACKAGE).decode()
    assert b'Success' in adb('install', '--no-incremental', str(apk))
    try:
        adb('shell', 'am', 'start', '-W', '-n', PACKAGE+'/dev.foxtok.runtime.FeedEndProbe')
        time.sleep(8)
        capture('player-end-probe.png')
        success = 'advance, last, pause, swipe, default passed'
        assert any(n.get('text') == success for n in dump().iter('node')), 'VideoView test did not finish'
        print(success)
    finally:
        assert b'Success' in adb('uninstall', PACKAGE)
    (ROOT/'artifacts/player-end-probe.json').write_text(json.dumps({
        'emulator': SERIAL, 'player': 'Android VideoView', 'feed': 'isolated test fixture',
        'result': success, 'probeRemoved': True
    }, indent=2), encoding='utf8')
