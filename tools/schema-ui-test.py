"""Exercise settings delivered in the signed runtime, preserving unrelated values."""
import json
import re
import time
from android_ui import adb, capture, dump, tap, ROOT


def labels():
    return [node.get("text", "") for node in dump().iter("node")]


def reveal(label):
    for _ in range(12):
        if label in labels():
            return
        adb("shell", "input", "swipe", "550", "1800", "550", "850", "300")
    raise AssertionError("Missing schema element: " + label)


def search(value):
    if "Сбросить" in labels():
        tap("Сбросить")
    tap("Поиск по настройкам")
    adb("shell", "input", "text", value)
    adb("shell", "input", "keyevent", "4")


def control(label):
    for node in dump().iter("node"):
        if node.get("clickable") == "true" and any(child.get("text") == label for child in node.iter("node")):
            return node
    # Disabled Compose controls omit clickable but still export their text subtree.
    for node in dump().iter("node"):
        if node.get("enabled") == "false" and any(child.get("text") == label for child in node.iter("node")):
            return node
    raise AssertionError("Control missing: " + label)


adb("shell", "am", "start", "-W", "-n", "com.zhiliaoapp.musically/dev.foxtok.app.MainActivity")
tap("Обзор")
tap("Открыть TikTok")
time.sleep(20)
adb("shell", "am", "start", "-W", "-n", "com.zhiliaoapp.musically/dev.foxtok.app.MainActivity")
tap("Обновления")
runtime = next(re.fullmatch(r"(\d+) · API 2", label).group(1) for label in labels()
               if re.fullmatch(r"(\d+) · API 2", label))
tap("Настройки")
search("links-clean-copy")
switch = control("Очищать скопированные ссылки")
if switch.get("checked") == "true":
    tap("Очищать скопированные ссылки")
search("links-clean-mode")
assert control("Какие ссылки очищать").get("enabled") == "false"
capture("schema-dependency-disabled.png")
search("links-clean-copy")
tap("Очищать скопированные ссылки")
search("links-clean-mode")
assert control("Какие ссылки очищать").get("enabled") == "true"
tap("Какие ссылки очищать")
tap("Публикации и публичные профили")
tap("Сохранить")
assert "Публикации и публичные профили" in labels()
capture("schema-choice.png")
search("refresh-enabled")
if control("Запрашивать частоту экрана").get("checked") != "true":
    tap("Запрашивать частоту экрана")
search("refresh-target")
tap("Частота экрана")
capture("schema-slider.png")
tap("Сохранить")
assert "120 Гц" in labels()
adb("shell", "am", "force-stop", "com.zhiliaoapp.musically")
adb("shell", "am", "start", "-W", "-n", "com.zhiliaoapp.musically/dev.foxtok.app.MainActivity")
tap("Настройки")
search("links-clean-mode")
assert "Публикации и публичные профили" in labels()
search("refresh-target")
assert "120 Гц" in labels()
capture("schema-values-preserved.png")
(ROOT / "artifacts/schema-ui-evidence.json").write_text(json.dumps({
    "runtime": int(runtime), "engineApi": 2,
    "passed": ["dependency disables control", "toggle enables dependent choice", "signed choices rendered",
               "signed slider rendered", "choice and slider retained after process restart"],
    "serverFeaturesTested": False,
}, indent=2), encoding="utf-8")
print("Signed schema UI checks passed, settings survived restart.", flush=True)
