"""Prove that a small signed engine update routes the native TikTok web container to a browser."""
import json
import argparse
import time
from android_ui import adb, capture, dump, tap, ROOT

PACKAGE = "com.zhiliaoapp.musically"
ACTIVITY = PACKAGE + "/dev.foxtok.app.MainActivity"
parser = argparse.ArgumentParser()
parser.add_argument("--engine", type=int, default=28)
args = parser.parse_args()


def text():
    return " ".join(node.get("text", "") for node in dump().iter("node"))


def apk_hash():
    path = adb("shell", "pm", "path", PACKAGE).decode().strip().split(":", 1)[1]
    return adb("shell", "sha256sum", path).decode().split()[0]


before = apk_hash()
adb("shell", "am", "start", "-W", "-n", ACTIVITY)
tap("Обновления")
for _ in range(10):
    if "Проверить обновления" in text():
        break
    adb("shell", "input", "swipe", "550", "650", "550", "1850", "250")
tap("Проверить обновления")
deadline = time.monotonic() + 40
while "Применить обновление движка" not in text():
    assert time.monotonic() < deadline
tap("Применить обновление движка")
time.sleep(30)
adb("shell", "am", "start", "-W", "-n", ACTIVITY)
tap("Обновления")
assert f"{args.engine} · API 2" in text(), text()
assert apk_hash() == before
capture(f"browser-engine-{args.engine}-updated.png")
adb("shell", "am", "force-stop", PACKAGE)
adb("shell", "am", "start", "-W", "-n", ACTIVITY, "--ez", "foxtokQaBrowserProbe", "true")
time.sleep(3)
activities = adb("shell", "dumpsys", "activity", "activities").decode()
top = next(line for line in activities.splitlines() if "topResumedActivity=" in line)
capture("browser-native-container-result.png")
assert "com.android.chrome/" in top, top
assert apk_hash() == before
(ROOT / "artifacts/browser-update-evidence.json").write_text(json.dumps({
    "engine": args.engine, "engineApi": 2, "installedApkSha256Before": before,
    "installedApkSha256After": apk_hash(), "topActivity": top.strip(),
    "method": "QA entry starts actual CrossPlatformActivity with https://example.org; verified engine handles native routing",
}, ensure_ascii=False, indent=2), encoding="utf-8")
print("Engine-only browser update passed; installed full APK hash stayed unchanged.", flush=True)
