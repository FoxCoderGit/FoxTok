"""Run the real MediaStore writer on an isolated Android emulator and compare encoded payloads."""
import json
import os
from pathlib import Path
import subprocess
import tempfile
import time
import zipfile
from android_ui import adb, dump, ROOT

SDK = Path(os.environ['LOCALAPPDATA']) / 'Android/Sdk'
BUILD = SDK / 'build-tools/36.0.0'
ANDROID = SDK / 'platforms/android-36/android.jar'
PKG = 'dev.foxtok.exportprobe'


def run(*args):
    return subprocess.check_output([str(a) for a in args])


def packets(path):
    return json.loads(run('ffprobe', '-v', 'error', '-select_streams', 'a:0', '-show_packets',
                          '-show_data_hash', 'sha256', '-show_entries', 'packet=data_hash',
                          '-of', 'json', path))['packets']


with tempfile.TemporaryDirectory() as tmp:
    work = Path(tmp)
    manifest = work / 'AndroidManifest.xml'
    manifest.write_text(f"""<manifest xmlns:android="http://schemas.android.com/apk/res/android" package="{PKG}">
        <uses-sdk android:minSdkVersion="29" android:targetSdkVersion="36"/>
        <application android:debuggable="true">
        <activity android:name="dev.foxtok.runtime.MediaExportProbe" android:exported="true"/>
        </application></manifest>""", encoding='utf8')
    run('javac', '-encoding', 'UTF-8', '-classpath', ANDROID, '-d', work,
        ROOT/'android/runtime/src/main/java/dev/foxtok/runtime/MediaExport.java',
        ROOT/'tools/fixtures/MediaExportProbe.java')
    run(BUILD/'d8.bat', '--lib', ANDROID, '--min-api', 29, '--output', work, *work.rglob('*.class'))
    assets = work/'assets'
    assets.mkdir()
    run('ffmpeg', '-v', 'error', '-f', 'lavfi', '-i', 'testsrc2=size=360x640:rate=24',
        '-f', 'lavfi', '-i', 'sine=frequency=440:sample_rate=44100', '-t', '2', '-c:v', 'libx264',
        '-preset', 'ultrafast', '-c:a', 'aac', '-f', 'mp4', assets/'clip')
    run('ffmpeg', '-v', 'error', '-i', assets/'clip', '-an', '-c:v', 'copy', '-f', 'mp4', assets/'silent')
    run('ffmpeg', '-v', 'error', '-i', assets/'clip', '-frames:v', 1, '-c:v', 'png', '-f', 'image2', assets/'photo')
    apk = work/'probe.apk'
    run(BUILD/'aapt.exe', 'package', '-f', '-M', manifest, '-A', assets, '-I', ANDROID, '-F', apk)
    with zipfile.ZipFile(apk, 'a') as archive:
        archive.write(work/'classes.dex', 'classes.dex')
    run(BUILD/'apksigner.bat', 'sign', '--ks', Path.home()/'.android/debug.keystore', '--ks-pass', 'pass:android', apk)
    assert b'Success' in adb('install', '-r', '--no-incremental', str(apk))
    try:
        adb('shell', 'am', 'start', '-S', '-W', '-n', PKG+'/dev.foxtok.runtime.MediaExportProbe')
        time.sleep(2)
        log = adb('logcat', '-d', '--pid', adb('shell', 'pidof', PKG).decode().strip(), '-s', 'ExportProbe:I').decode()
        print(log)
        assert any(n.get('text') == 'export passed' for n in dump().iter('node')), log
        for item in ['video', 'image', 'again', 'audio', 'cover']:
            (work/item).write_bytes(adb('exec-out', 'run-as', PKG, 'cat', 'files/'+item))
        assert (work/'video').read_bytes() == (assets/'clip').read_bytes()
        assert (work/'image').read_bytes() == (assets/'photo').read_bytes() == (work/'again').read_bytes()
        original = [p['data_hash'] for p in packets(assets/'clip')]
        audio = [p['data_hash'] for p in packets(work/'audio')]
        assert len(audio) > 80 and audio == original, (len(original), len(audio), audio[:2], original[:2])
        cover = run('ffprobe', '-v', 'error', '-show_entries', 'stream=codec_name,width,height',
                    '-of', 'csv=p=0', work/'cover').decode().strip()
        assert cover == 'mjpeg,360,640', cover
        result = f'Lossless MP4 and PNG copies, {len(audio)} identical AAC packets, {cover}.'
        (ROOT/'artifacts/media-export-test.txt').write_text(log + result, encoding='utf8')
        print(result)
    finally:
        adb('uninstall', PKG)
