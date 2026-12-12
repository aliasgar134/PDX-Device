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
| [FLauncher fork](https://github.com/osrosal/flauncher) (~320) | Categories, category ordering, row/grid choice, wallpaper and Android Settings access. Adapted curated ROWS + separate grid; runtime row visibility and ordering are stored locally. |
| [LTvLauncher](https://github.com/leanbitlab-org/LtvLauncher) (~519) | High-visibility focus, theme/focus settings, smart navigation and icon caching. Adapted outline toggle, lazy artwork cache and settings screen; no extra services. |

## Design and verification boundary

Home displays immediately using framework views; discovery runs on a single worker and results return on the UI thread. Package banners are preferred, with package icons as fallback. Favorites (hold OK) and recent launch history are local preferences, not fabricated app activity. Search filters the installed app grid. Backgrounds are static local gradients; no blur, remote images, service or ads. Native focus is retained for D-pad, Enter and mouse clicks. The header is pinned, rail cards scroll toward a left pivot, and Settings overlays a dimmed Home. Android 11 cannot run Android 13 AGSL/RenderEffect blur, and Compose/WebView would abandon the pure-Java dependency-free build; the supplied shader, layered-parallax and web CSS proposals are deliberately not claimed as implemented. Native banners may be unavailable, so the fallback is the installed icon, not fabricated artwork.

**Build verified in Windows CI:** [run 49021927616](https://github.com/aliasgar134/PDX-Device/actions/runs/49021927616) passed SDK installation, `build-apk.ps1` (aapt2 → javac → d8 → zipalign → apksigner verify), and uploaded the CI-debug APK on branch commit `3acad00`. The CI debug key is ephemeral and may **not** match the installed TV APK's signing identity. **Still unverified:** installation, before/after on-TV screenshots, focus-state screencaps, keyboard/mouse behavior on hardware and measured cold-boot first-frame time. JDK 17, Android SDK 34 tools, PowerShell and ADB were not on this sandbox's PATH, and no confirmed reachable TV IP was supplied. Do not interpret CI as TV-proven.

Operator verification once TV/build host is available:
1. Capture pre-upgrade screenshot from currently installed launcher: `adb shell screencap -p /sdcard/ali-before.png` then `adb pull /sdcard/ali-before.png`.
2. Build with `./build-apk.ps1 -JdkRoot <jdk17> -SdkRoot <sdk34>`; install `AliLauncher-debug.apk` with `adb install -r`. **Check signing compatibility first**; if the installed APK used another signing key, `install -r` will fail and uninstalling may erase local preferences. Do not silently uninstall.
3. Launch Ali via `adb shell am start -W -n com.ali.launcher/.LauncherActivity`; record `TotalTime` as activity start timing, **not** first frame. For first frame on a cold force-stop, run `adb shell am force-stop com.ali.launcher` then `adb shell am start -W -n com.ali.launcher/.LauncherActivity` and `adb shell dumpsys gfxinfo com.ali.launcher framestats` or collect displayed-frame timing from ActivityTaskManager logs. Record exact command/output and device state.
4. Take screenshots after first render, focused banner after D-pad RIGHT, drawer, search, settings, hidden apps, and Back to Home. Test mouse click, keyboard Enter, hold OK favorite, launch/recent and HOME resolution. Keep Projectivy rollback: `adb shell cmd package set-home-activity com.spocky.projengmenu/.ui.home.MainActivity`.

## Projectivy-inspired direction (not a Projectivy fork)

[Projectivy's product page](https://projectivylauncher.com/) emphasizes an ad-free, wallpaper-led home, vertical categories, dynamic color and configurable layouts. We keep the ad-free, user-controlled categories and add an optional **local still-image wallpaper** (Android document picker with persisted URI, decoded off the main thread to at most ~1920×1080). Built-in gradients remain the no-picker fallback. Ali/Movies/Apps, user-created app categories and a capped All Apps preview sit in rails under the pinned header; the separate searchable drawer remains for the full collection. Category membership and order persist locally. Empty custom categories do not render on Home; no channel recommendations are fabricated. Local picture brightness is adjustable using cheap gradient scrims; a 7×7 wallpaper sample derives a bright, contrast-conscious accent once off-thread when the image loads. Shortcuts can be locally renamed without touching installed packages. We do **not** claim Projectivy's channels/Watch Next, animated wallpapers, HDMI controls, parental controls, backup/export, custom icon packs or plugin integration: those require separate data/permissions and hardware verification. In particular, a PIN prompt alone would not secure Android apps and is not advertised as parental control. No fake recommendation content is synthesized.

## Prism-inspired deck (2026-12-12)

[Prism](https://github.com/HaydenGriffin/prism) is primarily **an LG webOS remote bridge via Home Assistant and Glasshouse**, not a general Android app launcher. Its screenshot and `LauncherLayout.java` show a one-screen deck: a large Continue tile on the left, a 4×2 app grid on the right, a four-action dock, and a status line. We studied that geometry and wrote a native Ali variant: last actually launched/favorited app as a large tile, distinct app tiles, a fixed All Apps action, and a dock of real local actions. Initial empty discovery is labeled honestly. That deck and the later Rows/Cinema experiments are now historical source variants; the owner requested one Landscape home, so they are not selectable in Settings. Home keyboard typing opens a filtered drawer; Search and Menu keys have explicit routes. The lead tile never changes its title to a different focused app (which would misrepresent what OK launches); a separate status caption describes focus. Native square icons are preferred in Deck, while the Rows layout can use TV banners. App focus is restored after catalog refresh, and settings preserve scroll/focus across toggles. No LG, rooted-TV, Home Assistant, remote forwarding or fake "Continue on LG" state is claimed. Prism's Refract theme highlights a tile with its app colour; Ali uses one locally sampled wallpaper accent and a focus border instead of per-card blur or GPU-heavy effects. The screenshot in Prism's README is from its own emulator tour, **not** a screenshot of Ali Launcher.

### Closer Prism study and implementation boundaries

Inspected Prism `Theme.java`, `LauncherScreen.java`, `LauncherLayout.java` and `QuickSettingsScreen.java` through the public repository. Prism seeds its lead app from persisted state, redraws only when a visible catalog changes while retaining focus, and gives Refract a subdued app-colour wash. Ali now caches up to 64 previously discovered **real** app names/components for a faster populated first frame, marks the cache as refreshing, compares discovered packages/components before rebuilding, preserves app focus and derives a quiet per-app colour wash from an 8×8 drawable sample off-thread. A cached app uninstalled since the last scan may briefly appear until discovery completes; launch errors are shown rather than claiming success. Ali does not forward remotes to an LG or show unverified LG/HDMI status. Prism's actual launcher screenshot should be used only as a reference; Ali screenshots require the Jio box.

## Landscape reference supplied by owner

The supplied TV-in-a-room image is a **visual reference**, not an app wallpaper: it contains a TV bezel, furniture and illegible/generated UI. Ali bundles a separate clean alpine lake/mountain backdrop (`res/drawable/ali_landscape.jpg`, ~123 KB) with no device frame, text or fabricated app tiles. The **Landscape-only** home (including existing installations) leaves a scenic open upper stage, places a translucent quick-access panel at upper right, and puts two compact app-icon rails in the lower half. Rail apps are discovered locally; empty/loading/error messages are honest. Owners can still pick their own local photo. The bundled JPEG is decoded off-thread. `build-apk.ps1` now generates `R.java` with aapt2 and includes it in javac, required because the launcher now references a drawable resource ID. The panel reads Android's current link and `NET_CAPABILITY_VALIDATED` bit using only `ACCESS_NETWORK_STATE`; a Wi-Fi association without validation is explicitly labeled unverified, never called online. The photo and layout have **not** been viewed on the real Jio TV.

### Keyboard, mouse and animation acceptance

The intended compact-rail navigation uses explicit neighbor IDs for LEFT/RIGHT/UP/DOWN; focus animation uses interruptible scale/elevation and a two-stroke halo. Mouse hover requests native focus, left click launches, and right click or long OK opens actual app actions. Search/Menu keyboard keys and typing on Home route to real drawer/settings pages. When Motion is OFF, focus and rail scrolling are immediate rather than animated. These behaviors are **source-level only until the Jio box is tested**. Test with `adb shell input keyevent 22`, `20`, `23`, `82`, `84`, and a keyboard/mouse in person; collect screencaps of the focused first and second row, mouse hover, quick panel and drawer.

## Black-screen acceptance incident (owner PC, 2026-12-12)

Session 2 installed the earlier UI candidate after an `INSTALL_FAILED_UPDATE_INCOMPATIBLE`, saw a black TV screencap while the Ali activity/process remained resumed, then restored v2 from `main` and confirmed a working TV screenshot. This is **not** a proven root cause; absent a full main-thread trace/render log, the suspected path is first-frame heavy composition or hardware bitmap/overlay rendering. The new candidate first draws a plain framework text/background fallback, then composes the rich screen after 120 ms. It also has an intent-only safe-mode render that skips all bitmap, app scanning and overlay work; `AliLauncher` logs the first `dispatchDraw` size and composition state. This is a diagnostic/recovery change, **not proof the black screen is fixed**. Do not merge until normal-mode screenshots from the box show content.

Owner PC acceptance with its existing v2 signing key, kept outside the repo:

```powershell
./build-apk.ps1 -JdkRoot <jdk17> -SdkRoot <sdk34> -KeystorePath <owner-held-v2-debug.keystore>
adb connect 192.168.1.250:5555
adb install -r ./AliLauncher-debug.apk   # must report Success; do not uninstall v2
adb shell am force-stop com.ali.launcher
adb shell am start -n com.ali.launcher/.LauncherActivity --ez ali_safe_mode true
adb shell screencap -p /sdcard/ali-safe.png
adb pull /sdcard/ali-safe.png
adb shell am force-stop com.ali.launcher
adb shell am start -n com.ali.launcher/.LauncherActivity
adb shell screencap -p /sdcard/ali-normal.png
adb pull /sdcard/ali-normal.png
adb logcat -d -s AliLauncher:I AndroidRuntime:E OpenGLRenderer:E Choreographer:W
adb shell dumpsys gfxinfo com.ali.launcher
```

If safe mode is visible but normal mode black, gather a main-thread stack / UI hierarchy and isolate wallpaper versus rail layers. If safe mode is also black, investigate the activity/window/surface/display path rather than guessing at bitmap optimization. Keep v2 backup available and restore it if needed; **never bypass a signing mismatch by uninstalling without the owner's informed approval**. CI debug APKs use ephemeral signing and are not update candidates for the TV.

Persistent signing: retain the owner PC's v2 debug keystore outside Git and use `-KeystorePath` for every owner-PC update. For eventual releases, use a separate owner-held release keystore injected into CI as encrypted secret/file with password environment variables, never in source/chat or a downloadable artifact; migrate only with a deliberate signed transition plan, since Android cannot update across signing identities. CI's generated debug key must never be treated as a stable TV signer.
