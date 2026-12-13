# Build and Release Status — AliOS 0.9.0

**Checkpoint (2026-10-20):** This is unreleased source work on the active Arena branch. It does not change package `com.alios.launcher`, versionName `0.9.0`, versionCode `10`, signing key, PIN `5253`, stock launcher, or Android permission declarations. APK catalog/install-queue source and read-only device APIs have been added, but no Android build, cloud deployment, live network transfer, or physical-TV result exists.

## Current work status

| Area | Source status | Evidence / remaining gate |
|---|---|---|
| Download API missing-release path | Corrected in source | `web/api/download.js` imports `HttpError`; `web/test/download.test.js` exercises an empty release lookup and asserts HTTP 404. Node tests pass. |
| Focus timer persistence | Source changes and pure-Java tests added | `FocusSession`, `FocusTimerStore`, `FocusAlarmReceiver`, `FocusView`, and `MainActivity`; parser/static checks pass. `FocusSessionTest` is not executable here because Java/JDK tools are absent. Android alarm delivery, process death, and reboot behavior still need device validation. |
| LAN discovery | NSD advertisement added in source | `RemoteServer` advertises `_alios._tcp` with version, port, and `pin-required=true`; dynamic network address and ports 8090–8098 remain. No TV/client discovery test. `alios.local` is not controlled by this API/ROM; QR pairing is **PENDING** and the screen tells users to use the displayed URL and PIN. |
| Cast | **SOURCE IMPLEMENTED; DEVICE ACCEPTANCE PENDING** | `apps/cast/.../CastService.java` now owns MediaProjection, JPEG frames and LAN HTTP in a foreground service/notification; it has explicit states, bounded reconnect backoff, congestion frame drops, adaptive JPEG quality/FPS, network/screen/rotation handling, and cleanup paths. TV tracks phone state from real LAN attempts, shows `RECONNECTING` only while that report is fresh, otherwise `NO RECENT FRAME`; it releases cached bitmaps on detach/background/network change and signals Stop with HTTP 410. No Android build or phone/TV tests were possible; 10-cycle, denial, Wi-Fi recovery, leak/ANR acceptance remains PENDING. JPEGs are independently decodable keyframes; no MediaCodec encoder is used. Cast remains private-LAN HTTP only. Android 6 cannot capture phone audio. |
| APK trust / local install policy | **SOURCE ADDED; BUILD/DEVICE PENDING** | Existing `web/api/device/{releases,download}.js` and TV `ApkCatalogClient`/`ApkInstallQueue`/`ApkHistory` provide the read-only owner catalog, queue/progress/cancel/retry and AliOS history path. Added package-specific certificate SHA-256 trust storage, APK manifest minSdk parsing, signer/version policy, explicit new-package “Trust this signer & install” details, third-party installed-signer match with uninstall-first mismatch, and a local-file queue path reusing the existing queue/history. AliOS remains checked against its installed signer only; rollback remains separately confirmed with `pm install -r -d`. A durable self-update marker reports verified success/failure after launcher restart. Pure-Java `ApkTrustRulesTest` source exists; it cannot be executed here because `java`/`javac` are absent. Java grammar/static checks pass; Android build and device behavior remain unverified. |
| Cloud control | Catalog-only scope | Web copy now explicitly says it does not install APKs or control the TV. Existing cloud commands are release publish/revoke metadata only; there is no device-command channel. No cloud deployment. |
| Clock / Alarms | **SOURCE IMPLEMENTED; BUILD/DEVICE PENDING** | Added persistent local-time alarms, repeat-day scheduling, exact RTC_WAKEUP alarms, boot/time/timezone/package-replacement rescheduling, full-screen snooze/dismiss UI with a restart-safe audio/vibration service, and elapsed-realtime timer/stopwatch state with saved laps and exactly-once completion transition. Pure-Java DST/repeat test source is present but not run (no `java`/`javac`). API-23 grammar/XML checks pass; device delivery, reboot, DST, audio and vibration remain unverified. Manifest additions are limited to `RECEIVE_BOOT_COMPLETED` and `VIBRATE` for these requested behaviors. |
| Files | **SOURCE IMPLEMENTED; BUILD/DEVICE PENDING** | Added a non-root shared-storage browser for internal and mounted external roots discovered through Android APIs; API-23 read/write permission request and Settings denial path; folder navigation, metadata/sorting, open Intents, APK return to the existing verifier/queue, copy/move/rename/delete/new-folder with path-boundary checks and destructive confirmation, and `StatFs` totals. New dangerous permissions are exactly the user-authorized `READ_EXTERNAL_STORAGE` and `WRITE_EXTERNAL_STORAGE`. USB volume availability, vendor permission behavior, MIME handlers and file operations remain device-pending. |
| Gallery | **SOURCE IMPLEMENTED; BUILD/DEVICE PENDING** | MediaStore image/video grid, async bounded sampled thumbnails, date/name/size sort, image zoom/pan viewer with screen-sampled decoding, system video Intents, share/delete confirmation, corrupt/empty/permission handling and bitmap cache recycling are source-present. Media enumeration, MIME handlers, permission/revocation, large-image memory and physical-TV validation remain pending. No media is uploaded. |
| Music | **PARTIAL SOURCE; GUARANTEED SCREEN-OFF PLAYBACK BLOCKED** | MediaStore audio search/list, seek/progress, foreground service/notification, legacy audio focus, headset/USB disconnect handling, foreground notification to remain active when the screen turns off, and saved position for user-confirmed process-death resume are source-present. Actual codecs, focus routing, unplug behavior and screen-off playback require API-23 device validation. Guaranteed CPU-awake playback may require `WAKE_LOCK`, not authorized in the current permission scope. Audio stays local; no capture or upload. |
| App Library / Store | **PARTIAL; MULTI-APP CLOUD STORE NOT IMPLEMENTED** | App drawer now groups installed apps by All/Recent/System/Installed, searches names, shows package versions, and provides a confirmed Android uninstaller flow for non-system apps. Existing read-only cloud catalog and queue are AliOS-release-only; no multi-app cloud schema/catalog exists for categories, search, recents, versions, or third-party update listings. Offline installed-app launch/search remains available. |
| Widgets and dock reorder/pages | **BLOCKED / not implemented** | Existing fixed cards and pin/unpin remain; user-addable/reorderable native widgets are not implemented. |
| Close action | Renamed to “Close background apps” | UI now describes `killBackgroundProcesses()` as a best-effort Android request and reports memory delta as an estimate. Static Java/embedded-page checks pass. |

## Build and environment blocker

The requested launcher build command is Windows PowerShell:

```powershell
powershell -ExecutionPolicy Bypass -File scripts\build-launcher.ps1
```

This workspace has none of the required local tools/configuration:

- `powershell` / `pwsh`: not installed.
- JDK tools `java` / `javac`: not installed.
- Android SDK tools `aapt2`, `d8`, `apksigner`, `zipalign`: not installed.
- `toolchain.local.ps1`: absent; no SDK/JDK paths configured.
- `launcher/out/*.apk`: no build outputs exist.

The checkout also does not contain `PROMPT_FOR_AI.md`; no missing contents were inferred.

## Checks actually run on the current source

- Java grammar parsing with temporary `javalang`: **PASS**, all 57 Java sources (launcher, companion apps, and dependency-free policy/time tests).
- Focus pure-Java test source: **PRESENT, NOT RUN**; no Java runtime/compiler is installed.
- XML parsing: **PASS**, all 4 Android manifests/resource XML files.
- `web/` Node tests: **PASS**, 6 tests including device-token catalog/download routes and missing-release 404.
- `node --check`: **PASS** for every web JavaScript file.
- Updated Java/source and documentation whitespace checks: **PASS**. `git diff --check` cannot validate these extracted files because the current Git HEAD tracks only the uploaded source archive and the extracted project tree is untracked.
- Static version/package and permission review: package remains `com.alios.launcher`, versionCode 10 / versionName 0.9.0. Added only `RECEIVE_BOOT_COMPLETED` and `VIBRATE` for the requested Clock behaviors plus API-23 `READ_EXTERNAL_STORAGE` / `WRITE_EXTERNAL_STORAGE` for Files; no other permission changes.
- Supabase migration: unchanged and not executed against a database. No Vercel/Supabase project, migration run, deployment, health check, or live transfer is established.
- NSD, exact alarms, TV cast, APK install/signature, and physical-device flows: **NOT RUN**.

These checks do not establish Android compilation, API-23 runtime behavior, APK signing/badging/installability, cloud runtime behavior, or physical-TV correctness.

## Artifact facts and owner gates

- Expected launcher output: `launcher/out/AliOS-0.9.0.apk`.
- Cast source manifest is now versionCode 4 / versionName 0.4.0; Cast phone APK is **not produced**. The launcher’s checked-in `res/raw/alios_cast.apk` remains the previous embedded APK until `build-cast.ps1` and then `build-launcher.ps1` are run.
- Actual launcher output: **not produced**.
- APK size, SHA-256, badging, signer verification, install/update: **PENDING**; no APK exists.
- Existing signer remains `keystore/alios.keystore`; it was not changed or uploaded.
- Continue source work without the unavailable tools. Do not fabricate a build, hash, deployment, URL, or TV result. Do not install/release until the owner-side build, badging, signer, and TV checks pass.
