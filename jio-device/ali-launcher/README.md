# Ali Launcher — Android TV home (Jio JMSC200A)

Pure Java Android framework launcher: no runtime dependencies, ads, network, or trackers. Commit `9d6ca1b` has **partial real-TV evidence** on the JMSC200A (normal home, safe mode, initial D-pad navigation and launch); the owner-held build/install flow and remaining test gaps are documented in [research and verification](RESEARCH_AND_VERIFICATION.md).

## One home layout

Ali now opens **only** the scenic Landscape home requested by the owner: a clean mountain/lake photo across the screen (or the owner's selected local picture), a quiet upper stage with clock and a quick-access panel showing Android's actual network-validation state, and compact real-app icon rails in the lower half. No fabricated streaming tiles, LG status, or TV-frame image. The bundled image is decoded off-thread; the first frame uses a gradient until it is ready.

- Quick Launch uses real favorites, recent launches, and the editable `ROWS` package list in `LauncherActivity.java`. All Apps shows a compact preview; the top action opens the full searchable drawer. User-created categories appear as further rails below when populated. Row visibility/order changes affect Quick Launch.
- D-pad focus has explicit horizontal/vertical neighbors in the compact rails, a layered focus ring, lift and an optional subdued color wash. Keyboard typing on Home or on the focused drawer grid filters apps; Search opens the drawer and Menu opens Settings. The drawer retains its query across a catalog refresh and debounces filtering so rapid typing does not rebuild the grid on every keypress. Mouse hover focuses an item, left click opens it, and right click/long OK opens its actions. Animations and smooth scrolling respect Ali's Motion setting.
- App actions: Open, Favorite, Rename shortcut, Hide, Android App Info. Settings: local picture, brightness, adaptive accent, animation on/off and speed, focus outline, clock style, row/category editing, app visibility, and Android TV/Wi-Fi/Apps/Developer shortcuts. Back returns Home. No fake Watch Next or parental-control claim.
- App discovery runs asynchronously; up to 64 previously discovered real app labels/components are cached for the first frame and refreshed. Icons load lazily. A stale cached app can briefly appear until the scan finishes; launch failure is reported honestly.

## Build and install (owner PC)

Requires JDK 17, Android SDK platform 34 / build-tools 34.0.0, PowerShell, and ADB:

```powershell
cd jio-device/ali-launcher
# TV update: sign with the preserved owner keystore, never an ephemeral CI key.
./build-apk.ps1 -JdkRoot <jdk-17> -SdkRoot <android-sdk> -KeystorePath <owner-held-v2.keystore>
# AliLauncher-debug.apk
```

A locally built APK signed with a different certificate cannot replace the installed launcher with `adb install -r`. Do not resolve that by uninstalling unless the owner explicitly accepts the consequences.

```sh
adb install -r AliLauncher-debug.apk
adb shell am start -n com.ali.launcher/.LauncherActivity
adb shell cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.HOME
# Projectivy rollback if necessary:
adb shell cmd package set-home-activity com.spocky.projengmenu/.ui.home.MainActivity
```

The minimum API is 26; the Jio box runs Android 11. See the [real-TV verification checklist](RESEARCH_AND_VERIFICATION.md) for before/after screenshots, D-pad/mouse/keyboard checks, and timing. The bundled wallpaper is an asset, **not** a screenshot of Ali running on the TV.

## Owner-PC verification addendum (2026-12-13, real JMSC200A)

Superseding the sandbox note above: this Arena build was built on the
owner PC with `build-apk.ps1` (JDK 17 + SDK 34), installed on the real
TV, and set as default HOME. Cold start (`am start -W` after
force-stop): **325 ms**. On-TV screenshots verified by the owner side:
scenic home with quick-access panel + Quick Launch/All Apps rails,
searchable drawer grid, and the "Make it yours" settings panel
(motion, wallpaper, brightness, adaptive accent). This build is the
merged mainline (Arena branch `arena/25c0259a-pdx-device` merged over
the interim v2; launcher files taken from Arena). Its debug keystore
is the owner-held signer for updates (`-KeystorePath`); a different
keystore requires a one-time uninstall.
