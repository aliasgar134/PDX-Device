package com.alios.launcher;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PathMeasure;
import android.graphics.Typeface;
import android.os.SystemClock;
import android.view.View;

/**
 * Apple-style handwritten "hello", ported 1:1 from the vector reference
 * (viewBox 0 0 638 200, strokeWidth 14.8883, round caps). Two continuous
 * strokes: the "h" flourish first, then one stroke through "ello", each
 * trim-revealed with easeInOut and the reference's staggered delays.
 *
 * Golden Gate update: after the word is drawn the frame HOLDS the finished
 * "hello" until the user dismisses it (slide up / any key). dismiss() plays
 * the reference exit fade; skip() jumps straight out.
 */
final class HelloView extends View {
  // ---- Reference geometry (exact source coordinates) ----
  private static final float VW = 638f, VH = 200f, SW = 14.8883f;

  // Stroke 1: the "h" entry flourish. d starts M8.69214 166.553, 5 cubics.
  private static final float[] S1_START = {8.69214f, 166.553f};
  private static final float[] S1_CURVES = {
    36.2393f, 151.239f, 61.3409f, 131.548f, 89.8191f, 98.0295f,
    109.203f, 75.1488f, 119.625f, 49.0228f, 120.122f, 31.0026f,
    120.37f, 17.6036f, 113.836f, 7.43883f, 101.759f, 7.43883f,
    88.3598f, 7.43883f, 79.9231f, 17.6036f, 74.7122f, 40.9363f,
    69.005f, 66.5793f, 64.7866f, 96.0036f, 54.1166f, 190.356f
  };

  // Stroke 2: "h" shoulder flowing through e-l-l-o. d starts M55.1624 181.135, 29 cubics.
  private static final float[] S2_START = {55.1624f, 181.135f};
  private static final float[] S2_CURVES = {
    60.6251f, 133.114f, 81.4118f, 98.0479f, 107.963f, 98.0479f,
    123.844f, 98.0479f, 133.937f, 110.703f, 131.071f, 128.817f,
    129.457f, 139.487f, 127.587f, 150.405f, 125.408f, 163.06f,
    122.869f, 178.941f, 130.128f, 191.348f, 152.122f, 191.348f,
    184.197f, 191.348f, 219.189f, 173.523f, 237.097f, 145.915f,
    243.198f, 136.509f, 245.68f, 128.073f, 245.928f, 119.884f,
    246.176f, 104.996f, 237.739f, 93.8296f, 222.851f, 93.8296f,
    203.992f, 93.8296f, 189.6f, 115.17f, 189.6f, 142.465f,
    189.6f, 171.745f, 205.481f, 192.341f, 239.208f, 192.341f,
    285.066f, 192.341f, 335.86f, 137.292f, 359.199f, 75.8585f,
    365.788f, 58.513f, 368.26f, 42.4065f, 368.26f, 31.1512f,
    368.26f, 17.8057f, 364.042f, 7.55823f, 352.131f, 7.55823f,
    340.469f, 7.55823f, 332.777f, 16.6141f, 325.829f, 30.9129f,
    317.688f, 47.4967f, 311.667f, 71.4162f, 309.203f, 98.4549f,
    303f, 166.301f, 316.896f, 191.348f, 349.936f, 191.348f,
    390f, 191.348f, 434.542f, 135.534f, 457.286f, 75.6686f,
    463.803f, 58.513f, 466.275f, 42.4065f, 466.275f, 31.1512f,
    466.275f, 17.8057f, 462.057f, 7.55823f, 450.146f, 7.55823f,
    438.484f, 7.55823f, 430.792f, 16.6141f, 423.844f, 30.9129f,
    415.703f, 47.4967f, 409.682f, 71.4162f, 407.218f, 98.4549f,
    401.015f, 166.301f, 414.911f, 191.348f, 444.416f, 191.348f,
    473.874f, 191.348f, 489.877f, 165.67f, 499.471f, 138.402f,
    508.955f, 111.447f, 520.618f, 94.8221f, 544.935f, 94.8221f,
    565.035f, 94.8221f, 580.916f, 109.71f, 580.916f, 137.75f,
    580.916f, 168.768f, 560.792f, 192.093f, 535.362f, 192.341f,
    512.984f, 192.589f, 498.285f, 174.475f, 499.774f, 147.179f,
    501.511f, 116.907f, 519.873f, 94.8221f, 543.943f, 94.8221f,
    557.839f, 94.8221f, 569.51f, 100.999f, 578.682f, 107.725f,
    603.549f, 125.866f, 622.709f, 114.656f, 630.047f, 96.7186f
  };

  // ---- Reference timing (seconds), speed x1 ----
  private static final float START = 0.12f;  // quiet black beat before stroke one
  private static final float S1_DELAY = 0f, S1_DUR = 0.8f, S1_ALPHA = 0.4f;
  private static final float S2_DELAY = 0.7f, S2_DUR = 2.8f, S2_ALPHA = 0.7f;
  private static final float DRAW_END = S2_DELAY + S2_DUR;   // 3.5
  // Signature: "Ali Asgar" fades in under the word, then a hairline draws itself.
  private static final float SIG_DELAY = 0.18f, SIG_FADE = 0.65f, SIG_LINE = 1.05f;
  private static final float SIG_TOTAL = SIG_DELAY + SIG_LINE + 0.35f;
  private static final float FADE = 0.5f;                    // exit fade on dismiss
  private static final int BG = 0xFF05070C;  // near-black with a breath of navy
  private static final int INK = 0xFFF5F5F7; // Apple paper white

  private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
  private final Paint sig = new Paint(Paint.ANTI_ALIAS_FLAG);
  private final Path[] paths = new Path[2];
  private final PathMeasure[] measures = new PathMeasure[2];
  private final Path dst = new Path();
  private final long begun = SystemClock.uptimeMillis();
  private final Runnable finished;
  private boolean ended, dismissing;
  private long dismissAt;

  HelloView(Context context, Runnable onFinish) {
    super(context);
    finished = onFinish;
    paint.setStyle(Paint.Style.STROKE);
    paint.setColor(INK);
    paint.setStrokeCap(Paint.Cap.ROUND);
    paint.setStrokeJoin(Paint.Join.ROUND);
    paint.setStrokeWidth(SW);
    sig.setStyle(Paint.Style.FILL);
    sig.setColor(INK);
    sig.setTextAlign(Paint.Align.CENTER);
    sig.setTypeface(Typeface.create("sans-serif-light", Typeface.NORMAL));
    paths[0] = build(S1_START, S1_CURVES);
    paths[1] = build(S2_START, S2_CURVES);
    for (int i = 0; i < 2; i++) measures[i] = new PathMeasure(paths[i], false);
  }

  private static Path build(float[] start, float[] curves) {
    Path p = new Path();
    p.moveTo(start[0], start[1]);
    for (int i = 0; i + 5 < curves.length; i += 6)
      p.cubicTo(curves[i], curves[i + 1], curves[i + 2], curves[i + 3], curves[i + 4], curves[i + 5]);
    return p;
  }

  /** easeInOut cubic, matching the reference easing. */
  private static float easeInOut(float x) {
    return x < 0.5f ? 4f * x * x * x : 1f - 0.5f * (-2f * x + 2f) * (-2f * x + 2f);
  }

  private static float clamp01(float v) { return v < 0f ? 0f : (v > 1f ? 1f : v); }

  /** True once the word is fully drawn and holding for the user. */
  boolean holding() { return !ended && !dismissing && t() >= DRAW_END; }

  private float t() { return (SystemClock.uptimeMillis() - begun) / 1000f - START; }

  @Override
  protected void onDraw(Canvas canvas) {
    if (ended) return;
    final float t = t();

    final float w = getWidth(), h = getHeight();
    final float s = Math.min(w * 0.46f / VW, h * 0.34f / VH);
    final float tx = (w - VW * s) / 2f;
    final float ty = (h - VH * s) / 2.6f;

    canvas.drawColor(BG);

    float g = 1f;
    if (dismissing) g = 1f - clamp01((SystemClock.uptimeMillis() - dismissAt) / (FADE * 1000f));

    stroke(canvas, 0, measures[0], t, tx, ty, s, S1_DELAY, S1_DUR, S1_ALPHA, g);
    stroke(canvas, 1, measures[1], t, tx, ty, s, S2_DELAY, S2_DUR, S2_ALPHA, g);

    if (t > DRAW_END) drawSignature(canvas, t - DRAW_END, w, h, tx, ty, s, g);

    if (dismissing) {
      if (g <= 0f) { end(); return; }
      postInvalidateOnAnimation();
      return;
    }
    if (t < DRAW_END + SIG_TOTAL) {
      postInvalidateOnAnimation();
      return;
    }
    // Held: the finished word stays on screen until the user dismisses it.
  }

  /** The owner's name, written in the same quiet ink beneath the hello. */
  private void drawSignature(Canvas c, float st, float w, float h, float tx, float ty,
                             float s, float globalFade) {
    if (globalFade <= 0f) return;
    final float a = clamp01(st / SIG_FADE) * globalFade;
    if (a <= 0f) return;
    final float lineP = clamp01((st - SIG_DELAY) / SIG_LINE);
    final float cx = tx + VW * s / 2f;
    final float nameY = ty + VH * s + dpLocal(58f);

    sig.setTextSize(dpLocal(24f));
    sig.setLetterSpacing(0.04f);
    sig.setColor(INK);
    sig.setAlpha((int) (0xD0 * a));
    c.drawText("Ali Asgar", cx, nameY, sig);

    // hairline that draws itself left to right
    final float tw = sig.measureText("Ali Asgar");
    final float halfW = tw / 2f + dpLocal(26f);
    final float y = nameY + dpLocal(15f);
    final float easeP = easeInOut(lineP);
    paint.setStyle(Paint.Style.STROKE);
    paint.setStrokeWidth(dpLocal(1.1f));
    paint.setColor(INK);
    paint.setAlpha((int) (0x4D * a));
    c.drawLine(cx - halfW, y, cx - halfW + halfW * 2f * easeP, y, paint);
    paint.setStyle(Paint.Style.STROKE);
  }

  private float dpLocal(float n) { return n * getResources().getDisplayMetrics().density; }

  private void stroke(Canvas c, int idx, PathMeasure pm, float t, float tx, float ty, float s,
                      float delay, float dur, float alphaDur, float globalFade) {
    final float p = clamp01((t - delay) / dur);
    if (p <= 0f || globalFade <= 0f) return;
    final float eased = easeInOut(p);
    final float len = pm.getLength();
    dst.reset();
    if (eased >= 0.999f) dst.addPath(paths[idx]);
    else if (!pm.getSegment(0, Math.max(1f, len * eased), dst, true)) return;
    final float a = clamp01((t - delay) / alphaDur) * globalFade;
    if (a <= 0f) return;
    paint.setAlpha((int) (a * 255f));
    c.save();
    c.translate(tx, ty);
    c.scale(s, s);
    c.drawPath(dst, paint);
    c.restore();
  }

    private float touchY=-1;

  /** Swipe up (or a tap, via the click listener) starts the exit fade. */
  @Override
  public boolean onTouchEvent(android.view.MotionEvent e) {
    final float move = 48f * getResources().getDisplayMetrics().density;
    if (e.getActionMasked() == android.view.MotionEvent.ACTION_DOWN) { touchY = e.getY(); return true; }
    if (e.getActionMasked() == android.view.MotionEvent.ACTION_MOVE) {
      if (touchY >= 0f && touchY - e.getY() > move) { touchY = -1f; dismiss(); }
      return true;
    }
    if (e.getActionMasked() == android.view.MotionEvent.ACTION_UP) {
      if (touchY >= 0f && touchY - e.getY() > move) dismiss(); else performClick();
      touchY = -1f;
      return true;
    }
    if (e.getActionMasked() == android.view.MotionEvent.ACTION_CANCEL) { touchY = -1f; return true; }
    return true;
  }

  /** User asked to continue: play the reference exit fade, then finish. */
  void dismiss() {
    if (ended || dismissing) return;
    dismissing = true;
    dismissAt = SystemClock.uptimeMillis();
    postInvalidateOnAnimation();
  }

  /** Instant exit (system events that must never be blocked). */
  void skip() { end(); }

  private void end() {
    if (ended) return;
    ended = true;
    if (finished != null) finished.run();
  }
}
