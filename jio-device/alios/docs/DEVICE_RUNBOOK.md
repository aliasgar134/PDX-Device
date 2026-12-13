# AliOS Device Runbook — owner-side field notes

Box: `192.168.31.253:5555` · Android 6.0.1 / API 23 · armeabi-v7a · S905X · factory-rooted (root used only where noted).
Current source is AliOS 0.9.0 / versionCode 10. Configure SDK/JDK/adb paths in the ignored `toolchain.local.ps1`; the current deploy entry point is `powershell -ExecutionPolicy Bypass -File scripts\deploy.ps1 -Build -Shots`. The historical v0.1–v0.8 notes below are context, not current release results. Use `TESTPLAN.md` for the 0.9.0 acceptance run.

## APK catalog and install queue — source implementation, not yet device-validated

The TV-side APK Library accepts an HTTPS web origin/path and a bearer device token. The Vercel environment must have `ALIOS_TV_DEVICE_TOKEN` set to a random secret of at least 32 characters (generate locally with `openssl rand -hex 32`; never commit it). Enter that exact value in the TV's Settings → APK Library & Updates. Configure the URL to the deployed Vercel origin, not Supabase. The new `GET /api/device/releases` and `GET /api/device/download?id=<release-uuid>` routes are read-only catalog/download-link routes scoped to `ALIOS_OWNER_USER_ID`; they are not a TV command channel. Download links expire after 60 seconds. Do not place the token in the browser or source tree. It is kept in TV app-private preferences and excluded from AliOS backup export.

On the TV the client hashes downloaded bytes, then checks archive package name, catalog `versionCode`, min API and APK signing certificate against the installed `com.alios.launcher`; unsigned/mismatched APKs and lower versions are rejected. This catalog path currently supports AliOS self-update only: new-package installs fail closed. Any future new-app path must show an explicit owner-trusted signer fingerprint confirmation; it must not trust upload metadata alone. Rollback requires confirmation and matches the current AliOS signer. Normal install runs root `pm install -r`; only the separately confirmed rollback uses `-r -d`. The serial worker shows queue state/progress, cancel/retry controls, and root stdout/exit code. Private history retains current and previous verified APKs. The LAN phone `/api/install` and `/api/install_local` routes remain separate. Browser upload SHA-256 is client-reported; the checkbox is owner attestation, not server-side signature/hash verification.

This describes source behavior only. Build, HTTPS deployment/configuration, root/SELinux behavior, self-update process survival, rollback, and actual TV verification are pending; run the APK Library acceptance cases in `TESTPLAN.md` before release.

| # | Step | Command / action | Expected | If it fails |
|---|------|------------------|----------|-------------|
| 1 | Connect | `adb connect 192.168.31.253:5555` | `connected` + no unauthorized | Power-cycle box; USB debugging OFF→ON reopens 5555 |
| 2 | Install | `adb install -r AliOS-<ver>.apk` | `Success` | `UPDATE_INCOMPATIBLE` → verify the original signing key; do not uninstall or wipe data |
| 3 | Cold launch | `adb shell am start -W -n com.alios.launcher/.MainActivity` | `Status: ok`, TotalTime ≤ 1200 ms (measured **435 ms** for 0.1.0) | Check logcat for FATAL; rerun after reboot |
| 4 | Home intent | TV shows Home picker (script opens `HOME_SETTINGS`) | Choose **AliOS → Always** | Location: cable remote → Settings → Apps → Home |
| 5 | Reboot hold | `adb reboot` (root-safe user reboot), wait, press HOME | AliOS returns as Home | Re-run row 4 picker if reset |
| 6 | Welcome texts | first run after fresh install | Hello-draw intro, then **“Hello, Ali Asgar.”** / **“Welcome to AliOS.”** | Re-check welcome activity launch; report exact mismatch |
| 7 | Navigate | D-pad across dock/drawer | focus ring moves within one frame; no lag buildup | logcat GC warnings?; report |
| 8 | Open real apps | launch Kodi / Play / Browser from AliOS | app opens; Back returns to AliOS | toast “Can't open <app>” → discovery refresh; note app name |
| 9 | Persistence test | restart box from remote power | themes/labels/settings persist (prefs file `alios_prefs`) | wipe data side effect? file a report line |
| 10 | Reversibility | Settings → Apps → AliOS → uninstall; then pick original launcher in Home picker | Original launcher intact again (never removed from system) | — |

**Historical note:** the table above originated with fallback 0.1.0 and predates the current launcher; its timing and UI details are not current test results. On `UPDATE_INCOMPATIBLE`, verify the existing signer first and do not uninstall, wipe data, or replace the key. Phone Remote, hidden apps, PIN pairing, and in-app AmbientView are implemented in current source; current acceptance results are in `TESTPLAN.md`.

## Field-tested gotchas on this exact box (2026-10-19)

1. **Windows blocks .ps1 by default** → always run scripts as
   `powershell -ExecutionPolicy Bypass -File <script>`.
2. **ADB state `offline` while port 5555 is open** → client-side wedge; fix: `adb kill-server && adb start-server && adb connect 192.168.31.253:5555`. `scripts/deploy.ps1` performs the reconnect.
3. **Wi-Fi drops when box idles** (cause of the recurring 30-min disappearances) → fixed permanently with `adb shell settings put global wifi_sleep_policy 2` (never sleep; reversible: value 1 restores default).
4. **`/dev/block/mmcblk0pN` absent on this ROM** → partitions live under by-name links (`/dev/block/boot` = p12, etc.); `dd` requires numeric block sizes (`bs=1048576`, not `1M`).
5. **`am start -n` needs `pkg/cls` form** on this old `am`; deploy script normalizes aapt2's bare class output automatically.
6. **Windows adb eats embedded double quotes** inside `adb shell` strings → prefer single-quote-free arg style (`grep -e FATAL.EXCEPTION` instead of `grep -E "FATAL EXCEPTION"`).

## v0.5 candidate-3 - 2026-10-19 additions

7. **Time zone** - the box shipped on America/New_York. Set once (persists):
   `adb shell su -c "setprop persist.sys.timezone Asia/Kolkata"`
   `adb shell su -c "settings put global auto_time_zone 0"`
   Verify `adb shell date` shows IST. AliOS clock and greeting follow system time.
8. **Live phone view** - use the LAN URL shown in the TV's Pair a phone screen (listener tries ports 8090–8098), PIN 5253, Screen tab. QR pairing is pending; use the displayed URL and PIN. Source registers `_alios._tcp` with version, port and `pin-required=true` TXT values; runtime discovery is untested. Some Android 6 clients cannot resolve mDNS hostnames. `alios.local` is not guaranteed by every ROM/network.
   MJPEG stream at /api/stream, ~2.5 fps, 640x360. Capture helper self-installs to
   /data/data/com.alios.launcher/files/alios-cap.sh; the root-written frame lives at
   /data/local/tmp/alios-live.raw (chmod 666, read-only use).
   If the view is black: `adb shell su -c "ls -l /data/data/com.alios.launcher/files/alios-cap.sh"`.
9. **Screensaver** - in-app ambient clock, not the system Daydream (this ROM never fires one).
   Settings -> "Screensaver - N minutes" cycles 1..30 (default 1); "Preview screensaver" shows it now.
   Since v0.9.0 it always displays an IST 12-hour clock with AM/PM, independent of the desktop clock.
   Any key dismisses. Because it lives inside AliOS it also appears in the phone live view.
10. **Swipe-up gate** - on a fresh install the hello draws, then home shows "Swipe up to begin".
    The welcome sheet opens only on D-pad UP / OK / touch swipe-up; it never auto-opens.
11. **Screen-tab buttons** - /api/key round-trips in ~40-50 ms. The earlier dead buttons came from
    1.6 s PNG screencaps saturating the 4-thread pool; raw capture plus 8 threads fixed it.
12. **Never use `screencap -p` for live view** - PNG encode costs 1.6-2 s on this S905X.
    Raw screencap is instant; parse the 12-byte little-endian header (w, h, format).
## v0.5.1 - remote/focus/encoding fixes (2026-10-19 evening)

13. **Focus after hello** - the hello overlay swallowed focus; home now re-requests focus when it closes.
    Dock tiles are `setFocusableInTouchMode(true)` so a connected mouse/USB air-mouse no longer leaves
    the remote dead (touch mode used to block programmatic focus).
14. **Remote arrows** - arrow keys are injected through the system (`su -c "input keyevent N"`) because
    arrow focus navigation lives in the window pipeline, not in `Activity.dispatchKeyEvent`.
    OK/BACK/MENU are dispatched locally when AliOS is foreground (fast); everything is injected when
    another app is in front, so the phone remote drives any app.
15. **Source encoding** - keep every .java UTF-8 (build passes `-encoding UTF-8`). If the UI ever shows
    `Â·` or `âš™` the file was round-tripped through a CP1252 decode; reverse it by reading the run as
    CP1252 bytes and decoding as UTF-8.
16. **Defaults** - Phone Remote and Play hello default to **On** in both behaviour and the Settings label.
    Screensaver: in-app ambient clock after N minutes idle (Settings row cycles 1..30, default 1).
## v0.6.3 - apple home polish, focus timer, phone cast, wheel bridge (2026-10-19 night)

17. **Wheel bridge (SmartTube mouse scroll)** - apps on this ROM ignore the mouse wheel, so AliOS runs a
    root helper `/data/local/tmp/alios-wheel.sh` that watches the mouse and converts wheel ticks into
    DPAD keyevents: wheel up -> `input keyevent 19`, wheel down -> `input keyevent 20`.
    Log: `/data/local/tmp/alios-wheel.log` (truncated at every start, chmod 666); pref `wheel_fix` (default on),
    toggle in Apple menu -> System Settings -> "Mouse scroll".
    Gotchas learned the hard way:
    - `su -c "children &"` children are KILLED when the su session exits (even with setsid/nohup). The
      launcher keeps ONE persistent `su` session open (rootShell/rootOut in MainActivity) and runs the
      start/stop commands inside it.
    - `pgrep -f "alios-wheel.sh"` matches its own command line; always use the bracket trick
      `[a]lios-wheel.sh`. `pkill` did not reliably kill on this ROM - use `for p in $(pgrep -f ...); do kill -9 $p; done`.
    - Android `ps` shows the script only as "sh" - check with `pgrep -f "[a]lios-wheel.sh"`, never grep ps output.
    - `getevent -l` prints REL_WHEEL values as 8-digit hex: `ffffffff` = scroll down, `00000001` = scroll
      up. The parser treats `*ffffff*` as negative. Watch the mouse device: `/dev/input/event3` ("USB OPTICAL MOUSE").
    - `sendevent` writes to /dev/input do NOT inject events on this box - verify by really scrolling the mouse.
    - The bridge script watches only `/dev/input/event3`; if the mouse is moved to another USB port the node
      can change - re-check with `getevent -pl | grep -B2 REL_WHEEL`.
18. **Cache cleaning** - pref `cache_clean` (default on): when an app closes/leaves the foreground its
    `cache/` dir is wiped (never app data). Settings -> "Clean caches now" and the phone remote System tab
    run `sh /data/local/tmp/alios-clean.sh ALL` (script is re-written from CLEAN_SH on demand).
19. **Phone Cast (phone screen on the TV)** - phone app bundled at `launcher/res/raw/alios_cast.apk` (source in `apps/cast`), served at `/cast.apk` on the private-LAN address and port shown by Pair a phone (listener tries ports 8090–8098).
    Source now transfers MediaProjection/JPEG capture into `CastService`, a foreground service with an ongoing Stop notification. It reports explicit states over the paired LAN route, pauses for screen-off, resumes on screen-on, recreates capture on rotation, and retries connection with bounded backoff. JPEGs are independently decodable keyframes; congestion drops frames and adapts JPEG quality/frame interval. Orientation/dimensions travel in frame headers. TV CastView shows the last-frame age, reports RECONNECTING only while a fresh reconnect state was actually received, otherwise NO RECENT FRAME, and has a stop control (HTTP 410 stops phone capture). TV uses Canvas/JPEG decode, not MediaCodec; cached bitmap is released on detach/background/network change. All streaming is LAN-only; no cloud route. Android 6 cannot capture phone audio. These are source descriptions only: build, 10 start/stop cycles, permission denial, Wi-Fi recovery, leak/ANR and physical TV tests remain PENDING.
20. **Focus Timer** - dock item before Settings (stopwatch icon) -> fullscreen FocusView: presets 15/25/45/90,
    ring progress, quotes, chime; keys/touch; Back closes. Session fields are persisted and background exact alarms are source-implemented; pure-Java tests are present but unrun, and Android process/reboot/alarm behavior remains device/build pending.
21. **3D screensaver** - AmbientView is a perspective starfield (depth-scaled stars, meteors, glow) with the
    big IST clock, date, owner name. Apple menu -> Sleep starts it; any key dismisses (default 20 min idle).
22. **PC Viewer (historical)** - the owner uses a separate scrcpy launcher, which is not tracked here. Sound stays on the TV: scrcpy audio needs Android 11+.
23. **Overlay panels** - apple menu / Quick panels draw an opaque dark base (0xF2141C2B) before the glass
    tint so wallpaper/greeting text never bleeds through the rows.
## v0.7 batch (Oct 20) - overlap, boot, focus, cast, install, trackpad

24. **One-click deploy** - `scripts\deploy.ps1 -Build -Shots`: builds the manifest version,
    pushes, `pm install -r -d`, force-stops and restarts AliOS, saves a screenshot to `shots\`.
    If the TV is in standby adb reports `device offline` even though ping answers - wake it with the remote
    (power/Home) and run again.
25. **Boot logo** - GoldenBoot draws the apple vector centred (`translate(w/2 - half, cy - half)`, 128 dp)
    with a 260 ms crisp fade, a radial spotlight behind it, and a 220 dp progress line. The stock system nav
    bar is now suppressed by `applyImmersive()` in onCreate / onResume / onWindowFocusChanged + a 3.5 s
    re-assert (previously it leaked on the boot screen and desktop).
26. **Overlap fixes** - the launchpad no longer draws the greeting/Quick cards (`drawCards` skipped when
    mode==LAUNCHPAD) and overlay sheets use a 90% scrim (`0xe6000714`) so the desktop cannot peek around
    Settings. "Classic Home" was removed from the Apple menu (the Settings -> Home row remains as the
    recovery switch).
27. **Hello + name** - after the handwritten hello finishes, "Ali Asgar" fades in beneath it with a hairline
    that draws itself (HelloView.drawSignature, SIG_DELAY/FADE/LINE).
28. **Focus Timer 2.0** - redesigned Apple-style: breathing accent glow, hairline ring, 94 dp thin clock,
    rotating quotes, presets, one action pill, streak / today / total minutes persisted in prefs
    (`focus_streak`, `focus_day`, `focus_today`, `focus_total`), completion chime, and a minimise button
    (top-right) that leaves the timer running behind a restore pill.
29. **Screensaver (historical v0.7 behavior)** - AmbientView originally took a 12-hour flag tied to
    `clock24`. Since v0.9.0 it always shows a 12-hour IST clock with AM/PM; the desktop clock is independent.
    A cached radial vignette adds depth without touching the bright clock.
30. **Phone Cast 0.2** - rebuilt app (`AliOS-Cast-0.2.0.apk`, bundled as res/raw/alios_cast.apk): visible
    pairing/permission/frame log, frame counter + last-frame age, 10 fps at <=1280 px q58, auto re-pair on
    403, `usesCleartextTraffic=true`, keeps the screen awake. TV side unchanged except CastView now has a
    minimise control. Phone Remote was re-enabled once by the `patched_07` migration (it had been off, which
    is why the phone installer and cast could not reach the box).
31. **Phone APK install fix** - the uploaded APK is copied to `/data/local/tmp/alios-upload.apk` (chmod 644)
    before `pm install`: `pm` runs in the su domain and could not read app-private files under SELinux,
    which made phone uploads fail. The page shows the pm output and every remote action flashes a
    success/failure ack (`#ack`).
32. **Trackpad** - phone Trackpad tab has two modes: Direction pad (steps the selection) and Mouse trackpad
    (relative `/api/mouse` deltas -> a real pointer drawn by the launcher, `input tap` for clicks, MENU for
    right-click). Two-finger tap = right-click in mouse mode, Back in D-pad mode.
33. **Calculator** - new built-in app (Apple menu -> Calculator): canvas keypad, touch/remote keys,
    thin display, AC/+-/%/DEL, Backspace and Enter mapping.

## v0.8 batch (Oct 20) - motion, 3D focus, notes/weather, cast fill, remote power

34. **Version + HTTP lanes** - build is `0.7.0` (versionCode 7, `out\AliOS-0.7.0-c3.apk`). New public
    `GET /api/version` reports the installed versionName, and `POST /api/restart` (paired) force-stops
    and restarts AliOS. `scripts\deploy-http.ps1` updates with no adb: pair -> upload via `/api/install`
    (0.7 copies to /data/local/tmp before pm) -> `/api/restart` -> verify. A build older than 0.7 still
    needs adb (or the phone Install tab) for the first hop.
35. **adb wedge during standby** - if the box sleeps mid-push, adb can report `offline` while TCP 5555
    still accepts and HTTP 8090 works: adbd is wedged, not the network. Only a TV reboot fixes it.
    `scripts\deploy.ps1` now runs `svc power stayon true` before installing so the box cannot sleep mid-deploy,
    and `scripts\watch-deploy.ps1 -Minutes 60` waits for adb then deploys automatically.
36. **Motion pass** - launchpad tiles zoom in staggered (16 ms per tile), Apple menu / Control Center
    slide+scale in, overlay sheets scale 0.96->1 and fade out on close (`closeOverlay()` with a generation
    guard), screensaver/focus/cast fade in and out, Focus adds a per-second clock pulse.
37. **Focus Timer 3D** - nebula blobs + 84-star parallax field, a 3D particle orbit that passes behind and
    in front of the ring, comet head + trail on the progress arc, breathing ring scale, a completion burst
    (44 particles + expanding flash ring), thin 98 dp clock with -0.03 tracking, date line, and a re-laid-out
    lower third (presets h-184, action h-120) so the quote no longer touches the presets.
38. **Screensaver type** - clock 0.215 h with -0.035 tracking, light AM/PM 0.18 tracking, date 0.24,
    hairline + "ALI ASGAR" 0.34, two drifting nebulae and tinted stars.
39. **Notes + Weather** - Apple menu now has Calculator, Notes, Weather. Notes uses an EditText that receives
    the phone's "Type on the TV" (`/api/type` -> root `input text`); tap a note to delete, max 40.
    Weather fetches `wttr.in/?format=%l:+%C+%t` on a worker, caches `weather_line`, pref `weather_card`.
40. **Cast fill + rotation** - CastView defaults to AUTO: landscape frames fill the TV edge to edge
    (centre-crop), portrait frames are fitted; the AUTO/FIT chip beside minimise toggles `cast_fill`.
    Cast app 0.3 (`AliOS-Cast-0.3.0.apk`) rebuilds the virtual display on rotation, so landscape really
    sends a landscape frame.
41. **Phone mouse above every app** - the trackpad pointer is now a TYPE_PHONE overlay window (declared
    SYSTEM_ALERT_WINDOW, granted once with `appops set com.alios.launcher SYSTEM_ALERT_WINDOW allow`), so
    the cursor shows over players too; falls back to the in-activity pointer if the appop is denied.
42. **TV power + TV sound from the phone** - System tab: "TV sleep" (`/api/power` sleep -> keyevent 26,
    with a confirm dialog) and "TV sound - 5 s" (`/api/tvaudio` records with Amlogic tinycap, returns WAV;
    501 with a clear message when tinycap is missing). Phone-to-TV audio is still impossible on Android 6.
43. **Stability** - `launch()` retries through `getLaunchIntentForPackage` when a component refuses to
    start; `/api/restart` is a remote recovery path; panels/screensaver animate instead of hard cuts;
    DEL inside Notes now reaches the text field instead of closing the sheet.
