"""Exercise the categorized settings on an isolated Android 16 emulator."""
import argparse
import time

from android_ui import adb, capture, dump, tap

parser = argparse.ArgumentParser()
parser.add_argument("--fresh", action="store_true", help="Expect fresh-install privacy defaults")
parser.add_argument("--menu-only", action="store_true", help="Reuse a catalog already loaded from TikTok")
args = parser.parse_args()
activity = "com.zhiliaoapp.musically/dev.foxtok.app.MainActivity"


def nodes():
    return list(dump().iter("node"))


def visible(label):
    return any(node.get("text") == label or node.get("content-desc") == label for node in nodes())


def wait_for(*labels, seconds=40):
    until = time.monotonic() + seconds
    while time.monotonic() < until:
        try:
            for label in labels:
                if visible(label):
                    return label
        except AssertionError:
            # UiAutomator can briefly see no root during a cold start or activity transition.
            pass
        time.sleep(0.5)
    raise AssertionError("Missing labels: " + ", ".join(labels))


def is_checked(label):
    tree = dump()
    for node in tree.iter("node"):
        if node.get("checkable") == "true" and any(
            child.get("text") == label for child in node.iter("node")
        ):
            return node.get("checked") == "true"
    raise AssertionError("Missing switch: " + label)


def search(query):
    tap("Поиск по настройкам")
    adb("shell", "input", "text", query)
    adb("shell", "input", "keyevent", "4")


adb("shell", "am", "start", "-n", activity)
if wait_for("Обзор", "Без статистики") == "Без статистики":
    tap("Без статистики")
wait_for("Обзор")
if not args.menu_only:
    tap("Обзор")
    wait_for("Открыть TikTok")
    tap("Открыть TikTok")
    time.sleep(25)
    adb("shell", "am", "start", "-n", activity)
wait_for("Настройки")
tap("Настройки")
wait_for("Разделы настроек")
wait_for("Лента")
capture("settings-menu-fresh.png" if args.fresh else "settings-menu-upgrade.png")

tap("Лента")
wait_for("Скрывать рекламу в ленте")
assert is_checked("Скрывать рекламу в ленте")
assert not is_checked("Скрывать LIVE")
capture("settings-menu-feed.png")
search("clipboard")
wait_for("Запретить чтение буфера")
assert not is_checked("Запретить чтение буфера")
capture("settings-menu-search.png")
tap("Сбросить")
wait_for("Скрывать рекламу в ленте")
tap("Все разделы")
wait_for("Разделы настроек")

search("contacts")
wait_for("Не передавать контакты")
assert is_checked("Не передавать контакты") == args.fresh
tap("Сбросить")
search("packages")
wait_for("Ограничить список приложений")
assert is_checked("Ограничить список приложений") == args.fresh
tap("Сбросить")
search("carrier%smcc")
wait_for("MCC/MNC оператора")
tap("Сбросить")
search("foxtok_no_match")
wait_for("Ничего не найдено")
capture("settings-menu-empty.png")
tap("Сбросить")
wait_for("Разделы настроек")
print("Settings menu passed: categories, global aliases, multiple words, clear, empty state and privacy defaults.", flush=True)
