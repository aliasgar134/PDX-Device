# AliOS — Golden Gate

An Apple-inspired launcher for a rooted **S905X Android TV box** (Android 6.0.1, API 23), plus a
phone remote, a screen-cast receiver, and a recovery bridge. AliOS installs as a normal app:
nothing is flashed, the stock launcher is never removed, and it can always be uninstalled back
to stock.

> **Private repo.** It contains the project signing keystore. Do not make it public and do not
> share the key.

## What it does

- **Hello → swipe up → Golden Gate** — handwritten "hello", a lift-to-enter gesture, a crisp
  Apple-style boot logo, and a cinematic sign-in card.
- **Desktop** — glass greeting card with up to six recent apps, a Quick card, a dock, and a live
  IST clock.
- **Launchpad** — full-screen app grid with type-to-search and staggered motion.
- **Apple menu / Control Centre** — system-style menus: Settings, Sleep, Focus, Notes, Weather,
  Calculator, Terminal, screen mirroring.
- **Built-in apps** — Calculator, Notes, Weather, Focus Timer, Clock/Alarms, Files and Gallery (source implementations; device validation pending), Music (partial source; screen-off audio blocked without unauthorized `WAKE_LOCK`), Terminal (root console + script editor), Cast.
- **Screensaver** — in-app ambient clock with drifting nebulae; it also appears in the phone live
  view. Always 12-hour with AM/PM; the desktop clock independently follows its 12/24-hour setting.
- **Phone remote** — use the LAN URL shown on the TV (the listener tries ports 8090–8098), PIN
  `5253`: live view, mousepad, D-pad, keyboard, app launcher, APK install, TV power and TV audio.
  Source registers `_alios._tcp` on LAN; runtime discovery is untested and QR pairing is pending.
  Some Android 6 clients cannot resolve mDNS hostnames, so use the displayed numeric-IP URL.
- **Phone screen → TV** — bundled JPEG-frame cast app; landscape frames fill the TV edge to edge. Android 6 does not carry phone audio. The requested foreground-service/reconnect/adaptive-bitrate state machine is not implemented.
- **Recovery** — `AliOS Bridge` app plus adb and HTTP deploy scripts.
- **Private APK catalog** — owner-only, read-only release metadata/download links; it does not remotely install APKs or control the TV. The existing TV queue verifies AliOS updates, with a separate owner-confirmed rollback path. Local third-party APK source now requires package-scoped signer trust and explicit details; build/device validation is pending.

## Current implementation limits and pending work

- Focus timer source now persists session fields, uses elapsed real time, accounts streaks by Asia/Kolkata day, and has dependency-free Java test source. The Java test has not run and timer/alarm behavior has not been built or device-tested.
- Clock/Alarms has source for persistent exact alarms, boot/timezone rescheduling, snooze/dismiss and elapsed-realtime timer/stopwatch. Files has source for API-23 permission-gated shared storage, USB roots, metadata, file operations and queue-based APK install. Gallery has source for MediaStore image/video browsing, sampled thumbnails, zoom/pan, sharing, deletion and system video intents. These apps are not built or device-tested; Music has partial source but is unbuilt; guaranteed screen-off playback is blocked without `WAKE_LOCK`, which is not authorized in the current permission scope. The app drawer adds All/Recent/System/Installed filters, search, versions, and confirmed non-system uninstall. A general multi-app cloud Store is **NOT IMPLEMENTED**: the configured read-only catalog exposes AliOS releases only, with no third-party app catalog schema.
- GoldenHome's cards are fixed launcher cards, not user-addable Android widgets. Widget show/hide/reorder and dock reordering/pages are **not implemented**. “Close background apps” is an advisory Android request, not a guaranteed force-stop.
- The web page is a release catalog/dashboard only. It displays upload-byte progress and a client-calculated hash; it does not verify APK bytes/signatures or control the TV. TV source verifies downloads and maintains a queue/history; package-specific local APK trust and self-update recovery are added but not yet built or device-tested.
- The current Cast transport is not a foreground-service/reconnecting adaptive stream. Its TV label reports “NO RECENT FRAME,” not a reconnect attempt. Phone audio is not supported on Android 6.
- LAN NSD advertisement is source-present, but QR pairing is **pending**. Pair with the actual URL and PIN shown on the TV; `alios.local` is not guaranteed by every ROM/network.
- The follow-up Android build and device checks are **pending**; see `BUILD_STATUS.md` and `TESTPLAN.md`.

## Repo layout

| Path | What it is |
|------|------------|
| `launcher/` | The launcher APK source (Java, custom-drawn UI, no AndroidX) |
| `apps/cast/` | Phone screen-cast sender |
| `apps/bridge/` | On-TV recovery app (Fix ADB / reboot) |
| `scripts/` | Build, deploy, remote-control and file-server scripts |
| `keystore/` | Project signing key — **never publish** |
| `docs/` | Architecture, device runbook, changelog |
| `toolchain.ps1` | Shared SDK/JDK/device config, dot-sourced by every script |
| `AGENTS.md` | Working brief for AI agents (read before changing code) |

## Requirements

- Windows 10/11 + PowerShell 5.1
- JDK 17
- Android SDK: **build-tools 34.0.0** and platform **android-23**
- `adb` for the adb deploy lane

No Gradle and no Android Studio project: the build is a small PowerShell script that calls
`aapt2`, `javac`, `d8`, `zipalign` and `apksigner` directly, so it stays fast on modest machines.

## Build

```powershell
copy toolchain.local.ps1.example toolchain.local.ps1   # edit SDK / JDK / adb paths
powershell -ExecutionPolicy Bypass -File scripts\build-launcher.ps1
```

Output: `launcher\out\AliOS-<version>.apk` (version read from `launcher\AndroidManifest.xml`).

Other apps:

```powershell
powershell -ExecutionPolicy Bypass -File scripts\build-cast.ps1     # apps\cast\out\AliOS-Cast-<ver>.apk
powershell -ExecutionPolicy Bypass -File scripts\build-bridge.ps1   # apps\bridge\out\AliOS-Bridge.apk
```

The launcher embeds the newest cast build at `launcher\res\raw\alios_cast.apk` on every build,
so rebuilding the cast app is enough — no manual copy step.

## Deploy

### adb (Wi-Fi)

```powershell
powershell -ExecutionPolicy Bypass -File scripts\deploy.ps1 -Build -Shots
```

This builds, connects, pushes to `/data/local/tmp/alios-update.apk`, runs
`su -c 'pm install -r -d ...'`, force-stops and restarts AliOS, and saves a screenshot to `shots\`.

The box must be awake: in standby, adb reports `device offline` even though ping works. Wake it
with the TV remote and run again.

### HTTP (no adb)

```powershell
powershell -ExecutionPolicy Bypass -File scripts\deploy-http.ps1
```

Requires AliOS 0.7+ on the box. It pairs with the PIN, uploads to `/api/install`, restarts AliOS
and verifies the reported version.

## Phone remote

Open `http://192.168.31.253:8090` on the phone and enter PIN **5253** (permanent).

Tabs: **Screen** (live view, mousepad, D-pad, Back/Home/Menu/volume), **Keyboard**, **Apps**,
**Install**, **System**. `scripts\remote.ps1` drives the same API from a PC.

## Recovery

If adb wedges after standby, open **AliOS Bridge** on the TV and tap **Fix ADB** (or reboot).
Bridge source lives in `apps/bridge`; recovery controls are on-screen only. Its unauthenticated LAN root-command service was removed.

## Docs

- [AGENTS.md](AGENTS.md) — brief for AI agents working on this repo (read first)
- [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) — code map and data flows
- [docs/DEVICE_RUNBOOK.md](docs/DEVICE_RUNBOOK.md) — field notes, quirks and history
- [docs/CHANGELOG.md](docs/CHANGELOG.md)
- [DEPLOY.md](DEPLOY.md) — private Vercel/Supabase APK library setup and owner-side gates
- [OPENCODE.md](OPENCODE.md) — optional TV-to-PC text client, strict restrictions, and required live-verification gate
- [`web/`](web/) — owner-only release catalog; APK bytes transfer directly to private Storage
- [`supabase/migrations/`](supabase/migrations/) — release metadata, short-lived commands and audit schema

The cloud library is source-only until real Vercel/Supabase projects are configured. No production
URL, deployment, credential, or cloud health result is established.

## Security notes

- `keystore\alios.keystore` (alias `alios`, store/key password `android`) must sign every build;
  otherwise the TV rejects updates with `INSTALL_FAILED_UPDATE_INCOMPATIBLE`.
- Root (`su`) is used only for the phone remote lane, TV power, live capture, the wheel/scroll
  bridge, cache cleaning and APK installs. The launcher never modifies or removes system apps.
- The phone remote is LAN-only, PIN-protected (five failed attempts trigger an exponentially
  increasing delay, capped at 16 minutes), rate-limited by IP/endpoint, and uses an HttpOnly
  cookie. Runtime behavior remains pending device validation.
- `com.adups.fota` (suspected vendor spyware) must not be removed or disabled without the owner's
  explicit approval.
