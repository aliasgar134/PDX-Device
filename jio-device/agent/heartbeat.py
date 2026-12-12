#!/usr/bin/env python3
"""PDX Jio-box agent — protocol B (PerJarvis dashboard API), Termux stdlib only.

Owner decision 2026-12-13: for phones AND the box, the canonical protocol is
B — PerJarvis `POST /api/devices/enroll` + `POST /api/devices/heartbeat`
(per-device Bearer token, hashed server-side). The PDX-Device Edge Functions
(protocol A) stay as the documented alternative / dormant path; this agent
no longer uses them.

Setup (once, per box):
  1. In the signed-in PerJarvis dashboard (Devices), generate a 10-minute
     pairing code.
  2. Enroll:  python3 heartbeat.py enroll --code <CODE>
     Stores the returned token in /sdcard/pdx_device.json (chmod best-effort).
     The token is never printed. The Supabase service-role key stays server-side.
  3. Single heartbeat:  python3 heartbeat.py
     Loop every 60s:    python3 heartbeat.py --loop 60   (server rate limit 45s)

Without enrollment it runs in DRY-RUN: prints the exact B payload JSON only,
sends nothing. Battery is null (no Termux:API guaranteed on the box);
storage/memory come from the filesystem; networkState is probed from
/sys/class/net (eth0 → "ethernet", wlan0 → "wifi", else "unknown").
"""
import json
import os
import socket
import sys
import time
import urllib.error
import urllib.parse
import urllib.request
import uuid

CONFIG_PATH = "/sdcard/pdx_device.json"
CONFIG_HOME = os.path.expanduser("~/.pdx_device.json")
UUID_PATH = "/sdcard/pdx/device_uuid"
AGENT_VERSION = "jio-termux-0.2-b"
DEFAULT_BACKEND = "https://perjarvis.vercel.app"
LOOP_SECS = 60


# ── helpers ──────────────────────────────────────────────────────────────────

def validated_backend_url(value):
    """Accept HTTPS origins; permit plain HTTP only for loopback dev."""
    try:
        parsed = urllib.parse.urlsplit((value or "").strip())
        hostname = parsed.hostname
        _ = parsed.port  # validates malformed port syntax
    except (AttributeError, TypeError, ValueError):
        return ""
    if not hostname or parsed.username or parsed.password or parsed.query or parsed.fragment:
        return ""
    if parsed.scheme == "https":
        return parsed.geturl().rstrip("/")
    if parsed.scheme == "http" and hostname.lower() in ("localhost", "127.0.0.1", "::1"):
        return parsed.geturl().rstrip("/")
    return ""


class NoRedirectHandler(urllib.request.HTTPRedirectHandler):
    """Never forward pairing codes or bearer tokens to a redirect target."""

    def redirect_request(self, req, fp, code, msg, headers, newurl):
        return None


def http_json(method, url, headers, body=None, timeout=30):
    data = json.dumps(body).encode("utf-8") if body is not None else None
    hdrs = {"User-Agent": "Mozilla/5.0 (Linux; Android; PDX-JioAgent/%s)" % AGENT_VERSION}
    hdrs.update(headers or {})
    if data:
        hdrs["Content-Type"] = "application/json"
    req = urllib.request.Request(url, data=data, headers=hdrs, method=method)
    # Force IPv4 (same lesson as the phones): avoids IPv6-with-no-route stalls.
    _orig_gai = socket.getaddrinfo

    def _ipv4_gai(host, port, family=0, socktype=0, proto=0, flags=0):
        return _orig_gai(host, port, socket.AF_INET, socktype, proto, flags)

    socket.getaddrinfo = _ipv4_gai
    try:
        opener = urllib.request.build_opener(NoRedirectHandler())
        with opener.open(req, timeout=timeout) as resp:
            return resp.status, resp.read().decode("utf-8", "replace")
    except urllib.error.HTTPError as exc:
        return exc.code, exc.read().decode("utf-8", "replace")
    except Exception as exc:  # keep the agent alive; offline is normal
        return -1, str(exc)
    finally:
        socket.getaddrinfo = _orig_gai


def getprop(name):
    try:
        import subprocess

        out = subprocess.run(["getprop", name], capture_output=True, text=True, timeout=5)
        return out.stdout.strip() or "unknown"
    except Exception:
        return "unknown"


# ── config / identity ────────────────────────────────────────────────────────

def load_config():
    # Prefer Termux-private home (token off shared storage); fall back to
    # the legacy /sdcard location for pre-migration installs.
    for path in (CONFIG_HOME, CONFIG_PATH):
        if os.path.exists(path):
            try:
                with open(path) as fh:
                    return json.load(fh)
            except Exception:
                continue
    return {}


def save_config(cfg):
    # Write to private home first; fall back to shared storage only if home
    # is unavailable. Never store the token in the repo or print it.
    target = CONFIG_HOME
    try:
        parent = os.path.dirname(target)
        if parent:
            os.makedirs(parent, exist_ok=True)
        with open(target, "w") as fh:
            json.dump(cfg, fh, indent=2)
        os.chmod(target, 0o600)
    except OSError:
        target = CONFIG_PATH
        parent = os.path.dirname(target)
        if parent:
            os.makedirs(parent, exist_ok=True)
        with open(target, "w") as fh:
            json.dump(cfg, fh, indent=2)
        try:
            os.chmod(target, 0o600)
        except OSError:
            pass


def ensure_uuid():
    try:
        with open(UUID_PATH) as fh:
            value = fh.read().strip()
            if value:
                return value
    except OSError:
        pass
    value = str(uuid.uuid4())
    try:
        os.makedirs(os.path.dirname(UUID_PATH), exist_ok=True)
        with open(UUID_PATH, "w") as fh:
            fh.write(value + "\n")
    except OSError:
        pass
    return value


# ── telemetry → exact protocol-B heartbeat body ─────────────────────────────

def _net_state():
    for iface, label in (("eth0", "ethernet"), ("wlan0", "wifi")):
        try:
            with open("/sys/class/net/%s/operstate" % iface) as fh:
                if fh.read().strip() == "up":
                    return label
        except OSError:
            try:
                if os.path.exists("/sys/class/net/%s" % iface):
                    return label
            except OSError:
                pass
    return "unknown"


def collect_payload():
    storage_free = storage_total = None
    try:
        st = os.statvfs("/sdcard")
        storage_free = st.f_bavail * st.f_frsize
        storage_total = st.f_blocks * st.f_frsize
    except Exception:
        pass
    mem_available = mem_total = None
    try:
        with open("/proc/meminfo") as fh:
            for line in fh:
                if line.startswith("MemAvailable:"):
                    mem_available = int(line.split()[1]) * 1024
                elif line.startswith("MemTotal:"):
                    mem_total = int(line.split()[1]) * 1024
    except (OSError, ValueError, IndexError):
        pass
    return {
        "batteryPercent": None,
        "storageFreeBytes": storage_free,
        "storageTotalBytes": storage_total,
        "memoryAvailableBytes": mem_available,
        "memoryTotalBytes": mem_total,
        "cpuArch": getprop("ro.product.cpu.abi"),
        "networkState": _net_state(),
        "osVersion": "Android %s" % getprop("ro.build.version.release"),
        "agentVersion": AGENT_VERSION,
    }


# ── commands ─────────────────────────────────────────────────────────────────

def cmd_enroll(code, backend_url):
    cfg = load_config()
    base_url = validated_backend_url(backend_url or cfg.get("backend_url") or DEFAULT_BACKEND)
    if not base_url:
        print("Pairing requires an HTTPS backend URL (HTTP only for loopback dev).")
        return 2
    body = {
        "code": (code or "").strip().upper(),
        "deviceKey": ensure_uuid(),
        "deviceName": "Jio %s (PDX box)" % getprop("ro.product.model"),
        "osVersion": "Android %s" % getprop("ro.build.version.release"),
        "agentVersion": AGENT_VERSION,
    }
    status, text = http_json("POST", base_url + "/api/devices/enroll", {}, body)
    print("enroll POST /api/devices/enroll -> HTTP %s" % status)
    if status < 200 or status >= 300:
        print("enroll failed: %s" % text[:400])
        return 1
    try:
        data = json.loads(text)
        token = data["accessToken"]
        enrolled_id = data["deviceId"]
    except Exception:
        print("enroll response malformed — token NOT stored.")
        return 1
    cfg.update({
        "backend_url": base_url,
        "device_id": enrolled_id,
        "device_token": token,
        "protocol": "B",
    })
    save_config(cfg)
    print("enrolled OK. deviceId=%s (token stored in private config, mode 600 where supported)" % enrolled_id)
    print("next: python3 heartbeat.py")
    return 0


def send_heartbeat(cfg, payload):
    url = validated_backend_url(cfg.get("backend_url") or "") + "/api/devices/heartbeat"
    headers = {"Authorization": "Bearer " + cfg["device_token"]}
    return http_json("POST", url, headers, payload)


def main(argv):
    args = argv[1:]
    if args and args[0] == "enroll":
        code = ""
        backend = ""
        i = 1
        while i < len(args):
            if args[i] == "--code" and i + 1 < len(args):
                code = args[i + 1]
                i += 2
            elif args[i] == "--backend-url" and i + 1 < len(args):
                backend = args[i + 1]
                i += 2
            else:
                i += 1
        return cmd_enroll(code, backend)

    loop_secs = LOOP_SECS if "--loop" in args else 0
    cfg = load_config()
    while True:
        payload = collect_payload()
        token = (cfg.get("device_token") or "").strip()
        base_url = validated_backend_url(cfg.get("backend_url") or "")
        if not token or not base_url:
            print("[dry-run] not enrolled — protocol-B payload would be:")
            print(json.dumps(payload, indent=2))
            return 0
        status, body = send_heartbeat(cfg, payload)
        stamp = time.strftime("%H:%M:%S")
        if status == 429:
            print(f"[{stamp}] heartbeat rate-limited (45s) — next cycle retries", flush=True)
        elif 200 <= status < 300:
            print(f"[{stamp}] heartbeat HTTP {status}: {body[:200]}", flush=True)
        else:
            print(f"[{stamp}] heartbeat failed HTTP {status}: {body[:200]}", flush=True)
        if loop_secs <= 0:
            return 0 if status == 200 else 1
        time.sleep(loop_secs)


if __name__ == "__main__":
    raise SystemExit(main(sys.argv))
