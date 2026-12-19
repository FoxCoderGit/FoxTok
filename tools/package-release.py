"""Produce an explicit, secret-free install bundle and recheck upstream/core/runtime bytes."""
import hashlib,json,pathlib,shutil,zipfile,subprocess,os,re,struct,runpy
ROOT=pathlib.Path(__file__).resolve().parent.parent
art=ROOT/'artifacts';out=art/'release';out.mkdir(exist_ok=True)
files=['foxtok-bootstrap-0.1.0.apk','foxtok-tiktok-38.3.3.apk','lspatch-manager-1.2-492.apk','foxtok-runtime-0.1.4.apk','engine-5.envelope.json','engine-5.manifest.json','rules-1.envelope.json','rules-1.manifest.json']
def sha(path):
    with path.open('rb') as f:return hashlib.file_digest(f,'sha256').hexdigest()
core=json.loads((ROOT/'docs/core-lock.json').read_text(encoding='utf-8'))
loader=json.loads((ROOT/'docs/loader-lock.json').read_text(encoding='utf-8'))
with zipfile.ZipFile(art/'foxtok-tiktok-38.3.3.apk') as z:
    # LSPatch shares outer entries with the stored original; Python's generic overlap
    # protection rejects that valid APK layout. Hash only this bounded stored byte range.
    entry=z.getinfo('assets/lspatch/origin.apk');assert entry.compress_type==zipfile.ZIP_STORED
    with (art/'foxtok-tiktok-38.3.3.apk').open('rb') as f:
        f.seek(entry.header_offset);header=f.read(30);assert header[:4]==b'PK\x03\x04'
        name_len,extra_len=struct.unpack_from('<HH',header,26)
        start=entry.header_offset+30+name_len+extra_len
        assert start+entry.file_size<=(art/'foxtok-tiktok-38.3.3.apk').stat().st_size
        f.seek(start);remaining=entry.file_size;digest=hashlib.sha256()
        while remaining:
            chunk=f.read(min(remaining,1024*1024));assert chunk
            digest.update(chunk);remaining-=len(chunk)
        assert digest.hexdigest()==core['sha256']
runtime=json.loads((art/'engine-5.manifest.json').read_text(encoding='utf-8'))
assert sha(art/'foxtok-runtime-0.1.4.apk')==runtime['artifact']['sha256']
assert runtime['artifact']['size']==(art/'foxtok-runtime-0.1.4.apk').stat().st_size
defined=runpy.run_path(str(ROOT/'tools/verify-dex.py'))['classes'](art/'foxtok-runtime-0.1.4.apk')
assert all(n.startswith('Ldev/foxtok/runtime/') for n in defined)
# The loader digest is independently pinned; its APK has the upstream signing identity.
assert sha(art/'lspatch-manager-1.2-492.apk')==loader['manager']['sha256']
signer=pathlib.Path(os.environ['LOCALAPPDATA'])/'Android/Sdk/build-tools/36.0.0/apksigner.bat'
identities=[]
for name in ['foxtok-bootstrap-0.1.0.apk','foxtok-tiktok-38.3.3.apk','foxtok-runtime-0.1.4.apk']:
    result=subprocess.check_output([str(signer),'verify','--print-certs',str(art/name)],text=True)
    identities.append(re.search(r'Signer #1 certificate SHA-256 digest: ([a-f0-9]{64})',result)[1])
assert len(set(identities))==1 and identities[0]==runtime['artifact']['certificateSha256']
for name in files:shutil.copy2(art/name,out/name)
for name in ['core-lock.json','loader-lock.json']:shutil.copy2(ROOT/'docs'/name,out/name)
shutil.copy2(ROOT/'docs/INSTALL.ru.md',out/'INSTALL.ru.md')
names=files+['core-lock.json','loader-lock.json','INSTALL.ru.md']
(out/'SHA256SUMS.txt').write_text(''.join(sha(out/n)+'  '+n+'\n' for n in names),encoding='utf-8')
assert {f.name for f in out.iterdir()}==set(names+['SHA256SUMS.txt'])
print('Release bundle verified:',out,'; shared FoxTok signer',identities[0],flush=True)
