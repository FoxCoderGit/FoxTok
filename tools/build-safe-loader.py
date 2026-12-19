"""Compile the minimal pre-loader and run interrupted-cache regression tests before packaging."""
import os, pathlib, subprocess
ROOT = pathlib.Path(__file__).resolve().parent.parent
JDK = pathlib.Path(os.environ.get('FOXTOK_PATCH_JDK', r'C:\Program Files\Eclipse Adoptium\jdk-25.0.1.8-hotspot'))/'bin'
SDK = pathlib.Path(os.environ['LOCALAPPDATA'])/'Android/Sdk'
out = ROOT/'.local/safe-loader'
classes = out/'classes'; dex = out/'dex'; test = out/'test'
for path in [classes, dex, test]: path.mkdir(parents=True, exist_ok=True)
source = ROOT/'android/safe-loader/src/dev/foxtok/loader'
android = SDK/'platforms/android-36/android.jar'
def run(args): subprocess.run([str(x) for x in args], check=True, cwd=ROOT)
run([JDK/'javac.exe', '--release', '17', '-d', test, source/'CacheFiles.java', ROOT/'tools/CacheFilesTest.java'])
run([JDK/'java.exe', '-cp', test, 'CacheFilesTest'])
run([JDK/'javac.exe', '--release', '17', '-cp', android, '-d', classes, *sorted(source.glob('*.java'))])
run([JDK/'java.exe', '-cp', SDK/'build-tools/36.0.0/lib/d8.jar', 'com.android.tools.r8.D8', '--release',
     '--min-api', '28', '--lib', android, '--output', dex, *sorted(classes.rglob('*.class'))])
print('Safe loader compiled:', dex/'classes.dex')
