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
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * Golden Gate start-up: the Apple-logo boot with a progress line, then the
 * lock/login card over the wallpaper (avatar monogram, name, live clock).
 * Any key or click fast-forwards; both phases also finish on their own.
 */
final class GoldenBoot extends View {
  private static final int BOOT_MS = 2100;
  private static final int LOGIN_MS = 4200;

  private final Prefs prefs;
  private final Runnable done;
  private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
  private final Paint t = new Paint(Paint.ANTI_ALIAS_FLAG);
  private final Typeface light = Typeface.create("sans-serif-light", Typeface.NORMAL);
  private final Typeface medium = Typeface.create("sans-serif-medium", Typeface.NORMAL);
  private final long born = SystemClock.uptimeMillis();
  private long loginAt;
  private int phase; // 0 boot, 1 login, 2 finished
  private Bitmap wallpaper;

  GoldenBoot(Context c, Prefs prefs, Runnable onDone) {
    super(c);
    this.prefs = prefs;
    this.done = onDone;
    t.setTypeface(light);
    try {
      wallpaper = BitmapFactory.decodeResource(getResources(),
        prefs.number("gw_wall", 0, 0, 1) == 1 ? R.drawable.gw_sunset : R.drawable.gw_night);
    } catch (Throwable ignored) { }
  }

  private float dp(float n) { return n * getResources().getDisplayMetrics().density; }

  @Override protected void onDraw(Canvas canvas) {
    final long now = SystemClock.uptimeMillis();
    final long age = now - born;
    if (phase == 0 && age >= BOOT_MS) { phase = 1; loginAt = now; }
    if (phase == 1 && now - loginAt >= LOGIN_MS) { finish(); return; }

    if (phase == 0) drawBoot(canvas, age);
    else drawLogin(canvas, now - loginAt);

    postInvalidateOnAnimation();
  }

  private void drawBoot(Canvas c, long age) {
    c.drawColor(0xFF05070C);
    final float w = getWidth(), h = getHeight();
    final float cy = h * 0.455f;

    // The 24-unit SVG box is lopsided (the mark sits right/below centre), so
    // centre on the real path bounds and pixel-align the origin: crisp edges.
    Path mark = Glyphs.apple();
    RectF b = new RectF();
    mark.computeBounds(b, true);
    final float targetH = dp(132f);
    final float s = targetH / b.height();
    final float dx = Math.round(w / 2f - b.centerX() * s);
    final float dy = Math.round(cy - b.centerY() * s);
    final float ea = ease(clamp01(age / 360f));
    final float sc = 0.94f + 0.06f * ea;

    // deep spotlight (behind the mark, never on it)
    p.setShader(new android.graphics.RadialGradient(w / 2f, cy, dp(235f),
      new int[]{0x1FFFFFFF, 0x0AFFFFFF, 0x00FFFFFF}, new float[]{0f, 0.5f, 1f},
      Shader.TileMode.CLAMP));
    c.drawCircle(w / 2f, cy, dp(235f), p);
    p.setShader(null);

    // the mark: pure white, vector, exact centre
    c.save();
    c.translate(dx, dy);
    c.scale(sc, sc, b.centerX(), b.centerY());
    p.setStyle(Paint.Style.FILL);
    p.setColor(0xFFF7F7FA);
    p.setAlpha((int) (255 * ea));
    c.drawPath(mark, p);

    // one slow specular sweep across the mark, clipped to the glyph
    final float sw = clamp01((age - 460f) / 1100f);
    if (sw > 0f && sw < 1f) {
      c.save();
      c.clipPath(mark);
      float bw = b.width() * 0.085f;
      float sx = b.left - bw + (b.width() + bw * 2f) * ease(sw);
      p.setShader(new LinearGradient(sx - bw, 0, sx + bw, 0,
        new int[]{0x00FFFFFF, 0x8AFFFFFF, 0x00FFFFFF}, null, Shader.TileMode.CLAMP));
      c.drawRect(b.left - dp(6f), b.top - dp(6f), b.right + dp(6f), b.bottom + dp(6f), p);
      p.setShader(null);
      c.restore();
    }
    c.restore();
    p.setAlpha(255);

    // progress line + glowing head
    final float barW = dp(220f), barH = dp(5f);
    final float bx = w / 2f - barW / 2f, by = cy + dp(96f);
    p.setColor(0x2EFFFFFF);
    c.drawRoundRect(new RectF(bx, by, bx + barW, by + barH), barH / 2f, barH / 2f, p);
    final float prog = ease(clamp01((age - 300f) / (BOOT_MS - 300f)));
    p.setColor(0xE8FFFFFF);
    c.drawRoundRect(new RectF(bx, by, bx + barW * prog, by + barH), barH / 2f, barH / 2f, p);
    if (prog > 0.02f) {
      p.setColor(0x33FFFFFF);
      c.drawCircle(bx + barW * prog, by + barH / 2f, barH * 2.4f, p);
      p.setColor(0xFFFFFFFF);
      c.drawCircle(bx + barW * prog, by + barH / 2f, barH * 0.75f, p);
    }

    t.setTypeface(regular());
    t.setTextSize(dp(12f));
    t.setColor(0x73FFFFFF);
    t.setTextAlign(Paint.Align.CENTER);
    c.drawText("AliOS " + version() + "  ·  Golden Gate", w / 2f, by + dp(38f), t);
  }

  /** Version straight from the package, so the caption never goes stale. */
  private String version() {
    try {
      return getContext().getPackageManager()
        .getPackageInfo(getContext().getPackageName(), 0).versionName;
    } catch (Throwable t) { return "0.8"; }
  }

  private void drawLogin(Canvas c, long age) {
    final float w = getWidth(), h = getHeight();
    final float kin = ease(clamp01(age / (float) LOGIN_MS));

    // wallpaper: slow Ken Burns push (1.035 -> 1.07) with a gentle rise
    if (wallpaper != null) {
      Matrix m = new Matrix();
      float base = Math.max(w / wallpaper.getWidth(), h / wallpaper.getHeight());
      float scale = base * (1.035f + 0.035f * kin);
      m.setScale(scale, scale);
      m.postTranslate((w - wallpaper.getWidth() * scale) / 2f,
        (h - wallpaper.getHeight() * scale) / 2f - dp(10f) * kin);
      p.setAlpha(255);
      p.setFilterBitmap(true);
      c.drawBitmap(wallpaper, m, p);
      p.setFilterBitmap(false);
    } else c.drawColor(0xFF05070C);

    // scrim + vignette
    p.setShader(new LinearGradient(0, 0, 0, h, new int[]{0x66000000, 0x22000000, 0x88000000}, new float[]{0f, 0.45f, 1f}, Shader.TileMode.CLAMP));
    c.drawRect(0, 0, w, h, p);
    p.setShader(new android.graphics.RadialGradient(w / 2f, h / 2f, Math.max(w, h) * 0.72f,
      new int[]{0x00000000, 0x00000000, 0x5C000000}, new float[]{0f, 0.55f, 1f}, Shader.TileMode.CLAMP));
    c.drawRect(0, 0, w, h, p);
    p.setShader(null);

    // card: rises, fades and settles as one layer so every child matches
    final float cardIn = ease(clamp01(age / 560f));
    final float cardW = dp(430f), cardH = dp(360f);
    final float left = w / 2f - cardW / 2f, top = h / 2f - cardH / 2f - dp(10f);
    final float cx = w / 2f, cc = top + cardH / 2f;
    final float cs = 0.965f + 0.035f * cardIn;
    int layer = c.saveLayerAlpha(left - dp(40f), top - dp(40f),
      left + cardW + dp(40f), top + cardH + dp(40f), (int) (255 * cardIn));
    c.translate(0, (1f - cardIn) * dp(30f));
    c.scale(cs, cs, cx, cc);

    p.setAlpha(255);
    p.setColor(0x16000000);
    c.drawRoundRect(new RectF(left + dp(3f), top + dp(6f), left + cardW + dp(3f), top + cardH + dp(6f)), dp(30f), dp(30f), p);
    p.setColor(0x1FFFFFFF);
    c.drawRoundRect(new RectF(left, top, left + cardW, top + cardH), dp(28f), dp(28f), p);
    p.setStyle(Paint.Style.STROKE);
    p.setStrokeWidth(dp(1f));
    p.setColor(0x2EFFFFFF);
    c.drawRoundRect(new RectF(left, top, left + cardW, top + cardH), dp(28f), dp(28f), p);
    p.setStyle(Paint.Style.FILL);

    // avatar monogram
    final float ar = dp(44f), ay = top + dp(74f);
    p.setColor(0x40FFFFFF);
    c.drawCircle(cx, ay, ar, p);
    p.setStyle(Paint.Style.STROKE);
    p.setStrokeWidth(dp(1.2f));
    p.setColor(0x66FFFFFF);
    c.drawCircle(cx, ay, ar, p);
    p.setStyle(Paint.Style.FILL);
    t.setTypeface(medium);
    t.setTextSize(dp(30f));
    t.setColor(0xFFFFFFFF);
    t.setTextAlign(Paint.Align.CENTER);
    c.drawText("AA", cx, ay + dp(11f), t);

    t.setTypeface(light);
    t.setTextSize(dp(30f));
    t.setColor(0xFFFFFFFF);
    c.drawText(prefs.text("user_name", "Ali Asgar"), cx, top + dp(176f), t);

    t.setTextSize(dp(54f));
    t.setColor(0xFFFFFFFF);
    c.drawText(new SimpleDateFormat(prefs.yes("clock24", true) ? "HH:mm" : "h:mm a", Locale.US).format(new Date()), cx, top + dp(238f), t);
    t.setTextSize(dp(15f));
    t.setColor(0xB3FFFFFF);
    c.drawText(new SimpleDateFormat("EEEE, d MMMM", Locale.US).format(new Date()), cx, top + dp(266f), t);

    final float pulse = 0.55f + 0.30f * (float) Math.sin(age / 380.0);
    t.setTextSize(dp(13f));
    t.setColor((int) (255 * pulse) << 24 | 0xFFFFFF);
    c.drawText("Press OK or click to continue", cx, top + cardH - dp(34f), t);

    // slim progress hint that it will continue on its own
    final float barW = dp(150f), barH = dp(3f);
    final float bx = cx - barW / 2f, by = top + cardH - dp(18f);
    p.setColor(0x26FFFFFF);
    c.drawRoundRect(new RectF(bx, by, bx + barW, by + barH), barH / 2f, barH / 2f, p);
    p.setColor(0x99FFFFFF);
    final float prog = clamp01(age / (float) LOGIN_MS);
    c.drawRoundRect(new RectF(bx, by, bx + barW * prog, by + barH), barH / 2f, barH / 2f, p);
    c.restoreToCount(layer);

    // one soft light sweep across the glass
    final float sw = clamp01((age - 260f) / 1000f);
    if (sw > 0f && sw < 1f) {
      Path cp = new Path();
      cp.addRoundRect(new RectF(left, top, left + cardW, top + cardH), dp(28f), dp(28f), Path.Direction.CW);
      c.save();
      c.clipPath(cp);
      float sx = left - cardW * 0.4f + cardW * 1.8f * ease(sw);
      p.setShader(new LinearGradient(sx, top, sx + dp(160f), top + cardH,
        new int[]{0x00FFFFFF, 0x16FFFFFF, 0x00FFFFFF}, null, Shader.TileMode.CLAMP));
      c.drawRect(left, top, left + cardW, top + cardH, p);
      p.setShader(null);
      c.restore();
    }

    t.setTypeface(regular());
    t.setTextSize(dp(11f));
    t.setColor(0x4DFFFFFF);
    t.setTextAlign(Paint.Align.CENTER);
    c.drawText("Golden Gate", w / 2f, h - dp(20f), t);
  }

  private Typeface regular() { return Typeface.create("sans-serif", Typeface.NORMAL); }
  private static float clamp01(float v) { return v < 0f ? 0f : (v > 1f ? 1f : v); }
  private static float ease(float x) { return 1f - (1f - x) * (1f - x) * (1f - x); }

  /** Any key fast-forwards the sequence. */
  boolean act() {
    if (phase == 0) { phase = 1; loginAt = SystemClock.uptimeMillis(); postInvalidateOnAnimation(); return true; }
    finish();
    return true;
  }

  private void finish() {
    if (phase == 2) return;
    phase = 2;
    if (done != null) done.run();
  }

  @Override public boolean onTouchEvent(MotionEvent e) {
    if (e.getAction() == MotionEvent.ACTION_DOWN) { act(); return true; }
    return true;
  }

  @Override protected void onDetachedFromWindow() {
    super.onDetachedFromWindow();
    if (wallpaper != null) { wallpaper.recycle(); wallpaper = null; }
  }
}
