#!/usr/bin/env python3
"""PDX Jio-box agent (Termux, Python stdlib only) — PROTOCOL B.

Canonical path (owner decision 2026-12-13; PerJarvis Session-2 verified
live): the JARVIS dashboard API, not the dormant PDX-Device Edge
Functions (protocol A).

  Enroll:  POST {backend_url}/api/devices/enroll
           {code, deviceKey(UUID), deviceName, osVersion, agentVersion}
           -> {deviceId, accessToken, tokenType:"Bearer"} (token once only)
  Heartbeat: POST {backend_url}/api/devices/heartbeat
           Authorization: Bearer <accessToken>, exact body (see
           collect_payload). Rate limit 1/45s server-side; this agent
           loops at >=60s and backs off on 429.

Config /sdcard/pdx_device.json (created by `enroll`, mode 600, NEVER
commit or share):
  {"backend_url": "https://perjarvis.vercel.app",
   "device_id": "<uuid returned by enroll>",
   "device_key": "<uuid generated once and persisted>",
   "device_token": "<accessToken from enroll>"}

Usage in Termux on the JMSC200A:
  python3 heartbeat.py enroll --code <16-hex dashboard code>
  python3 heartbeat.py                 (single heartbeat)
  python3 heartbeat.py --loop 60       (loop; minimum enforced 60s)
Without a config file it runs in DRY-RUN: prints the B payload only.

Battery is null (no Termux:API on the box). LAN :8000 file serving is
separate (protocol B has no file transfer) and stays in its own
Termux session.
"""
import json
import os
import subprocess
import sys
import time
import urllib.error
import urllib.request
import uuid

CONFIG_PATH = "/sdcard/pdx_device.json"
AGENT_VERSION = "jio-b-0.1"
DEFAULT_BACKEND = "https://perjarvis.vercel.app"
MIN_LOOP_SECS = 60


def getprop(name, fallback=""):
    try:
        out = subprocess.run(["getprop", name], capture_output=True, text=True, timeout=5)
        v = (out.stdout or "").strip()
        return v or fallback
    except Exception:
        return fallback


def os_version():
    rel = getprop("ro.build.version.release", "11")
    sdk = getprop("ro.build.version.sdk", "30")
    return ("Android %s (API %s)" % (rel, sdk))[:80]


def network_state():
    for iface, state in (("wlan0", "wifi"), ("eth0", "ethernet")):
        try:
            with open("/sys/class/net/%s/operstate" % iface) as fh:
                if fh.read().strip() == "up":
                    return state
        except OSError:
            continue
    return "unknown"


def collect_payload():
    storage_free = storage_total = None
    try:
        if hasattr(os, "statvfs"):
            st = os.statvfs("/sdcard")
            storage_free = st.f_bavail * st.f_frsize
            storage_total = st.f_blocks * st.f_frsize
    except OSError:
        pass
    mem_total = mem_avail = None
    try:
        with open("/proc/meminfo") as fh:
            for line in fh:
                if line.startswith("MemTotal:"):
                    mem_total = int(line.split()[1]) * 1024
                elif line.startswith("MemAvailable:"):
                    mem_avail = int(line.split()[1]) * 1024
    except (OSError, ValueError, IndexError):
        pass
    if mem_avail is not None and mem_total is not None and mem_avail > mem_total:
        mem_avail = mem_total
    if storage_free is not None and storage_total is not None and storage_free > storage_total:
        storage_free = storage_total
    return {
        "batteryPercent": None,
        "storageFreeBytes": storage_free,
        "storageTotalBytes": storage_total,
        "memoryAvailableBytes": mem_avail,
        "memoryTotalBytes": mem_total,
        "cpuArch": (getprop("ro.product.cpu.abi", "unknown") or "unknown")[:40],
        "networkState": network_state(),
        "osVersion": os_version(),
        "agentVersion": AGENT_VERSION,
    }


def load_config():
    if not os.path.exists(CONFIG_PATH):
        return None
    with open(CONFIG_PATH) as fh:
        return json.load(fh)


def save_config(cfg):
    with open(CONFIG_PATH, "w") as fh:
        json.dump(cfg, fh, indent=2)
    try:
        os.chmod(CONFIG_PATH, 0o600)
    except OSError:
        pass


def http_post_json(url, body, headers=None, timeout=20):
    req = urllib.request.Request(
        url, data=json.dumps(body).encode(), method="POST",
        headers={"Content-Type": "application/json", **(headers or {})},
    )
    try:
        with urllib.request.urlopen(req, timeout=timeout) as resp:
            return resp.status, resp.read().decode("utf-8", "replace")
    except urllib.error.HTTPError as exc:
        return exc.code, exc.read().decode("utf-8", "replace")
    except Exception as exc:
        return -1, str(exc)


def ensure_device_key(cfg):
    key = (cfg or {}).get("device_key") or ""
    if key:
        return key
    return str(uuid.uuid4())


def cmd_enroll(code, backend_url):
    cfg = load_config() or {"backend_url": backend_url or DEFAULT_BACKEND}
    cfg.setdefault("backend_url", backend_url or DEFAULT_BACKEND)
    if backend_url:
        cfg["backend_url"] = backend_url
    cfg["device_key"] = ensure_device_key(cfg)
    body = {
        "code": code.strip().upper(),
        "deviceKey": cfg["device_key"],
        "deviceName": "jio-jmsc200a",
        "osVersion": os_version(),
        "agentVersion": AGENT_VERSION,
    }
    url = cfg["backend_url"].rstrip("/") + "/api/devices/enroll"
    status, text = http_post_json(url, body)
    print("enroll POST %s -> HTTP %s" % (url, status))
    if status < 0 or status >= 300:
        print("FAILED enroll: %s" % text[:300])
        print("(403 = code invalid/expired/used — generate a fresh 10-min code in the dashboard.)")
        return 1
    try:
        data = json.loads(text)
    except Exception as exc:
        print("FAILED enroll: unparsable response (%s): %s" % (exc, text[:200]))
        return 1
    token = data.get("accessToken")
    if not token or not data.get("deviceId"):
        print("FAILED enroll: missing deviceId/accessToken in response: %s" % text[:200])
        return 1
    cfg["device_id"] = data["deviceId"]
    cfg["device_token"] = token
    save_config(cfg)
    print("enrolled OK. deviceId=%s (token saved to %s mode 600 — keep private)" % (data["deviceId"], CONFIG_PATH))
    return 0


def send_heartbeat(cfg, payload):
    url = cfg["backend_url"].rstrip("/") + "/api/devices/heartbeat"
    return http_post_json(url, payload, headers={"Authorization": "Bearer " + cfg["device_token"]})


def main(argv):
    if len(argv) > 1 and argv[1] == "enroll":
        code = ""
        backend = ""
        i = 2
        while i < len(argv):
            if argv[i] == "--code" and i + 1 < len(argv):
                code = argv[i + 1]
                i += 2
            elif argv[i] == "--backend-url" and i + 1 < len(argv):
                backend = argv[i + 1]
                i += 2
            else:
                i += 1
        if not code:
            print("usage: heartbeat.py enroll --code <16-hex dashboard code> [--backend-url URL]")
            return 2
        return cmd_enroll(code, backend)

    loop_secs = 0
    if len(argv) > 2 and argv[1] == "--loop":
        loop_secs = max(MIN_LOOP_SECS, int(argv[2]))
    cfg = load_config()
    while True:
        payload = collect_payload()
        if cfg is None or not cfg.get("device_token") or not cfg.get("backend_url"):
            print("[dry-run] no enrolled /sdcard/pdx_device.json — B payload would be:")
            print(json.dumps(payload, indent=2))
            return 0
        status, body = send_heartbeat(cfg, payload)
        print(f"[{time.strftime('%H:%M:%S')}] heartbeat HTTP {status}: {body[:200]}", flush=True)
        if loop_secs <= 0:
            return 0 if status == 200 else 1
        if status == 429:
            print("rate-limited (45s window) — backing off 2x interval", flush=True)
            time.sleep(loop_secs * 2)
        else:
            time.sleep(loop_secs)


if __name__ == "__main__":
    raise SystemExit(main(sys.argv))
