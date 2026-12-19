"""Publish a locally signed envelope using HTTPS verified against the pinned service certificate."""
import argparse,base64,http.cookiejar,json,pathlib,ssl,urllib.request,urllib.error
ROOT=pathlib.Path(__file__).resolve().parent.parent
ORIGIN=json.loads((ROOT/'android/app/src/main/assets/service.json').read_text(encoding='utf8'))['origin']
def session():
    context=ssl.create_default_context() if (ROOT/'data/public-server-chain.pem').exists() else ssl.create_default_context(cafile=str(ROOT/'data/server-cert.pem'))
    cookies=http.cookiejar.CookieJar()
    opener=urllib.request.build_opener(urllib.request.HTTPCookieProcessor(cookies),urllib.request.HTTPSHandler(context=context))
    req=urllib.request.Request(ORIGIN+'/api/login',json.dumps({'password':(ROOT/'data/admin-password.txt').read_text(encoding='utf-8').strip()}).encode(),{'Content-Type':'application/json','Origin':ORIGIN},method='POST')
    with opener.open(req,timeout=30) as r:csrf=json.load(r)['csrf']
    return opener,csrf
def request(opener,csrf,path,data=None,method='POST',mime='application/json'):
    if data is not None and not isinstance(data,bytes):data=json.dumps(data).encode()
    req=urllib.request.Request(ORIGIN+path,data,{'Content-Type':mime,'Origin':ORIGIN,'X-CSRF-Token':csrf},method=method)
    try:
        with opener.open(req,timeout=300) as r:return json.load(r)
    except urllib.error.HTTPError as e:
        raise RuntimeError(f'API {e.code}: '+e.read().decode()) from None
if __name__=='__main__':
    p=argparse.ArgumentParser();p.add_argument('envelope');p.add_argument('--artifact');p.add_argument('--publish',action='store_true');p.add_argument('--existing',action='store_true',help='Resume an already imported draft');p.add_argument('--rollout',type=int,default=100);args=p.parse_args()
    envelope=json.loads(pathlib.Path(args.envelope).read_text(encoding='utf-8'))
    identifier=json.loads(base64.b64decode(envelope['payload'],validate=True))['id']
    if identifier.startswith('qa-'):
        p.error("Test releases are restricted to the isolated QA service")
    opener,csrf=session()
    if args.existing:
        rows=request(opener,csrf,'/api/admin/releases',method='GET');row=next(r for r in rows if r['id']==identifier)
        if row['state']!='draft':p.error("Expected an existing draft")
        m=row['manifest']
    else:m=request(opener,csrf,'/api/admin/releases',envelope)
    print('Signature verified; draft ready',m['id'],flush=True)
    if args.artifact:
        request(opener,csrf,'/api/admin/releases/'+m['id']+'/artifact',pathlib.Path(args.artifact).read_bytes(),'PUT','application/vnd.android.package-archive');print('APK verified and uploaded')
    if args.publish:
        request(opener,csrf,'/api/admin/releases/'+m['id']+'/publish',{'rollout':args.rollout});print('Published to',m['channel'],args.rollout,'%')
