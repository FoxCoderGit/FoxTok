"""Prepare and sign an ABI-scoped bundled runtime for both channels; never publishes it."""
import argparse, json, pathlib, shutil, subprocess, time, zipfile

ROOT = pathlib.Path(__file__).resolve().parent.parent
parser = argparse.ArgumentParser()
parser.add_argument('--api', type=int, required=True)
parser.add_argument('--version', type=int, required=True)
parser.add_argument('--sequence', type=int, required=True)
parser.add_argument('--core-lock', type=pathlib.Path, default=ROOT/'docs/core-48.1.3.json')
parser.add_argument('--assets-dir', type=pathlib.Path)
args = parser.parse_args()
apk = ROOT / 'android/runtime/build/outputs/apk/release/runtime-release.apk'
main_assets = ROOT / 'android/app/src/main/assets'
assets = (args.assets_dir or main_assets).resolve()
core = json.loads(args.core_lock.read_text(encoding='utf-8'))
alternate = args.core_lock.resolve() != ROOT/'docs/core-48.1.3.json'
if alternate and assets == main_assets:
    parser.error('Choose a separate --assets-dir for an alternate core')
assets.mkdir(parents=True, exist_ok=True)
tag = f"c{core['versionCode']}-" if alternate else ""
with zipfile.ZipFile(apk) as archive:
    schema = archive.read("assets/foxtok-settings.json")
if json.loads(schema).get("version") != 1:
    parser.error("Unsupported embedded settings schema")

for channel in ['stable', 'beta']:
    prefix = tag + ('' if channel == 'stable' else 'beta-')
    asset_prefix = '' if channel == 'stable' else 'beta-'
    identifier = f'{prefix}engine-{args.version}-api{args.api}-bundle-{args.sequence}'
    subprocess.run(['python', str(ROOT/'tools/prepare-engine.py'), str(apk), identifier,
        '--sequence', str(args.sequence), '--api', str(args.api), '--channel', channel,
        '--core-lock', str(args.core_lock.resolve())], check=True, cwd=ROOT)
    manifest_path = ROOT / f'artifacts/{identifier}.manifest.json'
    manifest = json.loads(manifest_path.read_text(encoding='utf-8'))
    assert manifest['engineVersion'] == args.version
    envelope = ROOT / f'artifacts/{identifier}.envelope.json'
    subprocess.run(['node', 'tools/release.mjs', str(manifest_path), str(envelope)], check=True, cwd=ROOT)
    shutil.copyfile(envelope, assets / f'bundled-{asset_prefix}engine.json')
    now = int(time.time())
    rules_id = f'{prefix}api{args.api}-rules-{args.sequence}'
    rules = {'schema': 1, 'id': rules_id, 'sequence': args.sequence, 'kind': 'rules', 'channel': channel,
        'issuedAt': now, 'expiresAt': now + 90*86400, 'engineMin': args.api, 'engineMax': args.api,
        'core': {k: core[k] for k in ['packageName', 'versionCode', 'sha256']},
        'notes': 'Signed window rules. Individual feature settings are supplied by the verified executable runtime.',
        'rules': [{'id': 'screen-awake', 'enabled': True}, {'id': 'immersive', 'enabled': True}]}
    rules_path = ROOT / f'artifacts/{rules_id}.manifest.json'
    rules_path.write_text(json.dumps(rules, indent=2), encoding='utf-8')
    rules_envelope = ROOT / f'artifacts/{rules_id}.envelope.json'
    subprocess.run(['node', 'tools/release.mjs', str(rules_path), str(rules_envelope)], check=True, cwd=ROOT)
    shutil.copyfile(rules_envelope, assets / f'bundled-{asset_prefix}rules.json')
shutil.copyfile(args.core_lock, assets / 'core.json')
shutil.copyfile(apk, assets / 'bundled-runtime.apk')
(assets / "foxtok-settings.json").write_bytes(schema)
(assets / 'bundled-runtime-version.txt').write_text(str(args.version) + '\n', encoding='ascii')
print('Signed bundles staged locally for both channels. No server release was imported or published.')
