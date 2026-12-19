"""Run an ephemeral, test-only instrumentation on the isolated emulator with confirmed FoxTok."""
import argparse
import json
import re
import os
from pathlib import Path
import subprocess
import tempfile
import zipfile
from android_ui import adb, ROOT, SERIAL

parser = argparse.ArgumentParser()
mode = parser.add_mutually_exclusive_group()
mode.add_argument('--editor', choices=('baseline', 'default', 'extended', 'hidden', 'restored'))
mode.add_argument('--ordinary', action='store_true', help='Expect the clean download option to be disabled in settings')
mode.add_argument('--preview', choices=('baseline', 'auto', 'show', 'hide', 'restored'))
mode.add_argument('--language', choices=('baseline', 'auto', 'ru', 'en', 'de', 'es', 'fr', 'tr', 'uk', 'restored'))
args = parser.parse_args()
if args.language:
    probe, marker = 'InterfaceLanguageProbe', 'native language readers checked'
elif args.preview:
    probe, marker = 'SeekPreviewProbe', 'native seek controller checked'
elif args.editor:
    probe, marker = 'CommentEditorProbe', 'input filter passed'
else:
    probe, marker = 'DownloadRequestProbe', 'ACL intact'

if not __debug__ or not SERIAL.startswith("emulator-"):
    raise SystemExit("Use a test emulator and enable assertions")
SDK = Path(os.environ['LOCALAPPDATA']) / 'Android/Sdk'
BUILD = SDK / 'build-tools/36.0.0'
ANDROID = SDK / 'platforms/android-36/android.jar'
PKG = 'dev.foxtok.requestprobe'
HOST = 'com.zhiliaoapp.musically'
assert adb('shell', 'getprop', 'ro.kernel.qemu').strip() == b'1'
assert PKG not in adb('shell', 'pm', 'list', 'packages', PKG).decode()
path, = adb('shell', 'pm', 'path', HOST).decode().splitlines()
assert path.startswith('package:/data/app/')
digest = adb('shell', 'sha256sum', path[8:]).decode().split()[0]
def verified_host():
    required = {'clean-on'}
    if args.language and args.language != 'baseline':
        required.update(('language-ru', 'language-en', 'language-auto'))
    for path in (ROOT/'artifacts').glob('runtime-*-evidence.json'):
        row = json.loads(path.read_text(encoding='utf8'))
        if (row.get('installedSha256') == digest and row.get('serial') == SERIAL
                and required.issubset(row.get('passed', []))):
            return True
    return False


assert verified_host(), "Run feature-runtime-test.py on the installed APK first"


def run(*args, env=None):
    return subprocess.check_output([str(a) for a in args], env=env)


with tempfile.TemporaryDirectory() as tmp:
    work = Path(tmp)
    manifest = work / 'AndroidManifest.xml'
    manifest.write_text(f"""<manifest xmlns:android="http://schemas.android.com/apk/res/android" package="{PKG}">
        <uses-sdk android:minSdkVersion="29" android:targetSdkVersion="36"/>
        <application android:testOnly="true" android:allowBackup="false"/>
        <instrumentation android:name=".{probe}" android:targetPackage="{HOST}"/>
    </manifest>""", encoding='utf8')
    sources = [ROOT/f'tools/fixtures/{probe}.java']
    if probe == 'DownloadRequestProbe':
        config = work/'ProbeConfig.java'
        config.write_text(f'package {PKG}; final class ProbeConfig {{ '
                          f'static final boolean CLEAN = {str(not args.ordinary).lower()}; }}', encoding='utf8')
        sources.append(config)
    run('javac', '-encoding', 'UTF-8', '-classpath', ANDROID, '-d', work, *sources)
    run(BUILD/'d8.bat', '--lib', ANDROID, '--min-api', 29, '--output', work, *work.rglob('*.class'))
    apk = work/'probe.apk'
    run(BUILD/'aapt.exe', 'package', '-f', '-M', manifest, '-I', ANDROID, '-F', apk)
    with zipfile.ZipFile(apk, 'a') as archive:
        archive.write(work/'classes.dex', 'classes.dex')
        if probe == 'DownloadRequestProbe':
            # Independent, entirely local payloads for the selected native source.
            for name in ('clean', 'standard'):
                clip = work / (name + '.mp4')
                overlay = [] if name == 'clean' else ['-vf', 'drawbox=x=4:y=4:w=60:h=24:color=white:t=fill']
                run('ffmpeg', '-v', 'error', '-f', 'lavfi', '-i', 'testsrc2=size=144x256:rate=12',
                    '-t', '1', *overlay, '-c:v', 'libx264', '-pix_fmt', 'yuv420p', clip)
                archive.write(clip, 'assets/' + clip.name)
    password = (ROOT/'data/android-signing.properties').read_text(encoding='utf8').strip().split('=', 1)[1]
    run(BUILD/'apksigner.bat', 'sign', '--ks', ROOT/'data/foxtok-release.p12',
        '--ks-pass', 'env:FOXTOK_APK_PASSWORD', apk, env=dict(os.environ, FOXTOK_APK_PASSWORD=password))
    assert b'Success' in adb('install', '-t', '--no-incremental', str(apk))
    try:
        result = adb('shell', 'am', 'instrument', '-w', PKG+'/.'+probe).decode()
        print(result)
        assert 'INSTRUMENTATION_CODE: -1' in result and marker in result
    finally:
        assert b'Success' in adb('uninstall', PKG)
    if args.language:
        values = dict(re.findall(r'INSTRUMENTATION_RESULT: (\w+)=([\w-]*)\r?$', result, re.M))
        assert set(values) == {'app', 'android', 'early', 'service', 'reword', 'sim',
                               'key_current_locale', 'pref_language_key', 'key_current_region'}, values
        name = f'language-{SERIAL}-{digest[:8]}'
        if args.language not in ('auto', 'baseline'):
            default = json.loads((ROOT/f'artifacts/{name}-auto.json').read_text())['values']
            for key in ('android', 'sim', 'pref_language_key', 'key_current_region', 'key_current_locale'):
                assert values[key] == default[key], (key, default, values)
            if args.language == 'restored':
                assert values == default, (default, values)
            else:
                tag = {'ru':'ru-RU', 'uk':'uk-UA', 'de':'de-DE', 'tr':'tr-TR'}.get(args.language, args.language)
                for key in ('app', 'early', 'service', 'reword'):
                    assert values[key] == tag, (key, tag, values)
        (ROOT/f'artifacts/{name}-{args.language}.json').write_text(json.dumps({
            'serial': SERIAL, 'installedSha256': digest, 'values': values, 'probeRemoved': True
        }, indent=2), encoding='utf8')
    elif args.preview:
        values = dict(re.findall(r'INSTRUMENTATION_RESULT: (empty|eligible|bad|stale)=(true|false)', result))
        assert len(values) == 4
        name = f'preview-{SERIAL}-{digest[:8]}'
        if args.preview == 'show':
            assert values == dict(empty='false', eligible='true', bad='false', stale='false'), values
            assert 'decoder=two tiles' in result and 'timeline=3,9,1' in result
        elif args.preview == 'hide':
            assert set(values.values()) == {'false'}
        elif args.preview == 'restored':
            assert values == json.loads((ROOT/f'artifacts/{name}-auto.json').read_text())['values']
        (ROOT/f'artifacts/{name}-{args.preview}.json').write_text(json.dumps({
            'serial': SERIAL, 'installedSha256': digest, 'values': values,
            'decodedLocalTiles': 'decoder=two tiles' in result,
            'timelineSeconds': [3, 9, 1] if 'timeline=3,9,1' in result else [],
            'synthetic': True, 'probeRemoved': True
        }, indent=2), encoding='utf8')
    elif args.editor:
        values = dict(re.findall(r'INSTRUMENTATION_RESULT: (length|photo|sticker)=(\S+)', result))
        assert set(values) == {'length', 'photo', 'sticker'}
        values['length'] = int(values['length'])
        name = f'editor-{SERIAL}-{digest[:8]}'
        if args.editor in ('extended', 'hidden', 'restored'):
            default = json.loads((ROOT/f'artifacts/{name}-default.json').read_text())['values']
            expected = {
                'restored': default,
                'extended': {'length': max(4000, default['length']), 'photo': 'true', 'sticker': 'true'},
                'hidden': {'length': max(10000, default['length']), 'photo': 'false', 'sticker': 'false'},
            }[args.editor]
            assert values == expected, (expected, values)
        (ROOT/f'artifacts/{name}-{args.editor}.json').write_text(json.dumps({
            'serial': SERIAL, 'installedSha256': digest, 'values': values,
            'synthetic': True, 'published': False, 'probeRemoved': True
        }, indent=2), encoding='utf8')
    else:
        suffix = '-disabled' if args.ordinary else ''
        (ROOT/f'artifacts/native-download-{SERIAL}-{digest[:8]}{suffix}.json').write_text(json.dumps({
            'cleanEnabled': not args.ordinary,
            'serial': SERIAL, 'installedSha256': digest, 'nativeBuilder': 'X.1A4j.LIZ',
            'verified': result.strip(), 'synthetic': True, 'downloadDispatched': False,
            'probeRemoved': True, 'galleryBytesVerified': 'gallery bytes matched' in result
        }, indent=2), encoding='utf8')
