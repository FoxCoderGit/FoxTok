"""Small ADB helpers for testing the isolated FoxTok emulator; no production-device assumptions."""
import pathlib,subprocess,xml.etree.ElementTree as ET,re,time,os
ROOT=pathlib.Path(__file__).resolve().parent.parent
SERIAL=os.environ.get('FOXTOK_ADB_SERIAL','emulator-5556')
assert SERIAL.startswith('emulator-'), 'These state-changing QA helpers are restricted to isolated emulators'
def adb(*args):return subprocess.check_output(['adb','-s',SERIAL,*args], timeout=45)
def dump():
    path='/sdcard/foxtok-ui-'+str(os.getpid())+'.xml'
    for attempt in range(3):
        adb('shell','rm','-f',path)
        result=adb('shell','uiautomator','dump',path)
        if b'dumped to:' in result:
            try:return ET.fromstring(adb('shell','cat',path).decode())
            finally:adb('shell','rm','-f',path)
        time.sleep(.5)
    raise AssertionError('No fresh Android UI hierarchy is available')
def snapshot():
    tree=dump()
    for n in tree.iter('node'):
        if n.get('text') or n.get('content-desc'):print(n.get('text') or n.get('content-desc'),n.get('bounds'),'checked='+n.get('checked',''))
    return tree
def tap(label):
    tree=dump()
    nodes=[n for n in tree.iter('node') if n.get('text')==label or n.get('content-desc')==label]
    if not nodes:raise AssertionError('Visible label not found: '+label)
    x1,y1,x2,y2=map(int,re.findall(r'\d+',nodes[-1].get('bounds')))
    adb('shell','input','tap',str((x1+x2)//2),str((y1+y2)//2));time.sleep(.5)
def capture(name):
    path=ROOT/'artifacts/screenshots'/name;path.parent.mkdir(exist_ok=True,parents=True)
    path.write_bytes(adb('exec-out','screencap','-p'));return path
if __name__=='__main__':
    import sys
    if len(sys.argv)>1:tap(sys.argv[1])
    snapshot()
