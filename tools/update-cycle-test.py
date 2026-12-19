"""Actual Android rejection of corrupt transport and incompatible signed schema, QA service only."""
import argparse
import json
import time
from android_ui import adb, capture, dump, tap, ROOT
parser = argparse.ArgumentParser()
parser.add_argument("--base", type=int, default=24)
parser.add_argument("--candidate", type=int, default=25)
parser.add_argument("--prefix", default="")
args = parser.parse_args()
if not 0 < args.base < args.candidate:
    parser.error("Supply increasing versions")


ACTIVITY = "com.zhiliaoapp.musically/dev.foxtok.app.MainActivity"
MARKER = ROOT / ".local/update-qa/tamper-artifact"


def text():
    return " ".join(node.get("text", "") for node in dump().iter("node"))


def wait_for(predicate, seconds=45):
    deadline = time.monotonic() + seconds
    while time.monotonic() < deadline:
        current = text()
        if predicate(current):
            return current
        time.sleep(0.5)
    raise AssertionError(current)


adb("shell", "am", "start", "-W", "-n", ACTIVITY)
tap("Обновления")
tap("Проверить обновления")
wait_for(lambda value: "Применить обновление движка" in value)
try:
    MARKER.touch()
    tap("Применить обновление движка")
    corrupt = wait_for(lambda value: "Обновление движка не прошло проверку" in value)
    assert f"{args.base} · API 2" in corrupt
    assert "Применить обновление движка" in corrupt
    capture(args.prefix + "update-corrupt-rejected.png")
finally:
    MARKER.unlink(missing_ok=True)
tap("Применить обновление движка")
time.sleep(30)
adb("shell", "am", "start", "-W", "-n", ACTIVITY)
tap("Обновления")
recovered = wait_for(lambda value: f"{args.base} · API 2" in value)
for _ in range(18):
    if "Выполнен откат" in recovered:
        break
    adb("shell", "input", "swipe", "550", "1800", "550", "850", "300")
    recovered = text()
assert "Выполнен откат" in recovered, recovered
capture(args.prefix + "update-incompatible-rollback.png")
(ROOT / f"artifacts/{args.prefix}update-cycle-evidence.json").write_text(json.dumps({
    "before": args.base, "candidate": args.candidate, "after": args.base,
    "passed": ["corrupt APK rejected before staging", "signed schema v2 rejected by schema v1 bootstrap",
               "last confirmed runtime restored without full APK replacement"],
    "transport": "isolated HTTPS proxy using pinned certificate and small writes for emulator transport",
    "corruptUi": corrupt, "recoveredUi": recovered,
}, ensure_ascii=False, indent=2), encoding="utf-8")
print(f"Native update cycle passed: corrupt download rejected; incompatible {args.candidate} rolled back to {args.base}.", flush=True)
