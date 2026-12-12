#!/usr/bin/env python3
"""
PDX device agent (OpenCode Session 2) — runs on Android phones in Termux.

Stdlib only (no pip): works on the existing Termux/Python on Redmi + Honor.
Preserves all existing services (sshd watchdog, ai.py) — this agent is
additive: ~/pdx/{agent.py,config.json,device_id,device_key,queue.jsonl,
manifest.json,shared/}

Capabilities:
  init        create persistent device identity + per-device SSH keypair
  register    pair with a one-time dashboard code (--code XXXX-…) and save
              the returned per-device token into config.json (ratified API:
              docs/PDX_DEVICE_API.md in the PDX-Device repo)
  status      real telemetry (model, Android, RAM, storage, battery, network)
  heartbeat   report status (cloud if configured, else local log — honest)
  scan        scan the EXPLICIT shared folder only, checksum files, enqueue
              sync events (deduped by idempotency key, persisted queue)
  queue       list pending/done/failed sync events
  pull-peer   HUB ONLY: pull changed shared files from a peer over SSH/SCP,
              verify sha256, store into the hub shared folder (SD on Redmi)
  push-peer   HUB ONLY: push a shared file to a peer over SSH/SCP, verify
  sync-cloud  upload queued files via signed URLs (issue-signed-url →
              PUT bytes → file-upsert; ratified API). A direct Storage PUT
              with the device token cannot pass Storage RLS, so it is gone.
              Only when backend_url+device_token configured; else queued.
  watch       heartbeat+scan loop (for Termux:Boot; PDX_WATCH_CYCLES limits)

Security rules (PDX spec):
  - Per-device identity + revocable device token (from pairing, Session 1).
  - The Supabase SECRET (service_role) key is NEVER stored on a phone.
    Only the publishable key + per-device token are used, and only if set.
  - Only ~/pdx/shared is ever synced. Entire phone storage is never mirrored.
  - Conflicts are preserved as *.conflict-<eventid> copies, never overwritten.
"""

import argparse
import hashlib
import json
import os
import shlex
import socket
import subprocess
import sys
import time
import urllib.error
import urllib.request
import uuid
from datetime import datetime, timezone
from pathlib import Path

AGENT_VERSION = "0.3.0"  # PDX-Device repo: 0.2.0 (Session 2) + ratified pairing/signed sync
BASE = Path(os.environ.get("PDX_HOME") or (Path.home() / "pdx"))
CONFIG_PATH = BASE / "config.json"
DEVICE_ID_PATH = BASE / "device_id"
DEVICE_KEY_PATH = BASE / "device_key"
QUEUE_PATH = BASE / "queue.jsonl"
MANIFEST_PATH = BASE / "manifest.json"
HEARTBEAT_LOG = BASE / "heartbeats.jsonl"
SEQ_PATH = BASE / "seq"
HEARTBEAT_MAX_BYTES = 5 * 1024 * 1024
DEFAULT_SHARED = BASE / "shared"


# ── small helpers ────────────────────────────────────────────────────────────

def now_iso():
    return datetime.now(timezone.utc).astimezone().isoformat(timespec="seconds")


def load_config():
    if CONFIG_PATH.exists():
        return json.loads(CONFIG_PATH.read_text(encoding="utf-8"))
    return {}


def save_config(cfg):
    BASE.mkdir(parents=True, exist_ok=True)
    CONFIG_PATH.write_text(json.dumps(cfg, indent=2), encoding="utf-8")


def shared_dir(cfg=None):
    cfg = cfg or load_config()
    p = Path(cfg.get("shared_dir") or DEFAULT_SHARED)
    return p if p.is_absolute() else (BASE / p)


def run(cmd, timeout=30):
    try:
        out = subprocess.run(cmd, capture_output=True, text=True, timeout=timeout)
        return (out.stdout or "").strip(), out.returncode
    except Exception:
        return "", -1


def getprop(name):
    out, rc = run(["getprop", name], timeout=5)
    return out if rc == 0 else "unknown"


def sha256_file(path):
    h = hashlib.sha256()
    with open(path, "rb") as fh:
        for chunk in iter(lambda: fh.read(1024 * 64), b""):
            h.update(chunk)
    return h.hexdigest()


def local_ip():
    try:
        s = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
        s.connect(("8.8.8.8", 80))
        ip = s.getsockname()[0]
        s.close()
        return ip
    except Exception:
        return "unknown"


# ── telemetry ────────────────────────────────────────────────────────────────

def mem_info():
    total = avail = 0
    try:
        for line in Path("/proc/meminfo").read_text().splitlines():
            if line.startswith("MemTotal:"):
                total = int(line.split()[1]) // 1024
            elif line.startswith("MemAvailable:"):
                avail = int(line.split()[1]) // 1024
    except Exception:
        pass
    return {"total_mb": total, "available_mb": avail}


def storage_info(path):
    try:
        u = os.statvfs(str(path))
        total = u.f_bsize * u.f_blocks // (1024 * 1024)
        free = u.f_bsize * u.f_bavail // (1024 * 1024)
        return {"path": str(path), "total_mb": total, "free_mb": free}
    except Exception as exc:
        return {"path": str(path), "error": str(exc)}


def battery_info():
    exe = None
    for cand in ("/data/data/com.termux/files/usr/bin/termux-battery-status", "termux-battery-status"):
        if Path(cand).exists() or cand == "termux-battery-status":
            exe = cand
            break
    if exe:
        out, rc = run([exe], timeout=10)
        if rc == 0 and out:
            try:
                data = json.loads(out)
                return {
                    "percentage": data.get("percentage", data.get("level")),
                    "status": data.get("status"),
                    "plugged": data.get("plugged"),
                    "temperature_c": data.get("temperature"),
                    "health": data.get("health"),
                }
            except Exception:
                pass
    try:
        parts = {}
        for line in Path("/sys/class/power_supply/battery/uevent").read_text().splitlines():
            if "=" in line:
                k, v = line.split("=", 1)
                parts[k] = v
        return {
            "percentage": int(parts.get("POWER_SUPPLY_CAPACITY", "0") or 0),
            "status": parts.get("POWER_SUPPLY_STATUS"),
            "temperature_c": int(parts.get("POWER_SUPPLY_TEMP", "0")) / 10.0,
        }
    except Exception:
        return {}


def read_seq():
    try:
        return int(SEQ_PATH.read_text().strip() or "0")
    except Exception:
        return 0


def next_seq():
    seq = read_seq() + 1
    BASE.mkdir(parents=True, exist_ok=True)
    SEQ_PATH.write_text(str(seq), encoding="utf-8")
    return seq


def collect_status(cfg=None):
    cfg = cfg or load_config()
    device_id = DEVICE_ID_PATH.read_text().strip() if DEVICE_ID_PATH.exists() else None
    uptime = None
    try:
        uptime = round(float(Path("/proc/uptime").read_text().split()[0]))
    except Exception:
        pass
    loadavg = None
    try:
        loadavg = [round(float(x), 2) for x in Path("/proc/loadavg").read_text().split()[:3]]
    except Exception:
        pass
    _, sshd_rc = run(["pgrep", "-x", "sshd"], timeout=5)
    storages = [storage_info(Path.home())]
    sd = BASE.parent / "ai" / "shared-link"
    if sd.exists():
        storages.append(storage_info(sd))
    return {
        "device_id": device_id,
        "device_name": cfg.get("device_name") or getprop("ro.product.model"),
        "model": getprop("ro.product.model"),
        "device_codename": getprop("ro.product.device"),
        "os": "Android %s (API %s)" % (getprop("ro.build.version.release"), getprop("ro.build.version.sdk")),
        "cpu_abi": getprop("ro.product.cpu.abi"),
        "agent_version": AGENT_VERSION,
        "seq": read_seq(),
        "nonce": uuid.uuid4().hex,
        "collected_at": now_iso(),
        "ip": local_ip(),
        "uptime_seconds": uptime,
        "loadavg": loadavg,
        "memory": mem_info(),
        "storage": storages,
        "battery": battery_info(),
        "services": {"sshd_running": sshd_rc == 0},
        "shared_dir": str(shared_dir(cfg)),
        "backend_configured": bool(cfg.get("backend_url")),
        "supported_operations": ["status", "heartbeat", "scan", "sync-lan", "sync-cloud", "queue"],
    }


# ── queue (offline-capable, deduped, retrying) ───────────────────────────────

def load_queue():
    events = []
    if QUEUE_PATH.exists():
        for line in QUEUE_PATH.read_text(encoding="utf-8").splitlines():
            line = line.strip()
            if line:
                try:
                    events.append(json.loads(line))
                except Exception:
                    pass
    return events


def save_queue(events):
    BASE.mkdir(parents=True, exist_ok=True)
    QUEUE_PATH.write_text(
        "".join(json.dumps(e, ensure_ascii=False) + "\n" for e in events), encoding="utf-8")


def enqueue(events, kind, rel_path, sha, size):
    device_id = DEVICE_ID_PATH.read_text().strip() if DEVICE_ID_PATH.exists() else "unknown-device"
    idem = "%s:%s:%s" % (device_id, rel_path, sha)
    for e in events:
        if e.get("idempotency_key") == idem and e.get("status") in ("pending", "failed"):
            return e, False
    event = {
        "event_id": str(uuid.uuid4()),
        "idempotency_key": idem,
        "type": kind,
        "path": rel_path,
        "sha256": sha,
        "size": size,
        "device_id": device_id,
        "status": "pending",
        "attempts": 0,
        "created_at": now_iso(),
        "updated_at": now_iso(),
        "next_retry_at": None,
        "last_error": None,
    }
    events.append(event)
    return event, True


# ── commands ─────────────────────────────────────────────────────────────────

def cmd_init(args):
    BASE.mkdir(parents=True, exist_ok=True)
    shared_dir().mkdir(parents=True, exist_ok=True)
    if not DEVICE_ID_PATH.exists():
        DEVICE_ID_PATH.write_text("pdx-" + uuid.uuid4().hex[:16] + "\n", encoding="utf-8")
    if not DEVICE_KEY_PATH.exists():
        pub = str(DEVICE_KEY_PATH) + ".pub"
        run(["ssh-keygen", "-t", "ed25519", "-f", str(DEVICE_KEY_PATH), "-N", "", "-q"], timeout=60)
        if not Path(pub).exists():
            print("WARNING: ssh-keygen failed/unavailable; LAN push auth will use hub-pull instead.")
    cfg = load_config()
    cfg.setdefault("agent_version", AGENT_VERSION)
    if getattr(args, "shared_dir", ""):
        cfg["shared_dir"] = args.shared_dir
    cfg.setdefault("shared_dir", str(DEFAULT_SHARED))
    cfg.setdefault("backend_url", "")
    cfg.setdefault("publishable_key", "")
    cfg.setdefault("device_token", "")
    if args.name:
        cfg["device_name"] = args.name
    elif not cfg.get("device_name"):
        cfg["device_name"] = getprop("ro.product.model").lower().replace(" ", "-")
    save_config(cfg)
    print("device_id : %s" % DEVICE_ID_PATH.read_text().strip())
    print("device_name: %s" % cfg["device_name"])
    print("shared_dir : %s" % shared_dir(cfg))
    pub_path = str(DEVICE_KEY_PATH) + ".pub"
    if Path(pub_path).exists():
        print("device pubkey (share this with the hub/PC to authorize pushes):")
        print(Path(pub_path).read_text().strip())
    print("backend    : %s" % (cfg.get("backend_url") or "NOT CONFIGURED (local/LAN mode)"))
    return 0


def cmd_status(args):
    data = collect_status()
    if args.json:
        print(json.dumps(data, ensure_ascii=False, indent=2))
    else:
        print("device_id : %s" % data["device_id"])
        print("device    : %s / %s" % (data["model"], data["os"]))
        print("ip        : %s   uptime: %ss   load: %s" % (data["ip"], data["uptime_seconds"], data["loadavg"]))
        print("memory    : %s MB free / %s MB total" % (data["memory"]["available_mb"], data["memory"]["total_mb"]))
        for s in data["storage"]:
            print("storage   : %s free=%s MB total=%s MB" % (s.get("path"), s.get("free_mb"), s.get("total_mb")))
        b = data["battery"]
        print("battery   : %s%% %s %s" % (b.get("percentage"), b.get("status"), b.get("plugged") or ""))
        print("sshd      : %s" % ("running" if data["services"]["sshd_running"] else "NOT RUNNING"))
        print("backend   : %s" % ("configured" if data["backend_configured"] else "not configured (local mode)"))
    return 0


def http_json(method, url, headers, body=None, timeout=60):
    data = json.dumps(body).encode("utf-8") if body is not None else None
    hdrs = {"User-Agent": "Mozilla/5.0 (Linux; Android; PDX-Agent/%s)" % AGENT_VERSION}
    hdrs.update(headers or {})
    if data:
        hdrs["Content-Type"] = "application/json"
    req = urllib.request.Request(url, data=data, headers=hdrs, method=method)
    try:
        with urllib.request.urlopen(req, timeout=timeout) as resp:
            text = resp.read().decode("utf-8", "replace")
            return resp.status, text
    except urllib.error.HTTPError as exc:
        return exc.code, exc.read().decode("utf-8", "replace")
    except Exception as exc:
        return -1, str(exc)


def cmd_heartbeat(args):
    cfg = load_config()
    payload = collect_status(cfg)
    payload["seq"] = next_seq()
    BASE.mkdir(parents=True, exist_ok=True)
    try:
        if HEARTBEAT_LOG.exists() and HEARTBEAT_LOG.stat().st_size > HEARTBEAT_MAX_BYTES:
            HEARTBEAT_LOG.replace(str(HEARTBEAT_LOG) + ".1")
    except Exception:
        pass
    with HEARTBEAT_LOG.open("a", encoding="utf-8") as fh:
        fh.write(json.dumps({"local_logged_at": now_iso(), "payload": payload}, ensure_ascii=False) + "\n")
    url = (cfg.get("backend_url") or "").rstrip("/")
    if not url:
        print("heartbeat stored LOCALLY only (backend not configured).")
        print("  log: %s" % HEARTBEAT_LOG)
        return 2
    headers = {}
    if cfg.get("publishable_key"):
        headers["apikey"] = cfg["publishable_key"]
    if cfg.get("device_token"):
        headers["Authorization"] = "Bearer " + cfg["device_token"]
    # Proposed Session-1 endpoint (see API_CONTRACT_PROPOSAL.md): Edge Function.
    status, text = http_json("POST", url + "/functions/v1/device-heartbeat", headers, payload)
    print("heartbeat POST /functions/v1/device-heartbeat -> HTTP %s" % status)
    if status < 0 or status >= 300:
        print("FAILED (queued locally in heartbeats.jsonl): %s" % text[:300])
        return 1
    print("heartbeat accepted by backend.")
    return 0


def cmd_register(args):
    """Pair with a one-time dashboard code; save the per-device token.

    POST {backend}/functions/v1/register-device with the publishable key
    only (no device token yet). The returned device_token is stored in
    config.json next to backend_url/publishable_key and never written to
    any log. Re-running with a fresh code rotates the token server-side.
    """
    cfg = load_config()
    url = (cfg.get("backend_url") or "").rstrip("/")
    if not url:
        print("backend_url not set in %s — set it (with publishable_key) and retry." % CONFIG_PATH)
        return 2
    if not cfg.get("publishable_key"):
        print("publishable_key not set in %s — set it and retry." % CONFIG_PATH)
        return 2
    payload = collect_status(cfg)
    body = {
        "pairing_code": args.code,
        "device_id": payload.get("device_id"),
        "device_name": payload.get("device_name"),
        "model": payload.get("model"),
        "os": payload.get("os"),
        "agent_version": AGENT_VERSION,
        "supported_operations": list(payload.get("supported_operations") or []) + ["register"],
    }
    status, text = http_json("POST", url + "/functions/v1/register-device",
                             {"apikey": cfg["publishable_key"]}, body)
    if status < 0 or status >= 300:
        print("FAILED register-device HTTP %s: %s" % (status, text[:300]))
        print("Code may be expired/used — generate a fresh one in the dashboard.")
        return 1
    try:
        data = json.loads(text)
    except Exception as exc:
        print("FAILED register-device: unparsable response (%s): %s" % (exc, text[:200]))
        return 1
    token = data.get("device_token")
    if not token:
        print("FAILED register-device: no device_token in response: %s" % text[:200])
        return 1
    cfg["device_token"] = token
    save_config(cfg)
    print("paired: device_id(node)=%s device_key=%s" % (data.get("device_id"), data.get("device_key") or payload.get("device_id")))
    print("device_token saved to %s (keep it private; revocation is dashboard-side)." % CONFIG_PATH)
    return 0


def scan_shared(cfg=None):
    cfg = cfg or load_config()
    root = shared_dir(cfg)
    root.mkdir(parents=True, exist_ok=True)
    manifest = {}
    for path in sorted(root.rglob("*")):
        if path.is_file() and ".conflict-" not in path.name:
            rel = str(path.relative_to(root))
            manifest[rel] = {
                "size": path.stat().st_size,
                "sha256": sha256_file(path),
                "mtime": datetime.fromtimestamp(path.stat().st_mtime).astimezone().isoformat(timespec="seconds"),
            }
    return manifest


def cmd_scan(args):
    cfg = load_config()
    manifest = scan_shared(cfg)
    MANIFEST_PATH.write_text(json.dumps(manifest, indent=2), encoding="utf-8")
    events = load_queue()
    added = 0
    for rel, meta in manifest.items():
        _, is_new = enqueue(events, "file-upsert", rel, meta["sha256"], meta["size"])
        added += 1 if is_new else 0
    save_queue(events)
    print("shared files: %d (new sync events enqueued: %d)" % (len(manifest), added))
    for rel, meta in manifest.items():
        print("  %s  %d bytes  sha256:%s..." % (rel, meta["size"], meta["sha256"][:12]))
    print("queue pending: %d" % sum(1 for e in events if e.get("status") == "pending"))
    return 0


def cmd_queue(args):
    events = load_queue()
    if args.retry_failed:
        for e in events:
            if e.get("status") == "failed":
                e["status"] = "pending"
                e["next_retry_at"] = None
                e["updated_at"] = now_iso()
        save_queue(events)
        print("failed events re-queued.")
    from collections import Counter
    print("events by status: %s" % dict(Counter(e.get("status") for e in events)))
    for e in events[-20:]:
        print("  [%s] %s %s attempts=%s %s" % (
            e.get("status"), e.get("type"), e.get("path"), e.get("attempts"),
            ("err=" + str(e.get("last_error"))[:80]) if e.get("last_error") else ""))
    return 0


def mark_event(events, event, status, error=None):
    event["status"] = status
    event["attempts"] = int(event.get("attempts", 0)) + 1
    event["updated_at"] = now_iso()
    event["last_error"] = error
    if status == "failed":
        delay = min(3600, 60 * (2 ** min(event["attempts"], 6)))
        event["next_retry_at"] = datetime.now(timezone.utc).timestamp() + delay
    save_queue(events)


def ssh_cmd(peer, remote_cmd, key=None, timeout=120):
    user_host, port = peer.split("@", 1)[0], 8022
    host = peer.split("@", 1)[1] if "@" in peer else peer
    args = ["ssh", "-o", "StrictHostKeyChecking=no", "-o", "UserKnownHostsFile=/dev/null",
            "-o", "BatchMode=yes", "-o", "ConnectTimeout=10"]
    if key:
        args += ["-i", str(key)]
    args += ["-p", str(port), "%s@%s" % (user_host, host), remote_cmd]
    proc = subprocess.run(args, capture_output=True, text=True, timeout=timeout)
    return proc.returncode == 0, (proc.stdout or "") + (proc.stderr or "")


def scp_from_peer(peer, remote_path, local_path, key=None, timeout=300):
    user_host = peer.split("@", 1)[0]
    host = peer.split("@", 1)[1]
    args = ["scp", "-o", "StrictHostKeyChecking=no", "-o", "UserKnownHostsFile=/dev/null",
            "-o", "BatchMode=yes", "-o", "ConnectTimeout=10"]
    if key:
        args += ["-i", str(key)]
    args += ["-P", "8022", "%s@%s:%s" % (user_host, host, shlex.quote(remote_path)), str(local_path)]
    proc = subprocess.run(args, capture_output=True, text=True, timeout=timeout)
    return proc.returncode == 0, ((proc.stdout or "") + (proc.stderr or ""))[-500:]


def scp_to_peer(peer, local_path, remote_path, key=None, timeout=300):
    user_host = peer.split("@", 1)[0]
    host = peer.split("@", 1)[1]
    args = ["scp", "-o", "StrictHostKeyChecking=no", "-o", "UserKnownHostsFile=/dev/null",
            "-o", "BatchMode=yes", "-o", "ConnectTimeout=10"]
    if key:
        args += ["-i", str(key)]
    args += ["-P", "8022", str(local_path), "%s@%s:%s" % (user_host, host, shlex.quote(remote_path))]
    proc = subprocess.run(args, capture_output=True, text=True, timeout=timeout)
    return proc.returncode == 0, ((proc.stdout or "") + (proc.stderr or ""))[-500:]


def hub_key():
    for cand in (BASE.parent / "ai" / "cluster_key", DEVICE_KEY_PATH):
        if cand.exists():
            return cand
    return None


def cmd_pull_peer(args):
    """Hub pulls a peer's shared files (peer manifest read over SSH)."""
    cfg = load_config()
    dest_root = shared_dir(cfg)
    dest_root.mkdir(parents=True, exist_ok=True)
    key = hub_key()
    ok, out = ssh_cmd(args.peer, "cat ~/pdx/manifest.json", key=key)
    if not ok:
        print("FAILED to read peer manifest from %s:\n%s" % (args.peer, out[-400:]))
        return 1
    try:
        peer_manifest = json.loads(out[out.index("{"):out.rindex("}") + 1])
    except Exception as exc:
        print("FAILED to parse peer manifest: %s" % exc)
        return 1
    events = load_queue()
    done = skipped = failed = 0
    for rel, meta in peer_manifest.items():
        local = dest_root / rel
        if local.exists() and sha256_file(local) == meta["sha256"]:
            skipped += 1
            continue
        local.parent.mkdir(parents=True, exist_ok=True)
        ok, err = scp_from_peer(args.peer, "pdx/shared/" + rel, local, key=key)
        if not ok:
            print("FAILED pull %s: %s" % (rel, err))
            failed += 1
            continue
        got = sha256_file(local)
        if got != meta["sha256"]:
            conflict = local.with_name(local.name + ".conflict-" + uuid.uuid4().hex[:8])
            local.replace(conflict)
            ev, _ = enqueue(events, "file-conflict", rel, got, local.stat().st_size if local.exists() else 0)
            mark_event(events, ev, "failed", "checksum conflict preserved as %s" % conflict.name)
            print("CONFLICT %s preserved as %s" % (rel, conflict.name))
            failed += 1
            continue
        ev, _ = enqueue(events, "lan-pull", rel, got, meta["size"])
        mark_event(events, ev, "done")
        print("pulled+verified %s (%d bytes)" % (rel, meta["size"]))
        done += 1
    print("pull-peer %s: done=%d skipped(identical)=%d failed=%d" % (args.peer, done, skipped, failed))
    return 0 if failed == 0 else 1


def cmd_push_peer(args):
    """Hub pushes shared files to a peer (peer verifies on its next pull/scan)."""
    cfg = load_config()
    manifest = scan_shared(cfg)
    key = hub_key()
    ok, _ = ssh_cmd(args.peer, "mkdir -p ~/pdx/shared", key=key)
    if not ok:
        print("FAILED to reach peer %s" % args.peer)
        return 1
    done = failed = 0
    for rel, meta in manifest.items():
        ok, err = scp_to_peer(args.peer, shared_dir(cfg) / rel, "pdx/shared/" + rel, key=key)
        if not ok:
            print("FAILED push %s: %s" % (rel, err))
            failed += 1
            continue
        ok2, out = ssh_cmd(args.peer, "sha256sum ~/pdx/shared/%s" % shlex.quote(rel), key=key)
        if ok2 and meta["sha256"] in out:
            print("pushed+verified %s" % rel)
            done += 1
        else:
            print("push unverified %s: %s" % (rel, out[-300:]))
            failed += 1
    print("push-peer %s: done=%d failed=%d" % (args.peer, done, failed))
    return 0 if failed == 0 else 1


def cmd_sync_cloud(args):
    cfg = load_config()
    url = (cfg.get("backend_url") or "").rstrip("/")
    events = load_queue()
    pending = [e for e in events if e.get("status") in ("pending", "failed")]
    if not url:
        print("backend NOT configured — %d event(s) stay queued locally. No fake success." % len(pending))
        print("Set backend_url + publishable_key + device_token in %s (Session 1 pairing)." % CONFIG_PATH)
        return 2
    headers = {}
    if cfg.get("publishable_key"):
        headers["apikey"] = cfg["publishable_key"]
    if cfg.get("device_token"):
        headers["Authorization"] = "Bearer " + cfg["device_token"]
    root = shared_dir(cfg)
    failures = 0
    for ev in pending:
        if ev.get("type") != "file-upsert":
            mark_event(events, ev, "failed", "not a cloud-upload event (type=%s)" % ev.get("type"))
            failures += 1
            continue
        local = root / ev["path"]
        if not local.exists():
            mark_event(events, ev, "failed", "local file missing")
            failures += 1
            continue
        if sha256_file(local) != ev["sha256"]:
            mark_event(events, ev, "failed", "local file changed since enqueue (re-scan needed)")
            failures += 1
            continue
        # 1) Server-issued signed upload slot (agent cannot choose the path).
        st, text = http_json("POST", url + "/functions/v1/issue-signed-url", headers,
                             {"mode": "upload", "filename": Path(ev["path"]).name,
                              "device_id": ev.get("device_id")})
        try:
            signed = json.loads(text) if st in (200, 201) else {}
        except Exception:
            signed = {}
        storage_path = signed.get("path")
        signed_url = signed.get("signed_url") or ""
        if st < 0 or st >= 300 or not storage_path or not signed_url:
            mark_event(events, ev, "failed", "issue-signed-url HTTP %s: %s" % (st, text[:200]))
            failures += 1
            print("FAILED %s: issue-signed-url HTTP %s" % (ev["path"], st))
            continue
        if signed_url.startswith("/"):
            signed_url = url + signed_url
        # 2) PUT the bytes to the signed URL (token is in the URL itself).
        try:
            req = urllib.request.Request(signed_url, data=local.read_bytes(), method="PUT")
            req.add_header("Content-Type", "application/octet-stream")
            with urllib.request.urlopen(req, timeout=120) as resp:
                resp.read()
        except Exception as exc:
            mark_event(events, ev, "failed", "signed PUT failed: %s" % str(exc)[:250])
            failures += 1
            print("FAILED %s: signed PUT failed: %s" % (ev["path"], str(exc)[:200]))
            continue
        # 3) Record the file server-side (idempotent; dedupes on retry).
        st3, text3 = http_json("POST", url + "/functions/v1/file-upsert", headers, {
            "client_event_id": ev.get("event_id"),
            "idempotency_key": ev.get("idempotency_key"),
            "relative_path": ev["path"],
            "storage_path": storage_path,
            "size_bytes": ev.get("size"),
            "sha256": ev.get("sha256"),
            "device_id": ev.get("device_id"),
        })
        if st3 in (200, 201):
            mark_event(events, ev, "done")
            print("uploaded %s" % ev["path"])
        else:
            mark_event(events, ev, "failed", "file-upsert HTTP %s: %s" % (st3, text3[:200]))
            failures += 1
            print("FAILED %s: file-upsert HTTP %s: %s" % (ev["path"], st3, text3[:200]))
    return 1 if failures else 0


def cmd_watch(args):
    cycles_limit = int(os.environ.get("PDX_WATCH_CYCLES", "0") or 0)
    interval = int(os.environ.get("PDX_WATCH_INTERVAL", "60") or 60)
    cycle = 0
    while True:
        cycle += 1
        print("[watch %d] %s heartbeat+scan" % (cycle, now_iso()), flush=True)
        try:
            cmd_heartbeat(argparse.Namespace())
        except Exception as exc:
            print("heartbeat error: %s" % exc, flush=True)
        try:
            cmd_scan(argparse.Namespace())
        except Exception as exc:
            print("scan error: %s" % exc, flush=True)
        if cycles_limit and cycle >= cycles_limit:
            print("watch test cycles complete.")
            return 0
        time.sleep(interval)


def main():
    parser = argparse.ArgumentParser(description="PDX device agent (Session 2 base + PDX-Device ratified pairing/sync).")
    sub = parser.add_subparsers(dest="command")
    p = sub.add_parser("init"); p.add_argument("--name", default=""); p.add_argument("--shared-dir", default="")
    p = sub.add_parser("register"); p.add_argument("--code", required=True, help="one-time pairing code from the dashboard")
    p = sub.add_parser("status"); p.add_argument("--json", action="store_true")
    sub.add_parser("heartbeat")
    sub.add_parser("scan")
    p = sub.add_parser("queue"); p.add_argument("--retry-failed", action="store_true")
    p = sub.add_parser("pull-peer"); p.add_argument("peer", help="user@host e.g. u0_a195@192.168.1.136")
    p = sub.add_parser("push-peer"); p.add_argument("peer", help="user@host")
    sub.add_parser("sync-cloud")
    sub.add_parser("watch")
    args = parser.parse_args()
    dispatch = {
        "init": cmd_init, "register": cmd_register, "status": cmd_status, "heartbeat": cmd_heartbeat,
        "scan": cmd_scan, "queue": cmd_queue, "pull-peer": cmd_pull_peer,
        "push-peer": cmd_push_peer, "sync-cloud": cmd_sync_cloud, "watch": cmd_watch,
    }
    if not getattr(args, "command", None):
        parser.print_help()
        return 1
    try:
        return dispatch[args.command](args) or 0
    except BrokenPipeError:
        return 1


if __name__ == "__main__":
    sys.exit(main())
