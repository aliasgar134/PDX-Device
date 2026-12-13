# Jio JMSC200A — PDX compatibility assessment

Inspected and tested live on 2026-12-12 (Session 1, this PC via ADB).
Serial RNOSBLKGE076154. All statements below are measured, not assumed.

## Measured specs
| Item | Measured value |
|---|---|
| Model / device | JMSC200A / MSTB, brand Jio, manufacturer SDMC (Skyworth vendor key) |
| Android | 11 (API 30), build JioSTB-JMSC200A-25.1.9, security patch 2024-02-05 |
| CPU userland | **armeabi-v7a only** (32-bit; no arm64) |
| RAM | 2,038,564 KB (~2 GB); ~763 MB free/cached at idle after cleanup |
| Storage | 24 GB volume; ~22 GB free |
| Display | 1920×1080 @ 320 dpi (current mode) |
| Network | Wi-Fi (802.11n/ac class, currently Airtel AP, 192.168.1.250 DHCP) + 100 Mbps Ethernet (Realtek) |
| Apps | Projectivy Launcher 4.74 default HOME; DuckDuckGo, SmartTube, Termux, Lemuroid installed; microG core + vending stub (not real GMS) |
| Root / bootloader | No root (shell uid 2000); bootloader locked; confirmed via `setprop persist.*` denied, no su |

## What provably works today
- **Network ADB :5555**: authorized from PC, persisted across reboot and
  across Ethernet-lab → home-Wi-Fi move (no re-prompt). Commands proven:
  shell, input keyevents/taps/swipe/text, screencap (3.3 MB PNG),
  pm disable/install, sleep (223) / wake (26 — 224 unreliable here).
- **Sideloading**: `adb install` works (package verifier disabled by setup,
  REQUEST_INSTALL_PACKAGES granted to stores — now removed per user choice;
  PC-side ADB install remains the path).
- **Termux + Python**: Termux installed; `pkg install python` succeeded;
  `python -m http.server 8000` serving /sdcard verified HTTP 200 from PC.
- **Direct boot**: after Jio launcher/FOTA/TR-069 disabled, boot lands on
  Projectivy (verified via dumpsys after reboot). Firmware logo splash
  itself is in the read-only system partition and cannot be removed
  without root/bootloader work (not attempted — brick/DRM risk).
- **AdGuard Private DNS** (DoT) validated at system level.

## Limits that shape PDX planning
- **No Docker, no Linux services** in the normal sense; Termux is the
  only practical always-on-ish runtime, and long-term background
  reliability on a 2 GB TV box (LMK kills, Doze) is **untested beyond
  session-length use**. Do not make phones depend on the box.
- **No real GMS**: only microG stub. Google-dependent apps are unreliable;
  browser (DuckDuckGo) is the web path.
- **32-bit only**: many modern APKs (ChatGPT current, Gemini app, current
  Chrome) have no armeabi-v7a build or fail device checks — "App not
  supported" observed. Plan web-first for such services.
- **Cold power-on**: no Wake-on-Wi-Fi/WoL found; wake-from-sleep via ADB
  works while Wi-Fi stays up (sleep policy set to never-sleep).

## Recommended PDX roles (phased)
1. **Now (already true)**: big-screen display node — open the Vercel
   dashboard in DuckDuckGo/Projectivy when wanted. No dependency.
2. **Next (test carefully)**: Termux agent — HTTPS heartbeat to Edge
   Functions + optional shared-folder sync, auto-start via Termux:Boot or
   Projectivy boot-launch (both to be tested, incl. reboot recovery).
3. **Later only if proven**: LAN relay for internet-independent sync.
   Requires multi-hour reliability testing first. Cloud sync (phones ↔
   Supabase) must work fully with the Jio box switched off.

## Protocol B live test (2026-12-13, Session 2 + owner present)

- `jio-device/agent/heartbeat.py` adapted to canonical protocol B
  (PerJarvis `/api/devices/enroll` + `/api/devices/heartbeat`), branch
  `jio/protocol-b-heartbeat`. Protocol A Edge Functions remain dormant.
- Box enrolled from Termux via SSH: deviceId
  `49fc018a-0a7a-4138-ace4-1233623d2059`, first heartbeat HTTP 200
  `fulfilledStatusRequests:0`. Loop (`--loop 60`, nohup) verified beating
  every ~60s after SSH disconnect (log `/sdcard/pdx/heartbeat.log`).
- Dashboard (PerJarvis) Overview: "Registered devices 3, 3 recently
  online" — Jio JMSC200A (PDX box) + honor + redmi8a.
- **Reboot persistence still pending:** Termux:Boot is not installed on
  the box; after a reboot the loop must be restarted manually
  (`sh /sdcard/pdx/pdx-setup.sh` for SSH, then the loop command) until
  a boot hook is installed/tested. Do not claim unattended reboot
  recovery for the box yet.
- Token storage: `/sdcard/pdx_device.json` (mode 0600 best-effort on
  shared storage); never commit it (see `.gitignore`).

## Security note
ADB :5555 on the home LAN means any device already on the trusted LAN
with an authorized key can control the box. Keep it on the home Wi-Fi
(not guest), and keep relay/agent credentials per-device as in SECURITY.md.

## TV Bro (browser) - installed 2026-12-13
- Package: `com.phlox.tvwebbrowser.gecko` (bundled GeckoView build, so it does
  not depend on the box's old system WebView).
- Version: v3.2.0 (`armeabi-v7a` asset, matching `ro.product.cpu.abi`).
- Source: official GitHub release `truefedex/tv-bro` only; no mirror APKs.
- Ali launcher remains the resolved HOME activity (`cmd package
  resolve-activity ... android.intent.category.HOME` -> `com.ali.launcher`).
- Verified: launches to its home tiles; focused address field accepts text
  from the Jarvis `type <words>` route.
