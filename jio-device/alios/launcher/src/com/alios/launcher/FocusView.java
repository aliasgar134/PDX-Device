package com.alios.launcher;

import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.SweepGradient;
import android.graphics.Typeface;
import android.media.AudioManager;
import android.media.ToneGenerator;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.widget.Toast;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * AliOS Focus - one quiet room for one thing.
 *
 * A calm, Apple-like session timer: a single hairline ring, an oversized thin
 * clock, a short line of encouragement, four presets and one clear action.
 * Sessions are remembered so the streak and minutes add up over time, and the
 * window can be minimised while the timer keeps running.
 */
final class FocusView extends View {
  private static final int[] PRESETS = {15, 25, 45, 90};
  private static final String[] QUOTES = {
    "One thing, done well.",
    "Protect this hour.",
    "Quiet work. Loud results.",
    "The work is the reward.",
    "Small steps, kept promises.",
    "Stay with one thing.",
    "Future you says thank you."
  };

  private final MainActivity host;
  private final Runnable onExit;
  private final Handler ui = new Handler(Looper.getMainLooper());
  private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
  private final Paint thin = new Paint(Paint.ANTI_ALIAS_FLAG);
  private final Paint med = new Paint(Paint.ANTI_ALIAS_FLAG);
  private final Paint ring = new Paint(Paint.ANTI_ALIAS_FLAG);
  private final Paint glyph = new Paint(Paint.ANTI_ALIAS_FLAG);

  private int preset = 25;
  private int quote = 0;
  private boolean running, paused, done, interrupted, alive;
  private long baseElapsed, runStart, doneAt, lastCheckpointElapsed, lastStateSyncElapsed;
  private FocusSession session;
  private int lastSec = -1;
  private final long begun = SystemClock.elapsedRealtime();
  private ToneGenerator tone;

  private Shader bgGrad, glowGrad;
  private int bgW, bgH, glowColor;
  private float glowR;
  private Shader nebA, nebB;
  private int nebAccent = -1;
  private float nebBase = -1;
  private final float[] starX, starY, starZ;
  private long burstAt = 0;

  private final RectF rMin = new RectF(), rClose = new RectF(), rAction = new RectF(), rFinish = new RectF();
  private final RectF[] rPreset = new RectF[]{new RectF(), new RectF(), new RectF(), new RectF()};

  FocusView(MainActivity h, Runnable exit) {
    super(h);
    host = h;
    onExit = exit;
    session = host.focusTimerStore.load();
    syncFromSession();
    setBackgroundColor(0xFF070A11);
    setFocusable(true);
    setFocusableInTouchMode(true);
    thin.setTypeface(Typeface.create("sans-serif-thin", Typeface.NORMAL));
    med.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
    glyph.setTypeface(Typeface.create("sans-serif-light", Typeface.NORMAL));
    glyph.setTextAlign(Paint.Align.CENTER);
    quote = (int) (System.currentTimeMillis() / 86400000L % QUOTES.length);
    int n = 84;
    starX = new float[n]; starY = new float[n]; starZ = new float[n];
    java.util.Random rnd = new java.util.Random(11);
    for (int i = 0; i < n; i++) {
      starX[i] = rnd.nextFloat(); starY[i] = rnd.nextFloat();
      starZ[i] = 0.25f + 0.75f * rnd.nextFloat();
    }
  }

  private float dp(float v) { return v * getResources().getDisplayMetrics().density; }

  // ---- persisted session state ----
  private long totalMs() { return session == null ? preset * FocusSession.MINUTE_MS : session.targetMs; }
  private long elapsedMs() { return session == null ? baseElapsed : session.elapsedAt(SystemClock.elapsedRealtime()); }
  private long remainMs() { return Math.max(0, totalMs() - elapsedMs()); }

  private void syncFromSession() {
    if (session == null) return;
    preset = (int) Math.max(1, session.targetMs / FocusSession.MINUTE_MS);
    running = FocusSession.RUNNING.equals(session.state);
    paused = FocusSession.PAUSED.equals(session.state);
    done = FocusSession.DONE.equals(session.state);
    interrupted = FocusSession.INTERRUPTED.equals(session.state);
    baseElapsed = session.accumulatedMs;
    runStart = session.startedAtElapsed;
    if (done && doneAt == 0) doneAt = SystemClock.elapsedRealtime();
  }

  void start() {
    session = host.focusTimerStore.start();
    syncFromSession();
    lastSec = -1;
    invalidate();
  }

  private void pause() {
    if (!running) return;
    session = host.focusTimerStore.pause();
    syncFromSession();
    invalidate();
  }

  private void resume() {
    if (running || done) return;
    session = host.focusTimerStore.resume();
    syncFromSession();
    lastSec = -1;
    invalidate();
  }

  private void toggle() {
    if (done || interrupted) { start(); return; }
    if (running) pause(); else resume();
  }

  private void complete() {
    if (host.focusTimerStore.completeIfDue()) {
      session = host.focusTimerStore.load();
      syncFromSession();
      doneAt = SystemClock.elapsedRealtime(); burstAt = doneAt;
      chime();
    } else {
      session = host.focusTimerStore.load();
      syncFromSession();
    }
    invalidate();
  }

  private void endEarly() {
    session = host.focusTimerStore.reset();
    syncFromSession();
    Toast.makeText(getContext(), "Session ended.", Toast.LENGTH_SHORT).show();
    invalidate();
  }

  private void choosePreset(int minutes) {
    session = host.focusTimerStore.selectTarget(minutes);
    syncFromSession();
    lastSec = -1;
    invalidate();
  }

  private void chime() {
    try {
      if (tone == null) tone = new ToneGenerator(AudioManager.STREAM_MUSIC, 70);
      tone.startTone(ToneGenerator.TONE_PROP_ACK, 190);
      ui.postDelayed(new Runnable() { public void run() {
        try { if (tone != null) tone.startTone(ToneGenerator.TONE_PROP_BEEP2, 260); } catch (Throwable ignored) {}
      } }, 300);
    } catch (Throwable ignored) {}
  }

  private final Runnable ticker = new Runnable() {
    public void run() {
      if (!alive) return;
      long nowElapsed = SystemClock.elapsedRealtime();
      if (nowElapsed - lastStateSyncElapsed >= 500L) {
        session = host.focusTimerStore.load();
        syncFromSession();
        lastStateSyncElapsed = nowElapsed;
      }
      if (running && nowElapsed - lastCheckpointElapsed >= 30000L) {
        session = host.focusTimerStore.checkpoint();
        syncFromSession();
        lastCheckpointElapsed = nowElapsed;
      }
      if (running && remainMs() <= 0) { complete(); return; }
      int sec = (int) ((remainMs() + 999) / 1000);
      long nowT = SystemClock.elapsedRealtime();
      boolean burst = done && burstAt > 0 && nowT - burstAt < 1900;
      if (sec != lastSec || running || burst) { lastSec = sec; invalidate(); }
      int delay = running || burst ? 45 : 140;
      if (getVisibility() != VISIBLE) delay = 500;
      ui.postDelayed(this, delay);
    }
  };

  @Override protected void onAttachedToWindow() {
    super.onAttachedToWindow();
    alive = true;
    ui.removeCallbacks(ticker);
    ui.post(ticker);
  }

  @Override protected void onDetachedFromWindow() {
    alive = false;
    ui.removeCallbacks(ticker);
    if (tone != null) { try { tone.release(); } catch (Throwable ignored) {} tone = null; }
    super.onDetachedFromWindow();
  }

  private static String fmt(long ms) {
    int s = (int) Math.ceil(ms / 1000.0);
    int m = s / 60, ss = s % 60;
    return String.format(Locale.US, "%02d:%02d", m, ss);
  }

  private static float clamp01(float v) { return v < 0f ? 0f : (v > 1f ? 1f : v); }

  @Override protected void onDraw(Canvas c) {
    final int w = getWidth(), h = getHeight();
    final long now = SystemClock.uptimeMillis();
    final float tsec = (now - begun) / 1000f;
    final int accent = host.accentColor();

    // backdrop
    if (bgGrad == null || bgW != w || bgH != h) {
      bgW = w; bgH = h;
      bgGrad = new LinearGradient(0, 0, 0, h, 0xFF0B1220, 0xFF05070C, Shader.TileMode.CLAMP);
    }
    p.setShader(bgGrad);
    c.drawRect(0, 0, w, h, p);
    p.setShader(null);

    final float cx = w / 2f, cy = h * 0.40f;
    final float R = Math.min(w, h) * 0.225f;
    final float breath = running ? 0.5f + 0.5f * (float) Math.sin(tsec * 1.3f) : 0.35f;

    // depth: a drifting nebula and a quiet starfield
    drawNebula(c, tsec, accent, w, h);
    drawStars(c, tsec, w, h);

    // breathing light behind the ring
    if (glowGrad == null || glowColor != accent || glowR != R) {
      glowColor = accent; glowR = R;
      glowGrad = new RadialGradient(cx, cy, R * 1.95f,
        new int[]{(accent & 0x00FFFFFF) | 0x33000000, (accent & 0x00FFFFFF) | 0x0D000000, 0x00000000},
        new float[]{0.52f, 0.78f, 1f}, Shader.TileMode.CLAMP);
    }
    ring.setStyle(Paint.Style.FILL);
    ring.setShader(glowGrad);
    ring.setAlpha((int) (70 + 70 * breath));
    c.drawCircle(cx, cy, R * 1.95f, ring);
    ring.setShader(null);
    ring.setAlpha(255);

    final long rem = done ? totalMs() : remainMs();
    final float prog = done ? 1f : clamp01(elapsedMs() / (float) totalMs());

    // 3D orbit: the far half of the dust passes behind the ring
    drawOrbit(c, tsec, accent, cx, cy, R, false);

    // hairline ring, breathing gently in place
    c.save();
    float rsc = 1f + (running ? 0.006f * (float) Math.sin(tsec * 1.3f) : 0f);
    c.scale(rsc, rsc, cx, cy);
    ring.setStyle(Paint.Style.STROKE);
    ring.setStrokeCap(Paint.Cap.ROUND);
    ring.setStrokeWidth(dp(8f));
    ring.setColor(0x1FFFFFFF);
    c.drawCircle(cx, cy, R, ring);
    if (prog > 0.001f) {
      ring.setShader(new SweepGradient(cx, cy,
        new int[]{(accent & 0x00FFFFFF) | 0xCC000000, accent, (accent & 0x00FFFFFF) | 0xCC000000},
        new float[]{0f, 0.6f, 1f}));
      float sweep = Math.min(359.9f, 360f * prog);
      c.drawArc(new RectF(cx - R, cy - R, cx + R, cy + R), -90f, sweep, false, ring);
      ring.setShader(null);
      float headA = -90f + sweep;
      ring.setStyle(Paint.Style.FILL);
      for (int k = 1; k <= 14; k++) {
        float aa = (float) Math.toRadians(headA - k * 1.7f);
        float px2 = cx + R * (float) Math.cos(aa);
        float py2 = cy + R * (float) Math.sin(aa);
        ring.setColor((accent & 0x00FFFFFF) | ((int) (110 * (1f - k / 15f)) << 24));
        c.drawCircle(px2, py2, dp(3.2f) * (1f - k / 17f), ring);
      }
      float hx = cx + R * (float) Math.cos(Math.toRadians(headA));
      float hy = cy + R * (float) Math.sin(Math.toRadians(headA));
      ring.setColor((accent & 0x00FFFFFF) | 0x33000000);
      c.drawCircle(hx, hy, dp(14f), ring);
      ring.setColor((accent & 0x00FFFFFF) | 0x88000000);
      c.drawCircle(hx, hy, dp(7.5f), ring);
      ring.setColor(0xFFFFFFFF);
      c.drawCircle(hx, hy, dp(3.2f), ring);
    }
    c.restore();

    drawOrbit(c, tsec, accent, cx, cy, R, true);
    if (done) drawBurst(c, now, cx, cy, R, accent);

    // top bar
    thin.setTextAlign(Paint.Align.LEFT);
    thin.setLetterSpacing(0f);
    thin.setTextSize(dp(27f));
    thin.setColor(0xFFF4F7FC);
    c.drawText("Focus", dp(56f), dp(58f), thin);
    med.setTextAlign(Paint.Align.LEFT);
    med.setTextSize(dp(12f));
    med.setLetterSpacing(0f);
    med.setColor(0x66A9BEDC);
    c.drawText("A quiet room for one thing.", dp(56f), dp(82f), med);
    med.setTextSize(dp(10f));
    med.setLetterSpacing(0.18f);
    med.setColor(0x3DA9BEDC);
    c.drawText(new SimpleDateFormat("EEEE, d MMMM", Locale.US).format(new Date()).toUpperCase(Locale.US), dp(56f), dp(103f), med);
    med.setLetterSpacing(0f);

    // window controls
    final float br = dp(21f), by = dp(44f);
    final float bxClose = w - dp(56f), bxMin = bxClose - dp(58f);
    rClose.set(bxClose - br, by - br, bxClose + br, by + br);
    rMin.set(bxMin - br, by - br, bxMin + br, by + br);
    windowButton(c, bxMin, by, br, "\u2013");
    windowButton(c, bxClose, by, br, "\u00D7");

    // the clock, with a tiny tick pulse each second
    thin.setTextAlign(Paint.Align.CENTER);
    thin.setLetterSpacing(-0.03f);
    thin.setTextSize(dp(98f));
    thin.setColor(0xFFF6F8FC);
    float tick = running ? (now % 1000L) / 1000f : 1f;
    float pulse = 1f + (running ? 0.013f * (float) Math.exp(-tick * 5.5f) : 0f);
    c.save();
    c.scale(pulse, pulse, cx, cy + dp(17f));
    c.drawText(fmt(rem), cx, cy + dp(17f), thin);
    c.restore();
    thin.setLetterSpacing(0f);

    med.setTextAlign(Paint.Align.CENTER);
    med.setTextSize(dp(11f));
    med.setLetterSpacing(0.28f);
    med.setColor(done ? 0xCCAFC4E0 : running ? (accent & 0x00FFFFFF) | 0xCC000000 : 0x88AFC4E0);
    c.drawText(done ? "COMPLETE" : interrupted ? "INTERRUPTED" : running ? "IN FOCUS" : paused ? "PAUSED" : "READY",
      cx, cy - dp(54f), med);
    med.setLetterSpacing(0f);
    med.setTextSize(dp(12f));
    med.setColor(0x66A9BEDC);
    c.drawText(done ? "Well done." : interrupted ? "Restart when you’re ready." : running ? "Stay here." : paused ? "Pick it back up." : preset + " minutes",
      cx, cy + dp(58f), med);

    // the line under the ring
    final float lineY = cy + R + dp(50f);
    if (done) {
      thin.setTextSize(dp(24f));
      thin.setColor(0xFFF4F7FC);
      c.drawText("Well done, " + host.userName() + ".", cx, lineY, thin);
      med.setTextSize(dp(13f));
      med.setColor(0x99A9BEDC);
      c.drawText("+" + preset + " minutes of deep work  ·  " + host.focusToday() + " today",
        cx, lineY + dp(24f), med);
    } else if (interrupted) {
      thin.setTextSize(dp(19f));
      thin.setColor(0xFFD7E3F2);
      c.drawText("The timer was interrupted by a device restart.", cx, lineY, thin);
    } else if (running || paused) {
      thin.setTextSize(dp(19f));
      thin.setColor(0xFFD7E3F2);
      String line;
      if (paused) line = fmt(rem) + " left. No rush.";
      else {
        long end = System.currentTimeMillis() + rem;
        line = "Ends at " + new SimpleDateFormat("h:mm a", Locale.US).format(new Date(end));
      }
      c.drawText(line, cx, lineY, thin);
    } else {
      thin.setTextSize(dp(20f));
      thin.setColor(0xFFD7E3F2);
      c.drawText(QUOTES[quote % QUOTES.length], cx, lineY, thin);
      med.setTextSize(dp(12f));
      med.setColor(0x66A9BEDC);
      c.drawText("Nothing else needs you for " + preset + " minutes.", cx, lineY + dp(26f), med);
    }

    // presets
    final float pw = dp(88f), ph = dp(46f), gap = dp(10f);
    final float rowW = 4 * pw + 3 * gap;
    final float px = cx - rowW / 2f, py = h - dp(184f);
    for (int i = 0; i < 4; i++) {
      float left = px + i * (pw + gap);
      rPreset[i].set(left, py, left + pw, py + ph);
      boolean on = preset == PRESETS[i] && !running && !paused;
      p.setColor(on ? accent : 0x14FFFFFF);
      c.drawRoundRect(rPreset[i], ph / 2f, ph / 2f, p);
      if (!on) {
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(dp(1f));
        p.setColor(0x1FFFFFFF);
        c.drawRoundRect(new RectF(left + dp(0.5f), py + dp(0.5f), left + pw - dp(0.5f), py + ph - dp(0.5f)), ph / 2f, ph / 2f, p);
        p.setStyle(Paint.Style.FILL);
      }
      med.setTextSize(dp(13f));
      med.setTextAlign(Paint.Align.CENTER);
      med.setColor(on ? 0xFF0B1220 : 0xFFDCE7F6);
      c.drawText(PRESETS[i] + "m", rPreset[i].centerX(), py + ph / 2f + dp(5f), med);
    }

    // main action
    final float aw = dp(248f), ah = dp(56f);
    final float ax = cx - aw / 2f, ay = h - dp(120f);
    rAction.set(ax, ay, ax + aw, ay + ah);
    p.setColor(done ? 0x1FFFFFFF : accent);
    c.drawRoundRect(rAction, ah / 2f, ah / 2f, p);
    med.setTextSize(dp(16f));
    med.setTextAlign(Paint.Align.CENTER);
    med.setColor(done ? 0xFFF4F7FC : 0xFF0B1220);
    med.setLetterSpacing(0.01f);
    c.drawText(done ? "Again" : interrupted ? "Restart session" : running ? "Pause" : paused ? "Resume" : "Begin focus",
      cx, ay + ah / 2f + dp(6f), med);
    med.setLetterSpacing(0f);

    if (running || paused) {
      rFinish.set(cx - dp(80f), ay + ah + dp(4f), cx + dp(80f), ay + ah + dp(38f));
      med.setTextSize(dp(12f));
      med.setColor(0x88A9BEDC);
      c.drawText("End session", cx, ay + ah + dp(26f), med);
    } else {
      rFinish.setEmpty();
    }

    // quiet stats + key hint
    final int streak = host.focusStreak(), today = host.focusToday(), total = host.focusTotal();
    med.setTextAlign(Paint.Align.LEFT);
    med.setTextSize(dp(11f));
    med.setColor(0x66A9BEDC);
    String stat = (streak <= 0 ? "First session today" : "\u25CF  " + streak + "-day streak")
      + "   \u00B7   " + today + " today   \u00B7   " + total + " min total";
    c.drawText(stat, dp(56f), h - dp(22f), med);
    med.setTextAlign(Paint.Align.RIGHT);
    med.setColor(0x4D8FA3BD);
    c.drawText("OK start  \u00B7  \u2190 \u2192 preset  \u00B7  Back close", w - dp(56f), h - dp(22f), med);
    med.setTextAlign(Paint.Align.LEFT);
  }

  // ---- painted depth layers ----
  private void drawNebula(Canvas c, float t, int accent, int w, int h) {
    float base = Math.min(w, h);
    if (nebA == null || nebAccent != accent || nebBase != base) {
      nebAccent = accent; nebBase = base;
      nebA = new RadialGradient(0, 0, base * 0.62f,
        new int[]{(accent & 0x00FFFFFF) | 0x38000000, 0x00000000}, new float[]{0f, 1f}, Shader.TileMode.CLAMP);
      nebB = new RadialGradient(0, 0, base * 0.72f,
        new int[]{0x2E2B4C8C, 0x00000000}, new float[]{0f, 1f}, Shader.TileMode.CLAMP);
    }
    for (int i = 0; i < 2; i++) {
      float ph = t * 0.055f + i * 2.3f;
      float x = w * (0.5f + 0.27f * (float) Math.sin(ph));
      float y = h * (0.44f + 0.18f * (float) Math.cos(ph * 0.8f + i));
      c.save();
      c.translate(x, y);
      p.setShader(i == 0 ? nebA : nebB);
      p.setAlpha(i == 0 ? 128 : 96);
      c.drawCircle(0, 0, base * (i == 0 ? 0.62f : 0.72f), p);
      c.restore();
    }
    p.setShader(null);
    p.setAlpha(255);
  }

  private void drawStars(Canvas c, float t, int w, int h) {
    for (int i = 0; i < starX.length; i++) {
      float z = starZ[i];
      float tw = 0.6f + 0.4f * (float) Math.sin(t * (0.5f + z) + i * 1.7f);
      int al = (int) ((16 + 62 * z) * tw);
      p.setColor((al << 24) | 0xC8D8FF);
      c.drawCircle(starX[i] * w, starY[i] * h, dp(0.5f + z * 1.5f), p);
    }
    p.setColor(0xFFFFFFFF);
  }

  private void drawOrbit(Canvas c, float t, int accent, float cx, float cy, float R, boolean front) {
    float speed = running ? 0.32f : 0.10f;
    if (!front) {
      ring.setStyle(Paint.Style.STROKE);
      ring.setStrokeWidth(dp(1f));
      ring.setColor(0x12FFFFFF);
      c.drawOval(new RectF(cx - R * 1.10f, cy - R * 0.38f, cx + R * 1.10f, cy + R * 0.38f), ring);
    }
    int n = 18;
    ring.setStyle(Paint.Style.FILL);
    for (int i = 0; i < n; i++) {
      float th = (float) (Math.PI * 2 * i / n) + t * speed;
      float dep = (float) Math.sin(th);
      if ((dep > 0) != front) continue;
      float x = cx + R * 1.10f * (float) Math.cos(th);
      float y = cy + R * 0.38f * dep;
      float k = (dep + 1f) * 0.5f;
      int al = (int) (front ? 90 + 120 * k : 34 + 56 * k);
      float sz = dp(1.2f) + dp(2.0f) * k;
      ring.setColor((accent & 0x00FFFFFF) | ((al / 3) << 24));
      c.drawCircle(x, y, sz * 2.6f, ring);
      ring.setColor((0xE8FFFFFF & 0x00FFFFFF) | (al << 24));
      c.drawCircle(x, y, sz, ring);
    }
  }

  private void drawBurst(Canvas c, long now, float cx, float cy, float R, int accent) {
    if (burstAt <= 0) return;
    float age = (now - burstAt) / 1000f;
    if (age > 1.9f) return;
    float fade = 1f - age / 1.9f;
    for (int i = 0; i < 44; i++) {
      double a = i * 2.399963;
      float sp = R * (0.55f + (i % 9) * 0.12f);
      float x = cx + (float) Math.cos(a) * sp * age;
      float y = cy + (float) Math.sin(a) * sp * age * 0.85f + dp(150f) * age * age;
      int al = (int) (200 * fade);
      p.setColor((accent & 0x00FFFFFF) | (al << 24));
      c.drawCircle(x, y, dp(1.2f) + dp(2.2f) * fade, p);
    }
    ring.setStyle(Paint.Style.STROKE);
    ring.setStrokeWidth(dp(2f));
    ring.setColor((accent & 0x00FFFFFF) | ((int) (110 * fade) << 24));
    c.drawCircle(cx, cy, R + dp(90f) * age, ring);
    ring.setStyle(Paint.Style.FILL);
    p.setColor(0xFFFFFFFF);
  }

  private void windowButton(Canvas c, float x, float y, float r, String label) {
    p.setColor(0x14FFFFFF);
    c.drawCircle(x, y, r, p);
    p.setStyle(Paint.Style.STROKE);
    p.setStrokeWidth(dp(1f));
    p.setColor(0x1FFFFFFF);
    c.drawCircle(x, y, r, p);
    p.setStyle(Paint.Style.FILL);
    glyph.setTextSize(dp(19f));
    glyph.setColor(0xCCFFFFFF);
    c.drawText(label, x, y + dp(7f), glyph);
  }

  @Override public boolean onTouchEvent(MotionEvent e) {
    if (e.getAction() == MotionEvent.ACTION_UP) {
      float x = e.getX(), y = e.getY();
      if (rClose.contains(x, y)) { onExit.run(); return true; }
      if (rMin.contains(x, y)) { host.minimizeFocus(); return true; }
      if (rAction.contains(x, y)) { toggle(); return true; }
      if ((running || paused) && rFinish.contains(x, y)) { endEarly(); return true; }
      if (!running && !paused) {
        for (int i = 0; i < 4; i++) {
          if (rPreset[i].contains(x, y)) {
            choosePreset(PRESETS[i]); return true;
          }
        }
      }
    }
    return true;
  }

  @Override public boolean onKeyDown(int k, KeyEvent e) {
    if (k == KeyEvent.KEYCODE_BACK || k == KeyEvent.KEYCODE_ESCAPE) { onExit.run(); return true; }
    if (k == KeyEvent.KEYCODE_DPAD_CENTER || k == KeyEvent.KEYCODE_ENTER || k == KeyEvent.KEYCODE_SPACE) {
      toggle(); return true;
    }
    if (!running && !paused) {
      if (k == KeyEvent.KEYCODE_DPAD_LEFT || k == KeyEvent.KEYCODE_DPAD_UP) {
        int i = index(); choosePreset(PRESETS[(i + 3) % 4]); return true;
      }
      if (k == KeyEvent.KEYCODE_DPAD_RIGHT || k == KeyEvent.KEYCODE_DPAD_DOWN) {
        int i = index(); choosePreset(PRESETS[(i + 1) % 4]); return true;
      }
    }
    if (k == KeyEvent.KEYCODE_VOLUME_UP || k == KeyEvent.KEYCODE_VOLUME_DOWN || k == KeyEvent.KEYCODE_VOLUME_MUTE)
      return super.onKeyDown(k, e);
    return true;
  }

  private int index() {
    for (int i = 0; i < 4; i++) if (PRESETS[i] == preset) return i;
    return 1;
  }
}
