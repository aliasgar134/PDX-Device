# PDX-Device — device backend, phone agents & Ali Launcher

Separate from the **JARVIS** repo (`aliasgar134/PerJarvis`, dashboard core).
This repo owns everything that talks *to* devices: Supabase pairing /
device-token backend (Edge Functions + additive migration), the Termux
phone agent, the Jio-box heartbeat agent, and the owned **Ali Launcher**
for the Jio JMSC200A. The Jarvis dashboard itself stays in PerJarvis; the
small Devices-section patch that connects it lives in
`dashboard-integration/` as an apply-able `.patch`.

> Cloud is the source of truth (phones work with the Jio box off);
> no Supabase secret/service-role key ever reaches a phone, the browser,
> or this repo — devices hold only their own revocable token.

## Contents

| Path | What |
|---|---|
| `backend/supabase/migrations/20261213120000_pdx_device_pairing.sql` | Additive `pdx_*` tables + `shared-files` bucket + service-role RPCs on top of the JARVIS core schema (`device_nodes` etc.) |
| `backend/supabase/functions/` | `register-device`, `device-heartbeat`, `issue-signed-url`, `file-upsert`, `sync-report` (+ shared dual-protocol auth) |
| `backend/supabase/config.toml` | `verify_jwt=false` for device functions (per-device tokens, not user JWTs) |
| `device-agents/shared/agent.py` | Termux phone agent v0.3.0 (Session-2 v0.2 base + ratified `register` + signed-URL `sync-cloud`). **Note:** owner decision 2026-12-13 — canonical phone protocol is PerJarvis B (`/api/devices/enroll`, Session-2 agent on its branch); this agent implements protocol A (see docs banner) |
| `device-agents/shared/test_agent_mock.py` | Self-contained mock-backend end-to-end test (`python3 test_agent_mock.py`) |
| `jio-device/ali-launcher/` | Owned Android TV launcher (pure Java, editable `ROWS`); `build-apk.ps1` = Gradle-free APK build, verified on the real JMSC200A |
| `jio-device/agent/heartbeat.py` | Jio-box Termux agent for protocol **B** (`enroll` + `/api/devices/heartbeat`, ≥60s loop, 429 backoff) — box enrolled & verified `200 accepted` 2026-12-13 |
| `dashboard-integration/` | `jarvis-dashboard-devices.patch` for PerJarvis `dashboard/components/jarvis-app.tsx` |
| `docs/PDX_DEVICE_API.md` | **Ratified contract** + live deployment checklist (§8) |

## Prerequisite (existing live project `perjarvis`)

The JARVIS core migrations from PerJarvis (`pdx_connection_check`,
`jarvis_core`, `jarvis_ai_budget`) are already applied there and are
**not** duplicated here. This repo's migration assumes
`device_nodes`/`device_heartbeats`/`sync_jobs` exist.

## Deploy (live project — operator step, see docs §8)

1. Apply `20261213120000_pdx_device_pairing.sql` (Supabase SQL editor /
   `supabase db push` / authorized integration).
2. `supabase functions deploy register-device device-heartbeat issue-signed-url file-upsert sync-report`
3. Apply `dashboard-integration/jarvis-dashboard-devices.patch` in
   PerJarvis and deploy its dashboard (root `dashboard/`).
4. Phone: copy `agent.py`, set `backend_url` + `publishable_key`,
   dashboard-generate a code, run `register --code …`, then
   `heartbeat` / `scan` / `sync-cloud`.
5. Jio box: register likewise, save credentials to `/sdcard/pdx_device.json`.

Until steps 1–2 are done on the live project, agents stay in honest
LAN/local-queue mode (no fake cloud success) — the dashboard patch is
tolerant of the tables being absent.

## Status

- **Canonical phone protocol (owner decision 2026-12-13): B** — PerJarvis
  dashboard `/api/devices/enroll` + `/api/devices/heartbeat` with the
  Session-2 agent. This repo's Edge Functions (protocol A) remain for the
  Jio heartbeat path / as documented alternative — see the banner in
  `docs/PDX_DEVICE_API.md`. The dashboard patch in `dashboard-integration/`
  was written against protocol A tables and must be re-checked against
  canonical B before applying to current PerJarvis `main` (which has moved
  since: enroll/heartbeat/pair routes, diagnostics, file routes).
- Backend + dashboard patch: built and verified locally
  (`npm ci`/typecheck/6-6 tests/`next build` on the PerJarvis side).
- Agent v0.3.0: mock end-to-end test passes.
- Ali Launcher: APK built, installed and verified on the real JMSC200A
  (rows, focus, tile launch); set as default HOME 2026-12-13
  (rollback: `adb shell cmd package set-home-activity com.spocky.projengmenu/.ui.home.MainActivity`).
- **Not yet applied to the live Supabase project** from the dev PC
  (no project credentials there) — operator checklist in
  `docs/PDX_DEVICE_API.md` §8.
