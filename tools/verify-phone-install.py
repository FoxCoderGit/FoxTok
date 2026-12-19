"""Verify a requested phone install and finalize its already uploaded Download APK."""
import argparse
import hashlib
import json
from pathlib import Path
import re
import subprocess
import sys

if sys.flags.optimize:
    raise SystemExit("Installation verification requires Python assertions")

ROOT = Path(__file__).resolve().parent.parent
parser = argparse.ArgumentParser()
parser.add_argument("serial")
parser.add_argument("--version", default="0.2.11")
args = parser.parse_args()
assert not args.serial.startswith("emulator-")
if not re.fullmatch(r"[0-9]+\.[0-9]+\.[0-9]+", args.version):
    parser.error("Expected a release version such as 0.2.5")
metadata = json.loads((ROOT / f"artifacts/single-apk-{args.version}.json").read_text(encoding="utf-8"))
assert metadata["file"] == f"FoxTok-{args.version}.apk"
assert metadata["package"] == "com.zhiliaoapp.musically"
expected = metadata["sha256"]
with (ROOT / "artifacts" / metadata["file"]).open("rb") as source:
    assert hashlib.file_digest(source, "sha256").hexdigest() == expected
destination = "/storage/emulated/0/Download/" + metadata["file"]
part = destination + ".part"


def adb(*command):
    return subprocess.check_output(["adb", "-s", args.serial, *command], timeout=60).decode().strip()


def checksum(path):
    result = adb("shell", "sha256sum", path).split()[0]
    assert re.fullmatch(r"[0-9a-f]{64}", result)
    return result


assert checksum(part) == expected, "Phone transfer checksum mismatch"
paths = adb("shell", "pm", "path", metadata["package"]).splitlines()
assert len(paths) == 1 and paths[0].startswith("package:/data/app/")
installed_hash = checksum(paths[0].split(":", 1)[1])
assert installed_hash == expected
existing = subprocess.run(["adb", "-s", args.serial, "shell", "test", "-f", destination], timeout=15)
if existing.returncode == 0:
    previous = checksum(destination)
    if previous != expected:
        backup = destination[:-4] + ".previous." + previous + ".apk"
        adb("shell", "mv", destination, backup)
adb("shell", "mv", part, destination)
download_hash = checksum(destination)
assert installed_hash == download_hash == expected
evidence = {
    "version": args.version, "package": metadata["package"], "downloadPath": destination,
    "installedApkSha256": installed_hash, "downloadApkSha256": download_hash,
    "model": adb("shell", "getprop", "ro.product.model"),
    "androidSdk": int(adb("shell", "getprop", "ro.build.version.sdk")),
    "installationMode": "adb install -r", "appDataCleared": False,
    "tiktokAccountFlowsTestedOnPhone": False,
}
(ROOT / f"artifacts/phone-{args.version}-install-evidence.json").write_text(json.dumps(evidence, indent=2), encoding="utf-8")
print("Phone install and Download APK verified byte-for-byte:", destination)
