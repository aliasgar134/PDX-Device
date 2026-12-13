package com.alios.launcher;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.os.SystemClock;
import android.view.View;
import java.util.Random;

/**
 * AliOS Ambient 3D - a starfield screensaver with a big IST clock.
 * 280 stars fly past in perspective, a meteor crosses now and then, and the
 * clock, date and owner name float above it all with a soft glow. It lives
 * inside the activity, so it also appears in the phone live view.
 */
final class AmbientView extends View {
  private static final int STARS = 280;
  private final float[] sx = new float[STARS], sy = new float[STARS], sz = new float[STARS], sp = new float[STARS];
  private final Paint star = new Paint(Paint.ANTI_ALIAS_FLAG);
  private final Paint time = new Paint(Paint.ANTI_ALIAS_FLAG);
  private final Paint date = new Paint(Paint.ANTI_ALIAS_FLAG);
  private final Paint name = new Paint(Paint.ANTI_ALIAS_FLAG);
  private final Paint glow = new Paint(Paint.ANTI_ALIAS_FLAG);
  private final Paint bg = new Paint();
  private final Random rnd = new Random();
  private final long begun = SystemClock.uptimeMillis();
  private long last = begun;
  private float meteorT = 99f;
  private float meteorX, meteorY, meteorVX, meteorVY;
  private String clock = "", day = "", ap = "";
  private final boolean h12 = true;
  private final boolean animate;
  private final java.text.SimpleDateFormat tf;
  private final java.text.SimpleDateFormat df =
      new java.text.SimpleDateFormat("EEEE, d MMMM", java.util.Locale.getDefault());
  private final java.util.Date now = new java.util.Date();
  private long minuteStamp = -1;
  private final Paint ampm = new Paint(Paint.ANTI_ALIAS_FLAG);
  private final Paint vig = new Paint(Paint.ANTI_ALIAS_FLAG);
  private final Paint nebP = new Paint(Paint.ANTI_ALIAS_FLAG);
  private Shader neb1, neb2;
  private int nebW, nebH;
  private int vigW, vigH;

  AmbientView(Context c, boolean twelveHour) { this(c, twelveHour, true); }

  AmbientView(Context c, boolean twelveHour, boolean animate) {
    super(c);
    this.animate = animate;
    // AliOS 0.9: always 12-hour with AM/PM; desktop clock setting is independent.
    tf = new java.text.SimpleDateFormat("h:mm", java.util.Locale.getDefault());
    java.util.TimeZone ist = java.util.TimeZone.getTimeZone("Asia/Kolkata");
    tf.setTimeZone(ist);
    df.setTimeZone(ist);
    setBackgroundColor(0xFF04070E);
    ampm.setColor(0x99A9C4E8);
    ampm.setTextAlign(Paint.Align.LEFT);
    ampm.setTypeface(Typeface.create("sans-serif-light", 0));
    bg.setShader(new LinearGradient(0, 0, 0, 1080, 0xFF04070E, 0xFF0A1626, Shader.TileMode.CLAMP));
    time.setColor(0xFFF5F7FB);
    time.setTextAlign(Paint.Align.CENTER);
    time.setTypeface(Typeface.create("sans-serif-thin", 0));
    date.setColor(0xFF93AAC8);
    date.setTextAlign(Paint.Align.CENTER);
    date.setTypeface(Typeface.create("sans-serif-light", 0));
    name.setColor(0x55A9C4E8);
    name.setTextAlign(Paint.Align.CENTER);
    name.setTypeface(Typeface.create("sans-serif-light", 0));
    glow.setColor(0x1A5B8CFF);
    for (int i = 0; i < STARS; i++) reset(i, true);
    refresh();
  }

  private void reset(int i, boolean anywhere) {
    sx[i] = rnd.nextFloat() * 2f - 1f;
    sy[i] = rnd.nextFloat() * 2f - 1f;
    sz[i] = anywhere ? 0.15f + rnd.nextFloat() * 1.25f : 0.95f + rnd.nextFloat() * 0.5f;
    sp[i] = 0.55f + rnd.nextFloat() * 0.9f;
  }

  void refresh() {
    long millis = System.currentTimeMillis();
    now.setTime(millis);
    clock = tf.format(now);
    day = df.format(now);
    java.util.Calendar ist = java.util.Calendar.getInstance(java.util.TimeZone.getTimeZone("Asia/Kolkata"));
    ist.setTimeInMillis(millis);
    ap = ist.get(java.util.Calendar.AM_PM) == 0 ? "AM" : "PM";
    minuteStamp = millis / 60000L;
  }

  @Override
  protected void onDraw(Canvas c) {
    int w = getWidth(), h = getHeight();
    c.drawRect(0, 0, w, h, bg);

    long wallMinute = System.currentTimeMillis() / 60000L;
    if (wallMinute != minuteStamp) refresh();
    long nowMs = SystemClock.uptimeMillis();
    float dt = animate ? Math.min(0.1f, (nowMs - last) / 1000f) : 0f;
    last = nowMs;
    float t = animate ? (nowMs - begun) / 1000f : 0f;

    float pz = h * 0.62f;
    for (int i = 0; i < STARS; i++) {
      if (animate) sz[i] -= sp[i] * dt * 0.16f;
      if (animate && sz[i] < 0.05f) reset(i, false);
      float f = pz / sz[i];
      float px = w / 2f + sx[i] * f;
      float py = h / 2f + sy[i] * f;
      if (animate && (px < -24 || px > w + 24 || py < -24 || py > h + 24)) { reset(i, false); continue; }
      float a = Math.min(1f, 1.4f - sz[i] * 0.75f);
      int alpha = (int) (30 + 190 * a);
      star.setColor((alpha << 24) | (i % 7 == 0 ? 0xD9C9B0 : i % 5 == 0 ? 0xBFD4FF : 0xE8F1FF));
      c.drawCircle(px, py, 0.7f + 2.4f / (sz[i] * 2.1f), star);
    }

    if (animate) meteorT += dt;
    if (animate && meteorT > 14f + rnd.nextFloat() * 10f) {
      meteorT = 0f;
      meteorX = rnd.nextFloat() * w * 0.8f;
      meteorY = rnd.nextFloat() * h * 0.35f;
      meteorVX = -(400f + rnd.nextFloat() * 260f);
      meteorVY = 190f + rnd.nextFloat() * 120f;
    }
    if (meteorT < 1.6f) {
      float mx = meteorX + meteorVX * meteorT;
      float my = meteorY + meteorVY * meteorT;
      float fade = 1f - meteorT / 1.6f;
      star.setColor(((int) (150 * fade) << 24) | 0xFFFFFF);
      star.setStrokeWidth(Math.max(1.6f, h * 0.0022f));
      star.setStrokeCap(Paint.Cap.ROUND);
      float len = h * 0.085f;
      float nl = (float) Math.hypot(meteorVX, meteorVY);
      c.drawLine(mx, my, mx + meteorVX / nl * len, my + meteorVY / nl * len, star);
      star.setStrokeCap(Paint.Cap.BUTT);
    }

    float drift = (float) Math.sin(t / 9f) * h * 0.012f;

    // two slow nebulae give the field real depth behind the clock
    if (neb1 == null || nebW != w || nebH != h) {
      nebW = w; nebH = h;
      float base = Math.min(w, h);
      neb1 = new android.graphics.RadialGradient(0, 0, base * 0.62f,
        new int[]{0x2A3C6AA8, 0x00000000}, new float[]{0f, 1f}, Shader.TileMode.CLAMP);
      neb2 = new android.graphics.RadialGradient(0, 0, base * 0.55f,
        new int[]{0x1E6A4A8C, 0x00000000}, new float[]{0f, 1f}, Shader.TileMode.CLAMP);
    }
    c.save();
    c.translate(w / 2f + (float) Math.sin(t / 23f) * w * 0.07f, h / 2f + (float) Math.cos(t / 31f) * h * 0.05f);
    nebP.setShader(neb1);
    c.drawCircle(0, 0, Math.min(w, h) * 0.62f, nebP);
    c.restore();
    c.save();
    c.translate(w / 2f + (float) Math.cos(t / 27f + 1.7f) * w * 0.09f, h / 2f + (float) Math.sin(t / 19f + 0.6f) * h * 0.06f);
    nebP.setShader(neb2);
    c.drawCircle(0, 0, Math.min(w, h) * 0.55f, nebP);
    c.restore();

    glow.setAlpha((int) (20 + 12 * (0.5f + 0.5f * Math.sin(t / 5f))));
    c.drawCircle(w / 2f, h / 2f + drift, Math.min(w, h) * 0.30f, glow);

    time.setTextSize(h * 0.215f);
    time.setLetterSpacing(-0.035f);
    float tw = time.measureText(clock);

    // gentle vignette so the field feels deep on a TV panel (clock drawn after it)
    if (vig.getShader() == null || vigW != w || vigH != h) {
      vigW = w; vigH = h;
      vig.setShader(new android.graphics.RadialGradient(w / 2f, h / 2f, Math.max(w, h) * 0.72f,
        new int[]{0x00000000, 0x00000000, 0x66000000}, new float[]{0f, 0.62f, 1f},
        Shader.TileMode.CLAMP));
    }
    c.drawRect(0, 0, w, h, vig);

    c.drawText(clock, w / 2f, h / 2f + drift, time);
    if (h12) {
      ampm.setTextSize(h * 0.030f);
      ampm.setLetterSpacing(0.18f);
      ampm.setColor(0x99C4D6F0);
      c.drawText(ap, w / 2f + tw / 2f + h * 0.030f, h / 2f + drift - h * 0.004f, ampm);
    }

    date.setTextSize(h * 0.028f);
    date.setLetterSpacing(0.24f);
    date.setColor(0xCC93AAC8);
    c.drawText(day.toUpperCase(java.util.Locale.getDefault()), w / 2f, h / 2f + h * 0.112f + drift, date);

    // hairline + name, the quiet signature at the bottom
    float nameY = h * 0.868f + drift * 0.5f;
    name.setColor(0x2E8FB4E8);
    c.drawRect(w / 2f - h * 0.024f, nameY - h * 0.052f, w / 2f + h * 0.024f, nameY - h * 0.052f + Math.max(1f, h * 0.0011f), name);
    name.setColor(0x4DA9C4E8);
    name.setTextSize(h * 0.020f);
    name.setLetterSpacing(0.34f);
    c.drawText("ALI ASGAR", w / 2f, nameY, name);

    if (animate) postInvalidateDelayed(33); // slow ambient motion; no flashing or busy loop
    else postInvalidateDelayed(60000); // refresh date/clock once a minute, static under reduced motion
  }
}
