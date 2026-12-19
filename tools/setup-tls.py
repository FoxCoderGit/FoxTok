"""Issue an IP-address certificate via existing HTTP webroot; no nginx reconfiguration.
Certbot state and timer belong exclusively to FoxTok. Does not alter other certificates.
"""
from deploy import HOST,connect,run,upload_bytes,ROOT
import json,shlex
IMAGE='certbot/certbot:v5.10.0'
def setup(c):
    print('Preparing dedicated FoxTok certificate client…',flush=True)
    run(c,'docker pull '+IMAGE)
    digest=run(c,'docker image inspect '+IMAGE+" --format '{{index .RepoDigests 0}}'").strip()
    run(c,'mkdir -p /opt/foxtok/acme /opt/foxtok/acme-work /opt/foxtok/acme-logs /opt/foxtok/acme-staging /var/www/html/.well-known/acme-challenge; test ! -L /var/www/html/.well-known/acme-challenge')
    common=f'docker run --rm --cap-drop ALL -v /opt/foxtok/acme-work:/var/lib/letsencrypt -v /opt/foxtok/acme-logs:/var/log/letsencrypt -v /var/www/html:/webroot {digest}'
    staging=f'docker run --rm --cap-drop ALL -v /opt/foxtok/acme-staging:/etc/letsencrypt -v /opt/foxtok/acme-work:/var/lib/letsencrypt -v /opt/foxtok/acme-logs:/var/log/letsencrypt -v /var/www/html:/webroot {digest} certonly --staging --non-interactive --agree-tos --register-unsafely-without-email --preferred-profile shortlived --webroot -w /webroot --ip-address {HOST} --cert-name foxtok-ip'
    print('Testing IP validation with the staging CA…',flush=True);print(run(c,staging),flush=True)
    command=f'docker run --rm --cap-drop ALL -v /opt/foxtok/acme:/etc/letsencrypt -v /opt/foxtok/acme-work:/var/lib/letsencrypt -v /opt/foxtok/acme-logs:/var/log/letsencrypt -v /var/www/html:/webroot {digest}'
    print('Issuing publicly trusted certificate…',flush=True)
    print(run(c,command+f' certonly --non-interactive --agree-tos --register-unsafely-without-email --preferred-profile shortlived --webroot -w /webroot --ip-address {HOST} --cert-name foxtok-ip'),flush=True)
    renew='''#!/bin/sh
set -eu
'''+command+''' renew --quiet
cert=/opt/foxtok/acme/live/foxtok-ip/fullchain.pem
key=/opt/foxtok/acme/live/foxtok-ip/privkey.pem
test -s "$cert" && test -s "$key"
if ! cmp -s "$cert" /opt/foxtok/data/server-cert.pem; then
    install -o 1000 -g 1000 -m 600 "$key" /opt/foxtok/data/server-key.pem.new
    install -o 1000 -g 1000 -m 644 "$cert" /opt/foxtok/data/server-cert.pem.new
    mv /opt/foxtok/data/server-key.pem.new /opt/foxtok/data/server-key.pem
    mv /opt/foxtok/data/server-cert.pem.new /opt/foxtok/data/server-cert.pem
    docker restart -t 15 foxtok-api >/dev/null
fi
'''
    s=c.open_sftp();upload_bytes(s,'/opt/foxtok/renew-certificate.sh',renew.encode(),0o700)
    upload_bytes(s,'/etc/systemd/system/foxtok-cert-renew.service',b'[Unit]\nDescription=Renew the FoxTok IP certificate\nAfter=docker.service network-online.target\n[Service]\nType=oneshot\nExecStart=/opt/foxtok/renew-certificate.sh\n',0o644)
    upload_bytes(s,'/etc/systemd/system/foxtok-cert-renew.timer',b'[Unit]\nDescription=Check FoxTok certificate renewal every six hours\n[Timer]\nOnCalendar=*-*-* 00,06,12,18:15:00\nRandomizedDelaySec=3600\nPersistent=true\n[Install]\nWantedBy=timers.target\n',0o644);s.close()
    print(run(c,f'/opt/foxtok/renew-certificate.sh; systemctl daemon-reload; systemctl enable --now foxtok-cert-renew.timer; curl -fsS https://{HOST}:18090/healthz; systemctl list-timers foxtok-cert-renew.timer --no-pager'),flush=True)
    # Download public chain only. Private TLS and ACME account keys stay on the server.
    s=c.open_sftp();s.get('/opt/foxtok/data/server-cert.pem',str(ROOT/'data/public-server-chain.pem'));s.close()
    service=ROOT/'android/app/src/main/assets/service.json'
    service.write_text(json.dumps({'origin':f'https://{HOST}:18090','trust':'system'}),encoding='utf-8')
    (ROOT/'artifacts/tls.json').write_text(json.dumps({'certificate':'Let’s Encrypt IP certificate','runtime':digest,'renewalTimer':'foxtok-cert-renew.timer'},indent=2),encoding='utf-8')
if __name__=='__main__':
    c=connect()
    try:setup(c)
    finally:c.close()
