"""Build and sign one compact ABI2 release, optionally importing a draft or publishing it."""
import argparse
import json
from pathlib import Path
import shutil
import subprocess
import sys

ROOT = Path(__file__).resolve().parent.parent
if sys.flags.optimize:
    raise SystemExit("Release verification requires Python assertions")
parser = argparse.ArgumentParser()
parser.add_argument("--version", required=True, type=int)
parser.add_argument("--sequence", required=True, type=int)
parser.add_argument("--channel", choices=["stable", "beta"], default="beta")
parser.add_argument("--name", default="0.2.11")
parser.add_argument("--core-lock", type=Path, default=ROOT / "docs/core-48.1.3.json")
parser.add_argument("--draft", action="store_true", help="Upload to the configured server without publishing")
parser.add_argument("--publish", action="store_true", help="Publish after upload and server verification")
args = parser.parse_args()
assert args.version > 0 and args.sequence > 0
assert not (args.draft and args.publish), "Choose draft or publish"
identifier = f"{args.channel}-engine-{args.version}-api2-{args.sequence}"
if args.core_lock.resolve() != ROOT / "docs/core-48.1.3.json":
    core = json.loads(args.core_lock.read_text(encoding="utf-8"))
    identifier = f"c{int(core['versionCode'])}-{identifier}"
target = ROOT / f"artifacts/{identifier}.apk"
assert not target.exists(), "Release files are immutable; choose a new version and sequence"


def run(command, directory=ROOT):
    subprocess.run([str(value) for value in command], cwd=directory, check=True)


run([ROOT / "android/gradlew.bat", ":runtime:assembleRelease",
     f"-PfoxtokRuntimeVersionCode={args.version}", f"-PfoxtokRuntimeVersionName={args.name}",
     "--no-daemon", "--max-workers=2"], ROOT / "android")
with (ROOT / "android/runtime/build/outputs/apk/release/runtime-release.apk").open("rb") as source, target.open("xb") as out:
    shutil.copyfileobj(source, out)
run([sys.executable, ROOT / "tools/prepare-engine.py", target, identifier,
     "--sequence", args.sequence, "--channel", args.channel, "--api", 2,
     "--core-lock", args.core_lock.resolve()])
envelope = ROOT / f"artifacts/{identifier}.envelope.json"
run(["node", ROOT / "tools/release.mjs", ROOT / f"artifacts/{identifier}.manifest.json", envelope])
if args.draft or args.publish:
    command = [sys.executable, ROOT / "tools/publish.py", envelope, "--artifact", target]
    if args.publish:
        command.append("--publish")
    run(command)
print("Compact release ready:", envelope.name, target.stat().st_size, "bytes")
