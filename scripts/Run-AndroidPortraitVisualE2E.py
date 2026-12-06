#!/usr/bin/env python3
"""Drive the real installed Android app through onboarding and capture real UI evidence.
Only run on a disposable CI emulator; no user data, no debug APK delivery.
"""
import argparse
import pathlib
import re
import subprocess
import time
import xml.etree.ElementTree as ET

p = argparse.ArgumentParser()
p.add_argument("--package", required=True)
p.add_argument("--output", type=pathlib.Path, required=True)
args = p.parse_args()
args.output.mkdir(parents=True, exist_ok=True)

def adb(*cmd, timeout=45):
    return subprocess.check_output(["adb", *cmd], timeout=timeout)

def tree():
    adb("shell", "uiautomator", "dump", "/sdcard/hyperget-ui.xml")
    return ET.fromstring(adb("shell", "cat", "/sdcard/hyperget-ui.xml"))

def nodes(root, text):
    return [n for n in root.iter("node")
            if n.attrib.get("package") == args.package
            and text in (n.attrib.get("text"), n.attrib.get("content-desc"))]

def tap(node):
    vals = list(map(int, re.findall(r"\d+", node.attrib["bounds"])))
    if len(vals) != 4 or vals[2] <= vals[0] or vals[3] <= vals[1]:
        raise RuntimeError("Invalid UI bounds")
    adb("shell", "input", "tap", str((vals[0]+vals[2])//2), str((vals[1]+vals[3])//2))
    time.sleep(1.2)

def wait_for(label, timeout=60):
    deadline = time.monotonic()+timeout
    while time.monotonic()<deadline:
        try:
            matches = nodes(tree(), label)
            if matches:
                return matches[0]
        except (subprocess.SubprocessError, ET.ParseError):
            pass
        time.sleep(1)
    raise RuntimeError(f"UI element not found: {label}")

def capture(name):
    data = adb("exec-out", "screencap", "-p")
    assert data.startswith(b"\x89PNG\r\n\x1a\n"), "Not a PNG screenshot"
    (args.output / (name+".png")).write_bytes(data)

def layout(width, height, density):
    adb("shell", "wm", "density", str(density))
    adb("shell", "wm", "size", f"{width}x{height}")
    time.sleep(3)
    adb("shell", "pidof", args.package)
    data = adb("exec-out", "screencap", "-p")
    w, h = int.from_bytes(data[16:20], "big"), int.from_bytes(data[20:24], "big")
    if (w,h)!=(width,height):
        raise RuntimeError(f"Unexpected capture size: {w}x{h}; expected {width}x{height}")

try:
    adb("shell", "settings", "put", "system", "accelerometer_rotation", "0")
    adb("shell", "settings", "put", "system", "user_rotation", "0")
    # Same 5:8 aspect and simulated 800x1280 dp as the target tablet.
    # Avoid the prior emulator's 1920-pixel maximum surface dimension.
    layout(1000, 1600, 200)
    capture("01-tablet-welcome")
    for step in range(10):
        root = tree()
        if nodes(root, "Menu") and nodes(root, "List is empty!"):
            break
        for label in ("Let's Go", "Next", "Skip"):
            matches = nodes(root, label)
            if matches:
                tap(matches[0])
                break
        else:
            raise RuntimeError("Unrecognized onboarding screen; permissions must be granted by CI")
    else:
        raise RuntimeError("Onboarding did not reach home")
    wait_for("List is empty!")
    capture("02-tablet-portrait-home")
    tap(wait_for("Menu"))
    wait_for("Settings")
    capture("03-tablet-portrait-drawer")
    adb("shell", "input", "keyevent", "4")
    time.sleep(1)
    wait_for("List is empty!")
    layout(1600, 1000, 200)
    wait_for("List is empty!")
    capture("04-tablet-landscape-home")
    layout(720, 1600, 320)
    wait_for("List is empty!")
    capture("05-phone-portrait-home")
    print("PASS: real onboarding, empty home, drawer contents, and three exact simulated layouts")
except Exception:
    capture("failure-current-screen")
    try:
        (args.output / "failure-ui.xml").write_bytes(adb("shell", "cat", "/sdcard/hyperget-ui.xml"))
    except Exception:
        pass
    raise
finally:
    adb("shell", "wm", "size", "reset")
    adb("shell", "wm", "density", "reset")
