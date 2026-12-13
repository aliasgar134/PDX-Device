package com.alios.launcher;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.os.SystemClock;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;

/**
 * AliOS Phone Cast - a fullscreen receiver for the phone's shared screen.
 * The phone (AliOS Cast app, downloadable from the phone remote page) pushes
 * JPEG frames to /api/cast/frame; this view paints the newest one.
 */
final class CastView extends View {
  private final MainActivity host;
  private final Runnable onExit;
  private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
  private final Paint thin = new Paint(Paint.ANTI_ALIAS_FLAG);
  private final Paint med = new Paint(Paint.ANTI_ALIAS_FLAG);
  private Bitmap frame;
  private long stamp;
  private long frameAt;
  private String decodeError="";
  private long begun = SystemClock.uptimeMillis();
  private final android.graphics.RectF rMin = new android.graphics.RectF();
  private final android.graphics.RectF rFill = new android.graphics.RectF();
  private final android.graphics.RectF rStop = new android.graphics.RectF();

  CastView(MainActivity h, Runnable exit) {
    super(h);
    host = h;
    onExit = exit;
    setFocusable(true);
    setFocusableInTouchMode(true);
    setClickable(true);
    setOnClickListener(new OnClickListener() { public void onClick(View v) { onExit.run(); } });
    setBackgroundColor(0xFF04070C);
    thin.setTypeface(Typeface.create("sans-serif-thin", Typeface.NORMAL));
    med.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
  }

  private float dp(float v) { return v * getResources().getDisplayMetrics().density; }

  /** Called by the host when the cast session ends or Home is pressed. */
  void close() { onExit.run(); }

  @Override protected void onDraw(Canvas c) {
    int w = getWidth(), h = getHeight();
    c.drawColor(0xFF04070C);

    byte[] b = host.castFrameBytes();
    long st = host.castFrameStamp();
    if (b != null && st != stamp) {
      stamp = st;
      try {
        Bitmap nf = BitmapFactory.decodeByteArray(b, 0, b.length);
        if (nf != null) {
          if (frame != null) frame.recycle();
          frame = nf;
          frameAt = System.currentTimeMillis();
          decodeError="";
        } else decodeError="FRAME DECODE ERROR";
      } catch (Throwable error) { decodeError="FRAME DECODE ERROR"; }
    }

    if (frame != null && !frame.isRecycled()) {
      // Auto: a landscape phone fills the TV edge to edge; a portrait one is fitted.
      boolean auto = host.prefs.yes("cast_fill", true);
      boolean useFill = auto && frame.getWidth() >= frame.getHeight();
      float s = useFill
        ? Math.max(w / (float) frame.getWidth(), h / (float) frame.getHeight())
        : Math.min(w / (float) frame.getWidth(), h / (float) frame.getHeight());
      float dw = frame.getWidth() * s, dh = frame.getHeight() * s;
      RectF dst = new RectF((w - dw) / 2f, (h - dh) / 2f, (w + dw) / 2f, (h + dh) / 2f);
      c.save();
      c.clipRect(0, 0, w, h);
      c.drawBitmap(frame, null, dst, p);
      c.restore();
      long age = System.currentTimeMillis() - frameAt;
      boolean live = age < 5000;
      boolean reconnecting = "reconnecting".equals(host.castPhoneState())
          && System.currentTimeMillis() - host.castPhoneStateStamp() < 2500;
      float t = (SystemClock.uptimeMillis() % 1400L) / 1400f;
      float ar = dp(5f) + (live ? dp(1.6f) * (float) Math.sin(t * Math.PI * 2) : 0f);
      p.setColor(live ? 0x66FF5A52 : 0x66888999);
      c.drawCircle(dp(46f), dp(42f), ar * 2.2f, p);
      p.setColor(live ? 0xFFFF5A52 : 0xFF888999);
      c.drawCircle(dp(46f), dp(42f), ar, p);
      med.setTextSize(dp(12f));
      med.setColor(0xD9FFFFFF);
      String streamLabel = decodeError.length() > 0 ? decodeError : live ? ("LIVE · " + host.castOrientation().toUpperCase(java.util.Locale.US) + " · " + (age / 1000) + "s")
          : reconnecting ? "RECONNECTING" : ("NO RECENT FRAME · " + (age / 1000) + "s");
      c.drawText(streamLabel, dp(60f), dp(47f), med);
    } else {
      float cx = w / 2f, cy = h * 0.40f;
      p.setColor(0x14FFFFFF);
      c.drawCircle(cx, cy, dp(64f), p);
      p.setStyle(Paint.Style.STROKE);
      p.setStrokeWidth(dp(3f));
      p.setColor(0x59AFCEF7);
      c.drawRoundRect(new RectF(cx - dp(26f), cy - dp(34f), cx + dp(26f), cy + dp(18f)), dp(7f), dp(7f), p);
      c.drawCircle(cx - dp(16f), cy + dp(32f), dp(4f), p);
      p.setStyle(Paint.Style.FILL);
      p.setStrokeCap(Paint.Cap.ROUND);
      p.setStrokeWidth(dp(3f));
      for (int i = 0; i < 2; i++) {
        float r = dp(14f + i * 11f);
        c.drawArc(new RectF(cx - dp(16f) - r, cy + dp(32f) - r, cx - dp(16f) + r, cy + dp(32f) + r), -90f, 90f, false, p);
      }
      thin.setTextSize(dp(40f));
      thin.setColor(0xFFF2F7FF);
      String title = "Phone Cast";
      c.drawText(title, cx - thin.measureText(title) / 2f, cy + dp(96f), thin);
      med.setTextSize(dp(15f));
      med.setColor(0x99B9CEE8);
      boolean reconnecting = "reconnecting".equals(host.castPhoneState())
          && System.currentTimeMillis() - host.castPhoneStateStamp() < 2500;
      String l1 = reconnecting ? "RECONNECTING" : "NO RECENT FRAME";
      c.drawText(l1, cx - med.measureText(l1) / 2f, cy + dp(132f), med);
      String l2 = "Open the AliOS Cast app on your phone and tap Start sharing.";
      med.setTextSize(dp(13f));
      med.setColor(0x66A9BEDC);
      c.drawText(l2, cx - med.measureText(l2) / 2f, cy + dp(158f), med);
    }

    if (frame == null) {
      med.setTextSize(dp(12f));
      med.setColor(0x4DB9CEE8);
      String hint = "OK or tap closes \u00B7 The stream starts automatically when your phone shares.";
      c.drawText(hint, w / 2f - med.measureText(hint) / 2f, h - dp(40f), med);
    }

    // Stop is distinct from minimize: it tells the paired phone to stop capture.
    final float sx = w - dp(190f), sy = dp(44f), sw = dp(54f), sh = dp(28f);
    rStop.set(sx - sw / 2f, sy - sh / 2f, sx + sw / 2f, sy + sh / 2f);
    p.setColor(0x553F1014);
    c.drawRoundRect(rStop, dp(14f), dp(14f), p);
    p.setStyle(Paint.Style.STROKE);
    p.setStrokeWidth(dp(1f));
    p.setColor(0x88FF7777);
    c.drawRoundRect(rStop, dp(14f), dp(14f), p);
    p.setStyle(Paint.Style.FILL);
    med.setTextAlign(Paint.Align.CENTER);
    med.setTextSize(dp(10f));
    med.setColor(0xFFFFB5B5);
    c.drawText("STOP", sx, sy + dp(4f), med);
    med.setTextAlign(Paint.Align.LEFT);

    // minimize control (top-right) - the stream keeps running behind the pill
    final float mr = dp(22f), mx = w - dp(58f), my = dp(44f);
    rMin.set(mx - mr, my - mr, mx + mr, my + mr);
    p.setColor(0x33000000);
    c.drawCircle(mx, my, mr, p);
    p.setStyle(Paint.Style.STROKE);
    p.setStrokeWidth(dp(1f));
    p.setColor(0x33FFFFFF);
    c.drawCircle(mx, my, mr, p);
    p.setStyle(Paint.Style.FILL);
    med.setTextAlign(Paint.Align.CENTER);
    med.setTextSize(dp(18f));
    med.setColor(0xCCFFFFFF);
    c.drawText("\u2013", mx, my + dp(6f), med);
    med.setTextAlign(Paint.Align.LEFT);

    // fit / auto-fill chip, left of the minimize button
    final float fx = w - dp(124f), fy = dp(44f), fw = dp(56f), fh = dp(28f);
    rFill.set(fx - fw / 2f, fy - fh / 2f, fx + fw / 2f, fy + fh / 2f);
    p.setColor(0x33000000);
    c.drawRoundRect(rFill, dp(14f), dp(14f), p);
    p.setStyle(Paint.Style.STROKE);
    p.setStrokeWidth(dp(1f));
    p.setColor(0x33FFFFFF);
    c.drawRoundRect(rFill, dp(14f), dp(14f), p);
    p.setStyle(Paint.Style.FILL);
    med.setTextAlign(Paint.Align.CENTER);
    med.setTextSize(dp(11f));
    med.setColor(0xE6FFFFFF);
    c.drawText(host.prefs.yes("cast_fill", true) ? "AUTO" : "FIT", fx, fy + dp(4f), med);
    med.setTextAlign(Paint.Align.LEFT);
    postInvalidateOnAnimation();
  }

  void releaseFrame() {
    if (frame != null && !frame.isRecycled()) frame.recycle();
    frame = null; invalidate();
  }

  @Override protected void onDetachedFromWindow() {
    releaseFrame();
    super.onDetachedFromWindow();
  }

  @Override public boolean onKeyDown(int k, KeyEvent e) {
    if (k == KeyEvent.KEYCODE_VOLUME_UP || k == KeyEvent.KEYCODE_VOLUME_DOWN || k == KeyEvent.KEYCODE_VOLUME_MUTE) return super.onKeyDown(k, e);
    onExit.run();
    return true;
  }

  @Override public boolean onTouchEvent(MotionEvent e) {
    if (e.getAction() == MotionEvent.ACTION_UP) {
      if (rStop.contains(e.getX(), e.getY())) { host.stopPhoneCast(); onExit.run(); return true; }
      if (rMin.contains(e.getX(), e.getY())) { host.minimizeCast(); return true; }
      if (rFill.contains(e.getX(), e.getY())) {
        host.prefs.put("cast_fill", !host.prefs.yes("cast_fill", true));
        invalidate();
        return true;
      }
      performClick();
      return true;
    }
    return true;
  }
}
