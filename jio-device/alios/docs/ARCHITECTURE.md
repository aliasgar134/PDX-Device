# Architecture

AliOS is a single Android app (`com.alios.launcher`, min/target SDK 23) with three small
companions: a phone cast sender, an on-TV recovery bridge, and the phone web page served by the
launcher. A separate optional `web/` deployment is an owner-only APK catalogue backed by private
Supabase Storage. No Vercel/Supabase project or production URL is currently established. The
Android build has no Gradle, AndroidX, or native code.

## Build pipeline

```
launcher/tools/Artwork.java ──javac──> icon.png / banner.png
launcher/res + AndroidManifest.xml ──aapt2 compile/link──> base.apk + R.java
launcher/src + R.java ──javac (Java 8)──> classes ──d8──> classes.dex
base.apk + classes.dex ──jar──> zipalign ──apksigner (v1+v2)──> AliOS-<version>.apk
```

`scripts/build-launcher.ps1` runs the whole chain and reads the version from the manifest.
`scripts/build-cast.ps1` and `build-bridge.ps1` follow the same pattern for the companion apps.
`build-launcher.ps1` embeds the newest cast APK into `launcher/res/raw/alios_cast.apk`.

## Runtime model

- **Single activity host.** `MainActivity` owns the window, the root `FrameLayout`, the status
  bar, overlays and the HTTP server. It switches between the classic home, `GoldenHome`,
  `HelloView`, `GoldenBoot`, `FocusView`, `CastView` and `CalcView`.
- **Custom canvas UI.** Every AliOS screen is a `View` that draws itself in `onDraw` with
  `Canvas`/`Paint`. There are no XML layouts except the theme. Motion runs on
  `postInvalidateOnAnimation()`; network, root commands and JPEG work run off the UI thread.
- **One persistent root shell.** `MainActivity` keeps `su` open (`rootShell`/`rootOut`) for input
  injection, capture, power, the wheel bridge, cache cleaning and installs. Helper scripts are
  written to the app's files dir and copied to `/data/local/tmp` with mode 755.
- **Preferences and recovery.** `Prefs` wraps `SharedPreferences` (`alios_prefs`). The `clock24` preference
  controls the desktop clock only; the screensaver always uses a 12-hour IST clock with AM/PM.
  `NotesStore` keeps bounded notes in an app-private `AtomicFile` and migrates the legacy preference value.
  `BackupManager` validates versioned settings/Notes backups before restore; exports copied to shared
  storage are unencrypted plaintext and require confirmation. `AliApp` records the last crash and
  reopens the launcher after a fatal exception; after three crashes in ten minutes the launcher falls
  back to the classic safe home. `SelfUpdateRecovery` records the expected AliOS version, signer
  fingerprint and APK SHA-256 before `pm install`; the next launcher process verifies the installed
  package and clears the marker with a success/failure report.
- **APK trust.** `ApkVerifier` checks exact APK bytes, compiled-manifest minSdk, package/version and
  signing-certificate SHA-256. AliOS updates/rollbacks compare only with the installed AliOS signer;
  rollback additionally requires the owner-confirmed path and `pm install -r -d`. Third-party trust
  is stored as package-name → certificate fingerprint in `ApkTrustStore`, never as a global AliOS
  signer. A new package requires an explicit details screen; an installed package update must match
  its own signer. Local APK installs reuse `ApkInstallQueue` and do not alter Cast or the cloud
  catalog protocol.
- **App Library / Store scope.** MainActivity's installed-app drawer supports All/Recent/System/Installed
  filters, name search, installed package version display, and an explicit AliOS confirmation before
  Android's own uninstaller for non-system apps. The owner cloud API is read-only and currently
  exposes AliOS APK releases only; no multi-app catalog schema exists, so a general cloud Store
  with third-party categories/search/recents/version/update listings is NOT IMPLEMENTED. Offline
  installed-app browsing/launch remains local.
- **Clock persistence.** Alarm definitions, next wall-clock epoch, snooze and active ringing IDs are
  committed to a separate private preference file before exact alarms are scheduled. Trigger receivers
  validate the stored trigger timestamp, advance repeats before showing UI, and use `RTC_WAKEUP`;
  boot/time/timezone broadcasts recompute the next local occurrence. Timer and stopwatch use
  `elapsedRealtime()` baselines, periodic durable checkpoints, and a one-way RUNNING→DONE completion
  transaction. Device reboot marks those monotonic chronos interrupted/paused rather than assuming
  uptime continued.
- **Files.** `FileStorageRoots` discovers shared internal storage and mounted volumes exposed by
  `getExternalFilesDirs`; API-23 read/write permission is requested only when Files opens. All
  navigation and mutations are confined by canonical-path checks to the selected volume; no `su`,
  cloud file browser, overwrite, or root-volume delete is used. APK files return to MainActivity for
  the existing trust prompt and serial install queue. USB-volume coverage remains device-dependent.
- **Gallery.** `GalleryActivity` reads image/video metadata from MediaStore and renders fixed-height
  grid tiles; a bounded thumbnail executor and 8 MiB LRU avoid unbounded decode queues/cache growth.
  Image opening uses `GalleryViewerActivity` with dimension-sampled decoding and pinch/pan; video
  playback is delegated to a system viewer Intent. Share grants read access, delete is confirmed,
  and activity/low-memory paths detach and release cached bitmaps. There is no upload or cloud media
  path; API-23 permission, provider/codec and large-image behavior still require device validation.
- **Music.** `MusicActivity` queries local MediaStore audio, filters titles/artists and controls seek
  progress. `MusicService` owns `MediaPlayer`, API-23 foreground notification, legacy audio focus,
  disconnect/noisy-output stop behavior and five-second position persistence for a user-confirmed
  resume after process death. It keeps audio local and does not record/upload. Screen-off playback,
  codec/focus routing and device disconnects require hardware validation; guaranteeing CPU-awake
  playback may require `WAKE_LOCK`, which is not authorized in the current permission scope.

## Launcher source map (`launcher/src/com/alios/launcher/`)

| File | Responsibility |
|------|----------------|
| `MainActivity.java` | Activity host: window/immersive, classic home, overlays and sheets, app discovery and launch, status bar, root shell, HTTP server lifecycle/watchdog, network refresh, cast watcher, idle/screensaver, settings, diagnostics/backup/reset, helpers (wheel/clean), remote actions |
| `NotesStore.java` | App-private, bounded, atomic Notes persistence and one-time legacy migration |
| `BackupManager.java` | Versioned settings/Notes backup creation and bounded, validated restore |
| `GoldenHome.java` | Golden Gate desktop: sampled/recycled wallpaper, six recent-app tiles, Quick card, dock, Apple menu, Control Centre, launchpad, focus handling, cached display/date/geometry and paced motion |
| `GoldenBoot.java` | Cold-start Apple-logo boot (centred vector logo, spotlight, progress line) then the login card (wallpaper, avatar, clock) |
| `HelloView.java` | Handwritten "hello" intro, the "Ali Asgar" signature line, lift-to-enter gesture |
| `FocusView.java` | Full-screen Focus timer: presets, 3D particle ring, quotes, streaks, minimise/restore, chime |
| `ClockActivity.java` | Native Clock UI: alarms, countdown timer, stopwatch and saved laps |
| `ClockAlarmStore.java` / `ClockAlarm.java` | Persistent local-time alarms, repeat-day/DST scheduling, exact RTC_WAKEUP PendingIntents and ringing/snooze state |
| `ClockAlarmReceiver.java` / `ClockRescheduleReceiver.java` / `ClockAlarmService.java` | Alarm validation, boot/time/timezone rescheduling, full-screen delivery, persistent alert audio/vibration |
| `ClockChronoStore.java` / `ClockTimerReceiver.java` | Elapsed-realtime countdown/stopwatch persistence, checkpointing and one-shot timer completion |
| `FileManagerActivity.java` | API-23 runtime-permission shared-storage browser, metadata/sort, open intents and APK handoff to the existing queue |
| `GalleryActivity.java` / `GalleryViewerActivity.java` | MediaStore image/video grid, bounded sampled thumbnails, sorting, zoom/pan viewer, system video Intent, share/delete and bitmap lifecycle |
| `MusicActivity.java` / `MusicService.java` | Local MediaStore search/list, seek/progress, foreground playback notification, audio focus/disconnect handling and resumable position persistence |
| `FileStorageRoots.java` / `StorageFileOps.java` | Mounted-volume discovery, `StatFs` totals and root-confined copy/move/rename/delete operations |
| `SharedFileProvider.java` | Read-only content URIs with temporary read grants for Files open Intents |
| `AmbientView.java` | In-app screensaver: starfield/nebulae, always-12-hour IST clock with AM/PM, date, owner name; honors reduced/off motion |
| `AmbientDream.java` | Optional system `DreamService` wrapper; 12-hour IST time with AM/PM (this ROM rarely fires it) |
| `CalcView.java` | Calculator with canvas keypad and key handling |
| `CastView.java` | Phone-cast surface: AUTO/FIT fill, minimise, LIVE indicator |
| `RemoteServer.java` | HTTP server on :8090: auth, screen/stream capture, input, install, power, cast frames |
| `RemotePage.java` | The phone remote page (HTML/CSS/JS as a Java string): live view, mousepad, D-pad, keyboard, apps, install, system, and `/code` text-chat tabs |
| `ApkVerifier.java` / `ApkManifestReader.java` | APK SHA-256, package/version, compiled-manifest minSdk, permissions, and certificate fingerprint verification |
| `ApkTrustStore.java` / `ApkTrustRules.java` | Package-scoped signer trust and dependency-free allow/block/version/rollback policy |
| `LocalApkTrustPrompt.java` | Explicit owner confirmation screen for first installs and local APK metadata |
| `SelfUpdateRecovery.java` | Durable self-update marker and post-restart installed package verification |
| `OpenCodeClient.java` | Optional PC/server text client; session-level wildcard deny with strict echo checks, text-only prompt/message APIs, verified again before each prompt; no shell/file/tool endpoints |
| `TerminalActivity.java` | Terminal app: root console + script editor, driven by the TV keyboard or the phone |
| `AliApp.java` | `Application`: cold-start flag, crash capture, auto-reopen |
| `Prefs.java` | Typed preference access with bounds and safe defaults |
| `Guard.java` | `try/catch` wrapper that records errors instead of crashing the UI |
| `Policy.java` | Allow-list policy for stopping background apps and recent-app ring buffer |
| `Palette.java` | Theme and accent palettes |
| `Glyphs.java` | Vector glyph paths for app tiles and icons |

## Data flows

### Startup

```
Application.onCreate (AliApp)  → cold = true
MainActivity.onCreate
  ├─ applyImmersive() (LAYOUT_STABLE | FULLSCREEN, window inset for the 72 px nav bar)
  ├─ prefs: golden on?  → buildGolden(): content + overlay
  ├─ startRemote()      → RemoteServer on :8090
  ├─ play hello?        → HelloView  ──swipe/OK──►  enterGolden(takeCold())
  │                                                   ├─ cold: GoldenBoot (boot → login)
  │                                                   └─ warm: GoldenHome directly
  └─ hello off?         → enterGolden(false) → GoldenHome
```

`GoldenBoot` finishes on its own timers (2.1 s boot + 4.2 s login) or immediately on any key.

### Phone remote

```
Phone browser ──HTTP :8090──► RemoteServer
  POST /api/pin        → HttpOnly cookie (24 h)
  GET  /api/stream     → MJPEG (raw screencap, JPEG encode)
  GET  /code           → remote HTML; Code tab uses paired-only /api/code/* routes
  POST /api/code/message → text only → OpenCodeClient → verified owner-attested session
  POST /api/touch      → 0..1 coords → getRealMetrics() (1920×1080) → input tap/swipe
  POST /api/key        → allow-listed keycodes → local dispatch or root input
  POST /api/mouse      → relative deltas → overlay pointer + tap/right-click
  POST /api/install    → bounded body to /data/local/tmp → su pm install -r -d
```

OpenCode credentials remain on the TV and the optional `/code` route accepts only text. A new
session must echo exactly one wildcard-deny permission; AliOS rechecks that session policy before
each prompt and fails closed if it changes. This protocol behavior has **not** been live-tested
against an owner server; TV Settings requires an explicit owner attestation after the exact
server/version has been independently verified. See `OPENCODE.md`. The phone never receives the
server URL, username, password, or session ID.

PIN failures have an exponential lock delay (capped at 16 minutes); per-IP/per-endpoint rate
windows and bounded request/action queues protect the listener from floods. Network broadcasts
refresh the advertised private LAN address, while a 15-second activity watchdog restarts a dead
listener. UI work is posted to the main thread; root commands run on a bounded executor. These
controls are source-implemented but still require Android/device validation.

### Cast (phone → TV)

```
Phone app (apps/cast) pairs with PIN 5253, captures MediaProjection at ~8–10 fps,
JPEG (long side ≤1280, q≈62) → POST /api/cast/frame
Launcher polls every 2 s: fresh frame (<3 s) → bring AliOS forward → CastView
No fresh frames → auto-close (only if it auto-opened)
```

Audio is not captured: Android 6 MediaProjection has no audio API.

### Startup recovery

`AliApp` catches uncaught exceptions, stores `last_error`, and schedules a restart alarm. Three
crashes within ten minutes switch the launcher into a classic safe home until the window expires.
`AliOS Bridge` (separate APK) can re-open adb (`Fix ADB`) or reboot the box when the launcher is
not reachable.

## Companion apps

- `apps/cast` — `com.alios.cast`, version 0.3.0: pairing, foreground service, orientation-aware
  virtual display, keep-awake, frame log. Distributed from the TV at `/cast.apk` and embedded in
  the launcher APK.
- `apps/bridge` — `com.alios.bridge`, version 0.1: on-screen `Fix ADB`, `Reboot`, and diagnostics.
  The unauthenticated LAN root-command service was removed; the bridge manifest no longer requests INTERNET.

## Private cloud APK library (separate from the TV remote)

`web/public/` is a static owner dashboard; `web/api/` contains Node serverless metadata/auth
handlers; `web/server/` contains server-only Supabase REST helpers. `supabase/migrations/` creates a
private bucket, owner-scoped release rows, a two-action command table, rate-limit counters and an
audit log. The one-owner API validates Supabase Auth tokens and never places a service-role key in
the browser.

```
Owner browser ──signed PUT/GET──► private Supabase Storage (APK bytes)
      │
      └──metadata + short-lived allowlisted commands──► Vercel Functions ──► Supabase REST/RPC
```

APK uploads and downloads bypass Vercel Functions entirely. Command allowlist is limited to
`publish_release` and `revoke_release`; PostgreSQL enforces 60-second expiry, per-owner rate limits,
idempotency and transactional audit events. The cloud lane has no TV Terminal/root/shell/file API.
This layer is source-only and its live behavior remains pending real project setup and verification;
see `DEPLOY.md`.

## Resources

- `res/drawable/icon.png`, `banner.png` — generated by `Artwork.java` on every build.
- `res/drawable-nodpi/gw_night.jpg`, `gw_sunset.jpg` — desktop/login wallpapers.
- `res/raw/alios_cast.apk` — bundled cast sender.
- `res/values/styles.xml` — fullscreen, no-action-bar theme.
