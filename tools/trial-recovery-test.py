"""Interrupt two actual trial launches, then require recovery without replacing the APK."""
import argparse
import json
import time
from android_ui import adb, capture, dump, tap, ROOT
parser = argparse.ArgumentParser()
parser.add_argument("--base", type=int, default=24)
parser.add_argument("--candidate", type=int, default=26)
parser.add_argument("--prefix", default="")
args = parser.parse_args()
if not 0 < args.base < args.candidate:
    parser.error("Supply increasing versions")


PACKAGE = "com.zhiliaoapp.musically"
ACTIVITY = PACKAGE + "/dev.foxtok.app.MainActivity"


def text():
    return " ".join(node.get("text", "") for node in dump().iter("node"))


def return_to_settings():
    adb("shell", "am", "start", "-W", "-n", ACTIVITY)
    tap("Обновления")
    # Return the list to the top regardless of the previous diagnostic scroll position.
    for _ in range(5):
        if "Проверить обновления" in text():
            return
        adb("shell", "input", "swipe", "550", "650", "550", "1850", "250")


def launch_host():
    adb("shell", "am", "start", "-W", "-a", "android.intent.action.MAIN",
        "-c", "android.intent.category.LAUNCHER", "-n",
        PACKAGE + "/com.ss.android.ugc.aweme.splash.SplashActivity")


return_to_settings()
tap("Проверить обновления")
deadline = time.monotonic() + 40
while "Применить обновление движка" not in text():
    assert time.monotonic() < deadline
tap("Применить обновление движка")
time.sleep(4)
return_to_settings()  # removes host focus before the 15-second confirmation
first = text()
assert f"{args.candidate} · API 2" in first, first
capture(args.prefix + "trial-first-unconfirmed.png")
adb("shell", "am", "force-stop", PACKAGE)
launch_host()
time.sleep(3)
return_to_settings()
second = text()
assert f"{args.candidate} · API 2" in second, second
adb("shell", "am", "force-stop", PACKAGE)
launch_host()
time.sleep(20)
return_to_settings()
third = text()
assert f"{args.base} · API 2" in third, third
for _ in range(18):
    if "Выполнен откат" in third:
        break
    adb("shell", "input", "swipe", "550", "1800", "550", "850", "300")
    third = text()
assert "Выполнен откат" in third, third
capture(args.prefix + "trial-two-interruptions-recovered.png")
(ROOT / f"artifacts/{args.prefix}trial-recovery-evidence.json").write_text(json.dumps({
    "runtimeSequence": [args.candidate, args.candidate, args.base], "firstUi": first, "secondUi": second, "recoveredUi": third,
    "method": "two actual launches interrupted before foreground confirmation, third launch recovers the confirmed engine",
}, ensure_ascii=False, indent=2), encoding="utf-8")
print(f"Native trial recovery passed: {args.candidate} -> {args.candidate} -> confirmed {args.base}.", flush=True)
