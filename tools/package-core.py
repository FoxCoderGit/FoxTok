"""One-time manager-mode patching of the pinned original. Routine rules/engine updates do not repatch it."""
import pathlib,json,hashlib,subprocess,os,shutil
root=pathlib.Path(__file__).resolve().parent.parent
lock=json.loads((root/'docs/core-lock.json').read_text(encoding='utf-8'))
source=root/'third-party/tiktok-original.apk';patcher=root/'third-party/lspatch-v1.2-492-release.jar'
assert hashlib.file_digest(source.open('rb'),'sha256').hexdigest()==lock['sha256'],'Original APK checksum mismatch'
assert hashlib.file_digest(patcher.open('rb'),'sha256').hexdigest()=='576e6ef5a9023b0ab585ef1427a10fd12c15dbb89e1483a6234e821d9163cb41','Patcher checksum mismatch'
password=(root/'data/android-signing.properties').read_text(encoding='utf-8').strip().split('=',1)[1]
java=os.environ.get('FOXTOK_PATCH_JAVA',r'C:\Program Files\Eclipse Adoptium\jdk-25.0.1.8-hotspot\bin\java.exe')
target=root/'artifacts/core-build';target.mkdir(exist_ok=True)
args=[java,'-Xmx2g','-jar',str(patcher),str(source),'--manager','-o',str(target),'-f','-k',str(root/'data/foxtok-release.p12'),password,'foxtok',password]
result=subprocess.run(args,capture_output=True,text=True,encoding='utf-8',errors='replace')
# Never print command-line arguments, which include keystore credentials.
print('\n'.join(line for line in result.stdout.replace(password,'[redacted]').splitlines() if 'ManifestTagVisitor child' not in line),flush=True)
if result.returncode:raise RuntimeError(result.stderr.replace(password,'[redacted]')[:3000])
output=target/'tiktok-original-492-lspatched.apk'
dest=root/'artifacts/foxtok-tiktok-38.3.3.apk'
assert output.is_file(),'Patcher did not produce expected output'
shutil.copy2(output,dest)
shutil.copy2(root/'third-party/manager-v1.2-492-release.apk',root/'artifacts/lspatch-manager-1.2-492.apk')
print('Rootless core built:',dest.name,dest.stat().st_size,'bytes',flush=True)
