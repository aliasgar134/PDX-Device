package com.alios.launcher;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.media.AudioManager;
import android.os.SystemClock;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.Locale;

/**
 * Golden Gate home, drawn natively: wallpaper with pointer parallax, a menu
 * bar, desktop glass cards, a magnifying dock, Launchpad, the Apple menu and
 * a Control Center. Everything is one custom View so it stays at frame rate
 * on the S905X while the air-mouse glides across it.
 */
final class GoldenHome extends View {
  private final MainActivity host;
  private final Prefs prefs;

  // ── data ────────────────────────────────────────────────────────────────
  private static final class Item {
    final int kind; // 0 launchpad, 1 app, 2 settings, 3 trash
    final MainActivity.AppEntry app;
    Item(int k, MainActivity.AppEntry a) { kind = k; app = a; }
  }

  private final ArrayList<Item> dock = new ArrayList<Item>();
  private ArrayList<MainActivity.AppEntry> apps = new ArrayList<MainActivity.AppEntry>();
  private ArrayList<MainActivity.AppEntry> recent = new ArrayList<MainActivity.AppEntry>();

  // ── modes & focus ───────────────────────────────────────────────────────
  private static final int DESKTOP = 0, LAUNCHPAD = 1, APPLE = 2, CC = 3;
  private int mode = DESKTOP;
  private static final int Z_MENU = 0, Z_CARD = 1, Z_DOCK = 2;
  private int zone = Z_DOCK;
  private int menuSel = 1, cardSel = 0, dockSel = 0;

  private static final int LP_COLS = 6, LP_ROWS = 4, LP_PAGE = LP_COLS * LP_ROWS;
  private int lpSel = 0, lpPage = 0;
  private String lpQuery = "";
  private String cachedLpQuery = null;
  private ArrayList<MainActivity.AppEntry> cachedLpList = new ArrayList<MainActivity.AppEntry>();

  private final String[] amRows = {"About This Box", "System Settings…", "Apps", "Sleep", "Lock Screen", "Play Hello Again", "Calculator", "Terminal", "Notes", "Weather"};
  private int amSel = 1;
  private static final String[] CC_ROWS = {"Phone Remote", "Screensaver", "Wallpaper", "Play hello", "Clock", "Volume", "System Settings", "Lock Screen"};
  private int ccSel = 0;

  // ── animation ──────────────────────────────────────────────────────────
  private final long born = SystemClock.uptimeMillis();
  private float[] scales = new float[0];
  private int scaledFor = -1;
  private boolean mouse;
  private float hoverX = -1000, hoverY = -1000;
  private float parX, parY, parTX, parTY;
  private float downX, downY, downT2;
  private boolean moved;
  private int bounceI = -1;
  private float bounceT = 1f;
  private long lpBorn = SystemClock.uptimeMillis();
  private long menuBorn = SystemClock.uptimeMillis();

  // ── paints ─────────────────────────────────────────────────────────────
  private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
  private final Paint t = new Paint(Paint.ANTI_ALIAS_FLAG);
  private final Typeface light = Typeface.create("sans-serif-light", Typeface.NORMAL);
  private final Typeface medium = Typeface.create("sans-serif-medium", Typeface.NORMAL);
  private Bitmap wall;
  private final Path apple = Glyphs.apple();
  private final Path gear = Glyphs.gear(10f);
  private final Path trash = Glyphs.trash(11f);
  private final Path lpMark = Glyphs.launchpad(11f);
  private final Path timerM = Glyphs.timer();
  private final Path castM = Glyphs.cast();
  private String clockCache = "";
  private long clockAt;
  // Performance: cached formatters and geometry (avoid allocation in onDraw)
  private final SimpleDateFormat clock24Fmt = new SimpleDateFormat("EEE d MMM   HH:mm", Locale.US);
  private final SimpleDateFormat clock12Fmt = new SimpleDateFormat("EEE d MMM   h:mm a", Locale.US);
  private final SimpleDateFormat greetFmt = new SimpleDateFormat("EEEE, d MMMM", Locale.US);
  private final java.util.Calendar greetCal = java.util.Calendar.getInstance();
  private final Date greetDate = new Date();
  private final Date clockDate = new Date();
  private int lastGreetHour = -1;
  private String lastGreetLine = "";
  private String lastDateLine = "";
  private String greetLine = "";
  private String greetingTitle = "";
  private String cachedUserName = "";
  private long lastDateAt = 0;
  private long quickAt = 0;
  private final String[] quickLabels = {"Phone Remote", "Screensaver", "Wallpaper"};
  private final String[] quickValues = {"On", "1 min", "Night"};
  private final RectF tmpRect = new RectF();
  private final RectF tmpRect2 = new RectF();
  private final RectF tmpRect3 = new RectF();
  private final RectF boxRect = new RectF();
  private final RectF cachedBar = new RectF();
  private final RectF cachedCard1 = new RectF();
  private final RectF cachedCard2 = new RectF();
  private final RectF[] menuCache = new RectF[]{new RectF(), new RectF(), new RectF(), new RectF()};
  private RectF[] dockItems = new RectF[0];
  private RectF[] recentItems = new RectF[6];
  private final RectF[] lpCells = new RectF[LP_PAGE];
  private final RectF lpSearchRect = new RectF();
  private final RectF[] ccRowsCache = new RectF[CC_ROWS.length];
  private final RectF[] amRowsCache = new RectF[10];
  private boolean menuCacheValid = false;
  private int cachedW = -1, cachedH = -1;
  private int lastWallRes = -1;
  private final Matrix wallMatrix = new Matrix();
  private Shader wallTopShade, wallBottomShade;
  private int shadeW = -1, shadeH = -1;

  GoldenHome(MainActivity activity) {
    super(activity);
    host = activity;
    prefs = activity.prefs;
    t.setTypeface(light);
    for (int i = 0; i < recentItems.length; i++) recentItems[i] = new RectF();
    for (int i = 0; i < lpCells.length; i++) lpCells[i] = new RectF();
    for (int i = 0; i < ccRowsCache.length; i++) ccRowsCache[i] = new RectF();
    for (int i = 0; i < amRowsCache.length; i++) amRowsCache[i] = new RectF();
    setFocusable(true);
    setFocusableInTouchMode(true);
    reload();
  }

  private float dp(float v) { return v * getResources().getDisplayMetrics().density; }
  private static float clamp01(float v) { return v < 0f ? 0f : (v > 1f ? 1f : v); }
  private static float easeOut(float x) { return 1f - (1f - x) * (1f - x) * (1f - x); }
  private static float backOut(float x) {
    final float c1 = 1.70158f, c3 = c1 + 1f, y = x - 1f;
    return 1f + c3 * y * y * y + c1 * y * y;
  }

  /** Re-reads the app list, dock pins and wallpaper preference. */
  void reload() {
    apps = host.homeApps();
    recent = host.homeRecent();
    cachedLpQuery = null;
    dock.clear();
    dock.add(new Item(0, null));
    ArrayList<MainActivity.AppEntry> pinned = new ArrayList<MainActivity.AppEntry>();
    String pins = prefs.text("pins", ",");
    for (String pkg : pins.split(",")) {
      MainActivity.AppEntry a = find(pkg);
      if (a != null) pinned.add(a);
    }
    if (pinned.isEmpty()) for (int i = 0; i < Math.min(8, apps.size()); i++) pinned.add(apps.get(i));
    for (int i = 0; i < Math.min(8, pinned.size()); i++) dock.add(new Item(1, pinned.get(i)));
    dock.add(new Item(4, null));
    dock.add(new Item(5, null));
    dock.add(new Item(2, null));
    dock.add(new Item(3, null));
    if (dockItems.length != dock.size()) {
      dockItems = new RectF[dock.size()];
      for (int i = 0; i < dockItems.length; i++) dockItems[i] = new RectF();
      scales = new float[dock.size()];
      for (int i = 0; i < scales.length; i++) scales[i] = 1f;
    }
    if (dockSel >= dock.size()) dockSel = dock.size() - 1;
    // Wallpaper will be reloaded via loadWall() with sampling; recycle old
    if (wall != null) { wall.recycle(); wall = null; }
    lastWallRes = -1;
    menuCacheValid = false;
    lastGreetHour = -1;
    invalidate();
  }

  private Bitmap loadWall(int w, int h) {
    int resId = prefs.number("gw_wall", 0, 0, 1) == 1 ? R.drawable.gw_sunset : R.drawable.gw_night;
    if (wall != null && lastWallRes == resId && cachedW == w && cachedH == h) return wall;
    if (wall != null) { try { wall.recycle(); } catch (Throwable ignored) {} wall = null; }
    try {
      BitmapFactory.Options opts = new BitmapFactory.Options();
      opts.inJustDecodeBounds = true;
      BitmapFactory.decodeResource(getResources(), resId, opts);
      int sw = opts.outWidth > 0 ? opts.outWidth : 1920;
      int sh = opts.outHeight > 0 ? opts.outHeight : 1080;
      int sample = 1;
      // Sample down: keep bitmap ≤ 8 MB (RGB_565 = 2 bytes/px) and not larger than 1.3× screen
      int targetW = Math.max(w, 1920);
      while ((sw / sample) > targetW * 1.35f || (sh / sample) > 1080 * 1.35f) sample *= 2;
      // Ensure sampled bitmap stays under ~8 MB
      while ((sw / sample) * (sh / sample) * 2 > 8 * 1024 * 1024) sample *= 2;
      opts.inJustDecodeBounds = false;
      opts.inSampleSize = sample;
      opts.inPreferredConfig = Bitmap.Config.RGB_565;
      opts.inScaled = false;
      Bitmap b = BitmapFactory.decodeResource(getResources(), resId, opts);
      if (b != null) {
        lastWallRes = resId;
        cachedW = w; cachedH = h;
        return b;
      }
    } catch (Throwable ignored) {}
    // Fallback unscaled
    try { return BitmapFactory.decodeResource(getResources(), resId); } catch (Throwable ignored) {}
    return null;
  }

  private MainActivity.AppEntry find(String pkg) {
    for (MainActivity.AppEntry a : apps) if (a.pkg.equals(pkg)) return a;
    return null;
  }

  private String clock() {
    long now = SystemClock.uptimeMillis();
    if (now - clockAt > 4000 || clockCache.length() == 0) {
      // Cached formatters (no allocation per frame)
      clockDate.setTime(System.currentTimeMillis());
      if (prefs.yes("clock24", true)) clockCache = clock24Fmt.format(clockDate);
      else clockCache = clock12Fmt.format(clockDate);
      clockAt = now;
    }
    return clockCache;
  }

  @Override protected void onSizeChanged(int w, int h, int oldw, int oldh) {
    super.onSizeChanged(w, h, oldw, oldh);
    menuCacheValid = false;
  }

  // ── geometry (cached where possible to avoid RectF allocation per frame) ──
  private float menuH() { return dp(30f); }

  private RectF[] menuRects() {
    // Reuse menuCache to avoid allocation; caller must not hold reference across frames
    float h = menuH();
    float x = dp(12f);
    menuCache[0].set(x, 0, x + dp(26f), h);
    x += dp(26f) + dp(4f);
    t.setTypeface(medium);
    t.setTextSize(dp(13f));
    float wa = t.measureText("Apps");
    menuCache[1].set(x, 0, x + wa + dp(20f), h);
    x += wa + dp(20f) + dp(2f);
    float ws = t.measureText("Settings");
    menuCache[2].set(x, 0, x + ws + dp(20f), h);
    t.setTypeface(light);
    t.setTextSize(dp(13f));
    float wc = t.measureText(clock());
    menuCache[3].set(getWidth() - dp(12f) - wc - dp(14f), 0, getWidth() - dp(8f), h);
    menuCacheValid = true;
    return menuCache;
  }

  // Writes dock bar into out and also caches it for dockItem
  private void dockBar(RectF out) {
    int n = Math.max(1, dock.size());
    float item = dp(56f), gap = dp(10f), pad = dp(12f);
    float w = n * item + (n - 1) * gap + pad * 2f;
    float h = dp(76f);
    float x = (getWidth() - w) / 2f;
    float y = getHeight() - h - dp(18f);
    out.set(x, y, x + w, y + h);
  }
  private RectF dockBar() { dockBar(cachedBar); return cachedBar; }

  private void dockItem(int i, RectF out) {
    dockBar(tmpRect);
    float item = dp(56f), gap = dp(10f), pad = dp(12f);
    float x = tmpRect.left + pad + i * (item + gap);
    float y = tmpRect.top + (tmpRect.height() - item) / 2f;
    out.set(x, y, x + item, y + item);
  }
  private RectF dockItem(int i) {
    if (i < 0 || i >= dockItems.length) return tmpRect3;
    dockItem(i, dockItems[i]);
    return dockItems[i];
  }

  private void card1(RectF out) { out.set(dp(40f), dp(56f), dp(40f) + dp(430f), dp(56f) + dp(220f)); }
  private RectF card1() { card1(cachedCard1); return cachedCard1; }
  private void card2(RectF out) { float w = dp(330f), h = dp(238f); out.set(getWidth() - dp(40f) - w, dp(56f), getWidth() - dp(40f), dp(56f) + h); }
  private RectF card2() { card2(cachedCard2); return cachedCard2; }

  private void recentTile(int i, RectF out) {
    RectF c = card1();
    float w = dp(57f), h = dp(72f), gap = dp(8f);
    float x = c.left + dp(24f) + i * (w + gap);
    float y = c.top + dp(106f);
    out.set(x, y, x + w, y + h);
  }
  private RectF recentTile(int i) {
    if (i < 0 || i >= recentItems.length) return tmpRect3;
    recentTile(i, recentItems[i]);
    return recentItems[i];
  }

  private RectF ccRow(int i) {
    float w = dp(320f), x = getWidth() - dp(18f) - w, y0 = menuH() + dp(8f);
    float h = dp(38f);
    RectF r = ccRowsCache[i];
    r.set(x, y0 + i * h, x + w, y0 + (i + 1) * h);
    return r;
  }

  private RectF amRow(int i) {
    float w = dp(280f), x = dp(14f), y0 = menuH() + dp(6f) + amInfoH();
    float h = dp(36f);
    RectF r = amRowsCache[i];
    r.set(x, y0 + i * h, x + w, y0 + (i + 1) * h);
    return r;
  }

  private float amInfoH() { return dp(112f); }

  private RectF lpSearch() {
    float w = dp(300f), h = dp(40f);
    lpSearchRect.set(getWidth() / 2f - w / 2f, dp(44f), getWidth() / 2f + w / 2f, dp(44f) + h);
    return lpSearchRect;
  }

  private float lpCellW() { return Math.min(dp(150f), (getWidth() - dp(120f)) / LP_COLS); }
  private float lpCellH() { return dp(122f); }

  private RectF lpCell(int idx) {
    int col = idx % LP_COLS, row = (idx / LP_COLS) % LP_ROWS;
    float cw = lpCellW(), ch = lpCellH();
    float totalW = cw * LP_COLS;
    float x0 = (getWidth() - totalW) / 2f;
    float y0 = dp(110f);
    RectF cell = lpCells[idx];
    cell.set(x0 + col * cw, y0 + row * ch, x0 + (col + 1) * cw, y0 + (row + 1) * ch);
    return cell;
  }

  private ArrayList<MainActivity.AppEntry> lpList() {
    if (cachedLpQuery != null && cachedLpQuery.equals(lpQuery)) return cachedLpList;
    cachedLpList.clear();
    String q = lpQuery.toLowerCase(Locale.US);
    for (MainActivity.AppEntry a : apps) if (a.label.toLowerCase(Locale.US).contains(q)) cachedLpList.add(a);
    cachedLpQuery = lpQuery;
    return cachedLpList;
  }

  // ── helpers ────────────────────────────────────────────────────────────
  private void glass(Canvas c, RectF r, float radius, float fill, float border) {
    p.setStyle(Paint.Style.FILL);
    p.setColor(0x59000000);
    tmpRect.set(r.left + dp(2f), r.top + dp(4f), r.right + dp(2f), r.bottom + dp(4f));
    c.drawRoundRect(tmpRect, radius, radius, p);
    p.setColor(((int) (fill * 255) << 24) | 0xFFFFFF);
    c.drawRoundRect(r, radius, radius, p);
    // soft sheen across the top third - the Apple "glass" tell
    p.setShader(new android.graphics.LinearGradient(0, r.top, 0, r.top + r.height() * 0.45f,
      ((int) (border * 200) << 24) | 0xFFFFFF, 0x00FFFFFF, android.graphics.Shader.TileMode.CLAMP));
    c.drawRoundRect(r, radius, radius, p);
    p.setShader(null);
    p.setStyle(Paint.Style.STROKE);
    p.setStrokeWidth(dp(1f));
    p.setColor(((int) (border * 255) << 24) | 0xFFFFFF);
    tmpRect.set(r.left + dp(0.5f), r.top + dp(0.5f), r.right - dp(0.5f), r.bottom - dp(0.5f));
    c.drawRoundRect(tmpRect, radius, radius, p);
    p.setStyle(Paint.Style.FILL);
  }

  private void text(Canvas c, String s, float x, float y, float size, int color, boolean med, Paint.Align align) {
    t.setTypeface(med ? medium : light);
    t.setTextSize(size);
    t.setTextAlign(align);
    t.setColor(0x66000000);
    c.drawText(s, x, y + dp(1f), t);
    t.setColor(color);
    c.drawText(s, x, y, t);
  }

  private void icon(Canvas c, MainActivity.AppEntry a, RectF box, float radius) {
    p.setStyle(Paint.Style.FILL);
    p.setColor(0x1FFFFFFF);
    c.drawRoundRect(box, radius, radius, p);
    Drawable d = a == null ? null : a.icon;
    if (d != null) {
      float inset = box.width() * 0.07f;
      d.setBounds((int) (box.left + inset), (int) (box.top + inset), (int) (box.right - inset), (int) (box.bottom - inset));
      try { d.draw(c); } catch (Throwable ignored) { d = null; }
    }
    if (d == null) {
      String s = a == null || a.label.length() == 0 ? "?" : a.label.substring(0, 1).toUpperCase(Locale.US);
      text(c, s, box.centerX(), box.centerY() + box.width() * 0.16f, box.width() * 0.42f, 0xE6FFFFFF, true, Paint.Align.CENTER);
    }
  }

  private void glyph(Canvas c, Path path, float cx, float cy, float half, int color) {
    p.setStyle(Paint.Style.FILL);
    p.setColor(color);
    c.save();
    c.translate(cx, cy);
    float s = half / 12f;
    c.scale(s, s);
    c.drawPath(path, p);
    c.restore();
  }

  // ── drawing (pacing-aware: 60 fps motion, 30 fps idle, paused when blocked) ──
  @Override protected void onDraw(Canvas c) {
    final float w = getWidth(), h = getHeight();
    final long now = SystemClock.uptimeMillis();
    final int motionPref = prefs.number("motion", 0, 0, 2);
    // Motion off draws the fully settled screen on its first frame.
    final float rev = motionPref == 2 ? 1f : easeOut(clamp01((now - born) / 620f));

    drawWall(c, w, h);

    if (mode == LAUNCHPAD) {
      p.setColor(0x73000000);
      c.drawRect(0, 0, w, h, p);
    }

    if (mode != LAUNCHPAD) drawCards(c, rev);
    drawDock(c, rev);
    drawMenuBar(c, rev);

    if (mode == LAUNCHPAD) drawLaunchpad(c);
    if (mode == APPLE) drawAppleMenu(c);
    if (mode == CC) drawControlCenter(c);

    boolean needs = step(now);
    // Motion preference: 1=reduced (fades only), 2=off
    int mot = motionPref;
    if (mot == 2) needs = false;
    // If an overlay/app/screensaver is in front, throttle heavily
    boolean blocked = host != null && host.isDesktopBlocked();
    if (blocked) {
      // A front sheet/app/saver owns the screen; resume is triggered by the host when it closes.
    } else if (needs) {
      if (mot == 1) postInvalidateDelayed(32); // ~30 fps for reduced motion
      else postInvalidateOnAnimation(); // 60 fps for full motion
    } else {
      // Idle desktop: wake in ~900 ms to refresh clock/sheen window check
      // Also respect clock cache (4s) — 900 ms is fine
      postInvalidateDelayed(900);
    }
  }

  private void drawWall(Canvas c, float w, float h) {
    // Sampled wallpaper (RGB_565, ≤8 MB) to keep cold start ≤1.2s and memory ≤96 MB
    if (wall == null || wall.isRecycled()) {
      wall = loadWall((int) w, (int) h);
    }
    if (wall == null || wall.isRecycled()) { c.drawColor(0xFF0B1524); return; }
    long age = SystemClock.uptimeMillis() - born;
    boolean noMotion = prefs.number("motion", 0, 0, 2) == 2;
    float settle = noMotion ? 1f : easeOut(clamp01(age / 1500f));
    float px = prefs.number("motion", 0, 0, 2) == 0 ? parX : 0f;
    float py = prefs.number("motion", 0, 0, 2) == 0 ? parY : 0f;
    float s = Math.max(w / wall.getWidth(), h / wall.getHeight()) * (1.075f - 0.030f * settle);
    wallMatrix.setScale(s, s);
    wallMatrix.postTranslate((w - wall.getWidth() * s) / 2f - px * dp(16f), (h - wall.getHeight() * s) / 2f - py * dp(11f));
    p.setAlpha(255);
    p.setFilterBitmap(true);
    c.drawBitmap(wall, wallMatrix, p);
    p.setFilterBitmap(false);
    if (shadeW != (int) w || shadeH != (int) h || wallTopShade == null) {
      shadeW = (int) w; shadeH = (int) h;
      wallTopShade = new LinearGradient(0, 0, 0, dp(120f), 0x8C000000, 0x00000000, Shader.TileMode.CLAMP);
      wallBottomShade = new LinearGradient(0, h - dp(250f), 0, h, 0x00000000, 0x9E000000, Shader.TileMode.CLAMP);
    }
    p.setShader(wallTopShade);
    c.drawRect(0, 0, w, dp(120f), p);
    p.setShader(wallBottomShade);
    c.drawRect(0, h - dp(250f), w, h, p);
    p.setShader(null);
  }

  private void drawMenuBar(Canvas c, float rev) {
    final float h = menuH();
    final float drop = (1f - rev) * -dp(14f);
    c.save();
    c.translate(0, drop);
    p.setColor(0x66000000);
    c.drawRect(0, 0, getWidth(), h, p);
    p.setColor(0x14FFFFFF);
    c.drawRect(0, 0, getWidth(), h, p);
    p.setColor(0x1FFFFFFF);
    c.drawRect(0, h - dp(1f), getWidth(), h, p);

    RectF[] r = menuRects();
    for (int i = 0; i < r.length; i++) {
      boolean hot = (mouse && r[i].contains(hoverX, hoverY)) || (!mouse && zone == Z_MENU && menuSel == i);
      if (hot) {
        p.setColor(0x2EFFFFFF);
        tmpRect.set(r[i].left + dp(3f), dp(3f), r[i].right - dp(3f), h - dp(3f));
        c.drawRoundRect(tmpRect, dp(7f), dp(7f), p);
      }
    }
    glyph(c, apple, r[0].centerX(), h / 2f + dp(0.5f), dp(7f), 0xF2FFFFFF);
    text(c, "Apps", r[1].centerX(), h / 2f + dp(5f), dp(13f), 0xF2FFFFFF, true, Paint.Align.CENTER);
    text(c, "Settings", r[2].centerX(), h / 2f + dp(5f), dp(13f), 0xF2FFFFFF, false, Paint.Align.CENTER);

    // right side: phone dot + clock
    String cl = clock();
    t.setTypeface(medium);
    t.setTextSize(dp(13f));
    float cw = t.measureText(cl);
    float cx = getWidth() - dp(14f) - cw;
    boolean remote = host.remoteEnabled();
    p.setColor(remote ? 0xFF63D471 : 0x66FFFFFF);
    c.drawCircle(cx - dp(12f), h / 2f, dp(3.6f), p);
    text(c, cl, getWidth() - dp(12f), h / 2f + dp(5f), dp(13f), 0xF2FFFFFF, false, Paint.Align.RIGHT);
    String wl = prefs.text("weather_line", "");
    if (prefs.yes("weather_card", false) && wl.length() > 0) {
      if (wl.length() > 40) wl = wl.substring(0, 39) + "…";
      text(c, wl, cx - dp(22f), h / 2f + dp(5f), dp(12f), 0xB8FFFFFF, false, Paint.Align.RIGHT);
    }
    c.restore();
  }

  private void drawCards(Canvas c, float rev) {
    // Desktop cards entrance + content; allocations minimized for 60 fps
    long nowMs = SystemClock.uptimeMillis();
    boolean noMotion = prefs.number("motion", 0, 0, 2) == 2;
    float f1 = noMotion ? 1f : easeOut(clamp01((nowMs - born - 120f) / 620f));
    float f2 = noMotion ? 1f : easeOut(clamp01((nowMs - born - 240f) / 620f));
    // Cache greeting line: update only when hour changes or every 60s
    if (lastGreetHour < 0 || nowMs - lastDateAt > 60000) {
      greetCal.setTimeInMillis(System.currentTimeMillis());
      int hour = greetCal.get(java.util.Calendar.HOUR_OF_DAY);
      if (hour != lastGreetHour || lastGreetLine.length() == 0) {
        lastGreetLine = hour < 12 ? "Good morning" : hour < 17 ? "Good afternoon" : "Good evening";
        lastGreetHour = hour;
      }
      greetDate.setTime(System.currentTimeMillis());
      lastDateLine = greetFmt.format(greetDate);
      greetLine = lastGreetLine + "  ·  " + lastDateLine;
      lastDateAt = nowMs;
    }
    String userNow = prefs.text("user_name", "Ali Asgar");
    if (!userNow.equals(cachedUserName)) {
      cachedUserName = userNow;
      greetingTitle = "Hello, " + cachedUserName + ".";
    }
    if (nowMs - quickAt > 1000) {
      quickValues[0] = host.remoteEnabled() ? "On" : "Off";
      quickValues[1] = prefs.number("screensaver_min", 1, 1, 30) + " min";
      quickValues[2] = prefs.number("gw_wall", 0, 0, 1) == 1 ? "Sunset" : "Night";
      quickAt = nowMs;
    }
    if (f1 > 0.01f) {
      RectF r = card1();
      c.save();
      c.translate(0, (1f - f1) * dp(14f));
      p.setAlpha((int) (255 * f1));
      glass(c, r, dp(22f), 0.10f, 0.16f);
      // Cached user name and greeting
      text(c, greetingTitle, r.left + dp(24f), r.top + dp(42f), dp(26f), 0xFFFFFFFF, false, Paint.Align.LEFT);
      text(c, greetLine, r.left + dp(24f), r.top + dp(70f), dp(14f), 0xC7FFFFFF, false, Paint.Align.LEFT);
      int n = Math.min(6, recent.size());
      for (int i = 0; i < n; i++) {
        recentTile(i, tmpRect);
        boolean hot = (mouse && tmpRect.contains(hoverX, hoverY)) || (!mouse && zone == Z_CARD && cardSel == i);
        if (hot) {
          tmpRect2.set(tmpRect.left - dp(3f), tmpRect.top - dp(3f), tmpRect.right + dp(3f), tmpRect.bottom + dp(3f));
          p.setColor(0x26FFFFFF);
          c.drawRoundRect(tmpRect2, dp(12f), dp(12f), p);
        }
        // Icon box reused via tmpRect2
        tmpRect2.set(tmpRect.left + dp(8f), tmpRect.top, tmpRect.right - dp(8f), tmpRect.top + tmpRect.width() - dp(16f));
        icon(c, recent.get(i), tmpRect2, dp(11f));
        String lb = recent.get(i).label;
        if (lb.length() > 9) lb = lb.substring(0, 8) + "…";
        text(c, lb, tmpRect.centerX(), tmpRect.bottom + dp(-2f), dp(12f), 0xE6FFFFFF, false, Paint.Align.CENTER);
      }
      if (n == 0) text(c, "Open an app and it will appear here.", r.left + dp(24f), r.top + dp(150f), dp(13f), 0x9EFFFFFF, false, Paint.Align.LEFT);
      // Slow glass sheen every ~9s — respect reduced motion
      if (prefs.number("motion", 0, 0, 2) == 0) {
        long cage = nowMs - born - 6000;
        if (cage >= 0 && (cage % 9000) < 1200) {
          float cyc = (cage % 9000) / 1200f;
          c.save();
          Path clip = new Path();
          clip.addRoundRect(r, dp(22f), dp(22f), Path.Direction.CW);
          c.clipPath(clip);
          float sx = r.left - r.width() * 0.35f + r.width() * 1.7f * easeOut(cyc);
          p.setShader(new LinearGradient(sx, r.top, sx + dp(150f), r.bottom,
            new int[]{0x00FFFFFF, 0x12FFFFFF, 0x00FFFFFF}, null, Shader.TileMode.CLAMP));
          c.drawRect(r, p);
          p.setShader(null);
          c.restore();
        }
      }
      p.setAlpha(255);
      c.restore();
    }
    if (f2 > 0.01f) {
      RectF r = card2();
      c.save();
      c.translate(0, (1f - f2) * dp(14f));
      p.setAlpha((int) (255 * f2));
      glass(c, r, dp(22f), 0.10f, 0.16f);
      text(c, "Quick", r.left + dp(22f), r.top + dp(36f), dp(15f), 0xE6FFFFFF, true, Paint.Align.LEFT);
      for (int i = 0; i < 3; i++) {
        tmpRect.set(r.left + dp(14f), r.top + dp(58f) + i * dp(44f), r.right - dp(14f), r.top + dp(58f) + (i + 1) * dp(44f) - dp(6f));
        boolean hot = (mouse && tmpRect.contains(hoverX, hoverY)) || (!mouse && zone == Z_CARD && cardSel == cardOffset() + i);
        if (hot) { p.setColor(0x26FFFFFF); c.drawRoundRect(tmpRect, dp(12f), dp(12f), p); }
        text(c, quickLabels[i], tmpRect.left + dp(12f), tmpRect.centerY() + dp(5f), dp(13.5f), 0xF2FFFFFF, false, Paint.Align.LEFT);
        text(c, quickValues[i], tmpRect.right - dp(12f), tmpRect.centerY() + dp(5f), dp(13.5f), 0xB3FFFFFF, false, Paint.Align.RIGHT);
      }
      p.setAlpha(255);
      c.restore();
    }
  }

  private void drawDock(Canvas c, float rev) {
    RectF bar = dockBar();
    c.save();
    // the dock rises last, with a touch of overshoot
    float de = prefs.number("motion", 0, 0, 2) == 2 ? 1f : clamp01((SystemClock.uptimeMillis() - born - 120f) / 780f);
    c.translate(0, (1f - backOut(de)) * dp(46f));
    // bar
    p.setColor(0x4D000000);
    tmpRect.set(bar.left + dp(2f), bar.top + dp(6f), bar.right + dp(2f), bar.bottom + dp(6f));
    c.drawRoundRect(tmpRect, dp(26f), dp(26f), p);
    p.setColor(0x1FFFFFFF);
    c.drawRoundRect(bar, dp(26f), dp(26f), p);
    p.setStyle(Paint.Style.STROKE);
    p.setStrokeWidth(dp(1f));
    p.setColor(0x2EFFFFFF);
    tmpRect.set(bar.left + dp(0.5f), bar.top + dp(0.5f), bar.right - dp(0.5f), bar.bottom - dp(0.5f));
    c.drawRoundRect(tmpRect, dp(26f), dp(26f), p);
    p.setStyle(Paint.Style.FILL);

    int labelIdx = -1;
    if (mouse) {
      if (hoverY > bar.top - dp(26f) && hoverY < bar.bottom + dp(26f)) {
        float best = dp(52f) * dp(52f);
        for (int i = 0; i < dock.size(); i++) {
          RectF b = dockItem(i);
          float dx = hoverX - b.centerX(), dy = hoverY - b.centerY();
          float d = dx * dx + dy * dy;
          if (d < best) { best = d; labelIdx = i; }
        }
      }
    } else if (zone == Z_DOCK) labelIdx = dockSel;

    for (int i = 0; i < dock.size(); i++) {
      RectF base = dockItem(i);
      float sc = prefs.number("motion", 0, 0, 2) == 2 ? targetScale(i) : (i < scales.length ? scales[i] : 1f);
      float cx = base.centerX(), cy = base.centerY();
      float bounce = 0f;
      if (prefs.number("motion", 0, 0, 2) == 0 && i == bounceI) bounce = (float) Math.sin(clamp01(bounceT) * Math.PI) * dp(16f);
      boxRect.set(cx - base.width() * sc / 2f, cy - base.height() * sc / 2f + bounce,
        cx + base.width() * sc / 2f, cy + base.height() * sc / 2f + bounce);
      RectF box = boxRect;
      Item it = dock.get(i);
      if (it.kind == 2) { // separator before settings
        p.setColor(0x33FFFFFF);
        c.drawRect(base.left - dp(6f), bar.top + dp(10f), base.left - dp(5f), bar.bottom - dp(10f), p);
      }
      float radius = dp(14f) * (sc > 1f ? sc : 1f);
      if (it.kind == 1) icon(c, it.app, box, radius);
      else {
        p.setColor(0x1FFFFFFF);
        c.drawRoundRect(box, radius, radius, p);
        if (it.kind == 0) glyph(c, lpMark, box.centerX(), box.centerY(), box.width() * 0.27f, 0xF2FFFFFF);
        else if (it.kind == 2) glyph(c, gear, box.centerX(), box.centerY(), box.width() * 0.28f, 0xF2FFFFFF);
        else if (it.kind == 4) glyph(c, timerM, box.centerX(), box.centerY(), box.width() * 0.26f, 0xF2FFFFFF);
        else if (it.kind == 5) glyph(c, castM, box.centerX(), box.centerY(), box.width() * 0.25f, 0xF2FFFFFF);
        else glyph(c, trash, box.centerX(), box.centerY(), box.width() * 0.26f, 0xF2FFFFFF);
      }
      if (i == labelIdx && sc > 1.02f && it.kind != 0) {
        String label = it.kind == 1 ? it.app.label : it.kind == 4 ? "Focus Timer" : it.kind == 5 ? "Phone Cast" : it.kind == 2 ? "Settings" : "Close background apps";
        t.setTypeface(medium);
        t.setTextSize(dp(12f));
        float lw = t.measureText(label) + dp(18f);
        float lx = box.centerX() - lw / 2f, ly = bar.top - dp(30f);
        p.setColor(0xB3000000);
        tmpRect.set(lx, ly, lx + lw, ly + dp(24f));
        c.drawRoundRect(tmpRect, dp(8f), dp(8f), p);
        text(c, label, box.centerX(), ly + dp(16f), dp(12f), 0xFFFFFFFF, false, Paint.Align.CENTER);
      }
    }
    c.restore();
  }

  private void drawLaunchpad(Canvas c) {
    ArrayList<MainActivity.AppEntry> list = lpList();
    int pages = Math.max(1, (list.size() + LP_PAGE - 1) / LP_PAGE);
    if (lpPage >= pages) lpPage = pages - 1;
    if (lpPage < 0) lpPage = 0;
    int start = lpPage * LP_PAGE;

    long nowT = SystemClock.uptimeMillis();
    float se = prefs.number("motion", 0, 0, 2) == 2 ? 1f : easeOut(clamp01((nowT - lpBorn) / 260f));
    if (se < 0.999f) {
      c.save();
      c.translate(0, (1 - se) * -dp(14f));
    }
    RectF search = lpSearch();
    glass(c, search, dp(12f), 0.12f, 0.18f);
    String q = lpQuery.length() == 0 ? "Search apps" : lpQuery;
    int qc = lpQuery.length() == 0 ? 0x8AFFFFFF : 0xFFFFFFFF;
    text(c, q, search.centerX(), search.centerY() + dp(5f), dp(15f), qc, false, Paint.Align.CENTER);

    text(c, "Type a letter to filter  ·  OK opens  ·  Esc closes", getWidth() / 2f, search.bottom + dp(24f), dp(12f), 0x8AFFFFFF, false, Paint.Align.CENTER);
    if (se < 0.999f) c.restore();

    if (list.isEmpty()) {
      text(c, "No apps match \u201C" + lpQuery + "\u201D", getWidth() / 2f, getHeight() / 2f, dp(18f), 0xB3FFFFFF, false, Paint.Align.CENTER);
    }
    for (int i = 0; i < LP_PAGE; i++) {
      int idx = start + i;
      if (idx >= list.size()) break;
      MainActivity.AppEntry a = list.get(idx);
      RectF cell = lpCell(i);
      // staggered zoom-in, iOS Launchpad style
      float e = prefs.number("motion", 0, 0, 2) == 2 ? 1f : easeOut(clamp01((nowT - lpBorn - i * 16f) / 300f));
      c.save();
      c.translate(cell.centerX(), cell.centerY());
      float sc = 0.86f + 0.14f * e;
      c.scale(sc, sc);
      c.translate(-cell.centerX(), -cell.centerY() + (1 - e) * dp(16f));
      boolean hot = (mouse && cell.contains(hoverX, hoverY)) || (!mouse && lpSel == idx);
      if (hot) {
        p.setColor(0x26FFFFFF);
        tmpRect.set(cell.left + dp(6f), cell.top + dp(4f), cell.right - dp(6f), cell.bottom - dp(18f));
        c.drawRoundRect(tmpRect, dp(18f), dp(18f), p);
      }
      float s = dp(64f) * (hot ? 1.10f : 1f);
      boxRect.set(cell.centerX() - s / 2f, cell.top + dp(14f), cell.centerX() + s / 2f, cell.top + dp(14f) + s);
      icon(c, a, boxRect, dp(16f));
      String lb = a.label;
      if (lb.length() > 14) lb = lb.substring(0, 13) + "…";
      text(c, lb, cell.centerX(), cell.bottom - dp(4f), dp(12.5f), 0xF2FFFFFF, false, Paint.Align.CENTER);
      c.restore();
    }

    // page dots
    if (pages > 1) {
      float y = getHeight() - dp(30f);
      float total = pages * dp(9f) + (pages - 1) * dp(7f);
      float x = getWidth() / 2f - total / 2f;
      for (int i = 0; i < pages; i++) {
        p.setColor(i == lpPage ? 0xE6FFFFFF : 0x59FFFFFF);
        c.drawCircle(x + dp(4.5f), y, dp(4.5f), p);
        x += dp(16f);
      }
    }
  }

  private void drawAppleMenu(Canvas c) {
    RectF panel = new RectF(dp(10f), menuH() + dp(4f), dp(10f) + dp(288f), menuH() + dp(4f) + amInfoH() + amRows.length * dp(36f) + dp(10f));
    float me = prefs.number("motion", 0, 0, 2) == 2 ? 1f : easeOut(clamp01((SystemClock.uptimeMillis() - menuBorn) / 190f));
    c.save();
    c.translate(0, (1 - me) * -dp(12f));
    c.scale(0.96f + 0.04f * me, 0.96f + 0.04f * me, panel.left, panel.top);
    p.setColor(0xFA141C2B);
    c.drawRoundRect(panel, dp(14f), dp(14f), p);
    glass(c, panel, dp(14f), 0.08f, 0.22f);
    text(c, "AliOS " + host.appVersion() + "  ·  Golden Gate", panel.left + dp(18f), panel.top + dp(28f), dp(15f), 0xFFFFFFFF, true, Paint.Align.LEFT);
    text(c, android.os.Build.MODEL + "  ·  Android " + android.os.Build.VERSION.RELEASE, panel.left + dp(18f), panel.top + dp(50f), dp(12.5f), 0xB3FFFFFF, false, Paint.Align.LEFT);
    String url = host.remoteUrl();
    text(c, url == null ? "Phone Remote off" : url, panel.left + dp(18f), panel.top + dp(70f), dp(12.5f), 0xB3FFFFFF, false, Paint.Align.LEFT);
    text(c, "PIN " + host.remotePin() + "  ·  " + host.deviceLine(), panel.left + dp(18f), panel.top + dp(90f), dp(12.5f), 0xB3FFFFFF, false, Paint.Align.LEFT);
    p.setColor(0x1FFFFFFF);
    c.drawRect(panel.left + dp(10f), panel.top + amInfoH() - dp(4f), panel.right - dp(10f), panel.top + amInfoH() - dp(3f), p);

    for (int i = 0; i < amRows.length; i++) {
      RectF r = amRow(i);
      boolean hot = (mouse && r.contains(hoverX, hoverY)) || (!mouse && amSel == i);
      if (hot) { p.setColor(0x2EFFFFFF); c.drawRoundRect(new RectF(r.left + dp(8f), r.top + dp(2f), r.right - dp(8f), r.bottom - dp(2f)), dp(8f), dp(8f), p); }
      text(c, amRows[i], r.left + dp(20f), r.centerY() + dp(5f), dp(13.5f), 0xF2FFFFFF, false, Paint.Align.LEFT);
    }
    c.restore();
  }

  private void drawControlCenter(Canvas c) {
    RectF panel = new RectF(getWidth() - dp(18f) - dp(336f), menuH() + dp(4f), getWidth() - dp(18f), menuH() + dp(4f) + CC_ROWS.length * dp(38f) + dp(12f));
    float me = prefs.number("motion", 0, 0, 2) == 2 ? 1f : easeOut(clamp01((SystemClock.uptimeMillis() - menuBorn) / 190f));
    c.save();
    c.translate(0, (1 - me) * -dp(12f));
    c.scale(0.96f + 0.04f * me, 0.96f + 0.04f * me, panel.right, panel.top);
    p.setColor(0xFA141C2B);
    c.drawRoundRect(panel, dp(16f), dp(16f), p);
    glass(c, panel, dp(16f), 0.08f, 0.22f);
    for (int i = 0; i < CC_ROWS.length; i++) {
      RectF r = ccRow(i);
      boolean hot = (mouse && r.contains(hoverX, hoverY)) || (!mouse && ccSel == i);
      if (hot) { p.setColor(0x2EFFFFFF); c.drawRoundRect(new RectF(r.left + dp(6f), r.top + dp(2f), r.right - dp(6f), r.bottom - dp(2f)), dp(9f), dp(9f), p); }
      text(c, CC_ROWS[i], r.left + dp(16f), r.centerY() + dp(5f), dp(13.5f), 0xF2FFFFFF, false, Paint.Align.LEFT);
      String v;
      switch (i) {
        case 0: v = host.remoteEnabled() ? "On" : "Off"; break;
        case 1: v = prefs.number("screensaver_min", 1, 1, 30) + " min"; break;
        case 2: v = prefs.number("gw_wall", 0, 0, 1) == 1 ? "Sunset" : "Night"; break;
        case 3: v = prefs.yes("play_hello", true) ? "On" : "Off"; break;
        case 4: v = prefs.yes("clock24", true) ? "24-hour" : "12-hour"; break;
        case 5: {
          AudioManager am = (AudioManager) host.getSystemService(Context.AUDIO_SERVICE);
          int vol = am == null ? 0 : am.getStreamVolume(AudioManager.STREAM_MUSIC);
          int max = am == null ? 15 : Math.max(1, am.getStreamMaxVolume(AudioManager.STREAM_MUSIC));
          StringBuilder sb = new StringBuilder();
          for (int k = 0; k < 10; k++) sb.append(k < Math.round(vol * 10f / max) ? '\u25AE' : '\u25AF');
          v = "\u2212 " + sb + " +";
          break;
        }
        default: v = "\u203A"; break;
      }
      text(c, v, r.right - dp(16f), r.centerY() + dp(5f), dp(13f), i == 5 ? 0xE6FFFFFF : 0xB3FFFFFF, false, Paint.Align.RIGHT);
    }
    c.restore();
  }

  // ── animation step ─────────────────────────────────────────────────────
  private boolean step(long now) {
    if (prefs.number("motion", 0, 0, 2) == 2) {
      for (int i = 0; i < scales.length; i++) scales[i] = targetScale(i);
      parX = parY = parTX = parTY = 0f;
      bounceI = -1;
      return false;
    }
    boolean more = easeOut(clamp01((now - born) / 620f)) < 1f;
    // Sheen only in full motion; skip for reduced/off to save CPU
    if (prefs.number("motion", 0, 0, 2) == 0) {
      long sheenAge = now - born - 6000;
      if (sheenAge >= 0 && (sheenAge % 9000) < 1200) more = true;
    }
    if (mode == LAUNCHPAD && now - lpBorn < 300f + LP_PAGE * 16f) more = true;
    if ((mode == APPLE || mode == CC) && now - menuBorn < 220f) more = true;
    if (scales.length != dock.size()) { scales = new float[dock.size()]; scaledFor = dock.size(); for (int i = 0; i < scales.length; i++) scales[i] = 1f; more = true; }
    for (int i = 0; i < scales.length; i++) {
      float target = targetScale(i);
      float next = scales[i] + (target - scales[i]) * 0.30f;
      if (Math.abs(next - scales[i]) > 0.0005f) more = true;
      scales[i] = next;
    }
    if (Math.abs(parX - parTX) > 0.002f || Math.abs(parY - parTY) > 0.002f) {
      parX += (parTX - parX) * 0.16f;
      parY += (parTY - parY) * 0.16f;
      more = true;
    }
    if (bounceI >= 0) {
      bounceT += 0.075f;
      if (bounceT >= 1f) { bounceT = 1f; bounceI = -1; }
      more = true;
    }
    return more;
  }

  private float targetScale(int i) {
    dockItem(i, tmpRect);
    float cx = tmpRect.centerX();
    if (mouse) {
      float d = Math.abs(cx - hoverX);
      float sigma = dp(120f);
      return 1f + 0.40f * (float) Math.exp(-(d * d) / (2f * sigma * sigma));
    }
    return zone == Z_DOCK && dockSel == i && mode == DESKTOP ? 1.24f : 1f;
  }

  // ── interaction ────────────────────────────────────────────────────────
  void openLaunchpad(String query) {
    mode = LAUNCHPAD;
    lpBorn = SystemClock.uptimeMillis();
    lpQuery = query == null ? "" : query;
    lpPage = 0;
    lpSel = 0;
    invalidate();
  }

  void closeOverlays() {
    mode = DESKTOP;
    lpQuery = "";
    invalidate();
  }

  void openControlCenter() {
    mode = CC;
    menuBorn = SystemClock.uptimeMillis();
    ccSel = 0;
    invalidate();
  }

  boolean back() {
    if (mode != DESKTOP) { closeOverlays(); return true; }
    return false;
  }

  // keys ------------------------------------------------------------------
  boolean key(int k, KeyEvent e) {
    mouse = false;
    if (mode == LAUNCHPAD) return lpKey(k);
    if (mode == APPLE) return amKey(k);
    if (mode == CC) return ccKey(k);
    if (k >= KeyEvent.KEYCODE_A && k <= KeyEvent.KEYCODE_Z && !e.isAltPressed() && !e.isCtrlPressed() && !e.isMetaPressed()) {
      openLaunchpad(String.valueOf((char) ('a' + k - KeyEvent.KEYCODE_A)));
      return true;
    }
    if (k == KeyEvent.KEYCODE_MENU || k == KeyEvent.KEYCODE_Q) { mode = CC; menuBorn = SystemClock.uptimeMillis(); ccSel = 0; invalidate(); return true; }
    if (k == KeyEvent.KEYCODE_DPAD_LEFT || k == KeyEvent.KEYCODE_DPAD_RIGHT) {
      int dir = k == KeyEvent.KEYCODE_DPAD_RIGHT ? 1 : -1;
      if (zone == Z_DOCK) dockSel = (dockSel + dir + dock.size()) % dock.size();
      else if (zone == Z_MENU) menuSel = (menuSel + dir + 4) % 4;
      else cardSel = (cardSel + dir + cardCount()) % Math.max(1, cardCount());
      invalidate();
      return true;
    }
    if (k == KeyEvent.KEYCODE_DPAD_UP) {
      if (zone == Z_DOCK) zone = Z_CARD;
      else if (zone == Z_CARD) zone = Z_MENU;
      invalidate();
      return true;
    }
    if (k == KeyEvent.KEYCODE_DPAD_DOWN) {
      if (zone == Z_MENU) zone = Z_CARD;
      else if (zone == Z_CARD) zone = Z_DOCK;
      invalidate();
      return true;
    }
    if (k == KeyEvent.KEYCODE_DPAD_CENTER || k == KeyEvent.KEYCODE_ENTER || k == KeyEvent.KEYCODE_SPACE) {
      if (zone == Z_DOCK) dockActivate(dockSel);
      else if (zone == Z_CARD) cardActivate(cardSel);
      else menuActivate(menuSel);
      return true;
    }
    return false;
  }

  private int cardOffset() { return Math.min(6, recent.size()); }
  private int cardCount() { return cardOffset() + 3; }

  private void menuActivate(int i) {
    if (i == 0) { mode = APPLE; amSel = 1; menuBorn = SystemClock.uptimeMillis(); invalidate(); }
    else if (i == 1) openLaunchpad("");
    else if (i == 2) host.showSettings();
    else { mode = CC; ccSel = 0; menuBorn = SystemClock.uptimeMillis(); invalidate(); }
  }

  private void cardActivate(int i) {
    int n = cardOffset();
    if (i < n) { host.launch(recent.get(i)); return; }
    int row = i - n;
    if (row == 0) host.setRemote(!host.remoteEnabled());
    else if (row == 1) cycleScreensaver();
    else cycleWallpaper();
    invalidate();
  }

  private void dockActivate(int i) {
    Item it = dock.get(i);
    bounceI = i;
    bounceT = 0f;
    if (it.kind == 0) openLaunchpad("");
    else if (it.kind == 1) host.launch(it.app);
    else if (it.kind == 2) host.showSettings();
    else if (it.kind == 4) host.showFocus();
    else if (it.kind == 5) host.showPhoneCast();
    else host.homeCloseAll();
    invalidate();
  }

  private boolean lpKey(int k) {
    ArrayList<MainActivity.AppEntry> list = lpList();
    int pages = Math.max(1, (list.size() + LP_PAGE - 1) / LP_PAGE);
    if (k >= KeyEvent.KEYCODE_A && k <= KeyEvent.KEYCODE_Z) {
      lpQuery = lpQuery + (char) ('a' + k - KeyEvent.KEYCODE_A);
      lpSel = 0;
      lpPage = 0;
      invalidate();
      return true;
    }
    if (k == KeyEvent.KEYCODE_DEL) {
      if (lpQuery.length() > 0) lpQuery = lpQuery.substring(0, lpQuery.length() - 1);
      lpSel = 0;
      lpPage = 0;
      invalidate();
      return true;
    }
    if (k == KeyEvent.KEYCODE_DPAD_RIGHT || k == KeyEvent.KEYCODE_DPAD_LEFT) {
      int dir = k == KeyEvent.KEYCODE_DPAD_RIGHT ? 1 : -1;
      int col = lpSel % LP_COLS;
      int next = lpSel + dir;
      if (dir > 0 && col == LP_COLS - 1 && lpPage < pages - 1) lpPage++;
      else if (dir < 0 && col == 0 && lpPage > 0) lpPage--;
      if (next >= 0 && next < list.size()) lpSel = next;
      invalidate();
      return true;
    }
    if (k == KeyEvent.KEYCODE_DPAD_DOWN || k == KeyEvent.KEYCODE_DPAD_UP) {
      int step = k == KeyEvent.KEYCODE_DPAD_DOWN ? LP_COLS : -LP_COLS;
      int next = lpSel + step;
      if (next >= 0 && next < list.size()) lpSel = next;
      invalidate();
      return true;
    }
    if (k == KeyEvent.KEYCODE_MENU) {
      if (lpSel >= 0 && lpSel < list.size()) host.showAppMenu(list.get(lpSel));
      return true;
    }
    if (k == KeyEvent.KEYCODE_DPAD_CENTER || k == KeyEvent.KEYCODE_ENTER || k == KeyEvent.KEYCODE_SPACE) {
      if (lpSel >= 0 && lpSel < list.size()) host.launch(list.get(lpSel));
      return true;
    }
    return false;
  }

  private boolean amKey(int k) {
    if (k == KeyEvent.KEYCODE_DPAD_UP) { amSel = Math.max(0, amSel - 1); invalidate(); return true; }
    if (k == KeyEvent.KEYCODE_DPAD_DOWN) { amSel = Math.min(amRows.length - 1, amSel + 1); invalidate(); return true; }
    if (k == KeyEvent.KEYCODE_DPAD_CENTER || k == KeyEvent.KEYCODE_ENTER || k == KeyEvent.KEYCODE_SPACE) { amActivate(amSel); return true; }
    return false;
  }

  private void amActivate(int i) {
    mode = DESKTOP;
    if (i == 1) host.showSettings();
    else if (i == 2) openLaunchpad("");
    else if (i == 3) host.showAmbient();
    else if (i == 4) host.lockScreen();
    else if (i == 5) host.replayHello();
    else if (i == 6) host.showCalculator();
    else if (i == 7) host.openTerminal();
    else if (i == 8) host.showNotes();
    else if (i == 9) host.showWeather();
    invalidate();
  }

  private boolean ccKey(int k) {
    if (k == KeyEvent.KEYCODE_DPAD_UP) { ccSel = Math.max(0, ccSel - 1); invalidate(); return true; }
    if (k == KeyEvent.KEYCODE_DPAD_DOWN) { ccSel = Math.min(CC_ROWS.length - 1, ccSel + 1); invalidate(); return true; }
    if (k == KeyEvent.KEYCODE_DPAD_LEFT && ccSel == 5) { host.volume(-1); return true; }
    if (k == KeyEvent.KEYCODE_DPAD_RIGHT && ccSel == 5) { host.volume(1); return true; }
    if (k == KeyEvent.KEYCODE_DPAD_CENTER || k == KeyEvent.KEYCODE_ENTER || k == KeyEvent.KEYCODE_SPACE) { ccActivate(ccSel); return true; }
    return false;
  }

  private void ccActivate(int i) {
    if (i == 0) host.setRemote(!host.remoteEnabled());
    else if (i == 1) cycleScreensaver();
    else if (i == 2) cycleWallpaper();
    else if (i == 3) prefs.put("play_hello", !prefs.yes("play_hello", true));
    else if (i == 4) prefs.put("clock24", !prefs.yes("clock24", true));
    else if (i == 5) host.volume(1);
    else if (i == 6) { mode = DESKTOP; host.showSettings(); }
    else if (i == 7) { mode = DESKTOP; host.lockScreen(); }
    invalidate();
  }

  private void cycleScreensaver() {
    int v = prefs.number("screensaver_min", 1, 1, 30);
    int next = v >= 30 ? 1 : v >= 10 ? v + 5 : v + 1;
    prefs.put("screensaver_min", Math.min(30, next));
  }

  private void cycleWallpaper() {
    prefs.put("gw_wall", (prefs.number("gw_wall", 0, 0, 1) + 1) % 2);
    if (wall != null) { wall.recycle(); wall = null; }
  }

  // pointer ----------------------------------------------------------------
  boolean motion(MotionEvent e) {
    final int a = e.getActionMasked();
    if (e.getAction() == MotionEvent.ACTION_HOVER_MOVE) {
      mouse = true;
      hoverX = e.getX();
      hoverY = e.getY();
      parTX = (hoverX / getWidth() - 0.5f) * 2f;
      parTY = (hoverY / getHeight() - 0.5f) * 2f;
      invalidate();
      return true;
    }
    if (e.getAction() == MotionEvent.ACTION_HOVER_EXIT) { mouse = false; invalidate(); return true; }
    if (e.getAction() == MotionEvent.ACTION_BUTTON_PRESS && e.getActionButton() == MotionEvent.BUTTON_SECONDARY) {
      if (mode == DESKTOP) { mode = CC; ccSel = 0; menuBorn = SystemClock.uptimeMillis(); } else mode = DESKTOP;
      invalidate();
      return true;
    }
    if (a == MotionEvent.ACTION_DOWN) { downX = e.getX(); downY = e.getY(); downT2 = SystemClock.uptimeMillis(); moved = false; return true; }
    if (a == MotionEvent.ACTION_MOVE) {
      if (Math.abs(e.getX() - downX) + Math.abs(e.getY() - downY) > dp(7f)) moved = true;
      return true;
    }
    if (a == MotionEvent.ACTION_UP) {
      if (!moved && SystemClock.uptimeMillis() - downT2 < 700) click(e.getX(), e.getY());
      return true;
    }
    if (a == MotionEvent.ACTION_SCROLL) {
      float d = e.getAxisValue(MotionEvent.AXIS_VSCROLL);
      if (d > 0) host.volume(1);
      else if (d < 0) host.volume(-1);
      return true;
    }
    return false;
  }

  private void click(float x, float y) {
    hoverX = x;
    hoverY = y;
    mouse = true;
    if (mode == LAUNCHPAD) {
      ArrayList<MainActivity.AppEntry> list = lpList();
      int start = lpPage * LP_PAGE;
      for (int i = 0; i < LP_PAGE && start + i < list.size(); i++) {
        if (lpCell(i).contains(x, y)) { lpSel = start + i; host.launch(list.get(start + i)); return; }
      }
      if (!lpSearch().contains(x, y)) closeOverlays();
      invalidate();
      return;
    }
    if (mode == APPLE) {
      for (int i = 0; i < amRows.length; i++) if (amRow(i).contains(x, y)) { amSel = i; amActivate(i); return; }
      mode = DESKTOP;
      invalidate();
      return;
    }
    if (mode == CC) {
      for (int i = 0; i < CC_ROWS.length; i++) {
        if (ccRow(i).contains(x, y)) {
          if (i == 5) { // volume: left third down, right third up, middle toggles mute-ish
            float rel = (x - ccRow(i).left) / ccRow(i).width();
            host.volume(rel < 0.45f ? -1 : 1);
          } else ccActivate(i);
          return;
        }
      }
      mode = DESKTOP;
      invalidate();
      return;
    }
    // desktop
    RectF[] mr = menuRects();
    for (int i = 0; i < mr.length; i++) if (mr[i].contains(x, y)) { menuSel = i; menuActivate(i); return; }
    RectF c1 = card1();
    int n = Math.min(6, recent.size());
    for (int i = 0; i < n; i++) if (recentTile(i).contains(x, y)) { host.launch(recent.get(i)); return; }
    RectF c2 = card2();
    if (c2.contains(x, y)) {
      for (int i = 0; i < 3; i++) {
        RectF row = new RectF(c2.left + dp(14f), c2.top + dp(58f) + i * dp(44f), c2.right - dp(14f), c2.top + dp(58f) + (i + 1) * dp(44f) - dp(6f));
        if (row.contains(x, y)) { cardSel = cardOffset() + i; cardActivate(cardSel); return; }
      }
      return;
    }
    if (dockBar().contains(x, y)) {
      for (int i = 0; i < dock.size(); i++) {
        RectF r = dockItem(i);
        if (x >= r.left - dp(5f) && x <= r.right + dp(5f) && y >= dockBar().top && y <= dockBar().bottom) { dockSel = i; dockActivate(i); return; }
      }
      return;
    }
    // empty desktop click: nothing (macOS-like)
  }

  @Override protected void onDetachedFromWindow() {
    super.onDetachedFromWindow();
    if (wall != null) { wall.recycle(); wall = null; }
  }
}
