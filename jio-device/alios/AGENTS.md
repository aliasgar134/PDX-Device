# AGENTS.md — working brief for AI agents

You are working on **AliOS**, a private, Apple-style launcher for the owner's S905X Android TV
box. The owner is not a developer; this box is their daily driver. Optimise for polish and
reliability, not for shipping lots of half-working features.

Read this whole file before changing code. `docs/DEVICE_RUNBOOK.md` has the long field history;
`docs/ARCHITECTURE.md` maps every source file.

---

## 1. The product

The TV should feel like an Apple device:

```
hello (handwritten, one time)
   └─ swipe up / OK
        └─ cold start only: Apple-logo boot → sign-in card
             └─ desktop (glass cards, dock, IST clock)
                  ├─ launchpad (type-to-search app grid)
                  ├─ Apple menu + Control Centre
                  ├─ built-in apps: Calculator, Notes, Weather, Focus, Terminal, Cast
                  ├─ optional `/code` phone page → trusted PC/server (text only; live policy verification required)
                  └─ screensaver (ambient clock, visible in the phone live view)
```

The phone is the second half of the product: `http://<tv>:8090`, PIN **5253** — live view,
mousepad, D-pad, keyboard, app launcher, APK install, TV power/audio.

---

## 2. Non-negotiables

- **Never flash the box, change the ROM, or factory reset it.** AliOS is a normal app.
- **Keep the stock launcher installed and selectable.** Settings → Home switches between Golden
  Gate and the classic home; the system Home picker must always be able to go back to stock.
- **Root is for specific features only:** the phone remote lane, input injection, screen/audio
  capture, TV power, the mouse-wheel bridge, cache cleaning and APK installs. Do not add new root
  use without a reason.
- **Never remove or disable system apps.** `com.adups.fota` (suspected vendor spyware) needs the
  owner's explicit approval first.
- **Never change the signing key.** `keystore/alios.keystore` (alias `alios`, passwords `android`)
  is the update key; a new key means `INSTALL_FAILED_UPDATE_INCOMPATIBLE` and losing all data.
- Keep the phone PIN `5253` and LAN-only operation unless the owner asks otherwise. No telemetry.
  The explicitly requested private APK catalog may use Vercel/Supabase for release metadata and
  signed/direct APK storage only; never expose TV Terminal/root/shell/file browsing or proxy APK bytes.
- OpenCode runs only on a trusted PC/server. AliOS `/code` sends text only, requires a singleton wildcard-deny session rule and per-prompt recheck, and must stay disconnected until the owner verifies enforcement on the exact server/version. Never put its credentials or tool/shell/file routes on the phone or in cloud APIs.
- Keep every Java source file **UTF-8**. The build passes `-encoding UTF-8`.

---

## 3. Where things stand (handoff, 2026-10-20)

- Base version: **0.8.0**, versionCode **9**. 0.9.0 source is in progress at versionCode **10**;
  the 0.9.0 APK has not yet been built or verified on the TV. See `TESTPLAN.md` for pending checks.
- The TV was running **0.7.0** (code 7) when it went offline. 0.8.0 has **not** been deployed or
  verified on the device yet.
- The source already contains: six recent-app tiles, crisp centred boot logo, cinematic login,
  desktop entrance/sheen, Terminal (root console + editor), phone live-view mousepad + D-pad,
  real-metrics tap mapping, nav-bar-safe layout, Settings scroll fix, hello-off startup fix, and
  boot/login restricted to cold starts.
- Box: `192.168.31.253` · Android 6.0.1 / API 23 · armeabi-v7a · 1920×1080 @ 240 dpi · root via SU.

---

## 4. Repo map

| Path | Purpose |
|------|---------|
| `launcher/src/com/alios/launcher/` | All launcher Java (see `docs/ARCHITECTURE.md`) |
| `launcher/res/` | Icons, wallpapers, embedded cast APK |
| `launcher/tools/Artwork.java` | Generates `icon.png` / `banner.png` at build time |
| `apps/cast/` | Phone screen-cast sender (bundled into the launcher) |
| `apps/bridge/` | On-TV recovery app: **Fix ADB**, reboot |
| `web/` | Private owner APK library and Vercel functions; APK bytes transfer directly to Supabase Storage |
| `supabase/migrations/` | Private release catalogue, short-lived allowlisted command, rate-limit and audit schema |
| `DEPLOY.md` | Cloud setup and owner-side deployment gates; no current cloud project/URL is established |
| `scripts/build-launcher.ps1` | aapt2 → javac → d8 → zipalign → apksigner |
| `scripts/deploy.ps1` | adb push + root `pm install` + restart |
| `scripts/deploy-http.ps1` | same over the phone-remote API (no adb) |
| `scripts/remote.ps1` | PC driver for the phone-remote API |
| `scripts/serve-apk.ps1` | LAN file server for APKs |
| `toolchain.ps1` | SDK/JDK/device/signing config (dot-sourced) |
| `toolchain.local.ps1` | Your machine's paths — **gitignored** |
| `keystore/alios.keystore` | Signing key — **never publish** |

---

## 5. Build

Requirements: Windows + PowerShell 5.1, JDK 17, Android SDK build-tools **34.0.0**, platform
**android-23**. No Gradle, no AndroidX, no external libraries.

```powershell
copy toolchain.local.ps1.example toolchain.local.ps1
# edit SDK / JDK / adb paths

powershell -ExecutionPolicy Bypass -File scripts\build-launcher.ps1
# -> launcher\out\AliOS-<version>.apk
```

- The version comes from `launcher/AndroidManifest.xml`.
- The launcher embeds the newest build from `apps/cast/out/` at
  `launcher/res/raw/alios_cast.apk`; rebuild the cast app first if you changed it.
- `apps/bridge` builds with `scripts\build-bridge.ps1`.

---

## 6. Deploy and verify

### 6.1 adb lane (preferred)

```powershell
powershell -ExecutionPolicy Bypass -File scripts\deploy.ps1 -Build -Shots
```

It connects to `192.168.31.253:5555`, pushes to `/data/local/tmp/alios-update.apk`, runs
`su -c 'pm install -r -d ...'`, force-stops and restarts AliOS, then saves `shots/after-deploy.png`.

- **The box must be awake.** In standby, adb reports `device offline` even though ping answers.
  Ask the owner to press a key on the TV remote.
- If adb is `offline` while TCP 5555 is open, adbd is wedged: use the **AliOS Bridge** app on the
  TV → **Fix ADB**, or reboot.
- `scripts\watch-deploy.ps1 -Minutes 60` waits for adb to come back and then deploys.

### 6.2 HTTP lane (no adb)

```powershell
powershell -ExecutionPolicy Bypass -File scripts\deploy-http.ps1
```

Pairs with the PIN, uploads to `/api/install`, hits `/api/restart`, then verifies `/api/version`.
Use it when adb is wedged but the launcher is responsive.

### 6.3 Drive and screenshot from the PC

```powershell
powershell -ExecutionPolicy Bypass -File scripts\remote.ps1 -Ping
powershell -ExecutionPolicy Bypass -File scripts\remote.ps1 -Key 66
powershell -ExecutionPolicy Bypass -File scripts\remote.ps1 -Swipe "0.5,0.86,0.5,0.24,260"
powershell -ExecutionPolicy Bypass -File scripts\remote.ps1 -Tap "0.02,0.03" -Shot apple-menu
powershell -ExecutionPolicy Bypass -File scripts\remote.ps1 -Type "hello"
```

### 6.4 Verification checklist (do this after every deploy)

1. Cold start: hello draws → swipe/OK → crisp, centred Apple logo → login card → desktop.
2. Desktop: no overlap; greeting card shows up to 6 recents; Quick rows work.
3. Apple menu: every row opens the right panel, no text hidden behind the header.
4. Settings: no row overlaps the title; scrolling starts at the top.
5. Launchpad: opens, search works, apps launch, Back returns.
6. Focus Timer: starts, minimise/restore, completion chime.
7. Screensaver: preview always shows a 12-hour clock with AM/PM, independent of the desktop clock setting; any key dismisses.
8. Phone live view: mousepad moves a visible cursor; D-pad steps the selection; keys work.
9. Cast: `http://<tv>:8090/cast.apk` installs; phone frames appear; landscape fills on rotation.
10. APK install from the phone: pick an APK → pm output → app appears in AliOS.

---

## 7. Device facts and traps

### Display and layout
- 1920×1080 at density 240 (1.5×); the system nav bar takes **72 px**, so the app window is
  **1920×1008**. Do not draw interactive content under y≈1008 (1080 space).
- `applyImmersive()` intentionally uses only `LAYOUT_STABLE | FULLSCREEN`. Hiding the nav bar
  caused the dock and sheets to slide underneath it. Keep the window inset.
- `getResources().getDisplayMetrics()` reports height **1008** (app area). For anything mapping
  screen coordinates (taps, pointer overlays), use `getRealMetrics()` (**1080**). Regressing this
  makes every phone tap land ~7 % high.
- All custom UI is drawn in `onDraw`; use the `dp()` helpers, never raw pixels.

### adb and root
- adb is not on PATH on the original machine: it lives in `AliOS/tools/scrcpy/adb.exe`; point
  `toolchain.local.ps1` at it.
- `svc power stayon true` before installing — sleeping mid-push wedges adbd.
- `su -c pm install` from inside the launcher historically returned no stdout (environment).
  The HTTP installer copies uploads to `/data/local/tmp` and installs from there; keep that.
- Root shell: the launcher keeps **one persistent `su` session** (`rootShell` / `rootOut`).
  Child processes started with `su -c "... &"` are killed when that su exits.
- `pgrep -f alios-wheel.sh` matches itself — use the `[a]lios-wheel.sh` bracket trick.

### Input quirks
- adb taps sometimes only focus a control. Press ENTER after tapping; install dialogs often need
  **ENTER then RIGHT+ENTER**.
- `input tap` / `input swipe` use absolute 1080-space coordinates.
- `input text` is ASCII-only: avoid `'`, send spaces as `%s`. `/api/type` sanitises input.
- FileBrowser opens folders on a double-tap.
- `/api/launch` only accepts packages AliOS knows about. Terminal is a synthetic entry so it can
  be launched from the phone; add the same kind of entry when exposing new built-ins.

### Encoding and files
- Java files are UTF-8, but on the original machine PowerShell 5.1 `Get-Content -Raw` /
  `Set-Content` corrupts UTF-8. Use the editor tooling, or .NET
  `ReadAllText` / `WriteAllText(..., UTF8Encoding(false))`.
- The shell console may display `·`/`…` as `A?`; check codepoints before "fixing" mojibake.

### Time, power, media
- Timezone is `Asia/Kolkata`, `auto_time_zone 0`; the clock follows system time.
- This ROM never fires the system Daydream; the screensaver is the in-app `AmbientView`.
- Android 6 `MediaProjection` cannot capture audio. Phone→TV audio is impossible; do not promise it.
- `/api/tvaudio` is experimental and returns 501 when `tinycap` is missing on the ROM.

### Network
- Phone remote: port **8090**, PIN **5253**, five failed attempts trigger an exponentially increasing delay (capped at 16 minutes), per-IP/per-endpoint limits, 24 h HttpOnly cookie. Source changes require device validation.
- The Bridge recovery app is on-screen only. Its unauthenticated LAN root-command lane was removed; do not reintroduce a network shell endpoint.

---

## 8. Code conventions

- Java 8 source level, no AndroidX, no third-party libraries, no native code.
- Screens are custom `View`s that draw everything with `Canvas`/`Paint`; keep the existing
  `dp()`, `text()`, `glass()` helpers and the Apple-ish palette (`Palette`).
- Motion: honour `prefs.motion` (0 full, 1 reduced, 2 off). Use `SystemClock.uptimeMillis()` and
  `postInvalidateOnAnimation()`; avoid allocating in `onDraw`.
- Preferences go through `Prefs` (file `alios_prefs`). Existing keys include: `theme`, `accent`,
  `text_size`, `motion`, `clock24`, `play_hello`, `golden`, `gw_wall`, `wheel_fix`, `remote`,
  `screensaver_min`, `user_name`, `cast_fill`, `focus_*`, `crashes`, `last_error`.
- Wrap fragile UI actions in `Guard.run(...)`; it records `last_error` instead of crashing.
- All show/hide of overlays must go through the existing mode switch so focus and Back behave.
- Never hardcode the version in UI or API text: use `appVersion()` / `PackageManager`.

---

## 9. Version bump checklist

1. `launcher/AndroidManifest.xml`: `versionCode` +1, `versionName` to the new number.
2. `scripts\build-launcher.ps1` (verifies signing + badging).
3. Deploy and run the checklist in §6.4.
4. Add a `docs/CHANGELOG.md` entry.
5. If behaviour changed for the owner, update the Settings labels and the phone page copy.

---

## 10. HTTP API (launcher, port 8090)

| Method | Path | Notes |
|--------|------|-------|
| GET | `/` or `/code` | Phone remote page; `/code` opens the text-only OpenCode tab |
| GET | `/api/code/status` | Paired-phone status only; no server credentials or session IDs |
| GET | `/cast.apk` | Bundled cast app, public (no PIN) |
| GET | `/api/ping` | `{ok, app, v}` — liveness |
| GET | `/api/version` | Installed `versionName` |
| POST | `/api/pin` | `pin=5253` → sets auth cookie |
| GET | `/api/screen?w=&q=` | JPEG screenshot (root) |
| GET | `/api/stream?...` | MJPEG live view (root) |
| POST | `/api/code/message` | Paired-phone text prompt (≤2,000 decoded characters; rate-limited); no commands/tools |
| POST | `/api/key` | `key=<keycode>` (allow-listed) |
| POST | `/api/text` | `text=`, `enter=1` (≤80 chars) |
| POST | `/api/type` | `text=`, `enter=1` (≤200 chars) |
| POST | `/api/touch` | `type=tap\|long\|swipe`, `nx,ny[,nx2,ny2,ms]` (0..1) |
| POST | `/api/mouse` | `dx,dy` or `click=1` / `right=1` / `back=1` |
| POST | `/api/launch` | `package=<AliOS-known package>` |
| POST | `/api/install` | raw APK body (used by `deploy-http.ps1`) |
| GET | `/api/localapks` | APKs found on the TV |
| POST | `/api/install_local` | `path=/sdcard/...apk` |
| POST | `/api/clean` | wipe app caches |
| POST | `/api/close_all` | close background apps |
| POST | `/api/power` | `mode=sleep\|wake` |
| POST | `/api/restart` | restart AliOS |
| GET | `/api/state` | JSON snapshot for the phone UI |
| POST | `/api/cast/frame` | phone cast JPEG upload |
| GET | `/api/tvaudio` | 5 s WAV via `tinycap`, else 501 |

All API routes except `/api/ping` and `/api/version` require the PIN cookie. `/` and `/code` only serve the static remote HTML; protected APIs still require pairing.

---

## 11. Remaining release gates / known limits

1. Build/sign/install the 0.9.0 candidate with the owner's Windows/JDK/Android SDK toolchain; no APK is present in this checkout.
2. Owner must verify the exact OpenCode server/version denies every tool call before enabling the optional `/code` client; no server was available during implementation.
3. Physical-TV visual/regression checks for Focus, Notes, Weather, startup/closing, connectivity, and 1008 px layout remain pending; see `TESTPLAN.md`.
4. The PC viewer (`scrcpy`) is owner-side and not included in this repository.
5. Cast is intentionally ~8–10 fps JPEG; Android 6 MediaProjection cannot capture phone audio.
6. Cloud source is committed but has no owner-created Vercel/Supabase projects, deployment, URL, or database execution.
7. The Bridge app is on-screen only; never restore its removed unauthenticated network root-command endpoint.

---

## 12. Working with the owner

- They describe things visually and expect the result to look "Apple" without being told which
  pixels to move. When they say "fix the overlap", find every similar overlap, not just the one
  in the screenshot.
- They want the agent to act, not to produce plans. Ask only before destructive or irreversible
  actions (uninstalling, removing system apps, changing keys).
- Keep replies short, concrete and free of jargon; show a screenshot or a version number as proof.
- Every change should be deployable to the TV with the scripts above and reversible by
  uninstalling AliOS.
