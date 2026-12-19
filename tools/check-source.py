"""Check the staged Git tree before a source-only push. Also usable with --head after cloning."""
import argparse
from pathlib import PurePosixPath
import re
import subprocess

parser = argparse.ArgumentParser()
parser.add_argument('--head', action='store_true')
args = parser.parse_args()
tree = 'HEAD' if args.head else subprocess.check_output(['git','write-tree']).decode().strip()
listing = subprocess.check_output(['git','ls-tree','-rz',tree]).decode().strip('\0')
bad = []
if not listing:
    raise SystemExit('No source files')
secret = re.compile(rb'-----BEGIN (?:[A-Z0-9 ]*PRIVATE KEY|CERTIFICATE)-----|github_pat_\w{20,}|gh[pousr]_[a-zA-Z0-9]{30,}|AKIA[A-Z0-9]{16}|(?:https?|ssh)://[^/\s:@]+:[^/\s@]+@')
allowed = set('.kt .kts .xml .java .py .md .mjs .pro .ps1 .bat .properties .txt .svg .html .css .js .json'.split())
files = listing.split('\0')
objects = []
for line in files:
    record, name = line.split('\t',1)
    mode, kind, oid = record.split()
    path = PurePosixPath(name)
    if (kind != 'blob' or mode not in ('100644','100755') or
            (path.suffix not in allowed and path.name not in ('.gitignore','.gitkeep','gradlew','xposed_init','LICENSE','.gitattributes')) or
            path.parts[0] not in ('android','tools','tests','server','docs','third-party','LICENSES',
                                  '.gitignore','.gitattributes','README.md','LICENSE','package.json','package-lock.json','artifacts') or
            any(x in path.parts for x in ('build','data','.local','node_modules','.gradle')) or
            name.startswith('artifacts/') and name != 'artifacts/.gitkeep' or
            name.startswith('android/app/src/main/assets/') and path.name != 'xposed_init' or
            path.name in ('local.properties','trusted-keys.json','service.json','android-signing.properties')):
        bad.append(name)
    else:
        objects.append((name,oid))
batch = subprocess.run(['git','cat-file','--batch'],input=''.join(oid+'\n' for _,oid in objects).encode(),
                       stdout=subprocess.PIPE,check=True).stdout
offset = 0
for name,oid in objects:
    end = batch.index(b'\n',offset)
    header = batch[offset:end].decode().split()
    if header[:2] != [oid,'blob']:
        raise SystemExit('Unexpected git object')
    size = int(header[2])
    content = batch[end+1:end+1+size]
    offset = end+size+2
    scanned = content
    if name == 'android/runtime/src/main/java/dev/foxtok/runtime/FeatureController.java':
        # Literal negative example for the URL policy. No other credentials are exempt.
        scanned = content.replace(b'https://' + b'user:password@example.org/', b'example.invalid')
    if size > 1_000_000 or b'\x00' in content or secret.search(scanned) or re.search(rb'[A-Za-z0-9+/]{2048,}',content):
        bad.append(name)
    try:
        content.decode('utf8')
    except UnicodeError:
        bad.append(name)
if bad:
    raise SystemExit('Review excluded files or suspected credentials: ' + ', '.join(sorted(set(bad))))
print(f'{len(files)} UTF-8 source files checked')
