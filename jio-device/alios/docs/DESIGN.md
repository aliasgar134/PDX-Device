# AliOS Design System — Golden Gate

> **Source of truth for every pixel.** If a screen does not follow this, fix the screen, not the system.
> AliOS is a calm, cinematic, Apple-adjacent home for a 1920×1080 TV viewed at 3 metres. One focal point, one accent, generous negative space. Glass, gradients and vignettes imply depth — no drop shadows, no pure black, no neon.

---

## 1. Principles

| # | Principle | What it means in practice |
|---|-----------|---------------------------|
| 1 | **Calm before clever** | One focal point per screen; one accent; generous negative space. If two things compete, remove one. |
| 2 | **Depth, not decoration** | Glass, gradients and vignettes imply layers. Never add a shadow or border that doesn't explain depth. No pure black (`#000000`) and no neon. |
| 3 | **Apple-adjacent, not a clone** | Borrow restraint and hierarchy — generous padding, thin type for display, medium for labels — not literal icons. |
| 4 | **3-metre legibility** | Minimum body 13.5 dp. Primary text ≥ 4.5:1 contrast. Titles must be readable without leaning forward. |
| 5 | **Motion explains** | Entrances rise/fade; exits recede. Nothing bounces without meaning. Motion runs at 60 fps or it is simplified. |
| 6 | **Never overlap** | Cards, headers, rows and dock must have a measured gap at 1008 px app height (1080 with the 72 px nav bar). Test at 90 / 100 / 115 % text scale. |
| 7 | **D-pad first, touch second** | Every action reachable with arrows + OK. Touch/hover is a bonus. Visible focus ring at all times. |

---

## 2. Colour Tokens

### 2.1 Base / surfaces

| Token | Value | Usage |
|-------|-------|-------|
| Boot background | `#05070C` | Cold-start boot screen |
| Desktop base | `#070B12` | Fallback when wallpaper fails |
| Night wallpaper | `#162B49 → #080D19` | Gradient fallback for night |
| Sunset wallpaper | `#583243 → #241520` | Alternative wallpaper |
| Glass fill | `white @ 10%` (`#1AFFFFFF`) | Cards, sheets, dock |
| Glass stroke | `white @ 16%` (`#29FFFFFF`) | Hairline around glass |
| Glass hover | `white @ 15%` (`#26FFFFFF`) | Hover/focus highlight |
| Sheet scrim | `#E6000714` (90 % scrim, `0xE6000714`) | Overlay behind sheets so desktop never peeks through |

### 2.2 Text

| Token | Dark themes | Light theme |
|-------|-------------|-------------|
| Primary | `#EDF3FF` (`0xFFEDF3FF`) | `#142439` (`0xFF142439`) |
| Secondary | `#AAB8CC` | `#41556B` |
| Tertiary / meta | `#93AAC8` (`0xFF93AAC8`) | `#5C7089` |
| Disabled | `primary @ 38%` | `primary @ 38%` |

Always verify with `Palette.contrast()` — body ≥ 4.5:1, large text ≥ 3:1.

### 2.3 Accents — one per screen

| Name | Dark | Light (resolves to) |
|------|------|----------------------|
| Blue | `#9DC3FF` | `#225A91` |
| Teal | `#81DED4` | `#225A91` |
| Green | `#A0DCB1` | `#225A91` |
| Amber | `#FFD28B` | `#225A91` |
| Orange | `#FFB68B` | `#225A91` |
| Red | `#FF9E9E` | `#225A91` |
| Pink | `#F6A7D2` | `#225A91` |
| Violet | `#C4ADFF` | `#225A91` |

Semantic: **success** `#7ED9A6`, **warning** `#FFD28B`, **danger** `#FF8F8F`.

Accent and theme are independent. In Light theme every accent resolves to `#225A91` (see `Palette.accent()`).

### 2.4 Themes

`Midnight` (0), `Graphite` (1), `Ocean` (2), `Sunset` (3), `Aurora` (4), `Forest` (5), `Rose` (6), `Light` (7), `Auto` (8 → Light 07:00–19:00, otherwise Midnight). See `Palette.TOP[] / BOTTOM[] / resolved()`.

---

## 3. Typography

| Role | Typeface | Size | Tracking |
|------|----------|------|----------|
| Screensaver clock | `sans-serif-thin` | 21.5 % of screen height | −0.035 |
| Focus clock | `sans-serif-thin` | 98 dp | −0.03 |
| Greeting title | `sans-serif-medium` | 26 dp | 0 |
| Section title / Quick | `sans-serif-medium` | 15 dp | 0 |
| Body | `sans-serif` (regular) | 13.5 dp | 0 |
| Row label | `sans-serif` | 13.5 dp | 0 |
| Caption / meta | `sans-serif` | 12 dp | 0.02 |
| Overline / name | `sans-serif-light` | 10.5–20 dp | 0.18–0.34, uppercase |

Rules:
- Use `sans-serif-light` for large numerals/display.
- Use `sans-serif-medium` for labels.
- Never more than **three** sizes on one card.
- Phone page: system UI font, `h1 25px/600/-0.5px`, body `16px`, small `12.5px`.

---

## 4. Geometry & Spacing

- **8 dp grid.** Common gaps: `8 / 12 / 16 / 24 / 40`.
- **Outer margin** `40 dp`; **card padding** `24 dp`; **sheet padding** `24 dp`.
- **Radii:** cards `22 dp`, dock `26 dp`, sheets `26 dp`, rows `12 dp`, icon tiles `11 dp`, pills fully rounded.
- **Greeting card** `430×220 dp`; **Quick card** `330×238 dp`; **recent tile** `57×72 dp`, gap `8 dp`.
- **Row pitch:** Quick `44 dp`; Apple menu `36 dp`; Control Centre `38 dp`; menu bar `30 dp`.
- **Dock:** item `56 dp`, gap `10 dp`, padding `12 dp`, height `76 dp`.
- **Safe area:** system nav bar is `72 px`. App window is `1920×1008`. **Never** draw interactive content under `y = 1008` in 1080 space. Never hide the nav bar (`LAYOUT_STABLE | FULLSCREEN` only).
- **Touch targets** ≥ `48 dp`. **D-pad focus ring:** `2 dp` accent @ 70 % + `3 dp` white @ 10 % halo.
- **Touch mapping:** for `input tap/swipe` use `getRealMetrics()` (1080), not `getDisplayMetrics()` (1008).

---

## 5. Motion

| Element | Duration | Curve | Notes |
|---------|----------|-------|-------|
| Desktop card entrance | 620 ms | cubic ease-out | 120 ms stagger, 14 dp rise + fade |
| Dock entrance | 780 ms | backOut | 46 dp rise; no idle bounce |
| Sheet enter | 220 ms | scale 0.96→1 + fade | — |
| Sheet exit | 180 ms | fade + scale down | Generation guard so rapid open/close doesn't overlap |
| Apple menu / Control Centre | 190 ms | slide down 12 dp + scale 0.96→1 + fade | — |
| Sheen | 1.2 s sweep every 9 s | easeOut | Only while desktop is visible |
| Focus | 1 s clock pulse; soft ring glow; completion burst | — | Pulse pauses when minimized |
| Screensaver | Continuous but slow (no flashing); stars 280 max | — | — |
| Phone | 150–200 ms ease-out; pressed scale 0.98; haptic 8–12 ms | — | — |

**Prefs:** `motion` 0 = full, 1 = reduced (fades only), 2 = off. Never animate inside `onDraw` without honouring it. Target **60 fps**; if a frame exceeds 16 ms, simplify rather than add.

**Idle pacing:** desktop idle ≤ 30 fps; overlays (sheets, Focus, Cast, ambient) pause the desktop; no busy loops; `postInvalidateOnAnimation()` only when something moved.

---

## 6. Components

### 6.1 Desktop card
Glass fill/stroke, 22 dp radius, title, meta line, content. Hover/focus lift by 1–2 dp only. Title `sans-serif-medium 15 dp`, body `13.5 dp`.

### 6.2 Dock
Glass bar, 8 pinned apps + Focus, Cast, Settings and Close-all (12 max), 56 dp icons, active dot, no labels. Item gap 10 dp, bar padding 12 dp. Magnification on hover: `exp(-d²/2σ²)` with σ = 120 dp, max 1.40× (mouse) or 1.24× (D-pad).

### 6.3 Menu bar
30 dp tall, left: Apple glyph + **Apps** + **Settings**, right: remote dot + clock. Background `black @ 40%` + white @ 8% glass.

### 6.4 Apple menu
288 dp panel, 36 dp rows, flat text rows, hairline separators, 112 dp info header (version, model, remote URL, PIN). No submenus. Slides down with 190 ms easing.

### 6.5 Control Centre
336 dp panel, 38 dp rows, label left / value right, volume as 10-segment bar (`▮`/`▯`).

### 6.6 Sheets
Full-height right sheet or centred panel; header (title + subtitle) fixed, content scrolls via `ScrollView`. After layout call `scrollTo(0,0)`. Never auto-focus the first row. Scrim `0xE6000714`.

### 6.7 Pills
44–52 dp tall, accent fill for primary, glass for secondary, **one** primary per screen.

### 6.8 Empty states
One line of copy, one action, no illustrations. Example: “Nothing here yet”.

### 6.9 Errors
What happened + what to do next, in plain language. Never show a raw exception on screen; record it to `last_error` and surface a human message.

### 6.10 Phone
Bottom-safe tabs, 52 px buttons, 16 px inputs, 13 px radius, dark `#0B1524` base, accent `#A1C5FA`, 44 px minimum targets, `viewport-fit=cover`. Must feel like a PWA when added to home screen (see manifest).

---

## 7. Copy

- Sentence case, warm, short.
- Examples: “Good evening”, “Make AliOS yours.”, “Swipe up to begin”, “One quiet highlight”, “Nothing here yet”.
- Never say “Error 500” or “null”.
- Locale: India — IST, `EEEE, d MMMM`, 12-hour default for the screensaver (with AM/PM).

---

## 8. Accessibility

- `contentDescription` on every custom view and `ImageButton` (canvas UI has none today — add descriptions via `setContentDescription` on the host View and announce via `AccessibilityEvent`).
- Announce screen changes and toasts through `AccessibilityEvent`.
- Focus order: **menu bar → cards → dock → content**; visible focus ring at all times.
- Text scale 90 / 100 / 115 % must not clip; test the longest labels (e.g. “Phone Remote”, “Mouse scroll · Arrows”).
- Contrast ≥ 4.5:1 for body, ≥ 3:1 for large text; verify with `Palette.contrast()`.
- Reduced motion must remove parallax / sheen / pulses, not just shorten them.
- Screensaver always shows a 12-hour clock with AM/PM; the desktop clock honours the 24-hour setting independently.

---

## 9. Implementation Notes

- All custom UI is drawn in `onDraw`; reuse `dp()` helpers, never raw pixels.
- Use `Palette` for every colour; never hardcode `#` in a View.
- Motion via `SystemClock.uptimeMillis()` + `postInvalidateOnAnimation()`.
- Preferences via `Prefs` (`alios_prefs`), keys documented in `docs/ARCHITECTURE.md`.
- Guard fragile UI with `Guard.run()` — it records `last_error` instead of crashing.
- Never hardcode version string — use `appVersion()` / `PackageManager`.

---

*Last updated for AliOS 0.9.0. Keep this file current — every new screen must be checked against it before it ships.*
