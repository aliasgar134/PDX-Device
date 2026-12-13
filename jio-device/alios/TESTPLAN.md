# AliOS 0.9.0 TV Test Plan

**Device:** S905X · Android 6.0.1 / API 23 · armeabi-v7a · 1920×1080 @ 240 dpi<br>
**Build:** versionCode 10 / versionName 0.9.0
**Status:** APK trust/catalog/install-queue source and the Cast foreground-service/state/reporting paths are present, but neither was built or device-validated. Cast's 10-cycle, permission, network recovery, and leak/ANR acceptance remains **PENDING**. AliOS signer checks are installed-signer based; third-party local APKs now have package-scoped signer verification, explicit first-install trust details, and uninstall-first signer mismatch handling in source. Pure-Java `ApkTrustRulesTest` covers signer, trust-store, version, and rollback decisions but remains **NOT RUN** because `java`/`javac` are absent. QR pairing and broader Store integration remain **BLOCKED or PENDING**; Clock, Files and Gallery sources are implemented; Music is partial, with guaranteed screen-off playback blocked by the unauthorized `WAKE_LOCK` permission. These features are unbuilt and untested. No stubs are counted as completion. The pure-Java Focus test source is present but was not run because Java/JDK tools are absent. No APK or physical-device results exist. See `BUILD_STATUS.md`; do not install/release until build, signing, and badging checks pass.

## Owner deployment checklist (AGENTS.md §6.4)

| # | Test | Expected result | Result / notes |
|---|------|----------------|----------------|
| 1 | Cold start: hello → swipe/OK → boot → login → desktop | Hello draws; the boot logo is crisp and centred; the login card appears; desktop loads. | NOT RUN |
| 2 | Desktop cards and recents | No overlap; greeting card shows up to 6 recents; Quick rows respond. | NOT RUN |
| 3 | Apple menu | Every row opens the expected panel; no text is obscured by the header; panel stays above nav bar. | NOT RUN |
| 4 | Settings | Header remains fixed; scrolling starts at top; rows do not overlap at 90%, 100%, and 115% text scale. | NOT RUN |
| 5 | Launchpad | Opens, type-to-search filters, apps launch, Back returns to desktop. | NOT RUN |
| 6 | Focus Timer | Start/pause/resume/minimise/restore/close; verify SharedPreferences restore after process death, reboot marks interrupted, background exact alarm fires once, and each IST day increments streak once while same-day sessions count individually. Run `tests/java/com/alios/launcher/FocusSessionTest.java`. | PENDING: Java test and Android device/build unavailable |
| 7 | Screensaver clock and dismiss | Always displays a 12-hour time plus AM/PM, regardless of the independent desktop 24-hour setting; any key dismisses. | NOT RUN |
| 8 | Phone live view and input | Live view opens; mousepad cursor is visible; D-pad and keyboard work. | NOT RUN |
| 9 | Cast | Run 10 start/stop cycles; test permission denial, rotation, background/screen-off, Wi-Fi loss/reconnect, TV viewer recovery/stop, service notification, backoff/keyframes/congestion, and no leaked threads or ANR. Verify reconnect label only during an actual attempt; verify no phone audio on Android 6. | PENDING: source paths added, but build and phone/TV acceptance unavailable |
| 10 | Phone APK install | Choose a test APK; install reports actual `pm` output; app appears in AliOS. Confirm `/api/install` remains the separate LAN phone route. | NOT RUN |
| 11 | TV APK Library / trust | Configure HTTPS origin + device token; list owner-published releases. Test valid APK, changed bytes/hash, unsigned APK, wrong package, different signer, metadata version mismatch, lower version, API mismatch, downgrade confirmation, cancel/retry, stdout/exit code, current+previous rotation and rollback. Confirm phone LAN installer still works independently and cloud has no command route. | PENDING: source implemented; build, cloud configuration and physical TV validation unavailable |

## P0 recovery, persistence, and phone-remote checks

These checks are **NOT RUN** until a signed build is available and an owner can exercise the TV. Do not infer pass status from source review.

| Test | Steps / expected result | Result / notes |
|------|-------------------------|----------------|
| Notes durability | Save multiple notes, close/reopen AliOS, and confirm order/content persists. Delete one and restart; only that item is gone. | NOT RUN |
| Legacy Notes migration | Upgrade a build with legacy preference-backed notes; first open retains notes and subsequent saves use the app-private file. | NOT RUN |
| Backup export | Confirm the plaintext/shared-storage warning, export, and verify the file exists at `/sdcard/AliOS/backup/alios-backup.json`. | NOT RUN |
| Backup restore | Change settings and Notes, restore the exported backup, and verify both return; cancel leaves state untouched. | NOT RUN |
| Invalid backup | Try missing, malformed, unsupported-schema, and oversized files; restore must reject them without clearing current settings or Notes. | NOT RUN |
| Confirmed reset | Cancel once and verify no change; confirm once and verify only AliOS preferences/Notes clear. The stock launcher and Android apps remain installed. | NOT RUN |
| Diagnostics | Check version, remote address/status, uptime, memory, cast-frame age and error summary; export only after plaintext warning. | NOT RUN |
| Remote network change / NSD | Pair using the URL shown by the TV; switch Wi-Fi/Ethernet; verify the URL refreshes and `_alios._tcp` TXT contains version, selected port and `pin-required=true`; verify fallback ports 8090–8098. Test Android 6 mDNS resolution limits. QR and `alios.local` alias are not implemented/guaranteed. | PENDING: source only, no device/client test |
| Remote watchdog | Stop the listener through a controlled test and confirm it restarts; disable Phone Remote and verify it stays off. | NOT RUN |
| Close background apps | Verify the renamed action asks Android to stop only eligible background apps, respects Keep running/IME/persistent exclusions, and never claims force-stop; memory delta is an estimate only. | PENDING device check |
| Remote abuse limits | Repeated PIN attempts trigger increasing lock delays; per-IP endpoint floods receive 429; oversized bodies receive 413; normal use remains responsive. | NOT RUN |
| Bridge network exposure | Open AliOS Bridge and verify on-screen Fix ADB/Reboot/diagnostics remain; verify no listener is exposed on port 8099. | PENDING owner-side build/device check |

## 0.9.0 focused regression checks

| Test | Steps / expected result | Result / notes |
|------|-------------------------|----------------|
| Screensaver independent clock | Set Settings → Clock to 24-hour; preview screensaver. It must still show a 12-hour time and visible AM/PM. Return to desktop; its clock remains 24-hour. Repeat with desktop set to 12-hour. | NOT RUN |
| IST and midnight boundary | Compare the screensaver to the TV's IST clock near noon/midnight; verify `12:xx AM` after midnight and `12:xx PM` at noon. | NOT RUN |
| Reduced/off motion | Set Motion to Reduced, then Off. Screensaver must not animate when either is selected; desktop must render fully (not partially transparent) in Off mode. | NOT RUN |
| Safe area / launchpad | At 1008 px app height, inspect menu bar, 6-recents greeting card, Quick card, dock, launchpad grid and page dots. Nothing overlaps or enters the 72 px system nav bar. | NOT RUN |
| Long labels and text scale | Test 90 / 100 / 115% in Settings, Apple menu, Control Centre, Focus, Notes, Weather, Terminal, and Cast. Longest labels remain readable and rows remain separated. | NOT RUN |
| Wallpaper memory / setting | Switch Night ↔ Sunset repeatedly, open and close the desktop, and leave it idle for 10 minutes. No stale wallpaper, crash, or sustained memory growth. | NOT RUN |
| Idle / overlays | Leave desktop idle for 5 minutes, then open Apple menu, Control Centre, Settings, Focus, and screensaver. No visible animation stutter or overlay/content overlap. | NOT RUN |
| Startup regression | With Play hello Off, start AliOS: desktop appears. Warm relaunch: no boot. Cold-start the box: boot and login appear. | NOT RUN |
| Existing daily-driver regression | Recheck Settings scroll, six recents, phone taps/live view, cast fill, APK install, screensaver dismiss, and Focus minimise/restore. | NOT RUN |

## OpenCode `/code` live verification (owner gate)

No OpenCode server or credentials were available during implementation. Do not connect until the owner has safely verified that the exact PC/server version enforces the session wildcard-deny rule. The TV checkbox is an attestation only, not a test result.

| Test | Steps / expected result | Result / notes |
|------|-------------------------|----------------|
| Policy enforcement on a disposable server | In a trusted, disposable environment with no valuable files/secrets, verify the exact server/version denies every tool call for a session with one `*` / `*` / `deny` rule. Do not run the test against the daily-driver environment. | PENDING |
| Session protocol | After external verification, connect from TV Settings → OpenCode. Creation and subsequent session-info must echo exactly one wildcard-deny rule. Change/remove the rule in a controlled test; the next prompt must disconnect and refuse. | PENDING |
| Phone route isolation | Pair a phone, open `/code`, send a text prompt. Confirm only prompt/reply text crosses the LAN and that the page has no server URL, username, password, session ID, tools, shell, terminal, attachment or file controls. | PENDING |
| Prompt/reply and disconnect | Confirm completed assistant text appears; reasoning and tool parts are not displayed. Disconnect; verify the AliOS-created session is deleted when the PC/server is reachable. | PENDING |
| Negative gates | Try HTTP to a public host, redirect responses, unsafe/extra permission rules, too-long prompts, unauthenticated API calls, and rate-limit overflow; all must be refused. | PENDING |

## Manual app regression list

Run after an update on the owner’s TV. Results are intentionally pending until a physical test is recorded.

- [ ] Apple menu and Control Centre — D-pad focus, action, Back, panel bounds.
- [ ] Settings — all rows, scroll, theme/accent, 90/100/115% text scale.
- [ ] Launchpad — search, paging, launch, Back.
- [ ] Focus — presets, start, pause/resume, minimise/restore, completion.
- [ ] Notes — type using the TV keyboard and phone Keyboard tab; save/delete.
- [ ] Weather — opens immediately from cache; optional network refresh does not hang UI.
- [ ] Terminal — opens only when intentionally selected; console/editor and Back.
- [ ] Cast — phone connection, fill/fit, minimise/restore, stop.
- [ ] Phone tabs — Remote, Trackpad, Keyboard, Apps, System, Screen, Install, Cast.
- [ ] Sleep/wake — sleep is explicit; wake from full standby requires the TV remote.

## Clock/Alarms verification — source only; device results pending

| Test | Steps / expected result | Result / notes |
|---|---|---|
| Alarm persistence/edit/repeat | Create, edit, enable/disable and delete one-time and weekday alarms. Relaunch the Clock app; label, local time, snooze interval and repeat days persist. | PENDING |
| Exact delivery and UI | Set an alarm 2 minutes ahead with screen off. API-23 exact RTC_WAKEUP delivery opens the full-screen UI; sound and vibration continue until explicit Snooze or Dismiss. | PENDING |
| Multiple alarms/deletion | Set two alarms for the same minute; both appear independently. Delete or disable one while ringing; its row/audio state clears without dismissing the other. | PENDING |
| Snooze/repeat | Snooze one-shot and repeating alarms; verify exact snooze delivery and that repeat scheduling remains intact. Dismiss; reboot; verify dismissed snoozes do not return. | PENDING |
| Reboot/timezone/DST | Reboot with enabled alarms; change timezone and wall clock; test spring-forward skipped local time and fall-back. Enabled alarms are recomputed once in the new local zone; no deleted/stale alarm fires. | PENDING |
| Timer process death | Start a countdown, kill only the launcher process (not force-stop), relaunch, and verify elapsed-realtime continuation and one completion notification/tone; deliver duplicate broadcasts and verify no second completion. | PENDING |
| Stopwatch persistence/laps | Start, take laps, pause/resume, background and kill/relaunch process. Elapsed snapshots and lap splits continue without tick accumulation drift; reset clears all laps. | PENDING |
| Device reboot for chronos | Reboot while timer/stopwatch is running; timer reports interrupted and stopwatch pauses at its persisted checkpoint rather than showing fabricated elapsed time. | PENDING |

## Files verification — source only; device results pending

| Test | Steps / expected result | Result / notes |
|---|---|---|
| API-23 permissions | Launch Files with permission denied; verify no listing occurs, denial explains read/write access and offers Android App Settings. Grant both permissions, return and verify browse works. | PENDING |
| Mounted volumes | Browse `/storage/emulated/0` and each mounted USB/SD root exposed by Android `getExternalFilesDirs`; unmount a volume and verify it disappears safely. No root/cloud path access. | PENDING |
| Metadata/sorting/open | Compare displayed name, byte size, modified time, MIME/type; cycle Name/Size/Date/Type. Open an image/document with system handlers; unsupported MIME gives a clear message. | PENDING |
| File operations | Create folder, copy/move file and folder within and across volumes, rename, delete. Existing destinations are not overwritten; move/delete require confirmation; path traversal/root deletion is refused. | PENDING |
| APK install route | Select APK; MainActivity shows the complete trust confirmation and queues it through the existing verifier. Test same signer update, new package trust and installed signer mismatch/uninstall-first. | PENDING |
| Storage totals | Compare free/total capacity to Android storage settings for internal and removable roots. | PENDING |

## Requested native apps and widgets — source status

No placeholder/stub apps or widget shells were added. Do not mark these checks passed until full implementations and tests exist.

| Feature | Required acceptance | Status |
|---|---|---|
| Clock | Persistent alarm create/edit/delete, enable, repeats, snooze/dismiss, API-23 exact delivery, reboot/timezone/DST reschedule, full-screen audio/vibration, elapsed-realtime timer/stopwatch, exactly-once timer completion, saved drift-free laps | SOURCE IMPLEMENTED (`ClockActivity`, `ClockAlarmStore`, `ClockChronoStore`, receivers/service); pure-Java `ClockAlarmTest` is **NOT RUN** (no JDK); build and device tests PENDING |
| Files | Browse internal/mounted USB storage, name/size/date/type sorting, open Intents, APK install through queue, copy/move/rename/delete/new-folder confirmations, storage totals and API-23 permission denial/settings path | SOURCE IMPLEMENTED (`FileManagerActivity`, `FileStorageRoots`, `StorageFileOps`); JDK grammar/XML checks pass; device/API-23 permission and USB operations PENDING |
| Gallery | MediaStore image/video grid, sampled thumbnails, name/date/size sort, zoom/pan, video system intents, share/delete confirmation, runtime permissions, corrupt/empty/large media and bitmap recycling | SOURCE IMPLEMENTED (`GalleryActivity`, `GalleryViewerActivity`); Java grammar/XML parsing pass; build and device tests PENDING |
| Music | MediaStore list/search, local MediaPlayer, seek/progress, API-23 foreground notification, focus/ducking, headset/USB disconnect, screen-off, missing/unsupported media and user-confirmed recovery after process death | PARTIAL SOURCE (`MusicActivity`, `MusicService`); grammar/XML checks pass. Guaranteed CPU-awake screen-off playback is BLOCKED without `WAKE_LOCK`, which is not authorized; codec/focus/unplug/process-death and device tests remain PENDING. |
| APK Library / Store | Installed apps + offline search/recents/categories/versions, confirmed non-system uninstall, owner catalog metadata, queued install/update, third-party trust and signer-mismatch guidance | PARTIAL SOURCE: drawer supports All/Recent/System/Installed categories, installed-app search/version and confirmed Android uninstall; AliOS-only catalog updates reuse the queue and third-party trust flow remains in Files. **Multi-app cloud catalog/search/categories/recents/install/update is NOT IMPLEMENTED** because the available catalog schema exposes AliOS releases only. Build/device validation pending. |
| AliOS-native widgets/cards | Weather/now-playing/storage/cloud/next-alarm, show/hide/reorder | BLOCKED: current cards are fixed; no widget management model |
| Dock reorder/pages | Pin/unpin exists; verify reorder and paging | PENDING: reorder/pages not implemented |

## Private Vercel/Supabase library checks

These require owner-created cloud projects and are **PENDING**; no project, URL, migration execution, or deployment is established.

| Test | Steps / expected result | Result / notes |
|------|-------------------------|----------------|
| Owner authentication | Request a magic link for the configured owner; a different authenticated account is denied by the API. | PENDING |
| Private APK listing | Anonymous requests cannot list releases or mint signed upload/download links. | PENDING |
| Direct APK transfer | Upload/download a known APK and confirm bytes go browser ↔ private Supabase Storage directly; verify browser XHR progress reports bytes/percent and Vercel handles metadata only. | PENDING runtime test; progress source present |
| Release integrity | Treat browser-reported SHA-256 and signing checkbox as untrusted owner attestation. TV must recompute downloaded bytes, verify package/signature against installed app before install. | SOURCE IMPLEMENTED (`ApkVerifier`); tamper/signature/package/version rejection still requires build and device validation |
| TV queue/update/rollback | Exercise queued/downloading/verifying/installing/success/failed/cancelled states, progress/cancel/retry, update comparison, one-version rollback and deletion of older downloads. | SOURCE IMPLEMENTED (`ApkInstallQueue`, `ApkHistory`, APK Library UI); execution/self-update survival and device tests PENDING |
| TV device-token API | Set `ALIOS_TV_DEVICE_TOKEN` only in Vercel; confirm wrong token is rejected, correct token sees only published owner releases, and download URL expires in 60 seconds. Confirm endpoints expose no command actions. | Source and Node route tests PASS; deployment/runtime PENDING |
| Command security | Existing cloud tickets only publish/revoke release metadata; expire within 60 seconds, retries are idempotent, issuance is rate-limited, audit rows are written. Verify there is no cloud TV command path. | PENDING cloud runtime; device commands intentionally not implemented |
| Revocation | Revoke a published release; no new download URL is issued and prior 60-second links expire naturally. | PENDING |
| Security headers | Verify HTTPS, CSP, noindex, redirect allow-list, storage CORS, no public bucket policy, and no service-role key in client assets. | PENDING |

## Build and artifact checks

- [ ] `powershell -ExecutionPolicy Bypass -File scripts\build-launcher.ps1` prints `BUILD OK`.
- [ ] APK badging: package `com.alios.launcher`, versionCode `10`, versionName `0.9.0`; launchable MainActivity and Terminal activity.
- [ ] APK signature verifies with the existing owner key; never replace `keystore/alios.keystore`.
- [ ] APK size ≤ 450 KB; record SHA-256 in the release notes.
