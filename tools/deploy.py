"""Install FoxTok as an isolated Docker service. Never touches existing nginx/apps.
Requires FOXTOK_SSH_PASSWORD, or prompts locally. Private release key is NEVER uploaded.
"""
import argparse,base64,datetime,getpass,hashlib,json,os,pathlib,shlex,tarfile,io
import paramiko
ROOT=pathlib.Path(__file__).resolve().parent.parent
from ipaddress import IPv4Address
HOST=str(IPv4Address(os.environ['FOXTOK_DEPLOY_IP']))
HOST_PIN=os.environ['FOXTOK_SSH_PIN']
class PinnedHost(paramiko.MissingHostKeyPolicy):
    def missing_host_key(self,client,hostname,key):
        actual=base64.b64encode(hashlib.sha256(key.asbytes()).digest()).decode()
        if actual!=HOST_PIN:raise paramiko.SSHException('SSH host key does not match recorded fingerprint')
        client.get_host_keys().add(hostname,key.get_name(),key)
def connect():
    c=paramiko.SSHClient();c.set_missing_host_key_policy(PinnedHost())
    c.connect(HOST,username='root',password=os.environ.get('FOXTOK_SSH_PASSWORD') or getpass.getpass('SSH password: '),timeout=20,look_for_keys=False,allow_agent=False)
    return c
def run(c,cmd):
    i,o,e=c.exec_command(cmd,timeout=180)
    out=o.read().decode();err=e.read().decode();code=o.channel.recv_exit_status()
    if code:raise RuntimeError(f'Remote command failed ({code}): {err[:1500]}')
    return out
def upload_bytes(sftp,path,content,mode=0o600):
    with sftp.file(path,'wb') as f:f.write(content)
    sftp.chmod(path,mode)
def deploy(c):
    # Scoped target directories; refuse symlinks or an unrelated pre-existing service.
    status=run(c,"if [ -L /opt/foxtok ]; then exit 1; fi; if [ -e /opt/foxtok ] && [ ! -f /opt/foxtok/.foxtok-managed ]; then exit 1; fi; printf ready")
    assert status=='ready'
    print('Checking isolated service directory and Docker image…',flush=True)
    image='node:22.23.5-alpine'
    run(c,'docker pull '+shlex.quote(image))
    digest=run(c,'docker image inspect '+shlex.quote(image)+" --format '{{index .RepoDigests 0}}'").strip()
    print('Runtime image:',digest,flush=True)
    run(c,'mkdir -p /opt/foxtok/app /opt/foxtok/data /opt/foxtok/backups; touch /opt/foxtok/.foxtok-managed; chmod 700 /opt/foxtok/data /opt/foxtok/backups')
    stamp=datetime.datetime.now(datetime.timezone.utc).strftime('%Y%m%dT%H%M%S%fZ')
    release='/opt/foxtok/releases/'+stamp
    run(c,'mkdir -p '+shlex.quote(release))
    sftp=c.open_sftp()
    for file in (ROOT/'server').rglob('*'):
        if not file.is_file():continue
        remote=release+'/'+file.relative_to(ROOT).as_posix()
        run(c,'mkdir -p '+shlex.quote(str(pathlib.PurePosixPath(remote).parent)))
        sftp.put(str(file),remote);sftp.chmod(remote,0o644)
    # Code-only release backups and a consistent SQLite backup before replacing the container.
    run(c,"if docker inspect foxtok-api >/dev/null 2>&1; then docker exec foxtok-api node -e \"const {DatabaseSync,backup}=require('node:sqlite'); backup(new DatabaseSync('/state/foxtok.sqlite'),'/state/predeploy.sqlite').then(()=>console.log('backup ready'))\"; fi")
    config={'host':'0.0.0.0','port':8787,'origin':f'https://{HOST}:18090','dataDir':'/state','trustedKeys':json.loads((ROOT/'data/trusted-keys.json').read_text(encoding='utf-8')),'tls':{'key':'/state/server-key.pem','cert':'/state/server-cert.pem'}}
    # Only used on first initialization. Existing administrator hashes are never replaced.
    config['adminPassword']=(ROOT/'data/admin-password.txt').read_text(encoding='utf-8').strip()
    upload_bytes(sftp,'/opt/foxtok/data/server.json',json.dumps(config).encode())
    has_public_cert=run(c,"if [ -s /opt/foxtok/acme/live/foxtok-ip/fullchain.pem ]; then printf yes; else printf no; fi").strip()=='yes'
    if not has_public_cert:
        for filename in ['server-key.pem','server-cert.pem']:
            upload_bytes(sftp,'/opt/foxtok/data/'+filename,(ROOT/'data'/filename).read_bytes())
    run(c,'chown -R 1000:1000 /opt/foxtok/data')
    # No unrelated container is stopped; this name is reserved by the managed marker above.
    previous='foxtok-api-previous-'+stamp
    run(c,'if docker inspect foxtok-api >/dev/null 2>&1; then docker stop -t 15 foxtok-api >/dev/null; docker rename foxtok-api '+previous+'; fi')
    cmd=['docker','run','-d','--name','foxtok-api','--restart','unless-stopped','--init','--read-only','--cap-drop','ALL','--security-opt','no-new-privileges:true','--memory','512m','--cpus','1','--pids-limit','100','--user','1000:1000','--tmpfs','/tmp:rw,noexec,nosuid,size=32m','-p','18090:8787','-v',release+':/app:ro','-v','/opt/foxtok/data:/state:rw','-w','/app','-e','FOXTOK_CONFIG=/state/server.json',digest,'node','server/src/main.mjs']
    container=run(c,' '.join(shlex.quote(a) for a in cmd)).strip()
    print('Started FoxTok container',container[:12],flush=True)
    # Remove bootstrap plaintext from configuration after SQLite has initialized.
    try:
        health=run(c,f"for n in 1 2 3 4 5 6 7 8 9 10; do if curl --cacert /opt/foxtok/data/server-cert.pem -fsS https://{HOST}:18090/healthz; then exit 0; fi; sleep 1; done; exit 1")
    except Exception:
        run(c,'docker stop -t 5 foxtok-api >/dev/null; docker rename foxtok-api foxtok-api-failed-'+stamp+'; if docker inspect '+previous+' >/dev/null 2>&1; then docker rename '+previous+' foxtok-api; docker start foxtok-api >/dev/null; fi')
        raise RuntimeError('New deployment failed health verification; previous code was restored') from None
    del config['adminPassword'];upload_bytes(sftp,'/opt/foxtok/data/server.json',json.dumps(config).encode());run(c,'chown 1000:1000 /opt/foxtok/data/server.json')
    sftp.close()
    (ROOT/'artifacts/deployment.json').write_text(json.dumps({'host':HOST,'origin':config['origin'],'runtime':digest,'container':container,'release':release,'at':stamp,'health':json.loads(health)},indent=2),encoding='utf-8')
    print('Verified TLS health:',health,flush=True)
if __name__=='__main__':
    parser=argparse.ArgumentParser();parser.add_argument('--inspect',action='store_true');args=parser.parse_args()
    c=connect()
    try:
        if args.inspect:print(run(c,"docker ps --format '{{.Names}} {{.Image}} {{.Ports}}'; ss -lnt '( sport = :18090 )'; test ! -e /opt/foxtok || ls -ld /opt/foxtok"))
        else:deploy(c)
    finally:c.close()
