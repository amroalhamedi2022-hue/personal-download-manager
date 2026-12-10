#!/usr/bin/env python3
"""Drive the real installed Android app through onboarding and capture real UI evidence.
Only run on a disposable CI emulator; no user data, no debug APK delivery.
"""
import argparse
import hashlib
import http.server
import io
import os
import json
import threading
import pathlib
import re
import random
import struct
import urllib.request
import urllib.parse
import subprocess
import time
import xml.etree.ElementTree as ET
import zipfile

p = argparse.ArgumentParser()
p.add_argument("--package", required=True)
p.add_argument("--output", type=pathlib.Path, required=True)
p.add_argument("--phase", choices=["layout", "transfer", "matrix", "capture", "themes", "external", "all"], default="all")
args = p.parse_args()
args.output.mkdir(parents=True, exist_ok=True)

def adb(*cmd, timeout=45):
    return subprocess.check_output(["adb", *cmd], timeout=timeout, stderr=subprocess.STDOUT)

def tree():
    adb("shell", "uiautomator", "dump", "/sdcard/hyperget-ui.xml", timeout=15)
    return ET.fromstring(adb("shell", "cat", "/sdcard/hyperget-ui.xml"))

def nodes(root, text):
    return [n for n in root.iter("node")
            if n.attrib.get("package") == args.package
            and text in (n.attrib.get("text"), n.attrib.get("content-desc"))
            and n.attrib.get("enabled") != "false"]

def tap(node):
    vals = list(map(int, re.findall(r"\d+", node.attrib["bounds"])))
    if len(vals) != 4 or vals[2] <= vals[0] or vals[3] <= vals[1]:
        raise RuntimeError("Invalid UI bounds")
    adb("shell", "input", "tap", str((vals[0]+vals[2])//2), str((vals[1]+vals[3])//2))
    time.sleep(1.2)

def wait_for_node(description, match, timeout):
    deadline = time.monotonic()+timeout
    while time.monotonic()<deadline:
        try:
            node = match(tree())
            if node is not None:
                return node
        except (subprocess.SubprocessError, ET.ParseError):
            pass
        time.sleep(1)
    raise RuntimeError(f"UI element not found: {description}")

def wait_for(label, timeout=60):
    return wait_for_node(label, lambda root: next(iter(nodes(root, label)), None), timeout)

def open_theme_picker():
    for attempt in range(3):
        root = tree()
        if nodes(root, "HyperGet · Frost") and nodes(root, "HyperGet · Midnight"):
            return
        matches = nodes(root, "Theme")
        if matches:
            parents = {child: parent for parent in root.iter("node") for child in parent}
            label = matches[0]
            while label.attrib.get("clickable") != "true" and label in parents:
                label = parents[label]
            if label.attrib.get("clickable") == "true":
                print(f"Open theme picker, attempt {attempt + 1}, bounds={label.attrib['bounds']}")
                tap(label)
        try:
            wait_for("HyperGet · Frost", 7)
            return
        except RuntimeError:
            pass
    raise RuntimeError("The first-run theme picker did not open from its actionable row")

def capture(name):
    if os.getenv("HYPERGET_NO_SCREENSHOTS") == "1":
        return
    data = adb("exec-out", "screencap", "-p")
    assert data.startswith(b"\x89PNG\r\n\x1a\n"), "Not a PNG screenshot"
    (args.output / (name+".png")).write_bytes(data)

def layout(width, height, density):
    adb("shell", "wm", "density", str(density))
    adb("shell", "wm", "size", f"{width}x{height}")
    time.sleep(3)
    adb("shell", "pidof", args.package)
    if os.getenv("HYPERGET_NO_SCREENSHOTS") == "1":
        size = adb("shell", "wm", "size").decode()
        reported = re.findall(r"(\d+)x(\d+)", size)
        assert reported and tuple(map(int, reported[-1])) == (width,height), size
        return
    data = adb("exec-out", "screencap", "-p")
    w, h = int.from_bytes(data[16:20], "big"), int.from_bytes(data[20:24], "big")
    if (w,h)!=(width,height):
        raise RuntimeError(f"Unexpected capture size: {w}x{h}; expected {width}x{height}")


def real_transfer(external=False):
    # Deterministic, bounded loopback-only fixture. Range support and throttling
    # keep the original downloader active long enough to capture both screens.
    name = "edge-external-10MB.zip" if external else "10MB.zip"
    archive = io.BytesIO()
    with zipfile.ZipFile(archive, "w", compression=zipfile.ZIP_STORED) as zip_file:
        # Fix metadata as well as bytes so expected and observed hashes are repeatable.
        entry = zipfile.ZipInfo("fixture.bin", (2026, 1, 1, 0, 0, 0))
        zip_file.writestr(entry, random.Random(0x48594745).randbytes(10 * 1024 * 1024 - 120))
    payload = archive.getvalue()
    expected = hashlib.sha256(payload).hexdigest()
    received = []
    refreshed_received = []
    throttle = threading.Lock()
    # Accessibility dumps require a quiet window. Throttle a real transfer at
    # deterministic byte checkpoints so progress events do not keep it perpetually busy.
    stage = None

    def arm_capture(send_bytes):
        nonlocal stage
        reached = threading.Event()
        release = threading.Event()
        with throttle:
            stage = {"remaining": send_bytes, "reached": reached, "release": release}
        return reached, release

    def write_chunk(output, chunk):
        with throttle:
            gate = stage
            hold = gate is not None and gate["remaining"] <= 0
        if hold:
            # Keep every TCP body progressing below the client's read timeout.
            gate["release"].wait(4)
        with throttle:
            output.write(chunk)
            if stage is not None and stage["remaining"] > 0:
                stage["remaining"] -= len(chunk)
                if stage["remaining"] <= 0:
                    stage["reached"].set()
            time.sleep(.035)

    def pause_visible_dialog():
        # Centre of the primary action verified in the 1086×1448 app capture.
        # UIAutomator can wait indefinitely for idle while live progress changes.
        adb("shell", "input", "tap", "543", "972")
        wait_for("Resume", 30)

    first_capture, release_first = arm_capture(int(len(payload) * .56))
    class Fixture(http.server.BaseHTTPRequestHandler):
        protocol_version = 'HTTP/1.1'
        def do_HEAD(self):
            self.serve(False)
        def do_GET(self):
            self.serve(True)
        def serve(self, body):
            if urllib.parse.urlsplit(self.path).path != "/" + name:
                self.send_error(404)
                return
            start, end = 0, len(payload)-1
            raw = self.headers.get("Range")
            if raw:
                m = re.fullmatch(r"bytes=(\d+)-(\d*)", raw)
                if not m:
                    self.send_error(416)
                    return
                start = int(m.group(1))
                end = min(end, int(m.group(2))) if m.group(2) else end
                if start > end:
                    self.send_response(416)
                    self.send_header("Content-Range", f"bytes */{len(payload)}")
                    self.end_headers()
                    return
            self.send_response(206 if raw else 200)
            self.send_header("Content-Type", "application/octet-stream")
            self.send_header("Cache-Control", "no-store")
            self.send_header("Connection", "close")
            print(f"FIXTURE range={raw!r} start={start} end={end}", flush=True)
            self.send_header("Content-Disposition", f'attachment; filename="{name}"')
            self.send_header("Accept-Ranges", "bytes")
            self.send_header("ETag", '"hyperget-visual-v1"')
            self.send_header("Content-Length", str(end-start+1))
            if raw:
                self.send_header("Content-Range", f"bytes {start}-{end}/{len(payload)}")
            self.end_headers()
            if body and raw and start == 0 and end == 255:
                # The downloader probes via a short ranged GET; never let the
                # throttled transfer fixture delay that metadata probe.
                self.wfile.write(payload[:256])
                return
            if body:
                received.append([start,end])
                if urllib.parse.urlsplit(self.path).query == "token=new":
                    refreshed_received.append([start,end])
                try:
                    for i in range(start,end+1,16384):
                        write_chunk(self.wfile, payload[i:min(end+1, i+16384)])
                except (BrokenPipeError, ConnectionResetError):
                    pass
    server = http.server.ThreadingHTTPServer(("127.0.0.1", 8788), Fixture)
    server.daemon_threads = True
    threading.Thread(target=server.serve_forever, daemon=True).start()
    try:
        with urllib.request.urlopen(urllib.request.Request("http://127.0.0.1:8788/"+name, headers={"Range":"bytes=0-255"}), timeout=5) as probe:
            assert probe.status == 206 and probe.headers["Content-Range"] == f"bytes 0-255/{len(payload)}"
            assert len(probe.read()) == 256
        # The originals are 3:4. Phone and the target tablet's native 5:8 ratio are tested separately.
        layout(1086, 1448, 217)
        adb("shell", "am", "start", "-W", "-n", args.package + "/com.abdownloadmanager.android.ui.MainActivity")
        if nodes(tree(), "Close"):
            tap(wait_for("Close"))
        url = "http://10.0.2.2:8788/" + name
        if external:
            url += "?token=old"
            handoff = "hyperget://capture?url=" + urllib.parse.quote(url, safe="")
            launch = adb("shell","am","start","-W","-a","android.intent.action.VIEW",
                         "-c","android.intent.category.BROWSABLE","-p",args.package,"-d",handoff).decode()
            assert "Error" not in launch, launch
            capture("external-capture-entry")
        else:
            adb("shell","am","start","-W","-n",args.package+"/com.abdownloadmanager.android.pages.add.AddDownloadActivity","-a","android.intent.action.VIEW","-d",url)
        tap(wait_for("Download"))
        if not first_capture.wait(55):
            raise RuntimeError("The real HTTP transfer did not reach the active screenshot checkpoint")
        time.sleep(.75)
        capture("06-active-download-dialog")
        pause_visible_dialog()
        if not nodes(tree(), "Yes"):
            raise RuntimeError("Fixture did not establish resume support")
        distinct_starts = sorted(set(start for start, end in received))
        if len(distinct_starts) < 2:
            raise RuntimeError("Multi-connection transfer not established before pause")
        (args.output/"initial-range-requests.json").write_text(json.dumps(received, indent=2))
        capture("06a-paused-download-dialog")
        time.sleep(2)
        capture("06a-paused-download-dialog-static")
        if external:
            staged = adb("shell","find","/sdcard/Download","-name",f"{name}.dl-*.abdm.part","-type","f").decode().splitlines()
            assert len(staged) == 1, staged
            assert int(adb("shell","stat","-c","%s",staged[0])) == len(payload)
            tap(wait_for("Float download",30))
            deadline = time.monotonic() + 30
            while time.monotonic() < deadline:
                activities = adb("shell","dumpsys","activity","activities").decode()
                # Require the app's floating activity in a pinned task, not merely any PiP.
                for task in re.split(r"(?=^\s*\* Task\{)",activities,flags=re.M):
                    if "FloatingDownloadActivity" in task and re.search(r"(?:mode|windowingMode)=pinned",task,re.I):
                        break
                else:
                    time.sleep(1)
                    continue
                break
            else:
                raise RuntimeError("HyperGet floating activity was not observed in system PiP")
            (args.output/"external-pip-activities.txt").write_text(activities)
            time.sleep(3)  # allow the system PiP transition and compact Compose layout to settle
            capture("external-paused-pip")
            # Process recreation must not delete the partial. This is not a PiP close-button test.
            release_first.set()
            adb("shell","am","force-stop",args.package)
            adb("shell","am","start","-W","-n",args.package+"/com.abdownloadmanager.android.ui.MainActivity")
            wait_for(name,60)
            wait_for("Paused",30)
            # Unknown selectors are part of resource identity. Assert the guard
            # refuses an unsafe replacement, then test an allowed token rotation.
            invalid_url = url + "&refresh=1"
            handoff = "hyperget://refresh?url=" + urllib.parse.quote(invalid_url,safe="")
            launch = adb("shell","am","start","-W","-a","android.intent.action.VIEW",
                         "-c","android.intent.category.BROWSABLE","-p",args.package,"-d",handoff).decode()
            assert "Error" not in launch, launch
            wait_for("Refresh download link",45)
            tap(wait_for(name,30))
            wait_for_node("unsafe replacement URL", lambda root: next(iter(nodes(root,invalid_url)),None),45)
            time.sleep(4)
            wait_for_node("unsafe replacement refused", lambda root: next((n for n in root.iter("node")
                if "Cannot verify that the new link points to the same file" in n.attrib.get("text","")),None),45)
            capture("external-unsafe-refresh-blocked")
            assert adb("shell","stat","-c","%s",staged[0]).strip() == str(len(payload)).encode()
            tap(wait_for("Cancel",30))
            wait_for("Paused",45)
            new_url = url.replace("token=old","token=new")
            handoff = "hyperget://refresh?url=" + urllib.parse.quote(new_url,safe="")
            launch = adb("shell","am","start","-W","-a","android.intent.action.VIEW",
                         "-c","android.intent.category.BROWSABLE","-p",args.package,"-d",handoff).decode()
            assert "Error" not in launch, launch
            wait_for("Refresh download link",45)
            capture("external-refresh-select")
            tap(wait_for(name,30))
            wait_for_node("imported replacement URL", lambda root: next(iter(nodes(root,new_url)),None),45)
            capture("external-refresh-editor")
            def enabled_change(root):
                parents = {child: parent for parent in root.iter("node") for child in parent}
                for label in nodes(root,"Change"):
                    node = label
                    while node.attrib.get("clickable") != "true" and node in parents:
                        if node.attrib.get("enabled") == "false":
                            break
                        node = parents[node]
                    if node.attrib.get("clickable") == "true" and node.attrib.get("enabled") != "false":
                        return node
                return None
            tap(wait_for_node("safe replacement validated", enabled_change,60))
            try:
                tap(wait_for("Change anyway",5))
            except RuntimeError:
                pass
            wait_for(name,45)
            wait_for("Paused",45)
            assert adb("shell","stat","-c","%s",staged[0]).strip() == str(len(payload)).encode()
            tap(wait_for("Resume",30))
            deadline = time.monotonic()+240
            actual = None
            while time.monotonic()<deadline:
                for final in adb("shell","find","/sdcard/Download","-name",name,"-type","f").decode().splitlines():
                    if final.startswith("/sdcard/Download/") and adb("shell","sha256sum",final).decode().split()[0] == expected:
                        actual = expected
                        break
                if actual:
                    break
                time.sleep(2)
            assert actual == expected, "Refreshed download did not publish matching bytes"
            assert any(start > 0 for start,end in refreshed_received), "No nonzero range from replacement URL"
            assert not adb("shell","find","/sdcard/Download","-name",f"{name}.dl-*.abdm.part","-type","f").strip()
            capture("external-refresh-completed")
            (args.output/"external-capture-report.json").write_text(json.dumps({
                "expected_sha256": expected, "actual_sha256": actual,
                "pinned_activity_observed": True, "unsafe_refresh_refused": True, "replacement_ranges": refreshed_received,
                "scope": "Android implicit intents; not real Edge extension or physical device"
            },indent=2))
            print("PASS: Android capture deep link, PiP, persisted partial, refresh and nonzero-range hash integrity")
            return
        requests_at_pause = len(received)
        second_capture, release_second = arm_capture(512 * 1024)
        release_first.set()
        tap(wait_for("Resume", 16))
        if not second_capture.wait(22):
            raise RuntimeError("Resumed transfer did not reach the second capture checkpoint")
        deadline_resume = time.monotonic() + 25
        while time.monotonic() < deadline_resume:
            if any(start > 0 for start, end in received[requests_at_pause:]):
                break
            time.sleep(0.5)
        else:
            raise RuntimeError("Resume did not issue a nonzero-offset range request")
        capture("06b-resumed-download-dialog")
        # A second pause followed by a real process stop verifies durable
        # download history and resume state, not merely in-memory recovery.
        pause_visible_dialog()
        release_second.set()
        staged = adb("shell", "find", "/sdcard/Download", "-name", f"{name}.dl-*.abdm.part", "-type", "f").decode().splitlines()
        if len(staged) != 1 or int(adb("shell", "stat", "-c", "%s", staged[0])) != len(payload):
            raise RuntimeError(f"Expected one persisted, preallocated staged file: {staged}")
        if adb("shell", "find", "/sdcard/Download", "-name", name, "-type", "f").strip():
            raise RuntimeError("Final filename was published before the transfer completed")
        time.sleep(1)
        adb("shell","am","force-stop",args.package)
        adb("shell","am","start","-W","-n",args.package+"/com.abdownloadmanager.android.ui.MainActivity")
        wait_for(name, 60)
        wait_for("Paused", 30)
        capture("06c-restored-paused-home")
        tap(wait_for("Menu"))
        wait_for("Settings")
        capture("06d-reference-home-and-sidebar")
        tap(wait_for("Close"))
        layout(1000, 1600, 200)
        wait_for(name, 60)
        capture("06e-paused-home-xiaomi-geometry")
        persisted_request_count = len(received)
        home_capture, release_home = arm_capture(768 * 1024)
        home_toggle = wait_for("Resume")
        tap(home_toggle)
        if not home_capture.wait(25):
            raise RuntimeError("Restarted transfer did not reach the active Home checkpoint")
        deadline_restart = time.monotonic() + 45
        while time.monotonic() < deadline_restart:
            if any(start > 0 for start, end in received[persisted_request_count:]):
                break
            time.sleep(0.5)
        else:
            raise RuntimeError("Process restart did not resume from stored partial data")
        capture("07-active-home")
        # The same card control pauses the running download. Inspect its
        # partial percentage after the UI stops emitting progress events.
        tap(home_toggle)
        stopped_home_toggle = wait_for("Resume", 30)
        root = tree()
        observed = [n.attrib.get("text","") for n in root.iter("node") if n.attrib.get("package")==args.package]
        (args.output/"active-home-ui.xml").write_text(ET.tostring(root, encoding="unicode"),encoding="utf-8")
        percentages = [int(t[:-1]) for t in observed if re.fullmatch(r"\d+%",t)]
        if not received or not any(0 < n < 100 for n in percentages):
            raise RuntimeError("Active home not proven by a partial percentage and a real HTTP body request")
        release_home.set()
        tap(stopped_home_toggle)
        deadline = time.monotonic()+260
        actual = None
        while time.monotonic()<deadline:
            paths = adb("shell","find","/sdcard/Download","-name",name,"-type","f").decode().splitlines()
            for path in paths:
                if not path.startswith("/sdcard/Download/") or not path.endswith("/"+name):
                    continue
                try:
                    line=adb("shell","sha256sum",path).decode().split()[0]
                    if line==expected:
                        actual=line
                        break
                except (subprocess.SubprocessError, IndexError):
                    pass
            if actual:
                break
            time.sleep(3)
        if actual != expected:
            raise RuntimeError("Downloaded fixture SHA-256 did not match")
        if adb("shell", "find", "/sdcard/Download", "-name", f"{name}.dl-*.abdm.part", "-type", "f").strip():
            raise RuntimeError("Staged file still exists after successful publication")
        (args.output / "http-staging-evidence.json").write_text(json.dumps({
            "staged_filename": staged[0].rsplit("/", 1)[-1],
            "preallocated_bytes": len(payload),
            "published_sha256": actual,
        }, indent=2) + "\n")
        capture("08-completed-transfer")
        (args.output/"transfer-report.json").write_text(json.dumps({"expected_sha256":expected,"actual_sha256":actual,"bytes":len(payload),"http_body_requests":received,"active_home_text":observed,"pause_resume_passed":True,"process_restart_resume_passed":True,"resume_http_requests":received[requests_at_pause:],"restart_http_requests":received[persisted_request_count:]},indent=2))
        print("PASS: real HTTP fixture, pause/resume, nonzero-offset range request, download dialog and home captures, SHA-256 verified")
    finally:
        server.shutdown()
        server.server_close()

def range_matrix():
    payload = random.Random(0x31463136).randbytes(16 * 1024 * 1024)
    expected_hash = hashlib.sha256(payload).hexdigest()
    peak_counts = {}
    requested_offsets = {}
    inflight = {}
    ready = {}
    lock = threading.Lock()

    class MatrixServer(http.server.ThreadingHTTPServer):
        request_queue_size = 32
        daemon_threads = True

    class MatrixHandler(http.server.BaseHTTPRequestHandler):
        def do_HEAD(self):
            self.serve(False)

        def do_GET(self):
            self.serve(True)

        def serve(self, body):
            route = re.fullmatch(r"/matrix-(1|4|16)\.bin", self.path)
            if not route:
                self.send_error(404)
                return
            count = int(route.group(1))
            end = len(payload) - 1
            start = 0
            raw = self.headers.get("Range")
            if raw:
                bounds = re.fullmatch(r"bytes=(\d+)-(\d*)", raw)
                if not bounds:
                    self.send_error(400)
                    return
                start = int(bounds.group(1))
                if bounds.group(2):
                    end = min(int(bounds.group(2)), end)
                if start > end:
                    self.send_response(416)
                    self.send_header("Content-Range", f"bytes */{len(payload)}")
                    self.end_headers()
                    return
            self.send_response(206 if raw else 200)
            self.send_header("Content-Type", "application/octet-stream")
            self.send_header("Content-Disposition", f'attachment; filename="matrix-{count}.bin"')
            self.send_header("ETag", f'"hyperget-matrix-{count}-v1"')
            self.send_header("Accept-Ranges", "bytes")
            self.send_header("Content-Length", str(end - start + 1))
            if raw:
                self.send_header("Content-Range", f"bytes {start}-{end}/{len(payload)}")
            self.end_headers()
            if not body:
                return
            if end - start + 1 <= 256:
                self.wfile.write(payload[start:end + 1])
                return
            with lock:
                inflight[count] += 1
                peak_counts[count] = max(peak_counts[count], inflight[count])
                requested_offsets[count].add(start)
                if inflight[count] >= count:
                    ready[count].set()
            try:
                # Keep the real bodies open long enough to observe concurrent GETs.
                # The bounded wait also lets a lower connection ceiling complete and fail clearly.
                ready[count].wait(6)
                for offset in range(start, end + 1, 65536):
                    self.wfile.write(payload[offset:min(offset + 65536, end + 1)])
                    time.sleep(.018)
            except (ConnectionError, TimeoutError):
                pass
            finally:
                with lock:
                    inflight[count] -= 1

    server = MatrixServer(("127.0.0.1", 8789), MatrixHandler)
    threading.Thread(target=server.serve_forever, daemon=True).start()
    observations = {}
    try:
        layout(1000, 1600, 200)
        adb("shell", "am", "force-stop", args.package)
        adb("shell", "am", "start", "-W", "-n",
            args.package + "/com.abdownloadmanager.android.ui.MainActivity")
        wait_for("Menu")
        for count in (1, 4, 16):
            inflight[count] = 0
            peak_counts[count] = 0
            requested_offsets[count] = set()
            ready[count] = threading.Event()
            name = f"matrix-{count}.bin"
            adb("shell", "am", "start", "-W",
                "-n", args.package + "/com.abdownloadmanager.android.pages.add.AddDownloadActivity",
                "-a", "android.intent.action.VIEW", "-d", "http://10.0.2.2:8789/" + name)
            wait_for("Download", 40)
            tap(wait_for("Settings"))
            tap(wait_for("Thread Count"))
            wait_for("OK")
            adb("shell", "input", "keyevent", "KEYCODE_MOVE_END")
            adb("shell", "input", "keyevent", "KEYCODE_DEL", "KEYCODE_DEL", "KEYCODE_DEL")
            adb("shell", "input", "text", str(count))
            tap(wait_for("OK"))
            wait_for("Extra Config")
            adb("shell", "input", "keyevent", "KEYCODE_BACK")
            if nodes(tree(), "Extra Config"):
                adb("shell", "input", "keyevent", "KEYCODE_BACK")
            tap(wait_for("Download"))

            actual_hash = None
            deadline = time.monotonic() + 60
            while time.monotonic() < deadline:
                paths = adb("shell", "find", "/sdcard/Download", "-name", name, "-type", "f").decode().splitlines()
                for path in paths:
                    if not path.startswith("/sdcard/Download/") or not path.endswith("/" + name):
                        continue
                    output = adb("shell", "sha256sum", path).decode().split()
                    if output and output[0] == expected_hash:
                        actual_hash = output[0]
                        break
                if actual_hash:
                    break
                time.sleep(1)
            observations[count] = {
                "requested_connections": count,
                "peak_overlapping_http_bodies": peak_counts[count],
                "request_offsets": sorted(requested_offsets[count]),
                "expected_sha256": expected_hash,
                "actual_sha256": actual_hash,
            }
            (args.output / "range-matrix.json").write_text(json.dumps(observations, indent=2))
            if (actual_hash != expected_hash or peak_counts[count] != count
                    or len(requested_offsets[count]) < count):
                raise RuntimeError(f"Unexpected Android range matrix result: {observations[count]}")

            # Return to the launcher activity without restarting the application.
            adb("shell", "am", "start", "-W", "-n",
                args.package + "/com.abdownloadmanager.android.ui.MainActivity")
        print("PASS: 1, 4 and 16 overlapping HTTP bodies and matching published SHA-256")
    finally:
        server.shutdown()
        server.server_close()


def visual_layout():
    adb("shell", "settings", "put", "system", "accelerometer_rotation", "0")
    adb("shell", "settings", "put", "system", "user_rotation", "0")
    # Same 5:8 aspect and simulated 800x1280 dp as the target tablet.
    # Avoid the prior emulator's 1920-pixel maximum surface dimension.
    layout(1000, 1600, 200)
    capture("01-tablet-welcome")
    theme_failure = None
    try:
        wait_for("Theme", 20)
        layout(1086, 1448, 217)
        open_theme_picker()
        wait_for("HyperGet · Frost")
        capture("01a-theme-picker-midnight")
        tap(wait_for("HyperGet · Frost"))
        time.sleep(2)
        capture("01b-theme-picker-frost")
        open_theme_picker()
        tap(wait_for("HyperGet · Midnight"))
        time.sleep(1)
    except (RuntimeError, subprocess.SubprocessError, ET.ParseError) as error:
        theme_failure = error
        print(f"Theme check failed: {error}", flush=True)
        capture("failure-theme-screen")
    finally:
        if nodes(tree(), "Close"):
            tap(wait_for("Close"))
        layout(1000, 1600, 200)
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
    (args.output / "onboarding-passed.txt").write_text("Home reached through onboarding\n")
    capture("02-tablet-portrait-home")
    tap(wait_for("Menu"))
    wait_for("Settings")
    capture("03-tablet-portrait-drawer")
    adb("shell", "input", "keyevent", "4")
    deadline = time.monotonic() + 16
    previous_bounds = None
    while time.monotonic() < deadline:
        root = tree()
        menus = nodes(root, "Menu")
        bounds = menus[0].attrib["bounds"] if menus and not nodes(root, "Settings") else None
        if bounds is not None and bounds == previous_bounds:
            break
        previous_bounds = bounds
    else:
        raise RuntimeError("The closed drawer and its menu control did not settle")
    # Real horizontal drag beginning on the menu control, not a tap.
    x1,y1,x2,y2 = map(int,re.findall(r"\d+",bounds))
    x,y=(x1+x2)//2,(y1+y2)//2
    print(f"Drag drawer open from {x},{y}", flush=True)
    adb("shell","input","swipe",str(x),str(y),str(x+380),str(y),"650")
    wait_for("Settings")
    capture("03a-tablet-drawer-drag-open")
    item = wait_for("Settings")
    _, y1, _, y2 = map(int, re.findall(r"\d+", item.attrib["bounds"]))
    y = (y1 + y2) // 2
    # Cross enough of the panel for the close threshold without relying on
    # the operating system's left edge gesture area.
    adb("shell", "input", "swipe", "290", str(y), "24", str(y), "650")
    deadline = time.monotonic() + 15
    time.sleep(1)
    while time.monotonic() < deadline and nodes(tree(), "Settings"):
        time.sleep(1)
    if nodes(tree(), "Settings"):
        raise RuntimeError("Drawer stayed open after dragging it closed")
    capture("03b-tablet-drawer-drag-closed")
    layout(1600, 1000, 200)
    wait_for("List is empty!")
    capture("04-tablet-landscape-home")
    layout(720, 1600, 320)
    wait_for("List is empty!")
    capture("05-phone-portrait-home")
    if theme_failure is not None:
        raise theme_failure
    print("PASS: real onboarding, empty home, drawer contents, and three exact simulated layouts")


def verify_new_themes():
    component = args.package + "/com.abdownloadmanager.android.ui.MainActivity"
    adb("shell", "am", "force-stop", args.package)
    adb("shell", "am", "start", "-W", "-n", component)
    layout(1000, 1600, 200)
    # Focused retry starts from a clean emulator. Onboarding is preparation,
    # not a repeat of the passed layout, gesture, and transfer acceptance tests.
    for _ in range(12):
        root = tree()
        if nodes(root, "HyperGet") and nodes(root, "Menu"):
            break
        for label in ("Let's Go", "Next", "Skip"):
            matches = nodes(root, label)
            if matches:
                tap(matches[0])
                break
        else:
            time.sleep(1)
    else:
        raise RuntimeError("Theme retry could not reach Home from onboarding")
    themes = (("Burgundy", "burgundy", "1c1017"), ("Sand", "sand", "f6eee0"),
              ("Sage", "sage", "14221c"), ("Slate Blue", "slate-blue", "161f2b"),
              ("Lilac Mist", "lilac-mist", "f4eef6"))

    def wait_for_backdrop(expected):
        for _ in range(8):
            raw = adb("exec-out", "screencap")
            width, height, pixel_format = struct.unpack_from("<III", raw)
            if (width, height, pixel_format) != (1000, 1600, 1):
                raise RuntimeError(f"Unexpected raw Android screenshot: {width}×{height}, format {pixel_format}")
            offset = len(raw) - width * height * 4 + (165 * width + 2) * 4
            sampled = raw[offset:offset + 3].hex()
            if sampled == expected:
                return
            time.sleep(0.5)
        raise RuntimeError(f"The painted Android background was #{sampled}, expected #{expected}")

    def open_settings_from_drawer():
        # The tablet drawer can be independently scrolled; Menu stays visible
        # while docked. Do not toggle an already-open drawer closed.
        root = tree()
        if nodes(root, "Settings"):
            return nodes(root, "Settings")[0]
        tap(wait_for("Menu"))
        for attempt in range(4):
            root = tree()
            matches = nodes(root, "Settings")
            if matches:
                return matches[0]
            # Scroll only if the actual drawer is visible, never the main list.
            drawer_markers = nodes(root, "Continuity") + nodes(root, "Assembly")
            if not drawer_markers:
                # The same drawer also contains Browser/Queues; require Close.
                if not (nodes(root, "Close") and (nodes(root, "Browser") or nodes(root, "Queues"))):
                    time.sleep(1)
                    continue
            adb("shell", "input", "swipe", "180", "1100", "180", "400", "450")
            time.sleep(.5)
        root = tree()
        (args.output / "themes-drawer-failure.xml").write_bytes(ET.tostring(root))
        capture("themes-drawer-failure")
        return wait_for("Settings", 10)

    def select_theme(name):
        print(f"Selecting theme: {name}", flush=True)
        # Drawer closing animations can leave a stale Settings node in the
        # accessibility tree. Wait for the destination, not merely the tap.
        for attempt in range(4):
            root = tree()
            if nodes(root, "Theme") and nodes(root, "Back"):
                break
            if nodes(root, "HyperGet · Frost") and nodes(root, "HyperGet · Midnight"):
                break
            tap(open_settings_from_drawer())
            try:
                wait_for_node("Settings theme row", lambda t:
                    next(iter(nodes(t, "Theme")), None)
                    if nodes(t, "Back") else None, 12)
                break
            except RuntimeError:
                print(f"Settings destination not reached, retry {attempt + 1}", flush=True)
        else:
            raise RuntimeError("Could not navigate to Settings before selecting theme")
        open_theme_picker()
        root = tree()
        for _ in range(4):
            options = nodes(root, name)
            if options and all(int(v) > 0 for v in re.findall(r"\d+", options[0].get("bounds", ""))):
                break
            adb("shell", "input", "swipe", "500", "1160", "500", "560", "470")
            root = tree()
        else:
            raise RuntimeError(f"Could not find the new theme in the picker: {name}")
        # Select the actual clickable row, not a text child or a clipped label.
        parents = {child: parent for parent in root.iter("node") for child in parent}
        option = options[0]
        while option.attrib.get("clickable") != "true" and option in parents:
            option = parents[option]
        if option.attrib.get("clickable") != "true":
            raise RuntimeError(f"Theme has no actionable row: {name}")
        tap(option)
        time.sleep(0.7)

    def return_home_from_theme():
        # A theme change may recreate an activity or dismiss/recompose a sheet.
        # Inspect the actual destination after each action. Never issue a
        # blind Back on Home and never restart to conceal a navigation failure.
        for _ in range(8):
            root = tree()
            # The current theme's name is also shown in Settings. A name alone
            # never identifies the picker (confirmed by run 48500036942 XML).
            picker = bool(nodes(root, "Close") and (
                nodes(root, "HyperGet · Frost") or nodes(root, "HyperGet · Midnight")
                or sum(bool(nodes(root, item[0])) for item in themes) >= 2))
            home = bool(nodes(root, "HyperGet") and nodes(root, "Menu"))
            settings = bool(nodes(root, "Settings") and nodes(root, "Theme") and nodes(root, "Back"))
            if home and not picker and not settings:
                if nodes(root, "Settings") and nodes(root, "Close"):
                    tap(nodes(root, "Close")[0])
                    continue
                return
            if picker and nodes(root, "Close"):
                tap(nodes(root, "Close")[0])
            elif settings and not picker:
                tap(nodes(root, "Back")[0])
            else:
                time.sleep(1)
        root = tree()
        (args.output / "themes-return-home-failure.xml").write_bytes(ET.tostring(root))
        capture("themes-return-home-failure")
        raise RuntimeError("Theme selection did not return through Settings to Home")

    for index, (name, slug, color) in enumerate(themes, 1):
        select_theme(name)
        if index == 5:
            capture("17-new-theme-picker")
        return_home_from_theme()
        wait_for("HyperGet")
        wait_for_backdrop(color)
        capture(f"{13 + index}-{slug}-home")
        if index in (1, 2):
            open_settings_from_drawer()
            capture(f"{13 + index}-{slug}-drawer")
            tap(wait_for("Close"))
            wait_for_node("closed drawer", lambda root:
                next(iter(nodes(root, "Menu")), None)
                if not nodes(root, "Close") and not nodes(root, "Settings") else None, 20)
    adb("shell", "am", "force-stop", args.package)
    adb("shell", "am", "start", "-W", "-n", component)
    wait_for("HyperGet")
    wait_for_backdrop(themes[-1][2])
    capture("19-lilac-mist-restored")
    print("PASS: applied five new themes on the Android tablet layout and relaunched with the last theme")


def capture_and_bulk_links():
    def video_fixture(container, *options):
        return subprocess.check_output([
            "ffmpeg", "-hide_banner", "-loglevel", "error", "-f", "lavfi",
            "-i", "testsrc2=size=160x90:rate=12", "-t", "2", "-c:v", "libx264",
            "-pix_fmt", "yuv420p", "-threads", "1", *options, "-f", container, "pipe:1",
        ], timeout=15)

    def verify_downloads(expected):
        verified = {}
        deadline = time.monotonic() + 95
        while time.monotonic() < deadline and len(verified) < len(expected):
            for name, payload in expected.items():
                if name in verified:
                    continue
                location = adb("shell", "find", "/sdcard/Download", "-name", name, "-type", "f").decode().strip()
                if not location.startswith("/sdcard/Download/") or "\n" in location:
                    continue
                actual = adb("shell", "sha256sum", location).decode().split()[0]
                if actual == hashlib.sha256(payload).hexdigest():
                    verified[name] = actual
            if len(verified) < len(expected):
                time.sleep(2)
        if len(verified) != len(expected):
            raise RuntimeError(f"Missing or corrupted downloads: {sorted(expected.keys() - verified.keys())}")
        return verified

    parts = {
        f"intake-game.part{number:02}.rar": (f"HyperGet test part {number}\n".encode()) * 2048
        for number in range(1, 4)
    }
    segment = video_fixture("mpegts")
    page = rb"""<title>Capture test</title><h1>Download capture fixture</h1>
        <video src="/intake-clip.mp4" preload="none" controls></video>
        <a href="/intake-game.part01.rar">First archive</a>
        <button onclick="copyParts(this)">Copy archive links</button>
        <script>
        fetch('/intake-stream.m3u8');
        fetch('/stream-noise.ts');
        function copyParts(button) {
          const box = document.createElement('textarea');
          box.value = ['01', '02', '03', '01']
            .map(part => location.origin + '/intake-game.part' + part + '.rar').join('\n');
          box.style.cssText = 'position:fixed;opacity:0';
          button.before(box);
          box.select();
          if (document.execCommand('copy')) button.textContent = 'Archive links copied';
          box.remove();
        }
        </script>"""
    files = {
        **parts,
        "listing": page,
        "intake-clip.mp4": video_fixture("mp4", "-movflags", "frag_keyframe+empty_moov"),
        "intake-stream.m3u8": b"#EXTM3U\n#EXT-X-TARGETDURATION:2\n#EXTINF:2,\nstream-noise.ts\n#EXT-X-ENDLIST\n",
        "stream-noise.ts": segment,
    }
    hls_requested = threading.Event()

    class Fixture(http.server.BaseHTTPRequestHandler):
        def do_HEAD(self):
            self.serve(False)

        def do_GET(self):
            self.serve(True)

        def serve(self, body):
            name = self.path.lstrip("/")
            payload = files.get(name)
            if payload is None:
                self.send_error(404)
                return
            if name == "intake-stream.m3u8" and body:
                hls_requested.set()
            start, end = 0, len(payload) - 1
            request = self.headers.get("Range")
            if request:
                interval = re.fullmatch(r"bytes=(\d+)-(\d*)", request)
                if not interval or int(interval[1]) > end:
                    self.send_error(416)
                    return
                start = int(interval[1])
                if interval[2]:
                    end = min(end, int(interval[2]))
            mime = {
                "listing": "text/html",
                "intake-clip.mp4": "video/mp4",
                "intake-stream.m3u8": "application/vnd.apple.mpegurl",
                "stream-noise.ts": "video/mp2t",
            }.get(name, "application/octet-stream")
            self.send_response(206 if request else 200)
            self.send_header("Content-Type", mime)
            self.send_header("Content-Length", str(end - start + 1))
            self.send_header("Accept-Ranges", "bytes")
            self.send_header("ETag", f'"hyperget-capture-{name}"')
            if name in parts:
                self.send_header("Content-Disposition", f'attachment; filename="{name}"')
            if request:
                self.send_header("Content-Range", f"bytes {start}-{end}/{len(payload)}")
            self.end_headers()
            if body:
                try:
                    self.wfile.write(payload[start:end + 1])
                except (BrokenPipeError, ConnectionResetError):
                    pass

    with http.server.ThreadingHTTPServer(("127.0.0.1", 8791), Fixture) as server:
        worker = threading.Thread(target=server.serve_forever, daemon=True)
        worker.start()
        base = "http://10.0.2.2:8791/"
        component = args.package + "/com.abdownloadmanager.android"
        try:
            layout(1000, 1600, 200)
            adb("shell", "am", "start", "-W", "-n", component + ".pages.browser.BrowserActivity",
                "-a", "android.intent.action.VIEW", "-d", base + "listing")
            if not hls_requested.wait(30):
                raise RuntimeError("WebView never requested the HLS fixture")
            tap(wait_for("Copy archive links"))
            wait_for("Archive links copied")

            tap(wait_for("Capture files and videos"))
            for name in ("intake-clip.mp4", "intake-stream.m3u8", "intake-game.part01.rar"):
                wait_for(base + name, 30)
            if nodes(tree(), base + "stream-noise.ts"):
                raise RuntimeError("An individual HLS segment was listed as a download")
            wait_for("intake-stream.ts", 30)
            capture("09-browser-capture-review")
            tap(wait_for("intake-clip.mp4"))
            tap(wait_for("intake-stream.ts"))
            tap(wait_for("Download"))
            media = verify_downloads({"intake-clip.mp4": files["intake-clip.mp4"], "intake-stream.ts": segment})
            (args.output / "captured-media-hashes.json").write_text(json.dumps(media, indent=2) + "\n")
            print("PASS: captured and downloaded real MP4 and HLS fixture bytes with matching SHA-256")

            adb("shell", "am", "force-stop", args.package)
            adb("shell", "am", "start", "-W", "-n", component + ".ui.MainActivity")
            home_add = wait_for_node(
                "Home Add control",
                lambda root: next((node for node in nodes(root, "Add")
                                   if node.get("content-desc") == "Add" and node.get("clickable") == "true"), None)
                if nodes(root, "HyperGet") else None,
                30,
            )
            tap(home_add)
            tap(wait_for("Add multiple links"))
            # Seed the real system clipboard from the browser and use the app's Paste control.
            # This delivers a multiline input event instead of emulating hundreds of key events.
            tap(wait_for("Paste", 30))
            names = list(parts)
            wait_for("Links found 3")
            capture("10-bulk-link-entry")
            tap(wait_for("Review links"))
            for name in names:
                wait_for(base + name, 30)
            capture("11-bulk-link-review")
            tap(wait_for("Select All"))
            tap(wait_for("Download"))

            verified = verify_downloads(parts)
            (args.output / "bulk-file-hashes.json").write_text(json.dumps(verified, indent=2) + "\n")
            capture("12-bulk-download-completed")
            print("PASS: previewed browser video, HLS and archive; deduplicated and downloaded three parts with matching SHA-256")
        finally:
            server.shutdown()

try:
    if args.phase in ("layout", "all"):
        visual_layout()
    if args.phase in ("transfer", "all"):
        real_transfer()
    if args.phase in ("matrix", "all"):
        range_matrix()
    if args.phase in ("capture", "all"):
        capture_and_bulk_links()
    if args.phase == "external":
        real_transfer(external=True)
    if args.phase in ("themes", "all"):
        verify_new_themes()
except Exception:
    try:
        capture("failure-" + args.phase + "-screen")
    except Exception:
        pass
    try:
        (args.output / ("failure-" + args.phase + "-ui.xml")).write_text(ET.tostring(tree(), encoding="unicode"), encoding="utf-8")
    except Exception:
        pass
    raise
finally:
    for setting in ("size", "density"):
        try:
            adb("shell", "wm", setting, "reset", timeout=8)
        except Exception:
            pass
