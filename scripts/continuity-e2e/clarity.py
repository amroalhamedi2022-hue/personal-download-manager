"""Use one API 33 emulator. Exercise both widths without using production data."""
import time
from qa_ui import Phone, evidence, os, pkg

device = Phone(5556)
device.adb("shell", "input", "keyevent", "82")
device.adb("shell", "wm", "size", "480x960")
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
for kind, size in (("phone", "480x960"), ("tablet", "1000x1600")):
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

# Run a real, local, range-enabled download. Hold the server open during
# the screenshots so the final file cannot be confused with an active item.
import http.server
import threading
import qa_handoff as fixture

fixture.name = "Alpine-Trails.mp4"
device.drawer()
device.wait("Settings")
device.shot("drawer-tablet")
device.tap("Close")
time.sleep(1)
with http.server.ThreadingHTTPServer(("0.0.0.0", 8788), fixture.Origin) as server:
    threading.Thread(target=server.serve_forever, daemon=True).start()
    try:
        device.adb("shell", "am", "start", "-W", "-n",
                   pkg + "/com.abdownloadmanager.android.pages.add.AddDownloadActivity",
                   "-a", "android.intent.action.VIEW", "-d", "http://10.0.2.2:8788/" + fixture.name)
        device.tap("Download")
        assert fixture.checkpoint.wait(60), "No range data received"
        time.sleep(2)
        device.go_home()
        time.sleep(2)
        device.shot("initial-transfer")
        device.tap("Pause", seconds=25)
        device.wait("Resume")
        time.sleep(2)
        device.adb("shell", "am", "force-stop", pkg)
        device.go_home()
        device.wait("Menu")
        device.wait("Resume")
        device.shot("restored-tablet")
        before = len(fixture.served)
        fixture.checkpoint.clear()
        device.tap("Resume")
        assert fixture.checkpoint.wait(35), "No transfer after app restart"
        time.sleep(1)
        device.shot("active-tablet")
        device.tap("Pause", seconds=25)
        device.wait("Resume")
        fixture.transfer_phase.set()
        fixture.wait_before_finish.set()
        device.tap("Resume")
        for _ in range(40):
            paths = device.adb("shell", "find", "/sdcard/Download", "-name", fixture.name, "-type", "f").decode().splitlines()
            if any(device.sha(path) == fixture.expected for path in paths if path.startswith("/sdcard/Download/")):
                break
            time.sleep(2)
        else:
            raise AssertionError("Restored file SHA-256 did not match")
        offsets = {r["start"] + r["bytes"] for r in fixture.served[:before] if r["bytes"] >= 262144}
        resumed = {r["start"] for r in fixture.served[before:]}
        print("Retained boundaries", sorted(offsets), "Resumed offsets", sorted(resumed))
        assert offsets & resumed, "No request continued from a retained range boundary"
        print("Verified SHA-256", fixture.expected)
        time.sleep(2)
        device.shot("resumed-tablet")
        print("Nonzero ranges after restarting the app", [r["start"] for r in fixture.served[before:]])
    finally:
        fixture.wait_before_finish.set()
        server.shutdown()
