# PDX Device API — RATIFIED by Session 1 (backend/dashboard)

> **OWNER DECISION 2026-12-13 — canonical protocol for phones is B:**
> phones pair/heartbeat through the **PerJarvis** dashboard API
> (`POST /api/devices/enroll` + `/api/devices/heartbeat`, Bearer tokens in
> `jarvis_device_access_tokens`, Session-2 agent `enroll` on its
> `session2/device-agents` branch). The Edge Functions in this repo
> (protocol A below) are therefore **not canonical for phones** — they
> remain as the Jio-box heartbeat path (`jio-device/agent/heartbeat.py`)
> and a documented alternative. Do not enroll phones against protocol A
> unless the owner reverses this decision. Both were labelled agent
> v0.3.0 in different repos; B wins for phones.

Status: **RATIFIED 2026-12-13 (protocol A).** This supersedes the Session-2 proposal in
`device-agents/shared/API_CONTRACT_PROPOSAL.md`. Session 2 implements the
agent-side steps in §6; Session 1 owns everything server-side. One
`agent_version` field distinguishes implementations.

## 1. What exists (additive on the JARVIS core schema)

Migration `backend/supabase/migrations/20261213120000_pdx_device_pairing.sql`
adds, without altering existing tables:

| Object | Purpose |
|---|---|
| `public.pdx_pairing_codes` | One-time codes; only SHA-256 hash stored. Dashboard can insert/select/delete-own; **no UPDATE** — consumption is RPC-only. `code_hash` is not selectable by the browser role. |
| `public.pdx_device_credentials` | Per-device token hashes (`device_node_id` PK, `device_key`, `token_hash`, `revoked_at`). RLS on, **no policies, no browser grants** — service-role only. |
| `public.pdx_files` | Cloud record per shared file. Identity = `(user_id, folder_path, name)`; `storage_path` is server-issued `<user_id>/<device_node_id>/<uuid>-<filename>` (tenant-checked). |
| `public.pdx_sync_events` | Server mirror of agent queues. Dedupes on `client_event_id` (agent event uuid) and on `idempotency_key` (`{device_key}:{relative_path}:{sha256}`). |
| bucket `shared-files` (private) | File bytes. Browser policies: owner-only under own `user_id` prefix. Devices never write here directly (signed URLs only). |
| RPC `pdx_register_device_from_pairing(...)` | Atomic claim: lock code → create/update `device_nodes` row (`device_key` = agent `pdx-…` id) → upsert credential → capabilities → audit. Service-role only. |
| RPC `pdx_file_upsert_tx(...)` | Atomic file upsert: dedupe → version/conflict check → file row → sync event → audit. Service-role only. |

Existing tables are reused as-is: `device_nodes` (devices; `device_key`
column), `device_heartbeats` (full payload in `payload` jsonb plus flattened
columns), `sync_jobs` (dashboard requests), `activity_logs` (audit),
`device_capabilities` (from `supported_operations`).

## 2. Identity & pairing

1. Dashboard (Devices → *Generate pairing code*) creates a 128-bit code,
   shows it once, stores only its hash, 15-minute expiry.
2. Device registers once (new agent command, §6):

   ```
   POST {backend_url}/functions/v1/register-device
   apikey: <publishable key>
   { "pairing_code": "XXXX-…", "device_id": "pdx-<16hex>",
     "device_name": "honor", "model": "NEM-L22",
     "os": "Android 7.0 (API 24)", "agent_version": "0.1.0",
     "supported_operations": ["status","heartbeat","scan","sync-lan","sync-cloud","queue"] }
   ```
   Jio Termux agent may send `{code, device_name, platform, agent_version,
   capabilities}` and omit `device_id`; the server then generates the
   `pdx-…` key. Response `201 {device_id: <device_nodes uuid>,
   device_key: "pdx-…", device_token: "…"}` — the token is returned **once**,
   only its SHA-256 hash is stored. The device saves it (chmod 600) next to
   `backend_url` + `publishable_key` in its existing config.
3. Re-registering the same `device_key` with a fresh code from the same
   account rotates the token and un-revokes the node. A code can be used once.
4. Revocation: dashboard deletes the device node (credential cascades) or
   sets `revoked_at`/`pdx_device_credentials.revoked_at`; all device
   functions then return `403 revoked`. The Supabase **secret/service-role
   key is never on a device, in the dashboard frontend, or in this repo**.

## 3. Authentication (both deployed agents, unchanged)

| Agent | Sends | Server accepts |
|---|---|---|
| Session-2 phone (`agent.py`) | `apikey: <publishable>`, `Authorization: Bearer <device_token>`, body `device_id: "pdx-…"` | token extracted from Bearer (ignored if it equals the apikey / publishable key) |
| Jio Termux (`jio-device/agent/heartbeat.py`) | `X-Device-Id`, `X-Device-Token`, `apikey` + `Authorization: Bearer <publishable>` | token from `X-Device-Token`; hint must match node uuid or device key |

Any claimed id (header or body) must match the credential it presents with.
Functions run with `verify_jwt = false` (`backend/supabase/config.toml`)
because the credential is the per-device token, checked server-side against
the hash — there is no user JWT on a device.

## 4. Heartbeat — `POST /functions/v1/device-heartbeat`

Accepts the exact `collect_status()` payload (nested `memory{total_mb,
available_mb}`, `storage[{total_mb, free_mb}]`, `battery{percentage,…}`,
`cpu_abi`, `ip`, …) **and** the flat Jio payload (`storage_free_bytes`,
`memory_free_bytes`, `capabilities{}`). Stores the full body in
`device_heartbeats.payload`, flattens battery/storage/memory/cpu/ip into
the columns the dashboard already renders, refreshes `agent_version` /
`os_version` on the node (never `display_name`), and returns:

```json
{ "ok": true, "server_time": "…", "device_id": "<uuid>", "device_key": "pdx-…",
  "pending_jobs": [ { "id": "…", "job_type": "status_request", "payload": {}, "created_at": "…" } ] }
```

`pending_jobs` are queued `sync_jobs` for this device (e.g. dashboard
*Request status*). They are **not claimed** by the heartbeat — the agent
has not acknowledged them. An acknowledge protocol is future work; until
then the dashboard honestly shows them as queued.

Errors: `401 unauthorized`, `403 revoked`, `413` over 32 KB.

## 5. Cloud file sync (replaces direct-to-Storage)

The proposal's direct PUT to `/storage/v1/object/shared-files/{device_id}/…`
with a Bearer device token **cannot work**: Storage RLS authorises by
`auth.uid()`, which an opaque device token does not provide. Ratified flow
(signed URLs, service-role issued, ≤10 min):

1. `POST /functions/v1/issue-signed-url {mode:"upload", filename:"notes.txt"}`
   → `{path, signed_url, token}`. Path is server-built inside the device's
   own prefix; the agent cannot choose or escape it.
2. Agent PUTs the file bytes to `signed_url` (stdlib urllib is enough).
3. `POST /functions/v1/file-upsert {client_event_id:"<queue event uuid>",
   idempotency_key:"pdx-…:notes.txt:<sha256>", relative_path:"notes.txt",
   storage_path:"<step-1 path>", size_bytes:123, sha256:"…"}`
   → `201/200 {event_id, file_id, version}`; duplicate retries return the
   original result with `duplicate:true`; missing/mismatched object → `422`.
   Optional explicit mode `{file_id, base_version}` returns `409 conflict`
   when the server version moved on.
4. `POST /functions/v1/sync-report {client_event_id, status:"completed"|"failed",
   error}` — conditional transition; cannot overwrite `completed`/`conflict`.
   `done` is accepted as an alias of `completed`; `last_error` alias of `error`.
5. Download: `POST /functions/v1/issue-signed-url {mode:"download",
   file_id}` → `{signed_url, expires_in:600}`; agent downloads, verifies
   sha256, applies Session-2 conflict rules locally
   (`*.conflict-<random>` preserved, never silent overwrite).

Cloud file identity is the relative path. Concurrent edits: last accepted
`file-upsert` becomes the new cloud version (old object cleaned up);
receiving devices detect sha mismatch on scan/pull and preserve conflicts
locally per existing Session-2 rules. `version` increments per update.

Dashboard (Devices section) lists `pdx_files` + recent `pdx_sync_events`
with real errors, and downloads via owner signed URLs. If the migration is
not yet applied to a project, the dashboard shows that honestly and keeps
working (tolerant load) instead of breaking.

## 6. Agent changes — IMPLEMENTED in this repo (v0.3.0)

Implemented in `device-agents/shared/agent.py` (based on Session-2 v0.2.0
from PerJarvis `main`, incl. its seq/nonce heartbeat) and verified by
`device-agents/shared/test_agent_mock.py` (mock backend, full
register→heartbeat→scan→signed sync-cloud flow). Identity/config layout
unchanged. Still to do on each phone, with the owner's presence:
copy the new agent, set `backend_url`+`publishable_key`, generate a
dashboard code, run `register --code …`, then `heartbeat`/`sync-cloud`.

1. Add `register --code <code>`: POST §2 body with the publishable key only;
   save returned `device_token` (and `device_key` if generated) into the
   existing config. Print node uuid + key for the user.
2. `heartbeat`: **unchanged** — already speaks the ratified protocol.
3. `sync-cloud`: replace the direct Storage PUT with §5 steps 1–3
   (skip events whose local sha no longer matches, as today). Mark locally
   `done` only after `file-upsert` succeeds; on `422/409/5xx` mark `failed`
   with the server message (existing backoff applies). Optionally report
   download-side outcomes with `sync-report`.
4. Keep: shared-folder-only scope, persistent queue, dedupe keys, conflict
   preservation, honest local-only messages when `backend_url` is unset.

## 7. Jio box notes (protocol B, adapted + verified 2026-12-13)

`jio-device/agent/heartbeat.py` now speaks canonical **B**: `enroll
--code <16-hex>` POSTs `/api/devices/enroll` (UUID `deviceKey`
generated once + persisted), stores `{backend_url, device_id,
device_key, device_token}` in `/sdcard/pdx_device.json` (mode 600,
never in repo/chat); heartbeats POST the exact B body
(`batteryPercent:null` — no Termux:API on the box — storage/memory
bytes, `cpuArch`, `networkState` wifi/ethernet detected, `osVersion`,
`agentVersion`) with Bearer token, ≥60s loop, 429 backoff. The box was
already B-enrolled on the server side when this agent landed: verified
live via SSH — first call `429` (rate window), then
`HTTP 200 {"accepted":true,...}`; a `--loop 60` background process was
left running (log `/sdcard/pdx/heartbeat.log`). LAN `:8000` file drop
stays separate (B has no file transfer). The box is an optional node;
phones + cloud work with it off.

## 8. Deployment checklist (operator, live `perjarvis` project)

Not done from the Session-1 dev PC (no project credentials there) — run
with the project's authorized access, in order:

1. Apply `20261213120000_pdx_device_pairing.sql` (Supabase SQL editor /
   `supabase db push` / integration). Existing migrations untouched.
2. Deploy functions: `supabase functions deploy register-device
   device-heartbeat issue-signed-url file-upsert sync-report`
   (`verify_jwt=false` comes from `backend/supabase/config.toml`).
3. Deploy dashboard from this branch (Vercel root `dashboard/`); pairing
   panel activates automatically once step 1 is applied.
4. Smoke test: generate a code → register one phone (§6) → heartbeat
   appears in dashboard → drop a file in the shared folder → `scan` +
   `sync-cloud` → file + `completed` event visible in dashboard.
5. Set Supabase Auth Site URL/redirect allowlist to the real deployment
   URL when leaving localhost (pre-existing TODO in README).
