# Changelog

AliOS is versioned by `launcher/AndroidManifest.xml` (`versionName` / `versionCode`). The TV only
accepts updates signed with `keystore/alios.keystore`.

## Follow-up source corrections — 2026-10-20 (unreleased; versionCode remains 10)

- Fixed `web/api/download.js` to import `HttpError`; added a mocked missing-release API regression test asserting 404. `web/` tests: 5/5 pass; JavaScript syntax checks pass.
- Added persisted Focus session fields, elapsed-realtime math, exact background alarm scheduling, reboot interruption detection on launcher startup, and Asia/Kolkata streak/session accounting. Added pure-Java test source; **not executed** because Java/JDK tools are absent.
- Added LAN `_alios._tcp` NSD advertisement with version/port/PIN-required TXT records. Pairing URL refreshes on connectivity changes and docs use the actual displayed URL/8090–8098 range. QR pairing and a guaranteed `alios.local` alias remain pending.
- Added browser XHR upload-byte progress and clarified that the signature checkbox is owner attestation; the catalog hash remains client-reported and is not verified by the server.
- Labeled the web page as a release catalog/dashboard only. No cloud-to-TV control is implemented.
- Added per-package third-party APK signer trust, compiled-manifest minSdk/permission/SHA-256 details, explicit first-install trust confirmation, installed-app signer matching with uninstall-first mismatch guidance, and a local install route through the existing queue/history. Added pure-Java trust-policy test source (not run: Java/JDK absent).
- Added a durable AliOS self-update/rollback marker; after launcher restart the installed version, signer fingerprint and APK SHA-256 are checked and a one-time outcome is reported.
- Added native Clock/Alarms source: local-time one-shot/repeating alarms, persistent create/edit/delete and enable state, exact RTC_WAKEUP delivery, snooze/dismiss, restart-safe full-screen alert service, boot/timezone/DST rescheduling, and elapsed-realtime timer/stopwatch with saved laps and one-shot completion. Added dependency-free DST/repeat test source; **not run** because Java/JDK tools are absent. API-23 build and device delivery remain pending.
- Added Files source for shared internal/mounted USB storage, API-23 runtime read/write permission and Settings denial path, name/size/date/type sorting, open Intents, verified APK handoff to the existing queue, root-confined copy/move/rename/delete/new-folder and destructive confirmation, plus storage totals. USB/vendor permission behavior remains device-pending.
- Added Gallery source for a MediaStore image/video grid, name/date/size sorting, asynchronous sampled thumbnails with bounded queue/cache, a sampled zoom/pan image viewer, system video Intents, share, confirmed delete, and empty/permission/corrupt-media states. Java grammar and XML parsing pass; build and device behavior remain unverified.
- Added Music source with MediaStore search/list, local playback, seek/progress, API-23 foreground notification, audio focus/ducking, headset/USB disconnect stop handling, periodic playback-position persistence and explicit resume. Screen-off behavior and codecs remain device-pending; guaranteed CPU-awake playback may require `WAKE_LOCK`, which is not authorized in this scope.
- Extended the installed-app drawer with All/Recent/System/Installed categories, app-name search, package version labels, and a separately confirmed Android uninstall flow for non-system apps. The existing cloud catalog remains AliOS-release-only; a general multi-app cloud Store is **NOT IMPLEMENTED** because no compatible catalog schema/API exists.
- Renamed “Close all” to “Close background apps” and documented that Android's background-process stop call is advisory. Stale Cast frames now say “NO RECENT FRAME”; this does not implement reconnect behavior.
- The requested Cast foreground/reconnect state machine, broader Store app and user-managed native widgets remain blocked or pending. Clock, Files, Gallery, Music and APK trust are source-implemented but remain build/device pending. No app/widget stubs were added.
- No Android build, APK/hash/signature result, cloud migration/deployment, or TV result exists. See `BUILD_STATUS.md` and `TESTPLAN.md`.

## 0.9.0 RC1 — 2026-10-20 (versionCode 10; source candidate, not built)

**Screensaver reliability and performance groundwork**
- The screensaver clock is now always 12-hour with AM/PM, uses Asia/Kolkata formatting, and refreshes when its displayed minute changes. The desktop clock's 12/24-hour preference remains independent.
- Reduced/off motion stops ambient starfield movement; the screensaver still refreshes its date/time once a minute. Motion Off now draws Golden Gate in a settled state rather than leaving entrance animation half-rendered.
- Golden Gate caches its clock/date formatters and primary card/dock/menu geometry, samples wallpapers as RGB_565 (capped to approximately 8 MB), and idles at a low refresh cadence rather than continuously invalidating at 60 fps.
- The greeting card now receives the intended six recent apps (the host mapping had been truncating the list to four).
- Added `docs/DESIGN.md` and `TESTPLAN.md`; physical-TV results remain explicitly pending.
- Set Android backup policy explicitly to off. Package name, permissions, signer, stock launcher and PIN are unchanged.

**P0 reliability and recovery (source implemented; owner runtime validation pending)**
- Notes move to an app-private `AtomicFile` store with legacy preference migration and bounded entries.
- Settings/Notes backup and confirmed restore/reset use a versioned schema; shared-storage exports are explicitly warned as plaintext.
- Local diagnostics include version, remote address, uptime, memory, cast-frame age and bounded error detail; export requires confirmation.
- Phone Remote refreshes its LAN address after connectivity changes and is watched for listener failure; endpoint limits, bounded work queues, request-size limits and increasing PIN lock delays are added.
- Cursor overlay access is now user-controlled through Android's overlay settings; root no longer silently grants app-op access.

**Private release library source**
- Added an owner-authenticated Vercel library and Supabase migration for a private APK bucket, metadata, signed direct transfers, and transactional audit records.
- Cloud actions are restricted to publish/revoke release metadata; tickets expire after 60 seconds and are idempotent/rate-limited. APK bytes never transit Vercel Functions.
- No cloud project, credentials, deployment URL, database migration execution, or live storage transfer is established. See `DEPLOY.md`.

**Bridge recovery security**
- Removed the Bridge app's optional unauthenticated HTTP root-command service and its INTERNET permission. The on-screen Fix ADB, Reboot, and diagnostics controls remain available; there is no LAN root/shell endpoint.

**OpenCode text client (owner-verified PC/server only)**
- Added TV Settings connection controls and a paired-phone `/code` text-chat page. The PC/server URL, username, and password stay in TV memory only and are not stored in preferences or backups.
- The client creates a dedicated session with one wildcard-deny permission, requires the exact rule to be echoed by the server, and rechecks it before every text-only prompt. It never calls shell, terminal, file, attachment, or tool-control routes.
- A manual owner attestation is required because no real OpenCode server was available to verify permission enforcement. The implementation is not live-validated; do not connect until the exact server/version has been safely tested. See `OPENCODE.md`.

**Verification status**
- Physical S905X deployment and the 10-point owner checklist: pending; see `TESTPLAN.md`. OpenCode live policy/connectivity verification is also pending.
- Build/badging/signature/size: pending because the Windows/JDK 17/Android SDK build environment is not available in this workspace.

## 0.8.0 — 2026-10-20 (versionCode 9)

**Motion and polish**
- Crisp, path-centred Apple logo on boot with a specular sweep and spotlight; no more blur or
  off-centre mark.
- Cinematic login: Ken Burns wallpaper, layered card rise, light sweep, vignette.
- Desktop entrance: staggered cards, dock spring, wallpaper settle, a periodic glass sheen.
- Launchpad tiles zoom in staggered; Apple menu and Control Centre slide/scale; sheets animate
  out on close.

**Layout and input**
- Settings sheet no longer starts scrolled under its header, and all option panels keep their
  text visible.
- The system nav bar is no longer hidden; the window is inset to 1008 px so the dock and sheets
  stop running under it.
- Phone taps now map through `getRealMetrics()` (1920×1080), fixing the ~7 % vertical offset.
- Greeting card shows up to six recent apps (57 dp tiles); Quick rows moved to indices 6–8.

**New**
- **Terminal** app: root console plus script editor (Console/Editor tabs), reachable from the
  Apple menu, the launchpad and the phone remote.
- Phone live view gains a **mousepad and D-pad** with Back/Home/Menu/volume, so movement is
  visible on the TV.
- Version labels (About, boot caption, `/api/ping`) are read from the package.

**Fixes**
- Turning "Play hello at startup" off no longer leaves a blank Golden desktop.
- Boot + login run on cold starts only; warm relaunches go straight to the desktop.

## 0.7.0 — 2026-10-20 (versionCode 7)

- Overlap pass: launchpad, Settings, Quick/greeting cards, Focus layout; sheets use a 90 % scrim.
- Centred boot logo, hello signature ("Ali Asgar"), Focus Timer 2.0 with streaks and minimise.
- Calculator, Notes, Weather; reminder cards.
- Phone Cast 0.2 with pairing/frame diagnostics; APK install from the phone fixed by staging
  uploads in `/data/local/tmp`.
- Trackpad mouse mode with a visible pointer; two-finger tap = right click.
- "Classic Home" removed from the Apple menu; the Settings → Home row remains the recovery switch.

## 0.6.3 — 2026-10-19

- Apple-home polish; Focus Timer; phone cast receiver; mouse-wheel bridge for players that ignore
  the wheel (turns wheel ticks into D-pad key events).
- Cache cleaning after apps leave the foreground.

## 0.5.1 — 2026-10-19

- Focus after the hello overlay closes; dock tiles focusable in touch mode.
- Arrow keys injected through the system so they work in other apps.
- Source encoding and defaults fixes.

## 0.5 — 2026-10-19

- Phone remote on :8090 (PIN 5253), live view, keyboard, app launcher, install.
- In-app ambient screensaver; swipe-up gate after hello.
- IST timezone setup; raw-screencap live view (no PNG encode).

## 0.1 — 2026-10-19

- First working launcher: hello intro, classic home, app grid, Home-intent support, reversible
  install next to the stock launcher.
