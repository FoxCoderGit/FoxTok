"""Generate local-only TLS/signing credentials and copy public trust anchors into Android."""
import datetime, ipaddress, json, os, pathlib, secrets, subprocess
from cryptography import x509
from cryptography.x509.oid import NameOID
from cryptography.hazmat.primitives.asymmetric import ec
from cryptography.hazmat.primitives import hashes, serialization
root = pathlib.Path(__file__).resolve().parent.parent
data = root / 'data'
assets = root / 'android/app/src/main/assets'
data.mkdir(exist_ok=True); assets.mkdir(parents=True,exist_ok=True)
if not (data/'server-cert.pem').exists():
    key = ec.generate_private_key(ec.SECP256R1())
    name = x509.Name([x509.NameAttribute(NameOID.COMMON_NAME, 'FoxTok update service')])
    now = datetime.datetime.now(datetime.timezone.utc)
    cert = x509.CertificateBuilder().subject_name(name).issuer_name(name).public_key(key.public_key()).serial_number(x509.random_serial_number()).not_valid_before(now-datetime.timedelta(days=1)).not_valid_after(now+datetime.timedelta(days=365)).add_extension(x509.SubjectAlternativeName([x509.IPAddress(ipaddress.ip_address(ip)) for ip in ['127.0.0.1','10.0.2.2']]+[x509.DNSName('localhost')]),critical=False).add_extension(x509.BasicConstraints(ca=True,path_length=0),critical=True).sign(key,hashes.SHA256())
    (data/'server-key.pem').write_bytes(key.private_bytes(serialization.Encoding.PEM,serialization.PrivateFormat.PKCS8,serialization.NoEncryption()))
    (data/'server-cert.pem').write_bytes(cert.public_bytes(serialization.Encoding.PEM))
cert = x509.load_pem_x509_certificate((data/'server-cert.pem').read_bytes())
(assets/'server-cert.der').write_bytes(cert.public_bytes(serialization.Encoding.DER))
(assets/'trusted-keys.json').write_bytes((data/'trusted-keys.json').read_bytes())
if not (assets/'service.json').exists():
    (assets/'service.json').write_text(json.dumps({'origin':'https://10.0.2.2:18090','trust':'pinned-development'}),encoding='utf-8')
if not (data/'foxtok-release.p12').exists():
    password = secrets.token_urlsafe(32)
    (data/'android-signing.properties').write_text('password='+password+'\n',encoding='ascii')
    subprocess.run(['keytool','-genkeypair','-keystore',str(data/'foxtok-release.p12'),'-storetype','PKCS12','-storepass',password,'-keypass',password,'-alias','foxtok','-keyalg','RSA','-keysize','3072','-validity','3650','-dname','CN=FoxTok Release, O=FoxTok'],check=True,capture_output=True)
sdk=pathlib.Path(os.environ['LOCALAPPDATA'])/'Android/Sdk'
(root/'android/local.properties').write_text('sdk.dir='+str(sdk).replace('\\','/').replace(':','\\:')+'\n',encoding='ascii',newline='\n')
print('Public trust anchors configured. Private keys remain in ignored data directory.')
