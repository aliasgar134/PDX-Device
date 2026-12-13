#!/usr/bin/env python3
"""AliRemote control server for the Jio JMSC200A (runs in Termux).

Phone app (AliRemote) -> HTTP (LAN, port 8765) -> this server ->
local `adb` client -> own adbd (shell uid) -> input/screencap/pm/am.

Allowlisted endpoints only (no arbitrary shell):
  GET /ping, /health, /nowplaying, /screenshot, /apps
  GET /keyevent?code=N, /media?code=N, /launch?package=X,
      /tap?x=&y=, /swipe?x1=&y1=&x2=&y2=&dur=, /text?q=
  GET /search?q= (SmartTube search results), /open?name=, /key?name=
  GET /power?action=wake|sleep, /clean, /cast?url=, /castfile?path=
  POST /appaction  (form: action=launch|forcestop|uninstall&package=X)
  POST /upload?name=&dir=Download|Movies|Pictures|Music|pdx (&install=1)
First adb connect shows Android's "Allow USB debugging?" on the TV —
tap Allow once; every later call is authorized.
"""
import json
import os
import re
import subprocess
import time
import urllib.parse
from concurrent.futures import ThreadPoolExecutor
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

HOST = "0.0.0.0"
PORT = 8765
ADB = "adb"
ALLOWED_DIRS = {"Download", "Movies", "Pictures", "Music", "pdx"}
PKG_RE = re.compile(r"^[a-z][a-z0-9_.]*$")
KEYCODES = set(range(0, 301))


def run_adb(args, timeout=25, binary=False):
    """Run adb (connecting to own adbd first). Returns (rc, out_bytes/str)."""
    try:
        subprocess.run([ADB, "connect", "127.0.0.1:5555"],
                       capture_output=True, timeout=10)
        if args and args[0] in ("shell", "exec-out", "install", "uninstall", "pull", "push"):
            args = ["-s", "127.0.0.1:5555"] + args
        p = subprocess.run([ADB] + args, capture_output=True, timeout=timeout)
        if binary:
            return p.returncode, p.stdout
        return p.returncode, (p.stdout or b"").decode("utf-8", "replace")
    except Exception as exc:
        return -1, str(exc)


def adb_shell(cmd, timeout=25):
    return run_adb(["shell"] + cmd, timeout=timeout)


def adb_authorized():
    rc, out = run_adb(["devices"], timeout=10)
    return "127.0.0.1:5555\tdevice" in out or "device\n" in out


def resolve_component(pkg):
    for cat in ("LEANBACK_LAUNCHER", "LAUNCHER"):
        rc, out = adb_shell(["cmd", "package", "resolve-activity", "--brief",
                             "-a", "android.intent.action.MAIN", "-c",
                             "android.intent.category." + cat, pkg])
        lines = [ln.strip() for ln in out.splitlines() if "/" in ln and " " not in ln.strip()]
        if lines:
            return lines[-1]
    return None


APP_ALIASES = {
    "youtube": "org.smarttube.stable",
    "smarttube": "org.smarttube.stable",
    "smart tube": "org.smarttube.stable",
    "termux": "com.termux",
    "terminal": "com.termux",
    "browser": "com.duckduckgo.mobile.android",
    "duckduckgo": "com.duckduckgo.mobile.android",
    "games": "com.swordfish.lemuroid",
    "lemuroid": "com.swordfish.lemuroid",
    "launcher": "com.ali.launcher",
    "home": "com.ali.launcher",
    "play store": "com.android.vending",
    "settings": "com.android.settings",
}

# Friendly TV keys -> Android keycodes.
TV_KEYS = {
    "home": 3, "back": 4, "up": 19, "down": 20, "left": 21, "right": 22,
    "ok": 23, "center": 23, "enter": 66, "menu": 82, "search": 84,
    "play": 126, "pause": 127, "playpause": 85, "next": 87, "previous": 88,
    "volumeup": 24, "volumedown": 25, "mute": 164, "power": 26,
    "wake": 224, "sleep": 223,
}

KNOWN_LABELS = {
    "org.smarttube.stable": "SmartTube",
    "com.duckduckgo.mobile.android": "DuckDuckGo",
    "com.termux": "Termux",
    "com.swordfish.lemuroid": "Lemuroid",
    "com.spocky.projengmenu": "Projectivy Launcher",
    "com.ali.launcher": "Ali Launcher",
    "com.android.vending": "Google Play Store (microG)",
    "com.google.android.gms": "microG Services",
    "com.user.androidsettings": "Android Settings",
    "com.android.settings": "Android Settings",
    "com.android.deskclock": "Clock",
    "com.android.gallery3d": "Gallery",
}


def app_label(pkg):
    if pkg in KNOWN_LABELS:
        return KNOWN_LABELS[pkg]
    rc, out = adb_shell(["dumpsys", "package", pkg], timeout=15)
    m = re.search(r"application-label='([^']*)'", out) or re.search(r"nonLocalizedLabel=([^\n]+)", out)
    if m:
        return m.group(1).strip()
    parts = [p for p in pkg.split(".") if p not in ("stable", "android", "com", "org", "stub")]
    return (parts[-1].capitalize() if parts else pkg)


def app_version(pkg):
    rc, out = adb_shell(["dumpsys", "package", pkg], timeout=15)
    m = re.search(r"versionName=([^\s]+)", out)
    return m.group(1) if m else ""


def app_info(pkg):
    """Label and version from a single dumpsys call."""
    rc, out = adb_shell(["dumpsys", "package", pkg], timeout=15)
    ver = re.search(r"versionName=([^\s]+)", out)
    lab = re.search(r"application-label='([^']*)'", out) or re.search(r"nonLocalizedLabel=([^\n]+)", out)
    label = KNOWN_LABELS.get(pkg) or (lab.group(1).strip() if lab else "")
    if not label or label == "null":
        parts = [p for p in pkg.split(".") if p not in ("stable", "android", "com", "org", "stub")]
        label = parts[-1].capitalize() if parts else pkg
    return {"package": pkg, "label": label, "version": ver.group(1) if ver else ""}


class Handler(BaseHTTPRequestHandler):
    def log_message(self, fmt, *args):  # quiet
        pass

    def _send(self, code, body, ctype="application/json"):
        if isinstance(body, str):
            body = body.encode()
        self.send_response(code)
        self.send_header("Content-Type", ctype)
        self.send_header("Content-Length", str(len(body)))
        self.send_header("Cache-Control", "no-store")
        self.end_headers()
        self.wfile.write(body)

    def _json(self, code, obj):
        self._send(code, json.dumps(obj))

    def _q(self, name, default=""):
        q = urllib.parse.urlparse(self.path)
        return urllib.parse.parse_qs(q.query).get(name, [default])[0]

    def do_GET(self):
        path = urllib.parse.urlparse(self.path).path
        try:
            if path == "/ping":
                return self._json(200, {"ok": True, "device": "JMSC200A", "adb": adb_authorized()})
            if path == "/health":
                return self._health()
            if path == "/nowplaying":
                return self._nowplaying()
            if path == "/screenshot":
                # exec-out screencap returns empty on this STB's adbd, and adb
                # pull contends with other adb clients (verified 2026-12-13).
                # Screencap via shell to shared storage, then read the file
                # directly (server and screencap run on the same box).
                cap = "/sdcard/pdx/.cap.png"
                rc, out = adb_shell(["screencap", "-p", cap], timeout=15)
                data = b""
                if rc == 0:
                    try:
                        with open(cap, "rb") as fh:
                            data = fh.read()
                    except OSError:
                        data = b""
                if not data:
                    return self._json(503, {"error": "screenshot failed", "detail": str(out[:200])})
                return self._send(200, data, "image/png")
            if path == "/apps":
                return self._apps()
            if path == "/keyevent":
                code = int(self._q("code", "0"))
                if code not in KEYCODES:
                    return self._json(400, {"error": "bad keycode"})
                rc, out = adb_shell(["input", "keyevent", str(code)])
                return self._json(200, {"ok": rc == 0, "out": out.strip()[:200]})
            if path == "/media":
                code = int(self._q("code", "85"))
                if code not in (85, 126, 127, 88, 89, 90, 91, 79):
                    return self._json(400, {"error": "bad media code"})
                rc, out = adb_shell(["input", "keyevent", str(code)])
                return self._json(200, {"ok": rc == 0})
            if path == "/launch":
                pkg = self._q("package")
                if not PKG_RE.match(pkg):
                    return self._json(400, {"error": "bad package"})
                return self._launch(pkg)
            if path == "/tap":
                x, y = int(self._q("x", "0")), int(self._q("y", "0"))
                rc, out = adb_shell(["input", "tap", str(x), str(y)])
                return self._json(200, {"ok": rc == 0})
            if path == "/swipe":
                x1, y1, x2, y2 = (int(self._q(k, "0")) for k in ("x1", "y1", "x2", "y2"))
                dur = min(2000, max(50, int(self._q("dur", "300"))))
                rc, out = adb_shell(["input", "swipe", str(x1), str(y1), str(x2), str(y2), str(dur)])
                return self._json(200, {"ok": rc == 0})
            if path == "/text":
                text = self._q("q", "")[:200]
                # `input text` types spaces as %s. The old filter dropped
                # spaces entirely ("hello world" -> "helloworld"), which made
                # every Jarvis typed command look broken (verified 2026-12-13).
                enc = "".join("%s" if c == " " else c
                              for c in text if c.isalnum() or c in "@._- ")
                if not enc.replace("%s", "").strip():
                    return self._json(400, {"error": "empty text"})
                rc, out = adb_shell(["input", "text", enc])
                return self._json(200, {"ok": rc == 0, "sent": text})
            if path == "/search":
                q = self._q("q", "").strip()
                if not q:
                    return self._json(400, {"error": "empty query"})
                url = ("https://www.youtube.com/results?search_query="
                       + urllib.parse.quote(q))
                rc, out = adb_shell(["am", "start", "-a",
                                     "android.intent.action.VIEW", "-d", url,
                                     "-p", "org.smarttube.stable", "-f", "0x10000000"])
                ok = rc == 0 and "Error" not in out
                return self._json(200 if ok else 502,
                                  {"ok": ok, "query": q,
                                   "out": out.strip()[:200]})
            if path == "/open":
                name = self._q("name", "").strip().lower()
                pkg = APP_ALIASES.get(name)
                if not pkg and PKG_RE.match(name):
                    pkg = name
                if not pkg and name == "settings":
                    pkg = "com.android.settings"
                if not pkg:
                    return self._json(400, {"error": "unknown app: " + name,
                                            "apps": sorted(APP_ALIASES)})
                if pkg == "com.android.settings" and not resolve_component(pkg):
                    pkg = "com.user.androidsettings"
                return self._launch(pkg)
            if path == "/key":
                name = re.sub(r"[\s_\-]+", "", self._q("name", "").lower())
                code = TV_KEYS.get(name)
                if code is None:
                    return self._json(400, {"error": "unknown key: " + name,
                                            "keys": sorted(TV_KEYS)})
                rc, out = adb_shell(["input", "keyevent", str(code)])
                return self._json(200, {"ok": rc == 0, "key": name,
                                        "code": code})
            if path == "/power":
                act = self._q("action", "wake")
                code = "26" if act == "wake" else "223"
                rc, out = adb_shell(["input", "keyevent", code])
                return self._json(200, {"ok": rc == 0, "action": act})
            if path == "/clean":
                rc, out = adb_shell(["pm", "trim-caches", "2G"], timeout=60)
                return self._json(200, {"ok": rc == 0, "out": out.strip()[:300]})
            if path == "/cast":
                url = self._q("url", "")
                if not (url.startswith("http://") or url.startswith("https://")):
                    return self._json(400, {"error": "bad url"})
                return self._cast(url)
            if path == "/castfile":
                p = self._q("path", "")
                if not p.startswith("/sdcard/") or ".." in p:
                    return self._json(400, {"error": "bad path"})
                mime = "video/mp4" if p.lower().endswith((".mp4", ".mkv", ".webm")) else "image/*"
                if not p.lower().endswith((".jpg", ".jpeg", ".png")):
                    mime = "video/*"
                rc, out = adb_shell(["am", "start", "-a", "android.intent.action.VIEW",
                                     "-d", p, "-t", mime, "-f", "0x10000000"])
                return self._json(200, {"ok": rc == 0, "out": out.strip()[:200]})
            return self._json(404, {"error": "not found: " + path})
        except Exception as exc:
            return self._json(500, {"error": str(exc)[:300]})

    def do_POST(self):
        path = urllib.parse.urlparse(self.path).path
        try:
            if path == "/appaction":
                n = int(self.headers.get("Content-Length") or 0)
                form = urllib.parse.parse_qs(self.rfile.read(n).decode("utf-8", "replace"))
                action = form.get("action", [""])[0]
                pkg = form.get("package", [""])[0]
                if not PKG_RE.match(pkg):
                    return self._json(400, {"error": "bad package"})
                if action == "launch":
                    return self._launch(pkg)
                if action == "forcestop":
                    rc, out = adb_shell(["am", "force-stop", pkg])
                elif action == "uninstall":
                    rc, out = adb_shell(["pm", "uninstall", pkg], timeout=60)
                else:
                    return self._json(400, {"error": "bad action"})
                return self._json(200, {"ok": rc == 0, "out": out.strip()[:200]})
            if path == "/upload":
                return self._upload()
            return self._json(404, {"error": "not found: " + path})
        except Exception as exc:
            return self._json(500, {"error": str(exc)[:300]})

    # ------------------------------------------------------------- helpers
    def _launch(self, pkg):
        comp = resolve_component(pkg)
        if not comp:
            return self._json(404, {"error": "no launchable activity for " + pkg})
        rc, out = adb_shell(["am", "start", "-a", "android.intent.action.MAIN",
                             "-c", "android.intent.category.LEANBACK_LAUNCHER", "-n", comp])
        if "Error" in out or rc != 0:
            rc, out = adb_shell(["am", "start", "-a", "android.intent.action.MAIN",
                                 "-c", "android.intent.category.LAUNCHER", "-n", comp])
        return self._json(200, {"ok": rc == 0, "component": comp, "out": out.strip()[:200]})

    def _cast(self, url):
        # Prefer SmartTube for YouTube, else a generic VIEW (browser/player).
        if "youtube.com" in url or "youtu.be" in url:
            rc, out = adb_shell(["am", "start", "-a", "android.intent.action.VIEW",
                                 "-d", url, "-p", "org.smarttube.stable", "-f", "0x10000000"])
            if rc == 0 and "Error" not in out:
                return self._json(200, {"ok": True, "via": "SmartTube"})
        rc, out = adb_shell(["am", "start", "-a", "android.intent.action.VIEW",
                             "-d", url, "-f", "0x10000000"])
        return self._json(200, {"ok": rc == 0, "via": "default", "out": out.strip()[:200]})

    def _upload(self):
        name = os.path.basename(self._q("name", "file.bin"))[:120] or "file.bin"
        folder = self._q("dir", "Download")
        if folder not in ALLOWED_DIRS:
            return self._json(400, {"error": "bad dir"})
        dest_dir = "/sdcard/" + folder
        os.makedirs(dest_dir, exist_ok=True)
        n = int(self.headers.get("Content-Length") or 0)
        if n <= 0 or n > 600 * 1024 * 1024:
            return self._json(400, {"error": "bad size"})
        dest = os.path.join(dest_dir, name)
        with open(dest, "wb") as fh:
            remaining = n
            while remaining > 0:
                chunk = self.rfile.read(min(1024 * 256, remaining))
                if not chunk:
                    break
                fh.write(chunk)
                remaining -= len(chunk)
        if remaining:
            os.remove(dest)
            return self._json(400, {"error": "upload interrupted"})
        result = {"ok": True, "path": dest, "bytes": n}
        if self._q("install") == "1" and name.lower().endswith(".apk"):
            rc, out = run_adb(["install", "-r", dest], timeout=300)
            result["install_rc"] = rc
            result["install_out"] = out.strip()[:300]
            result["installed"] = "Success" in out
        return self._json(200, result)

    def _apps(self):
        rc, out = adb_shell(["pm", "list", "packages", "-3"])
        pkgs = [ln.replace("package:", "").strip() for ln in out.splitlines() if ln.strip()]
        wanted = [p for p in pkgs[:60] if PKG_RE.match(p)]
        with ThreadPoolExecutor(max_workers=4) as pool:
            apps = list(pool.map(app_info, wanted))
        return self._json(200, {"apps": apps})

    def _health(self):
        data = {"ok": True}
        try:
            with open("/proc/meminfo") as fh:
                for line in fh:
                    if line.startswith("MemTotal:"):
                        data["memTotalKb"] = int(line.split()[1])
                    elif line.startswith("MemAvailable:"):
                        data["memAvailKb"] = int(line.split()[1])
        except OSError:
            pass
        try:
            st = os.statvfs("/sdcard")
            data["storageTotalBytes"] = st.f_blocks * st.f_frsize
            data["storageFreeBytes"] = st.f_bavail * st.f_frsize
        except OSError:
            pass
        try:
            with open("/proc/uptime") as fh:
                data["uptimeSec"] = int(float(fh.read().split()[0]))
        except Exception:
            pass
        rc, out = adb_shell(["dumpsys", "thermalservice"], timeout=10)
        m = re.search(r"mTemperature=([0-9.]+)", out)
        if m:
            data["tempC"] = float(m.group(1))
        data["adbAuthorized"] = adb_authorized()
        return self._json(200, data)

    def _nowplaying(self):
        rc, out = adb_shell(["dumpsys", "activity", "activities"], timeout=15)
        pkg = ""
        m = re.search(r"[\w.]+\.[\w.]+/[ \w.]+ t\d+", out)
        m2 = re.search(r"topResumedActivity[^\n]*?([\w.]+)/", out) or re.search(r"ResumedActivity[^\n]*?([\w.]+)/", out)
        if m2:
            pkg = m2.group(1)
        return self._json(200, {"package": pkg, "label": app_label(pkg) if pkg else ""})


if __name__ == "__main__":
    print("AliRemote control server on %s:%d" % (HOST, PORT), flush=True)
    ThreadingHTTPServer((HOST, PORT), Handler).serve_forever()
