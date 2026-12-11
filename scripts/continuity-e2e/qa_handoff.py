import hashlib
import http.server
import json
import os
import re
import subprocess
import threading
import time
from pathlib import Path
from qa_ui import Phone, pkg, root_path, evidence

phone, tablet = Phone(5554), Phone(5556)
data = hashlib.shake_256(b'HyperGet Android handoff deterministic sample').digest(16*1024*1024)
name = 'handoff-check.bin'
expected = hashlib.sha256(data).hexdigest()
etag = '"hyperget-handoff-24"'
checkpoint = threading.Event()
transfer_phase = threading.Event()
served = []
wait_before_finish = threading.Event()

class Origin(http.server.BaseHTTPRequestHandler):
    def do_HEAD(self):
        self.serve(False)
    def do_GET(self):
        self.serve(True)
    def serve(self, get):
        if self.path != '/' + name:
            self.send_error(404)
            return
        raw = self.headers.get('Range')
        incoming_etag = self.headers.get('If-Range')
        start, end = 0, len(data)-1
        if raw:
            match = re.fullmatch(r'bytes=(\d+)-(\d*)', raw)
            if not match:
                self.send_error(416)
                return
            start = int(match.group(1))
            end = min(end, int(match.group(2))) if match.group(2) else end
        if not 0 <= start <= end < len(data):
            self.send_error(416)
            return
        receiver_phase = transfer_phase.is_set()
        self.send_response(206 if raw else 200)
        self.send_header('Content-Type', 'application/octet-stream')
        self.send_header('Accept-Ranges', 'bytes')
        self.send_header('ETag', etag)
        self.send_header('Content-Length', end-start+1)
        self.send_header('Content-Disposition', f'attachment; filename="{name}"')
        if raw:
            self.send_header('Content-Range', f'bytes {start}-{end}/{len(data)}')
        self.end_headers()
        if not get:
            return
        record = {'phase': 'receiver' if receiver_phase else 'sender',
                  'start': start, 'end': end, 'if_range': incoming_etag, 'bytes': 0}
        served.append(record)
        try:
            if receiver_phase:
                self.wfile.write(data[start:end+1])
                record['bytes'] = end-start+1
            else:
                # Let probe requests finish, but hold each live lane after the first block.
                first_end = min(end+1, start+262_144)
                self.wfile.write(data[start:first_end])
                self.wfile.flush()
                record['bytes'] = first_end-start
                if first_end <= end:
                    checkpoint.set()
                    wait_before_finish.wait(timeout=125)
        except OSError:
            pass
    def log_message(self, *_args):
        pass

def camera_frame(screenshot, host=None):
    temp = root_path / 'qr-camera-pending.png'
    zxing = os.environ['HG_QR_JAR']
    java = str(Path(os.environ['JAVA_HOME'])/'bin/java')
    cmd = [java, '-cp', str(zxing), str(Path(__file__).with_name('RenderHandoffQr.java')), str(screenshot), str(temp)]
    if host:
        cmd.append(host)
    result = subprocess.run(cmd, text=True, check=True, capture_output=True)
    print('Emulator camera frame prepared for', result.stdout.strip(), flush=True)
    os.replace(temp, root_path/'qr-camera-fixture.png')
    return result.stdout.strip().splitlines()[0]

def run():
    with http.server.ThreadingHTTPServer(('0.0.0.0', 8788), Origin) as server:
        threading.Thread(target=server.serve_forever, daemon=True).start()
        try:
            tablet.go_home()
            tablet.adb('shell', 'am', 'start', '-W', '-n',
                pkg+'/com.abdownloadmanager.android.pages.add.AddDownloadActivity',
                '-a','android.intent.action.VIEW','-d','http://10.0.2.2:8788/'+name)
            tablet.tap('Download')
            assert checkpoint.wait(60), 'Sender failed to commit a partial transfer'
            time.sleep(2)
            tablet.shot('01-sender-downloading')
            try:
                tablet.tap('Pause', seconds=12)
            except RuntimeError:
                tablet.back()
                tablet.tap('Pause', seconds=20)
            time.sleep(2)
            tablet.go_home()
            time.sleep(2)
            # Clear any short-lived download surface before opening the transfer center.
            try:
                tablet.tap('Close', seconds=4)
            except RuntimeError:
                pass
            tablet.center()
            tablet.shot('02-device-transfer')
            tablet.tap('Send')
            tablet.tap('Move a download')
            phone.center()
            tablet.tap(name)
            tablet.wait('Cancel transfer', seconds=15)
            screenshot = tablet.shot('03-sender-qr')
            address = camera_frame(screenshot)
            print('Sender offered range transfer at', address, flush=True)
            phone.tap('Receive')
            phone.wait('Resume download', 70)
            phone.shot('04-receiver-ready')
            print('Receiver camera scanned the sender’s QR and imported saved parts', flush=True)
            assert not any(row['phase']=='receiver' for row in served)
            transfer_phase.set()
            wait_before_finish.set()
            phone.tap('Resume download')
            phone.wait('Assemble', 90)
            phone.tap('Assemble')
            phone.tap('Assemble file')
            phone.tap({'Save', 'SAVE'}, seconds=45)
            phone.wait({'File saved', 'file saved'}, 45, contains=True)
            phone.shot('05-receiver-complete')
            candidates = phone.adb('shell', 'find', '/sdcard', '-name', name, '-type', 'f').decode().splitlines()
            assert len(candidates) == 1, candidates
            actual = phone.sha(candidates[0])
            assert actual == expected, (actual, expected)
            requests = [request for request in served if request['phase']=='receiver']
            assert requests and requests[0]['start'] > 0, requests
            assert all(request['if_range']==etag for request in requests), requests
            missing = sum(request['bytes'] for request in requests)
            assert 0 < missing < len(data), missing
            result = {'file_bytes': len(data), 'bytes_received_from_sender': len(data)-missing,
                      'receiver_http_bytes': missing, 'first_missing_byte': requests[0]['start'],
                      'sha256': actual, 'requests': requests}
            (evidence/'handoff-result.json').write_text(json.dumps(result, indent=2))
            print(json.dumps(result, indent=2), flush=True)
        finally:
            server.shutdown()

if __name__ == '__main__':
    run()
