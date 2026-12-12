"""Use one API 33 emulator. Exercise both widths without using production data."""
import time
from qa_ui import Phone, evidence, os, pkg

device = Phone(5556)
device.adb("shell", "input", "keyevent", "82")
device.adb("shell", "wm", "size", "1000x1600")
device.adb("shell", "wm", "density", "200")
for key in ("window_animation_scale", "transition_animation_scale", "animator_duration_scale"):
    device.adb("shell", "settings", "put", "global", key, "0")
device.adb("install", "-r", "-g", os.environ["HG_TEST_APK"], timeout=120)
device.adb("shell", "appops", "set", "--uid", pkg, "MANAGE_EXTERNAL_STORAGE", "allow")
device.go_home()
time.sleep(4)
for step in range(12):
    labels = {node.get("text") or node.get("content-desc") for node in device.ui().iter("node")}
    if "Menu" in labels:
        break
    for label in ("Let's Go", "Next", "Skip", "Allow", "Got it"):
        if label in labels:
            device.tap(label)
            break
    else:
        time.sleep(2)
device.wait("Menu")
for kind, size in (("tablet", "1000x1600"), ("phone", "480x960")):
    device.adb("shell", "wm", "size", size)
    time.sleep(2)
    device.wait("Device transfer")
    device.shot(kind + "-home")
    device.tap("Device transfer")
    device.wait("Receive")
    device.shot(kind + "-transfer")
    device.tap("Close")
    device.wait("Menu")
    time.sleep(3)
    report = device.adb("shell", "dumpsys", "meminfo", pkg)
    (evidence / (kind + "-memory.txt")).write_bytes(report)
    print(kind, [line for line in report.decode().splitlines() if "TOTAL" in line])
