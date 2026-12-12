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
Settings row. Tiles are D-pad/mouse focusable with a soft blue focus ring and a short,
interruptible scale/elevation transition (220 ms in, 160 ms out). The
wallpaper has a lightweight gradient scrim for contrast; no bitmap blur or
animation library is used. The Settings row has a Theme tile that cycles
through Midnight, Ocean, and Warm; the choice persists across restarts.
The clock also shows the local date. No network or location permission is
needed, so weather is intentionally not shown. Back stays on Home.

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

- Built with `build-apk.ps1` (JDK 17 Corretto + SDK 34): 16.8 KB APK,
  apksigner v2/v3 verified. Installed side-by-side via ADB (`Success`).
- On-TV proof: screenshots show the **Ali** row (DuckDuckGo focused,
  pink focus ring + SmartTube), **Movies** row, live clock; D-pad RIGHT
  moved focus to SmartTube and ENTER launched it
  (`org.smarttube.stable/...BrowseActivity` resumed).
- Projectivy was re-pinned as default HOME after the trial
  (`set-home-activity com.spocky.projengmenu/.ui.home.MainActivity`,
  resolve shows `isDefault=true`) and the TV was left on Projectivy home.
  Ali is **not** the default HOME yet — switch only on the owner's word.
