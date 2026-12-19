"""Build one installable FoxTok APK: pinned TikTok + embedded loader/module + native settings.
The immutable nested original is preserved; only the outer manifest and launcher icon are edited.
"""
import argparse,pathlib,json,hashlib,subprocess,os,zipfile,re,struct,sys,tempfile
if sys.flags.optimize:
    raise SystemExit("APK verification requires Python assertions")
ROOT=pathlib.Path(__file__).resolve().parent.parent
parser=argparse.ArgumentParser()
parser.add_argument('--core-lock', type=pathlib.Path, default=ROOT/'docs/core-48.1.3.json')
parser.add_argument('--original', type=pathlib.Path, default=ROOT/'.local/tiktok-4813.apk')
parser.add_argument('--output',default='artifacts/FoxTok-0.2.11.apk')
parser.add_argument('--metadata',default='artifacts/single-apk-0.2.11.json')
parser.add_argument('--qa',action='store_true',help='Allow isolated emulator configuration; never distribute this build')
args=parser.parse_args()
SDK=pathlib.Path(os.environ['LOCALAPPDATA'])/'Android/Sdk/build-tools/36.0.0'
JDK=pathlib.Path(os.environ.get('FOXTOK_PATCH_JDK',r'C:\Program Files\Eclipse Adoptium\jdk-25.0.1.8-hotspot'))/'bin'
original = args.original.resolve()
patcher = ROOT/'third-party/lspatch-v1.2-492-release.jar'
destination=(ROOT/args.output).resolve()
metadata=(ROOT/args.metadata).resolve()
if args.qa or args.core_lock.resolve() != ROOT/'docs/core-48.1.3.json':
    reserved={(ROOT/parser.get_default(key)).resolve() for key in ('output','metadata')}
    if reserved.intersection((destination, metadata)):
        parser.error('QA and alternate cores require separate --output and --metadata')
if len({original, destination, metadata}) != 3:
    parser.error('Original, output and metadata must be distinct')
module=ROOT/'android/app/build/outputs/apk/release/app-release.apk'
subprocess.run(['python',str(ROOT/'tools/verify-module-assets.py'),str(module),
                '--core-lock', str(args.core_lock.resolve()),
                *([] if args.qa else ['--production'])],check=True,cwd=ROOT)
core=json.loads(args.core_lock.read_text(encoding='utf-8'))
loader=json.loads((ROOT/'docs/loader-lock.json').read_text(encoding='utf-8'))
def digest(p):
    with p.open('rb') as f:return hashlib.file_digest(f,'sha256').hexdigest()
if digest(original) != core['sha256'] or digest(patcher) != loader['patcher']['sha256']:
    raise ValueError('Original APK or loader digest mismatch')
trusted = json.loads((ROOT/'docs/core-lock.json').read_text(encoding='utf-8'))
if core['certificateSha256'] != trusted['certificateSha256'] or core['packageName'] != trusted['packageName']:
    raise ValueError('Unexpected publisher or package')
password=(ROOT/'data/android-signing.properties').read_text(encoding='utf-8').strip().split('=',1)[1]
work = ROOT / 'artifacts' / f"single-build-{core['versionCode']}"
work.mkdir(exist_ok=True)
def run(args,**kwargs):
    result=subprocess.run([str(a) for a in args],capture_output=True,text=True,encoding='utf-8',errors='replace',**kwargs)
    if result.returncode:raise RuntimeError((result.stdout+'\n'+result.stderr).replace(password,'[redacted]')[-4000:])
    return result.stdout
signatures = run([SDK/'apksigner.bat', 'verify', '--print-certs', original])
if re.findall(r'Signer #\d+ certificate SHA-256 digest: ([a-f0-9]{64})', signatures) != [core['certificateSha256']]:
    raise ValueError('Original APK signature mismatch')
identity = (f"package: name='{core['packageName']}' versionCode='{core['versionCode']}' "
            f"versionName='{core['versionName']}'")
if not run([SDK/'aapt.exe', 'dump', 'badging', original]).startswith(identity):
    raise ValueError('Original APK identity mismatch')
print('Embedding the signed module into the pinned original…',flush=True)
run([JDK/'java.exe','-Xmx2g','-jar',patcher,original,'--embed',module,'--name','FoxTok',
     '--add-permission','INTERNET','--add-permission','ACCESS_NETWORK_STATE','--add-permission','RECEIVE_BOOT_COMPLETED',
     '-o',work,'-f','-k',ROOT/'data/foxtok-release.p12',password,'foxtok',password])
patched = work / f'{original.stem}-492-lspatched.apk'
with zipfile.ZipFile(patched) as z:(work/'manifest-in.axml').write_bytes(z.read('AndroidManifest.xml'))
classes=ROOT/'.local/manifest-tool';classes.mkdir(exist_ok=True,parents=True)
run([JDK/'javac.exe','-cp',patcher,'-d',classes,ROOT/'tools/SingleApkManifest.java',ROOT/'tools/RepackSingleApk.java'])
run([JDK/'java.exe','-cp',str(classes)+os.pathsep+str(patcher),'SingleApkManifest',work/'manifest-in.axml',work/'manifest-out.axml'])
def icon_path(apk):
    badging=run([SDK/'aapt.exe','dump','badging',apk])
    return re.search(r"application-icon-\d+:'([^']+)'",badging)[1]
with zipfile.ZipFile(module) as z:icon=z.read(icon_path(module))
subprocess.run(['python',str(ROOT/'tools/build-safe-loader.py')],check=True,cwd=ROOT)
replacements={'AndroidManifest.xml':(work/'manifest-out.axml').read_bytes(),icon_path(patched):icon,
              'classes2.dex':(ROOT/'.local/safe-loader/dex/classes.dex').read_bytes(),
              'assets/foxtok-bootstrap.json':json.dumps({'moduleSha256':digest(module),'coreSha256':core['sha256']}).encode()}
# Append replacement entries, retaining the original offsets and LSPatch's shared byte ranges.
# Remove their previous central-directory records so there are no duplicate APK entries.
with zipfile.ZipFile(patched,'a',compression=zipfile.ZIP_DEFLATED) as z:
    z.filelist=[entry for entry in z.filelist if entry.filename not in replacements]
    for name in replacements:z.NameToInfo.pop(name,None)
    for name,data in replacements.items():z.writestr(name,data)
staging=tempfile.TemporaryDirectory(prefix='.foxtok-',dir=destination.parent)
output=pathlib.Path(staging.name)/destination.name
env=dict(os.environ,FOXTOK_APK_PASSWORD=password)
run([JDK/'java.exe','-Xmx2g','-cp',str(classes)+os.pathsep+str(patcher),'RepackSingleApk',
     original,patched,output,ROOT/'data/foxtok-release.p12'],env=env)
run([SDK/'apksigner.bat','verify','--verbose',output])
badging=run([SDK/'aapt.exe','dump','badging',output])
if not badging.startswith(identity):
    raise ValueError('Packaged core identity mismatch')
assert "launchable-activity: name='dev.foxtok.app.MainActivity'" in badging,badging[:1000]
assert "sdkVersion:'28'" in badging
with zipfile.ZipFile(output) as z:
    config=json.loads(z.read('assets/lspatch/config.json'))
    assert not config.get('useManager',False)
    modules=[n for n in z.namelist() if n.startswith('assets/lspatch/modules/') and n.endswith('.apk')]
    assert len(modules)==1 and hashlib.sha256(z.read(modules[0])).hexdigest()==digest(module)
    entry=z.getinfo('assets/lspatch/origin.apk');assert entry.compress_type==zipfile.ZIP_STORED
    with output.open('rb') as f:
        f.seek(entry.header_offset);header=f.read(30);assert header[:4]==b'PK\x03\x04'
        name_len,extra_len=struct.unpack_from('<HH',header,26)
        start=entry.header_offset+30+name_len+extra_len
        assert start+entry.file_size<=output.stat().st_size
        f.seek(start);remaining=entry.file_size;original_hash=hashlib.sha256()
        while remaining:
            block=f.read(min(remaining,1024*1024));assert block
            original_hash.update(block);remaining-=len(block)
        assert original_hash.hexdigest()==core['sha256']
record={'file':output.name,'size':output.stat().st_size,'sha256':digest(output),'embeddedModuleSha256':digest(module),'originalCoreSha256':core['sha256'],'package':core['packageName'],'launcher':'dev.foxtok.app.MainActivity','externalManagerRequired':False,'separatelyInstalledCompanionRequired':False,'loaderConfig':config}
with tempfile.TemporaryDirectory(prefix='.foxtok-',dir=metadata.parent) as directory:
    pending=pathlib.Path(directory)/metadata.name
    pending.write_text(json.dumps(record,indent=2),encoding='utf-8')
    output=output.replace(destination)
    pathlib.Path(str(output)+'.idsig').unlink(missing_ok=True)
    pending.replace(metadata)
staging.cleanup()
print('One APK built and signature-verified:',output.name,output.stat().st_size,'bytes',flush=True)
