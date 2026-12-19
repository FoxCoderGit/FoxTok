"""Reject inconsistent signed bundles and emulator-only configuration before packaging."""
import argparse
import base64
import hashlib
import json
import os
from pathlib import Path
import re
import runpy
import subprocess
import sys
import tempfile
import time
from urllib.parse import urlsplit
import zipfile

from cryptography.hazmat.primitives import hashes, serialization
from cryptography.hazmat.primitives.asymmetric import ec

ROOT = Path(__file__).resolve().parent.parent
TOOLS = Path(os.environ["LOCALAPPDATA"]) / "Android/Sdk/build-tools/36.0.0"


def certificate(apk):
    output = subprocess.check_output([str(TOOLS / "apksigner.bat"), "verify", "--print-certs", str(apk)], text=True)
    signers = re.findall(r"Signer #\d+ certificate SHA-256 digest: ([a-f0-9]{64})", output)
    assert len(signers) == 1, "One signing certificate required"
    return signers[0]


def verify(module, production=False, core_lock=ROOT / "docs/core-48.1.3.json"):
    if sys.flags.optimize:
        raise SystemExit("Module verification requires Python assertions")
    module_cert = certificate(module)
    with zipfile.ZipFile(module) as archive:
        core = json.loads(archive.read("assets/core.json"))
        locked = json.loads(core_lock.read_text(encoding="utf-8"))
        assert core == locked, "Embedded core differs from the selected lock"
        keys = json.loads(archive.read("assets/trusted-keys.json"))
        assert keys == json.loads((ROOT / "data/trusted-keys.json").read_text(encoding="utf-8"))
        service = json.loads(archive.read("assets/service.json"))
        if production:
            origin = urlsplit(service["origin"])
            assert origin.scheme == "https" and origin.hostname not in {None, "localhost", "127.0.0.1", "10.0.2.2"}
            assert service["trust"] == "system", "Production requires system TLS trust"
            assert not any(b"foxtokQaBrowserProbe" in archive.read(name) for name in archive.namelist()
                           if re.fullmatch(r"classes\d*\.dex", name)), "QA entry point in production APK"
        runtime_bytes = archive.read("assets/bundled-runtime.apk")
        dex_classes = runpy.run_path(str(ROOT / "tools/verify-dex.py"))["classes"]
        assert "Ldev/foxtok/runtime/WindowRuntimeImpl;" not in dex_classes(module), (
            "The bootstrap contains a second, independently compiled feature implementation"
        )
        runtime_hash = hashlib.sha256(runtime_bytes).hexdigest()
        version = int(archive.read("assets/bundled-runtime-version.txt"))
        for channel, prefix in [("stable", ""), ("beta", "beta-")]:
            for kind in ["engine", "rules"]:
                envelope = json.loads(archive.read(f"assets/bundled-{prefix}{kind}.json"))
                assert set(envelope) == {"keyId", "payload", "signature"}
                payload = base64.b64decode(envelope["payload"], validate=True)
                key = serialization.load_pem_public_key(keys[envelope["keyId"]].encode())
                assert isinstance(key, ec.EllipticCurvePublicKey) and key.curve.name == "secp256r1"
                key.verify(base64.b64decode(envelope["signature"], validate=True), payload, ec.ECDSA(hashes.SHA256()))
                manifest = json.loads(payload)
                assert manifest["schema"] == 1 and manifest["kind"] == kind and manifest["channel"] == channel
                assert manifest["engineMin"] <= 2 <= manifest["engineMax"]
                assert all(manifest["core"][key] == core[key] for key in ["packageName", "versionCode", "sha256"])
                if production:
                    assert manifest["issuedAt"] <= time.time() + 300 and manifest["expiresAt"] > time.time()
                if kind == "engine":
                    artifact = manifest["artifact"]
                    assert manifest["engineVersion"] == version
                    assert artifact["sha256"] == runtime_hash and artifact["size"] == len(runtime_bytes)
                    assert artifact["certificateSha256"] == module_cert
        with tempfile.TemporaryDirectory(prefix="foxtok-bundle-check-") as work:
            runtime = Path(work) / "runtime.apk"
            runtime.write_bytes(runtime_bytes)
            assert certificate(runtime) == module_cert
            badging = subprocess.check_output([str(TOOLS / "aapt.exe"), "dump", "badging", str(runtime)], text=True, encoding="utf-8")
            assert f"package: name='dev.foxtok.runtime' versionCode='{version}'" in badging
            classes = dex_classes(runtime)
            assert "Ldev/foxtok/runtime/WindowRuntimeImpl;" in classes, "Missing runtime entry point"
            assert all(name.startswith("Ldev/foxtok/runtime/") for name in classes)
            with zipfile.ZipFile(runtime) as executable:
                if "assets/foxtok-settings.json" in executable.namelist():
                    assert executable.read("assets/foxtok-settings.json") == archive.read("assets/foxtok-settings.json")
    print(f"Signed bundles coherent: runtime {version}, {len(runtime_bytes)} bytes, production={production}")


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("module", type=Path)
    parser.add_argument("--production", action="store_true")
    parser.add_argument("--core-lock", type=Path, default=ROOT / "docs/core-48.1.3.json")
    args = parser.parse_args()
    verify(args.module.resolve(), args.production, args.core_lock)
