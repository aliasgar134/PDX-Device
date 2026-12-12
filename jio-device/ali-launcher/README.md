# Ali Launcher — Android TV home (Jio JMSC200A)

Pure Java Android framework launcher; no runtime dependencies, ads, network or trackers. Designed for the Jio box (Android 11, 2 GB RAM, 1080p). This source is **not yet built or TV-verified in the current sandbox**; see [research and verification](RESEARCH_AND_VERIFICATION.md).

## Home

The default **Deck** layout is inspired by Prism's one-screen hierarchy: a large
last-used/favorite app tile, an app grid ending in All Apps, and a dock with
All Apps, Wi-Fi, Android settings and Personalize. Settings cycles between
**Landscape** (new-install default; bundled mountain-lake photo with two compact
icon rails), **Deck**, curated **Rows**, and larger-art **Cinema** rails. On Home, typing
an app name opens the filtered app drawer; the remote Search key opens it
empty and Menu opens Ali Settings. This is our own Android-app UI; Prism's LG
remote bridge and Home Assistant functions are not part of Ali.


- Projectivy-inspired wallpaper-led home: optional local still-image wallpaper loaded off-thread (built-in scenes if unavailable), focus-driven hero with app title, banner (or icon fallback) and short crossfade; 16:9 cards with artwork, labels, focus outline and inexpensive property-animation lift.
- Curated editable `ROWS` constant near the top of `LauncherActivity.java`; Favorites, Recently opened rows from actual local launches, and an All Apps preview rail. Hold OK on a card for Open, Favorite, Hide and Android App Info actions. Settings can hide and reorder curated rows at runtime. Create your own categories, choose and reorder apps within each row, move the categories, hide them or delete them without uninstalling anything. Per-app shortcuts can be renamed locally (the real package and app are unchanged).
- Separate adaptive-column searchable All Apps drawer; Settings → Manage hidden apps. Hidden apps remain installed. Search supports keyboard input; D-pad/Enter and mouse activate native focusable tiles.
- Pinned top chrome with clock, Wi-Fi, apps and settings actions; rail focus scrolls towards a stable left pivot. Settings opens as a dimmed side panel over Home, with local wallpaper brightness, one-time sampled adaptive accent, built-in gradient scene selection, motion on/off, speed, outline, 12/24-hour clock, row visibility/order and reset. No live wallpaper shader runs per frame. Android TV, Wi-Fi, Apps and Developer shortcuts remain one click away. Back returns to Home.
- Discovery is dispatched after the first home layout to a single worker. Banner/icon loading is lazy. No video wallpaper, bitmap blur or network weather.

## Build

Requires JDK 17 + Android SDK platform 34 / build-tools 34.0.0 + PowerShell. From this directory:

```powershell
./build-apk.ps1 -JdkRoot <jdk-17> -SdkRoot <android-sdk>
# -> AliLauncher-debug.apk
```

**Check APK signing identity before updating a TV installation.** The script creates a local debug key; an APK signed by a different key cannot be installed with `adb install -r`. Do not uninstall the installed launcher merely to get around a signing mismatch without discussing loss of its local preferences.

```sh
adb install -r AliLauncher-debug.apk
adb shell am start -a android.intent.action.MAIN -c android.intent.category.LEANBACK_LAUNCHER -n com.ali.launcher/.LauncherActivity
adb shell cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.HOME
# Projectivy rollback, only if needed:
adb shell cmd package set-home-activity com.spocky.projengmenu/.ui.home.MainActivity
```

The app targets API 34, minimum API 26; pure Java, no native ABI dependency. HOME is handled by Android; there is no boot receiver or splash delay. See [verification checklist](RESEARCH_AND_VERIFICATION.md) for required real-TV screenshots and timing.
