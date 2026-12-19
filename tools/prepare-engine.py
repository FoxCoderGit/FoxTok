"""Derive a release manifest from the actual signed APK, not handwritten version/hash data."""
import argparse,json,pathlib,subprocess,re,hashlib,os,time,runpy,sys,zipfile
if sys.flags.optimize:
    raise SystemExit("Runtime verification requires Python assertions")
ROOT=pathlib.Path(__file__).resolve().parent.parent
p = argparse.ArgumentParser()
p.add_argument('apk')
p.add_argument('id')
p.add_argument('--sequence', type=int, required=True)
p.add_argument('--channel', choices=['stable', 'beta'], default='stable')
p.add_argument('--api', type=int, default=1)
p.add_argument('--core-lock', type=pathlib.Path, default=ROOT/'docs/core-48.1.3.json')
args = p.parse_args()
if not re.fullmatch(r'[a-z0-9][a-z0-9._-]{0,79}', args.id) or args.sequence <= 0 or args.api <= 0:
    p.error("Invalid identifier, sequence or API")
apk=pathlib.Path(args.apk).resolve()
if args.api == 2 and not args.id.startswith('qa-'):
    with zipfile.ZipFile(apk) as package:
        name = 'assets/foxtok-settings.json'
        if name in package.namelist():
            if package.namelist().count(name) != 1 or not 0 < package.getinfo(name).file_size <= 32768:
                p.error("Duplicate, missing or oversized settings schema")
            schema = json.loads(package.read(name))
            if (set(schema) != {'version', 'settings'} or schema['version'] != 1 or
                    not isinstance(schema['settings'], list) or len(schema['settings']) > 160):
                p.error("Incompatible settings schema")
            ids = [field['id'] for field in schema['settings']]
            if len(set(ids)) != len(ids) or not all(re.fullmatch(r'[a-z0-9._-]{1,80}', key) for key in ids):
                p.error("Invalid or duplicate setting")
defined=runpy.run_path(str(ROOT/'tools/verify-dex.py'))['classes'](apk)
if 'Ldev/foxtok/runtime/WindowRuntimeImpl;' not in defined:
    p.error("Missing runtime entry point")
assert all(n.startswith('Ldev/foxtok/runtime/') for n in defined),'Runtime contains helper classes outside its isolated namespace'
tools=pathlib.Path(os.environ['LOCALAPPDATA'])/'Android/Sdk/build-tools/36.0.0'
badging=subprocess.check_output([str(tools/'aapt.exe'),'dump','badging',str(apk)],text=True,encoding='utf-8')
m=re.search(r"package: name='([^']+)' versionCode='(\d+)' versionName='([^']+)'",badging);assert m and m[1]=='dev.foxtok.runtime'
certs=subprocess.check_output([str(tools/'apksigner.bat'),'verify','--print-certs',str(apk)],text=True,encoding='utf-8')
signers=re.findall(r'Signer #\d+ certificate SHA-256 digest: ([a-f0-9]{64})',certs)
if len(signers) != 1:
    p.error("Expected a single runtime signer")
cert=signers[0]
core = json.loads(args.core_lock.read_text(encoding='utf-8'))
now = int(time.time())
manifest={'schema':1,'id':args.id,'sequence':args.sequence,'kind':'engine','channel':args.channel,'issuedAt':now,'expiresAt':now+90*86400,'engineMin':args.api,'engineMax':args.api,'core':{k:core[k] for k in ['packageName','versionCode','sha256']},'engineVersion':int(m[2]),'notes':f'Signed executable runtime for FoxTok ABI {args.api}; activation on next TikTok launch with trial recovery.','artifact':{'name':'foxtok-engine.apk','size':apk.stat().st_size,'sha256':hashlib.file_digest(apk.open('rb'),'sha256').hexdigest(),'certificateSha256':cert}}
out=ROOT/'artifacts'/f'{args.id}.manifest.json'
with out.open('x',encoding='utf-8') as f:json.dump(manifest,f,indent=2)
print('Prepared',args.id,'APK version',m[2],m[3],manifest['artifact']['sha256'])
