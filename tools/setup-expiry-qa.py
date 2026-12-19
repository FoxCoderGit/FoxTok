"""Create expired, genuinely signed APK bundles for offline first-install verification."""
import base64
import json
from pathlib import Path
import shutil
import time
from cryptography.hazmat.primitives import hashes, serialization
from cryptography.hazmat.primitives.asymmetric import ec

ROOT = Path(__file__).resolve().parent.parent
OUT = ROOT / ".local/expiry-qa"
ASSETS = OUT / "assets"
ASSETS.mkdir(parents=True, exist_ok=True)
SOURCE = ROOT / "android/app/src/main/assets"
now = int(time.time())
key = serialization.load_pem_private_key((ROOT / "data/release-private.pem").read_bytes(), password=None)
for name in ["service.json", "server-cert.der"]:
    shutil.copyfile(ROOT / ".local/update-qa/assets" / name, ASSETS / name)
for name in ["bundled-engine.json", "bundled-beta-engine.json", "bundled-rules.json", "bundled-beta-rules.json"]:
    envelope = json.loads((SOURCE / name).read_text(encoding="utf-8"))
    manifest = json.loads(base64.b64decode(envelope["payload"]))
    manifest.update(id=manifest["id"] + "-expired-qa", issuedAt=now - 86400, expiresAt=now - 300)
    input_path = OUT / (name + f".{now}.manifest.json")
    output_path = OUT / (name + f".{now}.envelope.json")
    input_path.write_text(json.dumps(manifest), encoding="utf-8")
    # Production seal() correctly refuses expired releases. Generate only this negative fixture directly.
    payload = json.dumps(manifest, separators=(",", ":")).encode("utf-8")
    fixture = {"keyId": envelope["keyId"], "payload": base64.b64encode(payload).decode("ascii"),
               "signature": base64.b64encode(key.sign(payload, ec.ECDSA(hashes.SHA256()))).decode("ascii")}
    output_path.write_text(json.dumps(fixture), encoding="utf-8")
    shutil.copyfile(output_path, ASSETS / name)
print("Expired signed bundle fixtures ready. Never publish these test releases.")
