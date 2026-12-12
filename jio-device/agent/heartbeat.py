#!/usr/bin/env python3
"""PDX Jio-box heartbeat agent (Termux, Python stdlib only).

Run in Termux on the Jio JMSC200A:
  1. After registering the box in the PDX dashboard (pairing code ->
     register-device Edge Function), save the returned credentials to
     /sdcard/pdx_device.json:
       {"device_id": "...", "device_token": "...",
        "backend_url": "https://<ref>.supabase.co",
        "publishable_key": "sb_publishable_..."}
  2. Single heartbeat:  python3 heartbeat.py
     Loop every 60s:    python3 heartbeat.py --loop 60
  Without a config file it runs in DRY-RUN: prints the payload JSON only,
  sends nothing. This is safe to test before any backend exists.

Battery is reported as null (no Termux:API app on the box); storage and
memory come from the filesystem.
"""
import json
import os
import sys
import time
import urllib.request

CONFIG_PATH = "/sdcard/pdx_device.json"
QUEUE_DIR = os.path.expanduser("~/.pdx-queue")
AGENT_VERSION = "jio-termux-0.1"


def collect_payload():
    payload = {
        "agent_version": AGENT_VERSION,
        "capabilities": {"heartbeat": True, "http_server": True, "files": False, "sync": False},
        "sync_queue_depth": 0,
    }
    try:
        st = os.statvfs("/sdcard")
        payload["storage_free_bytes"] = st.f_bavail * st.f_frsize
    except OSError:
        pass
    try:
        with open("/proc/meminfo") as fh:
            for line in fh:
                if line.startswith("MemAvailable:"):
                    payload["memory_free_bytes"] = int(line.split()[1]) * 1024
                    break
    except OSError:
        pass
    try:
        payload["sync_queue_depth"] = len(os.listdir(QUEUE_DIR))
    except OSError:
        pass
    return payload


def load_config():
    if not os.path.exists(CONFIG_PATH):
        return None
    with open(CONFIG_PATH) as fh:
        return json.load(fh)


def send_heartbeat(cfg, payload):
    url = cfg["backend_url"].rstrip("/") + "/functions/v1/device-heartbeat"
    req = urllib.request.Request(
        url,
        data=json.dumps(payload).encode(),
        method="POST",
        headers={
            "Content-Type": "application/json",
            "X-Device-Id": cfg["device_id"],
            "X-Device-Token": cfg["device_token"],
            # Edge Functions have verify_jwt=false (see supabase/config.toml);
            # apikey header is still expected by the gateway.
            "apikey": cfg.get("publishable_key", ""),
            "Authorization": "Bearer " + cfg.get("publishable_key", ""),
        },
    )
    with urllib.request.urlopen(req, timeout=20) as resp:
        return resp.status, resp.read().decode("utf-8", "replace")


def main(argv):
    loop_secs = 0
    if len(argv) > 2 and argv[1] == "--loop":
        loop_secs = int(argv[2])
    cfg = load_config()
    while True:
        payload = collect_payload()
        if cfg is None:
            print("[dry-run] no /sdcard/pdx_device.json — payload would be:")
            print(json.dumps(payload, indent=2))
            return 0
        try:
            status, body = send_heartbeat(cfg, payload)
            print(f"[{time.strftime('%H:%M:%S')}] heartbeat HTTP {status}: {body[:200]}", flush=True)
        except Exception as exc:  # keep looping; offline is normal for this agent
            print(f"[{time.strftime('%H:%M:%S')}] heartbeat failed: {exc}", flush=True)
        if loop_secs <= 0:
            return 0
        time.sleep(loop_secs)


if __name__ == "__main__":
    raise SystemExit(main(sys.argv))
