"""Verify every original APK in the research candidate before inspection or installation."""
import hashlib
import json
import os
from pathlib import Path
import re
import subprocess
import zipfile

ROOT = Path(__file__).resolve().parent.parent
SOURCE = ROOT / ".local/core48-candidate.xapk"
OUT = ROOT / ".local/core48-split"
TOOLS = Path(os.environ["LOCALAPPDATA"]) / "Android/Sdk/build-tools/36.0.0"
EXPECTED = "794934d510fb5ec3ee0572270681674078d5986b2b7d439a9b34a3cc6d36fd73"
CERT = json.loads((ROOT / "docs/core-lock.json").read_text(encoding="utf-8"))["certificateSha256"]
assert hashlib.file_digest(SOURCE.open("rb"), "sha256").hexdigest() == EXPECTED
OUT.mkdir(parents=True, exist_ok=True)
records = []
with zipfile.ZipFile(SOURCE) as archive:
    for info in archive.infolist():
        if not info.filename.endswith(".apk"):
            continue
        assert re.fullmatch(r"[A-Za-z0-9_.-]+\.apk", info.filename)
        apk = OUT / info.filename
        with archive.open(info) as source, apk.open("wb") as destination:
            import shutil
            shutil.copyfileobj(source, destination)
        verify = subprocess.check_output([str(TOOLS / "apksigner.bat"), "verify", "--print-certs", str(apk)], text=True)
        signers = re.findall(r"Signer #\d+ certificate SHA-256 digest: ([a-f0-9]{64})", verify)
        assert signers == [CERT], info.filename
        badging = subprocess.check_output([str(TOOLS / "aapt.exe"), "dump", "badging", str(apk)], text=True, encoding="utf-8")
        package = re.search(r"package: name='([^']+)' versionCode='(\d+)' versionName='([^']*)'", badging)
        assert package and package[1] == "com.zhiliaoapp.musically" and package[2] == "2024800040"
        records.append({"file": apk.name, "size": apk.stat().st_size,
                        "sha256": hashlib.file_digest(apk.open("rb"), "sha256").hexdigest(),
                        "certificateSha256": CERT, "versionCode": int(package[2])})
assert len(records) == 20
(ROOT / "artifacts/core48-candidate-verification.json").write_text(json.dumps({
    "source": "local input",
    "bundleSha256": EXPECTED, "format": "original split APKs, arm64", "apks": records,
    "foxtokCompatibilityTested": False,
}, indent=2), encoding="utf-8")
print("All 20 original 48.0.4 APK signatures and version codes verified. Core lock remains unchanged.")
