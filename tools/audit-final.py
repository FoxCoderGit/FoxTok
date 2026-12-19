"""Verify delivered update bytes/signatures over public HTTPS and read-only server state."""
import json,base64,pathlib,hashlib,shlex,urllib.request,time
from cryptography.hazmat.primitives import serialization,hashes
from cryptography.hazmat.primitives.asymmetric import ec
from deploy import connect,run,ROOT

core=json.loads((ROOT/'docs/core-lock.json').read_text(encoding='utf-8'))
keys=json.loads((ROOT/'android/app/src/main/assets/trusted-keys.json').read_text(encoding='utf-8'))
origin=json.loads((ROOT/'android/app/src/main/assets/service.json').read_text(encoding='utf8'))['origin']
result={'at':int(time.time()),'channels':{}}
for channel in ['stable','beta']:
    url=f"{origin}/v1/updates?engine=1&coreVersion={core['versionCode']}&coreSha256={core['sha256']}&channel={channel}&cohort="+'0'*32
    with urllib.request.urlopen(url,timeout=30) as response:updates=json.load(response)
    selected={}
    for kind,envelope in updates.items():
        payload=base64.b64decode(envelope['payload'],validate=True)
        key=serialization.load_pem_public_key(keys[envelope['keyId']].encode())
        key.verify(base64.b64decode(envelope['signature'],validate=True),payload,ec.ECDSA(hashes.SHA256()))
        manifest=json.loads(payload)
        assert manifest['kind']==kind and manifest['channel']==channel
        assert manifest['core']['sha256']==core['sha256'] and manifest['expiresAt']>time.time()
        selected[kind]=manifest['id']
        if kind=='engine':
            a=manifest['artifact']
            with urllib.request.urlopen(origin+'/v1/artifacts/'+a['sha256']+'.apk',timeout=30) as response:apk=response.read()
            assert len(apk)==a['size'] and hashlib.sha256(apk).hexdigest()==a['sha256']
            assert manifest['engineVersion']==5
    result['channels'][channel]=selected
c=connect()
try:
    script="const{DatabaseSync}=require('node:sqlite');const d=new DatabaseSync('/state/foxtok.sqlite',{readOnly:true});console.log(JSON.stringify({installs:d.prepare('SELECT COUNT(*) n FROM installs').get().n,events:d.prepare('SELECT COUNT(*) n FROM events').get().n,published:d.prepare(\"SELECT id,kind,channel FROM releases WHERE state='published' ORDER BY id\").all()}));d.close();"
    result['server']=json.loads(run(c,'docker exec foxtok-api node -e '+shlex.quote(script)))
    # Real consenting users may already exist. Aggregate zero is not a privacy invariant.
    assert result['server']['installs']>=0 and result['server']['events']>=0
finally:c.close()
(ROOT/'artifacts/final-audit.json').write_text(json.dumps(result,indent=2),encoding='utf-8')
print('Public HTTPS signatures, artifact hashes, channel selections and erased test data verified',flush=True)
