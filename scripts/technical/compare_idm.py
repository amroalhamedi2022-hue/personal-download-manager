#!/usr/bin/env python3
"""Actual installed-app comparison, identical aggregate server cap, SHA256 required."""
import argparse, hashlib, http.server, json, pathlib, random, re, statistics, subprocess, threading, time, xml.etree.ElementTree as ET

p=argparse.ArgumentParser()
p.add_argument("--platform",choices=["android","windows"],required=True)
p.add_argument("--package",default="app.personaldownloadmanager.debug")
p.add_argument("--idm")
p.add_argument("--out",type=pathlib.Path,required=True)
a=p.parse_args()
a.out.mkdir(parents=True,exist_ok=True)
SIZE=64*1024*1024
RATE=2*1024*1024
PAYLOAD=random.Random(0x48594745).randbytes(SIZE)
SHA=hashlib.sha256(PAYLOAD).hexdigest()
ETAG='"'+SHA+'"'
class Route:
    def __init__(self):
        self.lock=threading.Lock()
        self.next=0.0
        self.events=[]
        self.sent=0
        self.first=None
        self.last=None
routes={}
class Handler(http.server.BaseHTTPRequestHandler):
    protocol_version="HTTP/1.1"
    def do_HEAD(self): self.serve(False)
    def do_GET(self): self.serve(True)
    def serve(self,body):
        name=self.path.split("?",1)[0].lstrip("/")
        state=routes.get(name)
        if state is None:
            self.send_error(404); return
        start,end=0,SIZE-1
        raw=self.headers.get("Range")
        if raw and self.headers.get("If-Range",ETAG)==ETAG:
            m=re.fullmatch(r"bytes=(\d+)-(\d*)",raw)
            if not m:
                self.send_error(400); return
            start=int(m[1]); end=min(end,int(m[2])) if m[2] else end
            if start>end:
                self.send_response(416); self.send_header("Content-Range",f"bytes */{SIZE}"); self.send_header("Content-Length","0"); self.end_headers(); return
        else: raw=None
        self.send_response(206 if raw else 200)
        self.send_header("Content-Type","application/octet-stream")
        self.send_header("Content-Disposition",f'attachment; filename="{name}"')
        self.send_header("Content-Length",str(end-start+1))
        self.send_header("Accept-Ranges","bytes")
        self.send_header("Cache-Control","no-store")
        self.send_header("ETag",ETAG)
        self.send_header("Connection","close")
        if raw: self.send_header("Content-Range",f"bytes {start}-{end}/{SIZE}")
        self.end_headers()
        if not body: return
        sent=0
        try:
            for offset in range(start,end+1,65536):
                data=PAYLOAD[offset:min(offset+65536,end+1)]
                # All connection bodies for a file share ONE pace clock.
                with state.lock:
                    now=time.monotonic()
                    state.next=max(now,state.next)+len(data)/RATE
                    time.sleep(max(0,state.next-time.monotonic()))
                    self.wfile.write(data)
                    now=time.monotonic()
                    if state.first is None: state.first=now
                    state.last=now
                    sent+=len(data); state.sent+=len(data)
        except (ConnectionError,OSError): pass
        finally:
            with state.lock: state.events.append({"start":start,"end":end,"bytes":sent})
class Server(http.server.ThreadingHTTPServer):
    daemon_threads=True
    request_queue_size=64
def cmd(*argv,timeout=30):
    return subprocess.check_output(argv,timeout=timeout,stderr=subprocess.STDOUT).decode(errors="replace").strip()
def adb(*argv,timeout=30): return cmd("adb",*argv,timeout=timeout)
def ui():
    adb("shell","uiautomator","dump","/sdcard/benchmark.xml",timeout=18)
    return ET.fromstring(adb("shell","cat","/sdcard/benchmark.xml"))
def node(root,label):
    return next((n for n in root.iter("node") if n.get("package")==a.package and label in (n.get("text"),n.get("content-desc")) and n.get("enabled")!="false"),None)
def tap(n):
    x1,y1,x2,y2=map(int,re.findall(r"\d+",n.get("bounds")))
    adb("shell","input","tap",str((x1+x2)//2),str((y1+y2)//2))
def wait(label,timeout=60):
    end=time.monotonic()+timeout
    while time.monotonic()<end:
        try:
            n=node(ui(),label)
            if n is not None: return n
        except (subprocess.SubprocessError,ET.ParseError): pass
        time.sleep(.5)
    raise RuntimeError("Missing UI: "+label)
def prepare_android():
    adb("shell","wm","size","1000x1600")
    adb("shell","wm","density","200")
    adb("shell","am","start","-W","-n",a.package+"/com.abdownloadmanager.android.ui.MainActivity")
    for i in range(15):
        root=ui()
        if node(root,"Menu") is not None: return
        for label in ("Let's Go","Next","Skip","Close"):
            n=node(root,label)
            if n is not None:
                tap(n); time.sleep(1); break
        else: time.sleep(2)
    raise RuntimeError("Onboarding did not reach home")
def memory():
    try:
        if a.platform=="android":
            raw=adb("shell","dumpsys","meminfo",a.package,timeout=12)
            result={}
            for name,pattern in [("pss_kib",r"TOTAL PSS:\s*(\d+)"),("rss_kib",r"TOTAL RSS:\s*(\d+)")]:
                m=re.search(pattern,raw)
                if m: result[name]=int(m[1])
            return result,raw
        raw=cmd("powershell","-NoProfile","-Command","$p=Get-Process IDMan -ErrorAction Stop; [pscustomobject]@{working_set_kib=[long](($p|Measure-Object WorkingSet64 -Sum).Sum/1024); private_kib=[long](($p|Measure-Object PrivateMemorySize64 -Sum).Sum/1024); cpu_seconds=($p|Measure-Object CPU -Sum).Sum}|ConvertTo-Json -Compress",timeout=12)
        return json.loads(raw),raw
    except (subprocess.SubprocessError,ValueError) as e: return {},str(e)
def published(name):
    if a.platform=="android":
        paths=adb("shell","find","/sdcard/Download","-name",name,"-type","f").splitlines()
        for path in paths:
            if path.startswith("/sdcard/Download/") and path.endswith("/"+name):
                if adb("shell","stat","-c","%s",path)==str(SIZE):
                    return path
    else:
        path=a.out.resolve()/name
        if path.exists() and path.stat().st_size==SIZE: return str(path)
def digest(path):
    if a.platform=="android": return adb("shell","sha256sum",path,timeout=60).split()[0]
    with open(path,"rb") as f: return hashlib.file_digest(f,"sha256").hexdigest()
def test(round_no):
    name=f"benchmark-{round_no}.bin"
    state=routes[name]=Route()
    host="10.0.2.2" if a.platform=="android" else "127.0.0.1"
    url=f"http://{host}:8765/{name}"
    if a.platform=="android":
        adb("shell","am","start","-W","-n",a.package+"/com.abdownloadmanager.android.pages.add.AddDownloadActivity","-a","android.intent.action.VIEW","-d",url)
        button=wait("Download")
    samples=[]; stop=threading.Event()
    def sample():
        while not stop.is_set():
            now=time.monotonic()
            m,raw=memory()
            samples.append({"monotonic":now,**m})
            with (a.out/f"memory-{round_no}.txt").open("a",encoding="utf8") as f: f.write(f"\n--- {now} ---\n{raw}\n")
            stop.wait(1)
    worker=threading.Thread(target=sample,daemon=True)
    worker.start()
    try:
        started=time.monotonic()
        if a.platform=="android": tap(button)
        else: subprocess.Popen([a.idm,"/d",url,"/p",str(a.out.resolve()),"/f",name,"/n"])
        deadline=started+180
        path=None; actual=None
        while time.monotonic()<deadline:
            # Avoid repeated full reads of preallocated in-progress output.
            if state.sent>=SIZE:
                candidate=published(name)
                if candidate:
                    observed=time.monotonic()
                    try: actual=digest(candidate)
                    except (OSError,subprocess.SubprocessError): actual=None
                    if actual==SHA: path=candidate; break
            time.sleep(.4)
        if path is None: raise RuntimeError(f"Round {round_no}: no matching complete file; sent={state.sent}, hash={actual}")
        elapsed=observed-started
        fields={k:{"median":statistics.median([m[k] for m in samples if k in m]),"peak":max(m[k] for m in samples if k in m)} for k in ("pss_kib","rss_kib","working_set_kib","private_kib") if any(k in m for m in samples)}
        result={"round":round_no,"bytes":SIZE,"sha256":actual,"seconds":elapsed,"mib_per_second":SIZE/1048576/elapsed,"server_bytes":state.sent,"server_body_seconds":state.last-state.first if state.last and state.first else None,"memory":fields,"samples":samples,"ranges":state.events}
        if not fields: raise RuntimeError("No valid app memory measurements")
        print(json.dumps(result),flush=True)
        return result
    finally:
        stop.set(); worker.join(20)
        (a.out/f"server-{round_no}.json").write_text(json.dumps({"bytes":state.sent,"requests":state.events},indent=2))
server=Server(("127.0.0.1",8765),Handler)
threading.Thread(target=server.serve_forever,daemon=True).start()
results=[]
try:
    if a.platform=="android":
        prepare_android()
        (a.out/"environment.txt").write_text(adb("shell","getprop"))
    else:
        if not a.idm: raise ValueError("IDMan.exe path required")
        subprocess.Popen([a.idm]); time.sleep(5)
        (a.out/"environment.txt").write_text(cmd("powershell","-NoProfile","-Command","Get-CimInstance Win32_OperatingSystem | Select Caption,Version,TotalVisibleMemorySize | Format-List; Get-CimInstance Win32_Processor | Select Name,NumberOfLogicalProcessors | Format-List"))
    for i in range(1,4):
        results.append(test(i))
        (a.out/"results.json").write_text(json.dumps({"platform":a.platform,"cap_bytes_per_second":RATE,"fixture_sha256":SHA,"rounds":results},indent=2))
        if a.platform=="android":
            adb("shell","am","start","-W","-n",a.package+"/com.abdownloadmanager.android.ui.MainActivity")
        time.sleep(2)
    print("VERIFIED MEDIAN:",a.platform,statistics.median(r["seconds"] for r in results),"seconds",flush=True)
finally:
    server.shutdown()
