#!/usr/bin/env python3
"""Collect raw Android device evidence. No installation, reset, or settings changes."""
import argparse
import json
import subprocess
import time
from pathlib import Path

p = argparse.ArgumentParser()
p.add_argument("--serial")
p.add_argument("--package", default="app.personaldownloadmanager")
p.add_argument("--label", required=True)
p.add_argument("--seconds", type=int, default=60)
p.add_argument("--interval", type=int, default=10)
p.add_argument("--out", type=Path, required=True)
a = p.parse_args()
if a.seconds < 1 or a.interval < 1:
    p.error("positive duration and interval required")
a.out.mkdir(parents=True, exist_ok=False)
adb = ["adb"] + (["-s", a.serial] if a.serial else [])
errors = []
def capture(name, *args):
    try:
        r = subprocess.run(adb + ["shell", *args], capture_output=True, text=True, timeout=45)
        (a.out / (name + ".txt")).write_text(r.stdout + "\n" + r.stderr, encoding="utf-8")
        if r.returncode:
            errors.append({"command": name, "returncode": r.returncode})
    except (OSError, subprocess.TimeoutExpired) as e:
        errors.append({"command": name, "error": str(e)})

started = time.time()
capture("device", "getprop")
capture("display_before", "dumpsys", "display")
capture("battery_before", "dumpsys", "battery")
capture("batterystats_before", "dumpsys", "batterystats", a.package)
capture("frames_before", "dumpsys", "gfxinfo", a.package, "framestats")
capture("thermal_before", "dumpsys", "thermalservice")
deadline = time.monotonic() + a.seconds
i = 0
while True:
    capture(f"mem_{i:04d}", "dumpsys", "meminfo", a.package)
    capture(f"cpu_{i:04d}", "dumpsys", "cpuinfo")
    capture(f"battery_{i:04d}", "dumpsys", "battery")
    i += 1
    left = deadline - time.monotonic()
    if left <= 0:
        break
    time.sleep(min(a.interval, left))
capture("frames_after", "dumpsys", "gfxinfo", a.package, "framestats")
capture("display_after", "dumpsys", "display")
capture("battery_after", "dumpsys", "battery")
capture("batterystats_after", "dumpsys", "batterystats", a.package)
capture("thermal_after", "dumpsys", "thermalservice")
capture("services_after", "dumpsys", "activity", "services", a.package)
(a.out / "manifest.json").write_text(json.dumps({
    "label": a.label, "package": a.package, "serial": a.serial,
    "elapsed_seconds": time.time() - started, "samples": i, "errors": errors,
    "limitations": "Raw diagnostics only; battery percentage is not calibrated energy, frame dumps are cumulative."
}, indent=2), encoding="utf-8")
raise SystemExit(1 if errors else 0)
