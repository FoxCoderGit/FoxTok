"""Fetch the published Beta runtime using the unmodified FoxTok 0.2.3 bootstrap."""
import json
import time
from android_ui import adb, capture, dump, tap, ROOT

PACKAGE = "com.zhiliaoapp.musically"
ACTIVITY = PACKAGE + "/dev.foxtok.app.MainActivity"


def labels():
    return [node.get("text", "") for node in dump().iter("node")]


def reveal(label):
    for _ in range(12):
        if label in labels():
            return
        adb("shell", "input", "swipe", "550", "1800", "550", "850", "300")
    raise AssertionError(label)


def wait(predicate, seconds=90):
    deadline = time.monotonic() + seconds
    while time.monotonic() < deadline:
        current = " ".join(labels())
        if predicate(current):
            return current
        if "Обновление движка не прошло проверку" in current or "Не удалось загрузить движок" in current:
            raise AssertionError(current)
        time.sleep(0.5)
    raise AssertionError(current)


path = adb("shell", "pm", "path", PACKAGE).decode().strip().split(":", 1)[1]
before = adb("shell", "sha256sum", path).decode().split()[0]
assert before == json.loads((ROOT / "artifacts/single-apk-0.2.3.json").read_text(encoding="utf-8"))["sha256"]
adb("shell", "am", "start", "-W", "-n", ACTIVITY)
tap("Настройки")
reveal("Обновления FoxTok")
tap("Обновления FoxTok")
tap("Канал обновлений")
tap("Beta · ранние обновления")
tap("Обновления")
wait(lambda current: "Применить обновление движка" in current)
tap("Применить обновление движка")
wait(lambda current: "Движок проверен и готов" in current and "Применить обновление движка" not in current)
capture("legacy-production-engine-staged.png")
tap("Обзор")
reveal("Открыть TikTok")
tap("Открыть TikTok")
time.sleep(25)
adb("shell", "am", "start", "-W", "-n", ACTIVITY)
tap("Обновления")
result = wait(lambda current: "29 · API 2" in current)
assert "0.2.3" in result
after = adb("shell", "sha256sum", path).decode().split()[0]
assert after == before
capture("legacy-production-engine-confirmed.png")
(ROOT / "artifacts/legacy-update-evidence.json").write_text(json.dumps({
    "bootstrap": "0.2.3", "runtime": 29, "engineApi": 2,
    "origin": json.loads((ROOT/'android/app/src/main/assets/service.json').read_text(encoding='utf8'))['origin'], "channel": "beta",
    "installedApkSha256Before": before, "installedApkSha256After": after, "nativeUi": result,
}, ensure_ascii=False, indent=2), encoding="utf-8")
print("Production Beta update passed on 0.2.3; full APK unchanged, runtime 29 active.", flush=True)
