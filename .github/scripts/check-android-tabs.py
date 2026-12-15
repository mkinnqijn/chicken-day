"""Exercise the optimized APK on the CI emulator and collect frame diagnostics."""
import os
import re
import subprocess
import time
import xml.etree.ElementTree as ET


def shell(*args):
    return subprocess.check_output(["adb", "shell", *map(str, args)], text=True, timeout=30)


# Match NavigationSmokeTest's page markers so a dropped tap cannot pass the check.
PAGES = (
    ("content-desc", ("Add new todo", "添加新待办事项")),
    ("content-desc", ("Select schedule", "选择课表", "選擇課表")),
    ("content-desc", ("Back", "返回")),
    ("text", ("Settings", "设置", "設定")),
)


def dismiss_boot_alert(root):
    title = root.find(".//node[@resource-id='android:id/alertTitle']")
    if title is None or title.get("text") not in (
        "Pixel Launcher isn't responding",
        "com.google.android.googlesdksetup isn't responding",
    ):
        return False
    close = root.find(".//node[@resource-id='android:id/aerr_close']")
    if close is None:
        return False
    left, top, right, bottom = map(int, re.findall(r"\d+", close.get("bounds")))
    shell("input", "tap", (left + right) // 2, (top + bottom) // 2)
    return True


def dump_hierarchy(attempt):
    # A transient null root sometimes returns exit 0 without writing.
    # Read only a new hierarchy from this attempt.
    path = f"/sdcard/chicken-tabs-{os.getpid()}-{attempt}.xml"
    try:
        shell("rm", "-f", path)
        shell("uiautomator", "dump", path)
        return ET.fromstring(shell("cat", path))
    finally:
        try:
            shell("rm", "-f", path)
        except (subprocess.SubprocessError, OSError):
            pass


def tabs(expected=None):
    last_error = None
    for attempt in range(8):
        try:
            root = dump_hierarchy(attempt)
        except (subprocess.SubprocessError, OSError, ET.ParseError) as error:
            last_error = error
            time.sleep(1)
            continue
        if dismiss_boot_alert(root):
            time.sleep(1)
            continue
        controls = {node.get("content-desc"): node for node in root.iter("node")}
        labels = (("Agenda", "日程"), ("Courses", "课程表", "課程表"),
                  ("Overview", "总览", "總覽"), ("Settings", "设置", "設定"))
        found = [next((controls[name] for name in names if name in controls), None) for names in labels]
        if expected is not None:
            attr, names = PAGES[expected]
            if not any(node.get(attr) in names for node in root.iter("node")):
                time.sleep(1)
                continue
        if all(node is not None for node in found):
            return [tuple(map(int, re.findall(r"\d+", node.get("bounds")))) for node in found]
        time.sleep(1)
    raise RuntimeError(f"Missing tabs or expected screen {expected} in optimized app") from last_error


def main():
    bounds = tabs()
    shell("dumpsys", "gfxinfo", "com.mkinnqijn.chickenday.dev", "reset")
    for index in (1, 2, 3, 0):
        left, top, right, bottom = bounds[index]
        x = (left + right) // 2
        shell("input", "tap", x, (top + bottom) // 2)
        time.sleep(1)
        bounds = tabs(index)
        if index == 3:
            shell("input", "swipe", x, top * 3 // 4, x, top // 4, 420)
            time.sleep(1)
            bounds = tabs()


if __name__ == "__main__":
    main()
