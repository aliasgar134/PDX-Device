# Ali Launcher redesign — research and verification (2026-12-12)

Read `docs/PDX_DEVICE_API.md` first. This is a launcher-only change: no cloud credentials, backend migrations or PerJarvis files involved. The following are **design references**, not imported code. GitHub search sorted by stars on 2026-12-12; rankings change. Features below come from project READMEs and Apple documentation, not claims that every implementation was audited line by line.

| Reference | Structure / focus / cards / motion / settings / boot lesson |
|---|---|
| [Apple tvOS Top Shelf](https://developer.apple.com/design/human-interface-guidelines/top-shelf) + [Images](https://developer.apple.com/design/human-interface-guidelines/images) | Hero above content, conspicuous focus and layered visual hierarchy; keep labels readable during depth motion. Adapted as focus-linked hero + cheap scale/gradient; **not** layered-image decoding or video. |
| [Aerial TV](https://github.com/pengchujin/aerial-tv) (~14.6k stars) | Home showcase above app grid; remote-focused first row, separate app grid; emphasizes actual TV boot/home verification. Adapted as hero, curated rows and separate drawer; no boot interception service. |
| [AndroidTVLauncher](https://github.com/JackyAndroid/AndroidTVLauncher) (~3.1k) | Leanback-style horizontal content rows, focus-driven remote traversal. Adapted by retaining Android's native focus/navigation instead of inventing a custom focus engine. |
| [Tigris](https://github.com/lesnolie/Tigris) (~714) | 16:9 branded banners with fallback, Top Shelf/dock distinction and grouped settings. Its README notes removal of a screenshot-based app switcher to cut image overhead: we likewise avoid screenshots/video and show package banners or icons. |
| [tvOS-Launcher](https://github.com/techgenius1/tvOS-Launcher) (~697) | Pure Java/no runtime dependencies, 5-column apps popup and hidden apps, customizable appearance. Adapted as framework-only drawer, persistent visibility and settings; no background network wallpaper feed. |
| [nielsvanvelzen/tv-launcher](https://github.com/nielsvanvelzen/tv-launcher) (~501) | Big-screen app grid and optional mobile launch entries; README cautions that WallpaperManager actions aren't implemented on some TVs. Adapted with built-in gradients instead of relying on TV wallpaper APIs. |
| [FLauncher fork](https://github.com/osrosal/flauncher) (~320) | Categories, category ordering, row/grid choice, wallpaper and Android Settings access. Adapted curated ROWS + separate grid; runtime row visibility but reorder still needs code edit. |
| [LTvLauncher](https://github.com/leanbitlab-org/LtvLauncher) (~519) | High-visibility focus, theme/focus settings, smart navigation and icon caching. Adapted outline toggle, lazy artwork cache and settings screen; no extra services. |

## Design and verification boundary

Home displays immediately using framework views; discovery runs on a single worker and results return on the UI thread. Package banners are preferred, with package icons as fallback. Favorites (hold OK) and recent launch history are local preferences, not fabricated app activity. Search filters the installed app grid. Backgrounds are static local gradients; no blur, remote images, service or ads. Native focus is retained for D-pad, Enter and mouse clicks.

**Unverified on this sandbox:** the required Windows PowerShell build (`build-apk.ps1`), APK installation, before/after on-TV screenshots, focus-state screencaps and measured cold-boot first-frame time. JDK 17, Android SDK 34 tools, PowerShell and ADB were not on PATH, and no confirmed reachable TV IP was supplied. Do not interpret this work as installed or TV-proven. Build/install evidence and numeric boot timing must come from the real JMSC200A.

Operator verification once TV/build host is available:
1. Capture pre-upgrade screenshot from currently installed launcher: `adb shell screencap -p /sdcard/ali-before.png` then `adb pull /sdcard/ali-before.png`.
2. Build with `./build-apk.ps1 -JdkRoot <jdk17> -SdkRoot <sdk34>`; install `AliLauncher-debug.apk` with `adb install -r`. **Check signing compatibility first**; if the installed APK used another signing key, `install -r` will fail and uninstalling may erase local preferences. Do not silently uninstall.
3. Launch Ali via `adb shell am start -W -n com.ali.launcher/.LauncherActivity`; record `TotalTime` as activity start timing, **not** first frame. For first frame on a cold force-stop, run `adb shell am force-stop com.ali.launcher` then `adb shell am start -W -n com.ali.launcher/.LauncherActivity` and `adb shell dumpsys gfxinfo com.ali.launcher framestats` or collect displayed-frame timing from ActivityTaskManager logs. Record exact command/output and device state.
4. Take screenshots after first render, focused banner after D-pad RIGHT, drawer, search, settings, hidden apps, and Back to Home. Test mouse click, keyboard Enter, hold OK favorite, launch/recent and HOME resolution. Keep Projectivy rollback: `adb shell cmd package set-home-activity com.spocky.projengmenu/.ui.home.MainActivity`.
