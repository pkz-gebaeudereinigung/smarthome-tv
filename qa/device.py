"""Acceptance journey for a fresh TV AVD. Requires adb, Pillow and the live local fixture."""
import io
import json
import os
import re
import subprocess
import time
from pathlib import Path
from urllib.request import urlopen
from xml.etree import ElementTree as ET

from PIL import Image, ImageChops, ImageStat

APP = "community.smarthometv"
OUT = Path(os.environ.get("QA_EVIDENCE", "device-evidence"))
OUT.mkdir(parents=True, exist_ok=True)


def adb(*args, binary=False):
    data = subprocess.check_output(["adb", *args], timeout=int(os.environ.get("QA_ADB_TIMEOUT","120")))
    return data if binary else data.decode().strip()


def key(name):
    adb("shell", "input", "keyevent", "KEYCODE_" + name)
    time.sleep(.25)


def tree():
    adb("shell", "uiautomator", "dump", "/data/local/tmp/smarttv-window.xml")
    return ET.fromstring(adb("shell", "cat", "/data/local/tmp/smarttv-window.xml"))


def wait_text(label, attr="text"):
    end = time.monotonic() + int(os.environ.get("QA_SCREEN_TIMEOUT","120"))
    while time.monotonic() < end:
        if any(node.get(attr) == label for node in tree().iter("node")):
            return
        time.sleep(.25)
    raise AssertionError("Missing " + label)


def center(label):
    """Select a list row via D-pad, including rows initially outside the viewport."""
    for _ in range(20):
        nodes = list(tree().iter("node"))
        targets = [n for n in nodes if n.get("text") == label]
        for n in targets:
            if n.get("selected") == "true" or n.get("focused") == "true":
                key("DPAD_CENTER")
                return
        # Android ListView marks the row selected. Use its bounds for direction.
        selected = next((n for n in nodes if n.get("selected") == "true" and n.get("text")), None)
        if selected is not None and targets:
            def top(n):
                return int(re.findall(r"-?\d+", n.get("bounds"))[1])
            key("DPAD_UP" if top(targets[0]) < top(selected) else "DPAD_DOWN")
        else:
            key("DPAD_DOWN")
    raise AssertionError("D-pad selection failed: " + label)


def accept_dialog():
    # Initial focus may be on the text field, Cancel or OK, depending on API.
    for direction in ["DPAD_DOWN", "DPAD_RIGHT", "DPAD_RIGHT", "DPAD_DOWN"]:
        if any(n.get("resource-id") == "android:id/button1" and n.get("focused") == "true"
               for n in tree().iter("node")):
            key("DPAD_CENTER")
            return
        key(direction)
    raise AssertionError("Dialog positive button did not receive focus")


def metrics():
    with urlopen("http://127.0.0.1:18123/fixture-status", timeout=3) as stream:
        return json.load(stream)


def launch():
    adb("shell", "am", "start", "-W", "-a", "android.intent.action.MAIN", "-n", APP + "/.MainActivity")


def capture(name):
    data = adb("exec-out", "screencap", "-p", binary=True)
    (OUT / name).write_bytes(data)
    image = Image.open(io.BytesIO(data)).convert("RGB")
    w, h = image.size
    return image.crop((w//4, h//4, 3*w//4, 3*h//4))


def video(exit_key):
    before = metrics()
    center("Test pattern")
    wait_text("Live camera video", "content-desc")
    a = capture(exit_key + "-a.png")
    motion = 0
    for _ in range(4):
        time.sleep(.47)
        b = capture(exit_key + "-b.png")
        motion = sum(ImageStat.Stat(ImageChops.difference(a,b)).mean)/3
        if motion > 1.0:
            break
    assert motion > 1.0, "No visible motion on video surface"
    active = metrics()
    assert active["segment"] > before["segment"]
    # Observe continued live playlist polling before testing cessation.
    end = time.monotonic()+12
    while metrics()["manifest"] == active["manifest"] and time.monotonic() < end:
        time.sleep(.4)
    assert metrics()["manifest"] > active["manifest"]
    key(exit_key)
    if exit_key == "BACK":
        wait_text("Test pattern")
    else:
        resumed = [line for line in adb("shell","dumpsys","activity","activities").splitlines()
                   if "mResumedActivity:" in line or "topResumedActivity=" in line]
        assert resumed and all(APP not in line for line in resumed), "App still in foreground"
    time.sleep(1.5)
    stopped = metrics()
    time.sleep(6)
    assert all(metrics()[k] == stopped[k] for k in ("segment","manifest")), "HLS traffic continued"
    return {"exit":exit_key, "first_frame":True, "motion_mean_rgb_delta":motion, "stopped_counts":stopped}


def main():
    launch()
    wait_text("Enter local server address")
    key("DPAD_CENTER")
    adb("shell", "input", "text", "http://10.0.2.2:18123")
    if re.search(r"mInputShown=true|isInputViewShown=true", adb("shell","dumpsys","input_method")):
        key("BACK")
    accept_dialog()
    accept_dialog()
    wait_text("Approve synthetic household")
    key("DPAD_CENTER")
    wait_text("House")
    center("House")
    center("Toggle dashboard favorite")
    wait_text("★  House")
    center("★  House")
    center("Overview")
    wait_text("Unsupported card · custom:fixture-map")
    center("Set as start view")
    refreshes = metrics()["refresh"]
    adb("shell","am","force-stop",APP)
    launch()
    wait_text("Unsupported card · custom:fixture-map")
    assert metrics()["refresh"] > refreshes, "Stored credential was not used after restart"
    center("Dashboards")
    wait_text("★  House")
    center("Home")
    wait_text("Unsupported card · custom:fixture-map")
    center("Cameras")
    wait_text("Test pattern")
    assert metrics()["segment"] == 0, "Opening the overview started a stream"
    trials = [video("BACK"), video("HOME")]
    (OUT / "result.json").write_text(json.dumps({"api":adb("shell","getprop","ro.build.version.sdk"),
        "keystore_restart":True,"favorite_restart":True,"home":True,"playback":trials},indent=2))


if __name__ == "__main__":
    main()
