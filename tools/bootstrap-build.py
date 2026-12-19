"""Restore two build tools only. Never fetch application binaries or credentials."""
import hashlib
from pathlib import Path
from urllib.request import urlopen

root = Path(__file__).resolve().parents[1]
inputs = [
    ("android/gradle/wrapper/gradle-wrapper.jar",
     "https://raw.githubusercontent.com/gradle/gradle/v8.13.0/gradle/wrapper/gradle-wrapper.jar",
     "81a82aaea5abcc8ff68b3dfcb58b3c3c429378efd98e7433460610fecd7ae45f"),
    ("android/app/libs/xposed-api-82.jar",
     "https://api.xposed.info/de/robv/android/xposed/api/82/api-82.jar",
     "f48c635f1c7469fdec0e00ad2ea0b7a6b2f5b55065784a35b7ca3a84615e8e25"),
]
for path, address, digest in inputs:
    target = root / path
    if target.exists():
        data = target.read_bytes()
    else:
        with urlopen(address, timeout=45) as response:
            if not response.geturl().startswith("https://"):
                raise RuntimeError("Expected HTTPS")
            data = response.read(1024 * 1024)
    if hashlib.sha256(data).hexdigest() != digest:
        raise RuntimeError("Unexpected SHA-256 for " + path)
    if not target.exists():
        target.parent.mkdir(parents=True, exist_ok=True)
        with target.open("xb") as out:
            out.write(data)
    print("Verified", path)
