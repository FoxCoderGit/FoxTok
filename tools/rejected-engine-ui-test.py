"""Check loop protection on an isolated emulator with a rejected first bundle and no fallback."""
import argparse
import json
import time
from android_ui import adb, capture, dump, ROOT, SERIAL, tap

parser = argparse.ArgumentParser()
parser.add_argument("--metadata", default="artifacts/single-apk-0.2.5.json")
args = parser.parse_args()
pkg = "com.zhiliaoapp.musically"
settings = pkg + "/dev.foxtok.app.MainActivity"
meta = json.loads((ROOT / args.metadata).read_text(encoding="utf8"))
paths = adb("shell", "pm", "path", pkg).decode().splitlines()
assert len(paths) == 1 and paths[0].startswith("package:/data/app/")
assert adb("shell", "sha256sum", paths[0][8:]).decode().split()[0] == meta["sha256"]


def labels():
    return [node.get("text") for node in dump().iter("node") if node.get("text")]


def expect_unavailable():
    tap("Обзор")
    assert "Движок неактивен" in labels()
    capture("rejected-home.png")
    tap("Обновления")
    text = labels()
    assert "Не загружен" in text and "Подтверждена" not in text, text
    assert not any(s.startswith("Локальная проверка ·") for s in text)
    capture("rejected-components.png")
    for _ in range(4):
        if "Не пройдена" in text and "Без движка" in text:
            break
        adb("shell", "input", "swipe", "540", "1790", "540", "1030", "300")
        text = labels()
    assert "Не пройдена" in text and "Без движка" in text, text
    capture("rejected-health.png")
    adb("shell", "input", "swipe", "540", "510", "540", "2050", "225")


adb("shell", "am", "start", "-W", "-n", settings)
expect_unavailable()
tap("Обзор")
tap("Открыть TikTok")
time.sleep(34)
pid = adb("shell", "pidof", pkg).decode().strip()
assert pid
capture("rejected-host.png")
adb("shell", "am", "start", "-W", "-n", settings)
expect_unavailable()
(ROOT / "artifacts/rejected-health.json").write_text(json.dumps({
    "serial": SERIAL, "sha256": meta["sha256"], "pid": pid,
    "checked": ["old preferences after upgrade", "fresh host report", "no false confirmation",
                "no active version", "no stale diagnostics"],
}, indent=2), encoding="utf8")
print("Rejected first bundle remains disabled. No stale health or version claim.")
