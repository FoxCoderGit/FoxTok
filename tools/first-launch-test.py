"""Exercise the signed APK on a fresh test emulator. Stop at TikTok onboarding."""
import argparse
import json
import re
import time
from android_ui import adb, capture, dump, ROOT, SERIAL, tap

pkg = "com.zhiliaoapp.musically"
parser = argparse.ArgumentParser()
parser.add_argument("--resume", help="PID of the same first launch after resolving a system overlay")
args = parser.parse_args()
settings = pkg + "/dev.foxtok.app.MainActivity"
meta = json.loads((ROOT / "artifacts/single-apk-0.2.11.json").read_text(encoding="utf8"))
paths = adb("shell", "pm", "path", pkg).decode().splitlines()
assert len(paths) == 1 and paths[0].startswith("package:/data/app/")
assert adb("shell", "sha256sum", paths[0][8:]).decode().split()[0] == meta["sha256"]
since = adb("shell", "date", "+%m-%d_%H:%M:%S.000").decode().strip().replace("_", " ")
prefix = "clean-" + meta["sha256"][:8]


def labels():
    return [node.get("text") for node in dump().iter("node") if node.get("text")]


def alive():
    # Native helpers can inherit the host's process name. Use Android's process record.
    processes = adb("shell", "dumpsys", "activity", "processes").decode(errors="replace")
    host = re.search(r"\*APP\* UID \d+ ProcessRecord\{\w+ (\d+):" + re.escape(pkg) + "/", processes)
    return host[1] if host else ""


def events():
    return [s for s in adb("logcat", "-b", "events", "-d").decode(errors="replace").splitlines()
            if s[:18] >= since and pkg in s and ("am_anr" in s or "am_crash" in s)]


result = {"serial": SERIAL, "sha256": meta["sha256"], "system":
          adb("shell", "getprop", "ro.build.fingerprint").decode().strip(), "passed": False}
try:
    if args.resume:
        assert args.resume.isdigit() and args.resume == alive()
        result["resumedAfterSystemOverlay"] = True
    else:
        adb("shell", "am", "start", "-W", "-n", settings)
        time.sleep(2)
        capture(prefix + "-consent.png")
        tap("Без статистики")
        tap("Обзор")
        capture(prefix + "-home.png")
        tap("Открыть TikTok")
    # React only to system overlays. Do not accept product terms or provide a birthdate.
    until = time.monotonic() + 60
    while time.monotonic() < until:
        time.sleep(2)
        try:
            rows = list(dump().iter("node"))
        except AssertionError:
            continue  # UI Automator may have no window during Android's first transition.
        system = {(n.get("package"), n.get("text")) for n in rows}
        if ("com.android.systemui", "Got it") in system:
            tap("Got it")
        elif ("com.google.android.permissioncontroller", "Don’t allow") in system:
            tap("Don’t allow")
        elif any(n.get("package") == pkg and n.get("text") in
                 ("Agree and continue", "When’s your birthdate?", "Get started",
                  "Log in to TikTok", "I already have an account") for n in rows):
            break
    else:
        capture(prefix + "-blocked.png")
        raise AssertionError("Onboarding not visible. Check the Android system dialog.")
    capture(prefix + "-onboarding.png")
    pid = alive()
    assert pid, "Host ended before foreground verification"
    result["pid"] = pid
    time.sleep(28)
    assert pid == alive()
    adb("shell", "am", "start", "-W", "-n", settings)
    tap("Обновления")
    time.sleep(2)
    rows = labels()
    capture(prefix + "-updates.png")
    result["confirmed"] = "Подтверждена" in rows
    result["engine"] = next((r for r in rows if " · API " in r), "")
    print("Host status", result, flush=True)
    assert result["confirmed"] and result["engine"] and "Выполнен откат" not in rows
    for _ in range(20):
        time.sleep(2)
        if alive() != pid:
            time.sleep(6)
            raise AssertionError("Host ended after returning to settings")
    assert not events()
    result["passed"] = True
finally:
    result["issues"] = events()
    suffix = "-resumed.json" if args.resume else "-first-launch.json"
    (ROOT / "artifacts" / (prefix + suffix)).write_text(
        json.dumps(result, indent=2), encoding="utf8")
