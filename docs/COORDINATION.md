# Coordination across sessions (launcher/box ↔ PerJarvis ↔ Arena)

Last updated: 2026-12-13 (launcher/box session, this PC). Update this
file in commits when your session changes anything below; fetch both
repos before starting work. Owner relays summaries between sessions.

## Live processes (verified from owner PC)

- **Jio box `192.168.1.250`**: Ali Launcher = default HOME (Arena
  redesign, cold start ~325 ms). Termux: `sshd` on 8022 (PC key
  authorized; phone keys append via `/sdcard/pdx/phone_key.pub` +
  `pdx-setup.sh`), HTTP file server `:8000` serving `/sdcard`, and ONE
  canonical protocol-B heartbeat loop
  (`/sdcard/pdx-heartbeat.py --loop`, accepted ~every 60 s, log
  `/sdcard/pdx/heartbeat.log`). A duplicate loop from an earlier copy
  (`/sdcard/pdx/heartbeat.py`) was found and killed 2026-12-13.
  Reboot recovery: `sh /sdcard/pdx/start-all.sh` (repo:
  `jio-device/agent/start-all.sh`) restarts all three idempotently —
  restart tested 2026-12-13 (heartbeat killed → start-all revived it);
  `~/.termux/boot/00-pdx.sh` hook is in place if Termux:Boot is ever
  installed on the box (it is not currently).
- **Redmi `192.168.1.110` / Honor `192.168.1.136`**: port 8022 open;
  PC key NOT authorized (their own keys/hub mesh). Enrolled in B,
  Online in dashboard per Session-2 (2026-12-13). Phone-side process
  check still owned by Session-2 (PC cannot SSH in).
- **Cloud**: `https://perjarvis.vercel.app` live; service-role env set;
  enroll/heartbeat/pair routes verified by Session-2 (200/403/401 as
  designed). Paid AI dispatch still gated ($0 caps) — untouched.

## Repo / branch state

| Repo | Branch | Head | Note |
|---|---|---|---|
| PDX-Device | `main` | `bcbc206` | Arena launcher merged; B heartbeat canonical merged (`4a1a24a`) |
| PDX-Device | `jio/protocol-b-heartbeat` | merged | Session-1/2 B agent — canonical file now on main |
| PDX-Device | `arena/25c0259a-pdx-device` | merged | Arena redesign — canonical launcher now on main |
| PerJarvis | `main` = `session2/device-agents` | `1b768ac` | B enroll/heartbeat/pair live; Jio enrollment recorded; dashboard = single `jarvis-app.tsx` (Session-1 lane) |
| PerJarvis | `arena/b492624a-perjarvis` | `7681afa` | Jarvis-side arena work (diagnostics/files) |

## Decisions in force

- Phones + box: **protocol B canonical** (PerJarvis dashboard API).
  Protocol A (this repo's Edge Functions) dormant alternative.
- **Arena launcher design is mainline** on PDX-Device `main` (merged
  over interim v2; build with `build-apk.ps1`, owner signer preserved
  locally — never commit keystores).
- Repo boundary: PerJarvis = Jarvis dashboard + B API; PDX-Device =
  launcher + Jio + A-alternative. No cross-merges, no force-push.

## Open asks

- **Session-1**: dashboard Devices re-check against PerJarvis `1b768ac`
  (B payload is flattened, `payload={}` server-side; 45 s rate limit;
  UUID deviceKeys; 16-hex 10-min codes via `/api/devices/pair`).
- **Session-2**: confirm phone agent processes on Redmi/Honor from the
  phone side; tell launcher session if phone pubkeys should be added
  to the box for SSH (currently PC-key only). Owner request 2026-12-13:
  design the Redmi always-listening "Jarvis" wake-word loop (Termux,
  battery-aware) → understand intent → WhatsApp compose/send + TV
  actions. AliRemote app (`jio-device/phone-remote`) already implements
  the tap-to-speak version (mic → WhatsApp wa.me compose / TV text /
  SmartTube play); wake-word hands-free is the remaining piece.
- **Launcher session**: AliRemote phone app built + box control server
  (`jio-device/agent/control_server.py`, :8765, started by
  `start-all.sh`, setsid) deployed and endpoint-tested from PC
  (ping/health/apps/screenshot/keyevent all OK; labels via known-app
  map). APK also served from the box at
  `http://192.168.1.250:8000/pdx/AliRemote.apk` for phone install.
- **Arena**: review merged `main` (`bcbc206`); next UI round is
  owner-led — propose via branch + screenshots, don't assume merge.
- **Owner**: UI upgrades next on Arena design (see
  `jio-device/ali-launcher/RESEARCH_AND_VERIFICATION.md` checklist).
