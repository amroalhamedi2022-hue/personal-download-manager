#!/usr/bin/env python3
"""Serve an immutable local fixture with byte ranges and strong SHA-256 ETag."""
import argparse
import hashlib
import json
import re
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path


def serve(path, host, port):
    path = Path(path).resolve()
    stat = path.stat()
    size = stat.st_size
    with path.open('rb') as source:
        digest = hashlib.file_digest(source, 'sha256').hexdigest()
    etag = '"sha256-' + digest + '"'

    class Handler(BaseHTTPRequestHandler):
        protocol_version = 'HTTP/1.1'

        def do_HEAD(self):
            self.transfer(False)

        def do_GET(self):
            self.transfer(True)

        def transfer(self, body):
            if self.path.split('?', 1)[0] != '/fixture.bin':
                self.send_error(404)
                return
            current = path.stat()
            if (current.st_size, current.st_mtime_ns) != (size, stat.st_mtime_ns):
                self.send_error(409, 'Fixture changed; restart server')
                return
            start, end, status = 0, size - 1, 200
            requested = self.headers.get('Range')
            validator = self.headers.get('If-Range')
            if requested and (validator is None or validator == etag):
                match = re.fullmatch(r'bytes=(\d*)-(\d*)', requested)
                if not match:
                    self.send_error(400, 'Single byte range required')
                    return
                first, last = match.groups()
                if first:
                    start = int(first)
                    end = min(int(last), size - 1) if last else size - 1
                elif last and int(last) > 0:
                    start = max(0, size - int(last))
                else:
                    start = size
                if start >= size or end < start:
                    self.send_response(416)
                    self.send_header('Content-Range', f'bytes */{size}')
                    self.send_header('Content-Length', '0')
                    self.end_headers()
                    return
                status = 206
            length = end - start + 1
            self.send_response(status)
            self.send_header('Content-Type', 'application/octet-stream')
            self.send_header('Content-Length', str(length))
            self.send_header('Accept-Ranges', 'bytes')
            self.send_header('Cache-Control', 'no-store')
            self.send_header('ETag', etag)
            if status == 206:
                self.send_header('Content-Range', f'bytes {start}-{end}/{size}')
            self.end_headers()
            if not body:
                return
            sent = 0
            begun = time.monotonic()
            try:
                with path.open('rb') as source:
                    source.seek(start)
                    while sent < length:
                        block = source.read(min(256 * 1024, length - sent))
                        if not block:
                            self.close_connection = True
                            break
                        self.wfile.write(block)
                        sent += len(block)
            except (BrokenPipeError, ConnectionResetError):
                self.close_connection = True
            finally:
                print(json.dumps({'status': status, 'start': start, 'end': end,
                                  'bytes_written': sent, 'seconds': time.monotonic() - begun}), flush=True)

    httpd = ThreadingHTTPServer((host, port), Handler)
    print(json.dumps({'port': httpd.server_port, 'size': size, 'sha256': digest, 'etag': etag}), flush=True)
    try:
        httpd.serve_forever()
    finally:
        httpd.server_close()


if __name__ == '__main__':
    parser = argparse.ArgumentParser()
    parser.add_argument('fixture')
    parser.add_argument('--host', default='127.0.0.1')
    parser.add_argument('--port', type=int, default=8765)
    args = parser.parse_args()
    serve(args.fixture, args.host, args.port)
