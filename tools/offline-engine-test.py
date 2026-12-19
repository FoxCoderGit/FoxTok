"""Require the cached runtime and native settings to work with the QA service unavailable."""
import argparse
import json
import socket
import subprocess
import sys
import time
from android_ui import adb, capture, dump, tap, ROOT, SERIAL

parser = argparse.ArgumentParser()
parser.add_argument("--runtime", type=int, default=29)
args = parser.parse_args()
if not __debug__ or not SERIAL.startswith('emulator-') or args.runtime <= 0:
    parser.error('Use a QA emulator, enable assertions and specify a positive runtime')


def check_offline():
    with socket.socket() as probe:
        assert probe.connect_ex(("127.0.0.1", 18789)) != 0, "Stop the isolated QA TLS service first"


check_offline()
package = "com.zhiliaoapp.musically"
activity = package + "/dev.foxtok.app.MainActivity"
adb("shell", "am", "force-stop", package)
start = adb("shell", "am", "start", "-W", "-a", "android.intent.action.MAIN",
    "-c", "android.intent.category.LAUNCHER", "-n",
    package + "/com.ss.android.ugc.aweme.splash.SplashActivity")
assert b"Status: ok" in start, start
pid = adb("shell", "pidof", package).strip()
assert pid.isdigit()
time.sleep(25)
assert adb("shell", "pidof", package).strip() == pid, "Host exited or restarted"
window = adb("shell", "dumpsys", "window").decode(errors="replace")
assert any('mCurrentFocus=' in line and package + '/' in line and 'dev.foxtok.' not in line
           for line in window.splitlines()), "TikTok did not keep focus"
adb("shell", "am", "start", "-W", "-n", activity)
tap("Обновления")
tap("Проверить обновления")
deadline = time.monotonic() + 30
while time.monotonic() < deadline:
    current = " ".join(node.get("text", "") for node in dump().iter("node"))
    if "Не удалось проверить обновления" in current:
        break
    time.sleep(0.5)
else:
    raise AssertionError(current)
assert f"{args.runtime} · API 2" in current, current
assert "Применить обновление движка" not in current
prefix = f"offline-runtime-{args.runtime}"
capture(prefix + ".png")
# A cached status alone cannot prove a module is currently responding.
subprocess.run([sys.executable, str(ROOT / 'tools/feature-runtime-test.py'),
                '--runtime', str(args.runtime), '--running', '--label', 'offline'], check=True)
check_offline()
assert adb("shell", "pidof", package).strip() == pid, "Host exited or restarted during diagnostics"
checks = json.loads((ROOT / f"artifacts/runtime-{args.runtime}-offline-evidence.json").read_text())
assert checks["runtime"] == args.runtime and checks["serial"] == SERIAL
(ROOT / f"artifacts/{prefix}-evidence.json").write_text(json.dumps({
    "qaServiceListening": False, "runtime": args.runtime, "nativeLaunchCompleted": True,
    "serial": SERIAL, "pid": int(pid), "installedSha256": checks["installedSha256"],
    "checks": len(checks["passed"]), "settingsUi": current,
}, ensure_ascii=False, indent=2), encoding="utf-8")
print(f"Offline launch passed for cached runtime {args.runtime}.", flush=True)
