# Ali Launcher — owned Android TV home screen (Jio JMSC200A)

Fully-owned, pure-framework Java launcher (no external dependencies, no
ads/trackers). Declares `HOME` + `LEANBACK_LAUNCHER`, so it can be trialled
side-by-side with Projectivy and only made default after on-TV verification.

## Editing the home rows (the customization point)

In `app/src/main/java/com/ali/launcher/LauncherActivity.java`, the `ROWS`
constant is the whole layout config:

```java
private static final Object[][] ROWS = {
        {"Ali",    new String[]{"com.duckduckgo.mobile.android", "org.smarttube.stable"}},
        {"Movies", new String[]{"org.smarttube.stable"}},
        {"Apps",   new String[]{"com.termux", "com.swordfish.lemuroid"}},
};
```

Add/remove rows or package names there, rebuild, reinstall. `All Apps` is
auto-discovered (leanback launchers first, then regular launchers), plus a
Settings row. Tiles are D-pad/mouse focusable with a pink focus ring and spring scale
animation; Back stays on Home (or closes overlays). Long-press a tile to
toggle it in **Favorites**. The first Settings tile (**Ali Settings**)
opens in-app settings: animations on/off, All Apps row visibility,
app drawer, clear favorites, reset. The **All Apps** drawer is a grid
whose column count adapts to screen width. App discovery and banner/icon
artwork load off the UI thread into a bounded cache (fast first frame);
the header shows focused-app artwork + large clock/date.

## Build (JDK 17 + Android SDK platform 34 / build-tools 34)

**Gradle-free (verified 2026-12-13 on the JMSC200A):** the app has zero
dependencies, so `build-apk.ps1` builds it directly with
aapt2 + javac + d8 + zipalign + apksigner — no Gradle/AGP download needed:

```powershell
./build-apk.ps1 -JdkRoot <jdk-17> -SdkRoot <android-sdk>
# -> AliLauncher-debug.apk (local debug key, build-manual/ intermediates)
```

Or with Gradle: no wrapper is committed (binary). Generate one with a
local Gradle 8.x once:

```sh
gradle wrapper --gradle-version 8.7   # one-time, produces gradlew + wrapper jar
./gradlew assembleDebug               # -> app/build/outputs/apk/debug/app-debug.apk
```

`compileSdk/targetSdk 34`, `minSdk 26` (the JMSC200A runs Android 11/API 30,
armeabi-v7a — the APK is Java-only, no native code).

## Install + trial on the STB (ADB already unlocked/persistent)

```sh
adb connect 192.168.1.250:5555
adb install -r AliLauncher-debug.apk
adb shell am start -a android.intent.action.MAIN -c android.intent.category.LEANBACK_LAUNCHER -n com.ali.launcher/.LauncherActivity
```

> **HOME chooser caveat:** installing a second HOME app clears the
> preferred HOME, so the HOME key shows a chooser until a default is
> pinned. On Android 11 (`cmd role` holder commands do not exist yet) pin
> explicitly with the `set-home-activity` command below — either keep
> Projectivy during the trial, or switch to Ali when ready.

Verify rows/focus with the remote + mouse first. Only then switch the
default HOME (Android 11):

```sh
# Make Ali the default HOME (only after on-TV verification):
adb shell cmd package set-home-activity com.ali.launcher/.LauncherActivity
# Verify:
adb shell cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.HOME
# Rollback to Projectivy:
adb shell cmd package set-home-activity com.spocky.projengmenu/.ui.home.MainActivity
```

## Status (verified 2026-12-13 on the real JMSC200A)

- v1: built (16.8 KB), installed side-by-side, rows/focus/tile-launch
  proven by screenshot; Projectivy re-pinned afterwards.
- Owner then set Ali as default HOME (`set-home-activity
  com.ali.launcher/.LauncherActivity`, resolve `isDefault=true`).
- v2 (this branch, merged to main): hero artwork header (focused app
  banner/icon + name), large clock + date, async discovery/artwork with
  bounded LruCache, banner artwork on tiles, spring focus scale,
  adaptive-column All Apps drawer, in-app **Ali Settings** (animations,
  All Apps row visibility, favorites, reset), long-press favorites.
  Built 25 KB, apksigner verified; installed on the TV (`-r` update over
  v2's own keystore — note: a fresh checkout uses a new local debug
  keystore, so the first install there needs one uninstall).
  Cold start `am start -W` TotalTime ≈ 412–447 ms (force-stop starts).
  On-TV screenshots verified: home hero/rows, row navigation + tile
  launch (SmartTube, Termux), Ali Settings overlay, All Apps drawer grid.
  Known small flaws left for the owner's UI upgrade pass: hero art box
  empty until first focus, drawer row-2 labels below fold scroll,
  chunky Close tiles in overlay headers.
