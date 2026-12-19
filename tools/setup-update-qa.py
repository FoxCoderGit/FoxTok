"""Create local TLS and an isolated update-service configuration for Android emulator QA."""
import datetime as dt
import ipaddress
import json
from pathlib import Path
import secrets

from cryptography import x509
from cryptography.hazmat.primitives import hashes, serialization
from cryptography.hazmat.primitives.asymmetric import ec
from cryptography.x509.oid import NameOID

root = Path(__file__).resolve().parent.parent
qa = root / ".local/update-qa"
assets = qa / "assets"
assets.mkdir(parents=True, exist_ok=True)
origin = "https://10.0.2.2:18789"

if not (qa / "server.json").exists():
    key = ec.generate_private_key(ec.SECP256R1())
    name = x509.Name([x509.NameAttribute(NameOID.COMMON_NAME, "FoxTok emulator QA")])
    now = dt.datetime.now(dt.timezone.utc)
    certificate = (
        x509.CertificateBuilder()
        .subject_name(name).issuer_name(name).public_key(key.public_key())
        .serial_number(x509.random_serial_number())
        .not_valid_before(now - dt.timedelta(minutes=5))
        .not_valid_after(now + dt.timedelta(days=30))
        .add_extension(x509.BasicConstraints(ca=True, path_length=0), critical=True)
        .add_extension(x509.SubjectAlternativeName([
            x509.IPAddress(ipaddress.ip_address("10.0.2.2")),
            x509.IPAddress(ipaddress.ip_address("127.0.0.1")),
        ]), critical=False)
        .sign(key, hashes.SHA256())
    )
    (qa / "key.pem").write_bytes(key.private_bytes(
        serialization.Encoding.PEM, serialization.PrivateFormat.PKCS8, serialization.NoEncryption()
    ))
    (qa / "cert.pem").write_bytes(certificate.public_bytes(serialization.Encoding.PEM))
    (assets / "server-cert.der").write_bytes(certificate.public_bytes(serialization.Encoding.DER))
    (qa / "server.json").write_text(json.dumps({
        "host": "127.0.0.1", "port": 18789, "origin": origin,
        "dataDir": str(qa / "state"),
        "trustedKeys": json.loads((root / "data/trusted-keys.json").read_text(encoding="utf-8")),
        "adminPassword": secrets.token_urlsafe(32),
        "tls": {"key": str(qa / "key.pem"), "cert": str(qa / "cert.pem")},
    }), encoding="utf-8")
(assets / "service.json").write_text(json.dumps({"origin": origin, "trust": "pinned-development"}), encoding="utf-8")
print("QA config ready at .local/update-qa. Use only the isolated emulator build.")
