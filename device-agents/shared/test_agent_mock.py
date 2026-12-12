#!/usr/bin/env python3
"""End-to-end mock test for the PDX-Device ratified agent flow.

Runs the real agent.py as a subprocess against a local mock of the
Session-1 Edge Functions (register-device / device-heartbeat /
issue-signed-url / file-upsert). No network, no Supabase needed.

  python3 test_agent_mock.py

Covers: init -> register (token saved) -> heartbeat (v0.2 seq payload)
-> scan -> sync-cloud (signed PUT + file-upsert, sha verified) -> done.
"""
import hashlib
import json
import os
import subprocess
import sys
import tempfile
import threading
import unittest
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path

AGENT = Path(__file__).with_name("agent.py")
PUBLISHABLE = "sb_publishable_test"
TOKEN = "test-token-" + "x" * 32
UPLOAD_PATH = "user-1/node-1/11111111-1111-4111-8111-111111111111-notes.txt"


class MockState:
    def __init__(self):
        self.heartbeat = None
        self.uploaded = None
        self.file_upsert = None
        self.register_body = None


STATE = MockState()


class Handler(BaseHTTPRequestHandler):
    def log_message(self, *a):  # silence
        pass

    def _json(self, code, obj):
        body = json.dumps(obj).encode()
        self.send_response(code)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def _body(self):
        n = int(self.headers.get("Content-Length") or 0)
        return self.rfile.read(n) if n else b""

    def do_POST(self):
        raw = self._body()
        try:
            body = json.loads(raw.decode())
        except Exception:
            body = {}
        if self.path == "/functions/v1/register-device":
            STATE.register_body = body
            assert self.headers.get("apikey") == PUBLISHABLE, "register must send publishable apikey"
            assert body.get("pairing_code") == "TEST-CODE"
            assert str(body.get("device_id", "")).startswith("pdx-")
            return self._json(201, {"device_id": "11111111-1111-1111-1111-111111111111",
                                    "device_key": body["device_id"], "device_token": TOKEN})
        if self.path == "/functions/v1/device-heartbeat":
            STATE.heartbeat = body
            assert self.headers.get("Authorization") == "Bearer " + TOKEN
            return self._json(200, {"ok": True, "pending_jobs": []})
        if self.path == "/functions/v1/issue-signed-url":
            assert self.headers.get("Authorization") == "Bearer " + TOKEN
            assert body.get("mode") == "upload"
            port = self.server.server_address[1]
            return self._json(200, {"path": UPLOAD_PATH,
                                    "signed_url": "http://127.0.0.1:%d/upload-token-abc" % port,
                                    "token": "abc"})
        if self.path == "/functions/v1/file-upsert":
            STATE.file_upsert = body
            assert self.headers.get("Authorization") == "Bearer " + TOKEN
            assert body.get("storage_path") == UPLOAD_PATH
            assert STATE.uploaded is not None, "file-upsert before bytes PUT"
            assert hashlib.sha256(STATE.uploaded).hexdigest() == body.get("sha256")
            assert len(STATE.uploaded) == body.get("size_bytes")
            return self._json(201, {"event_id": "e1", "file_id": "f1", "version": 1})
        return self._json(404, {"error": "no route %s" % self.path})

    def do_PUT(self):
        raw = self._body()
        if self.path == "/upload-token-abc":
            STATE.uploaded = raw
            return self._json(200, {"Key": UPLOAD_PATH})
        return self._json(404, {"error": "no route"})


class AgentFlowTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.server = ThreadingHTTPServer(("127.0.0.1", 0), Handler)
        cls.port = cls.server.server_address[1]
        cls.thread = threading.Thread(target=cls.server.serve_forever, daemon=True)
        cls.thread.start()

    @classmethod
    def tearDownClass(cls):
        cls.server.shutdown()

    def run_agent(self, *argv):
        env = dict(os.environ)
        env["PDX_HOME"] = str(self.home)
        return subprocess.run([sys.executable, str(AGENT), *argv],
                              capture_output=True, text=True, env=env, timeout=60)

    def test_full_flow(self):
        with tempfile.TemporaryDirectory() as td:
            self.home = Path(td) / "pdx"
            r = self.run_agent("init", "--name", "mockphone")
            self.assertEqual(r.returncode, 0, r.stdout + r.stderr)
            cfg_path = self.home / "config.json"
            cfg = json.loads(cfg_path.read_text())
            cfg["backend_url"] = "http://127.0.0.1:%d" % self.port
            cfg["publishable_key"] = PUBLISHABLE
            cfg_path.write_text(json.dumps(cfg))

            r = self.run_agent("register", "--code", "TEST-CODE")
            self.assertEqual(r.returncode, 0, r.stdout + r.stderr)
            cfg = json.loads(cfg_path.read_text())
            self.assertEqual(cfg.get("device_token"), TOKEN)
            self.assertIn("register", STATE.register_body["supported_operations"])

            r = self.run_agent("heartbeat")
            self.assertEqual(r.returncode, 0, r.stdout + r.stderr)
            self.assertIn("seq", STATE.heartbeat)  # Session-2 v0.2 payload field

            shared = self.home / "shared"
            (shared / "hello.txt").write_text("hello pdx")
            r = self.run_agent("scan")
            self.assertEqual(r.returncode, 0, r.stdout + r.stderr)

            r = self.run_agent("sync-cloud")
            self.assertEqual(r.returncode, 0, r.stdout + r.stderr)
            self.assertEqual(STATE.uploaded, b"hello pdx")
            self.assertEqual(STATE.file_upsert["relative_path"], "hello.txt")

            queue = [json.loads(x) for x in (self.home / "queue.jsonl").read_text().splitlines() if x.strip()]
            self.assertTrue(queue and queue[-1]["status"] == "done",
                            "last queue event must be done: %s" % queue)


if __name__ == "__main__":
    unittest.main(verbosity=2)
