package com.alios.launcher;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;

import java.util.Locale;

/**
 * AliOS Calculator - a small, quiet utility that lives on the TV.
 * Apple-style glass sheet, big thin digits, four columns of keys.
 * Touch, mouse and the remote's number keys all work; Back closes it.
 */
final class CalcView extends View {
  private static final String[] LABELS = {
    "AC", "\u00B1", "%", "\u00F7",
    "7", "8", "9", "\u00D7",
    "4", "5", "6", "\u2212",
    "1", "2", "3", "+",
    "0", ".", "DEL", "="
  };

  private final MainActivity host;
  private final Runnable onExit;
  private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
  private final Paint thin = new Paint(Paint.ANTI_ALIAS_FLAG);
  private final Paint med = new Paint(Paint.ANTI_ALIAS_FLAG);
  private final RectF[] keys = new RectF[20];
  private final RectF winClose = new RectF();

  private String display = "0";
  private String history = "";
  private double acc = 0;
  private char op = 0;
  private boolean fresh = true;   // next digit starts a new number
  private int hot = -1;

  CalcView(MainActivity h, Runnable exit) {
    super(h);
    host = h;
    onExit = exit;
    setBackgroundColor(0xFF070A11);
    setFocusable(true);
    setFocusableInTouchMode(true);
    thin.setTypeface(Typeface.create("sans-serif-thin", Typeface.NORMAL));
    med.setTypeface(Typeface.create("sans-serif-light", Typeface.NORMAL));
    for (int i = 0; i < keys.length; i++) keys[i] = new RectF();
  }

  private float dp(float v) { return v * getResources().getDisplayMetrics().density; }

  private void press(String k) {
    try {
      if (k.equals("AC")) { display = "0"; history = ""; acc = 0; op = 0; fresh = true; return; }
      if (k.equals("=")) { equals(); return; }
      if (k.equals("\u232B") || k.equals("DEL")) {
        if (fresh) return;
        display = display.length() <= 1 || (display.length() == 2 && display.startsWith("-"))
          ? "0" : display.substring(0, display.length() - 1);
        return;
      }
      if (k.equals("\u00B1")) {
        if (display.startsWith("-")) display = display.substring(1);
        else if (!display.equals("0")) display = "-" + display;
        return;
      }
      if (k.equals("%")) {
        double v = parse(display) / 100.0;
        display = trim(v);
        fresh = false;
        return;
      }
      if (k.equals("+") || k.equals("\u2212") || k.equals("\u00D7") || k.equals("\u00F7")) {
        applyPending();
        op = k.charAt(0);
        acc = parse(display);
        history = trim(acc) + " " + k;
        fresh = true;
        return;
      }
      // digits and dot
      if (fresh) { display = k.equals(".") ? "0." : k; fresh = false; }
      else if (k.equals(".")) { if (!display.contains(".")) display += "."; }
      else if (display.length() < 14) display = display.equals("0") ? k : display + k;
    } catch (Throwable ignored) {}
  }

  private void applyPending() {
    if (op == 0) return;
    double v = parse(display);
    double r = op == '+' ? acc + v : op == '\u2212' ? acc - v : op == '\u00D7' ? acc * v : v == 0 ? 0 : acc / v;
    acc = r;
    display = trim(r);
    history = trim(r);
    op = 0;
  }

  private void equals() {
    if (op != 0) {
      applyPending();
      history = "";
      fresh = true;
    }
  }

  private static double parse(String s) { try { return Double.parseDouble(s); } catch (Throwable e) { return 0; } }

  private static String trim(double v) {
    if (Double.isNaN(v) || Double.isInfinite(v)) return "Error";
    if (v == Math.rint(v) && Math.abs(v) < 1e14) return String.format(Locale.US, "%.0f", v);
    String s = String.format(Locale.US, "%.8f", v);
    while (s.endsWith("0")) s = s.substring(0, s.length() - 1);
    if (s.endsWith(".")) s = s.substring(0, s.length() - 1);
    return s;
  }

  @Override protected void onDraw(Canvas c) {
    int w = getWidth(), h = getHeight();
    c.drawColor(0xFF070A11);

    p.setShader(new android.graphics.RadialGradient(w / 2f, h * 0.42f, Math.min(w, h) * 0.62f,
      new int[]{0x1A5F8FD8, 0x00000000}, new float[]{0f, 1f}, android.graphics.Shader.TileMode.CLAMP));
    c.drawRect(0, 0, w, h, p);
    p.setShader(null);

    float pw = Math.min(w * 0.52f, dp(560f));
    float ph = Math.min(h * 0.84f, dp(680f));
    float left = (w - pw) / 2f, top = (h - ph) / 2f;
    RectF panel = new RectF(left, top, left + pw, top + ph);

    p.setColor(0xCC0E1726);
    c.drawRoundRect(panel, dp(30f), dp(30f), p);
    p.setStyle(Paint.Style.STROKE);
    p.setStrokeWidth(dp(1f));
    p.setColor(0x1FFFFFFF);
    c.drawRoundRect(panel, dp(30f), dp(30f), p);
    p.setStyle(Paint.Style.FILL);

    // header
    med.setTextSize(dp(13f));
    med.setColor(0x88AFC4E0);
    med.setTextAlign(Paint.Align.LEFT);
    c.drawText("Calculator", left + dp(26f), top + dp(34f), med);

    float cr = dp(17f), ccx = left + pw - dp(34f), ccy = top + dp(30f);
    winClose.set(ccx - cr, ccy - cr, ccx + cr, ccy + cr);
    p.setColor(0x14FFFFFF);
    c.drawCircle(ccx, ccy, cr, p);
    med.setTextAlign(Paint.Align.CENTER);
    med.setTextSize(dp(15f));
    med.setColor(0xCCFFFFFF);
    c.drawText("\u00D7", ccx, ccy + dp(5f), med);

    // history + display
    med.setTextAlign(Paint.Align.RIGHT);
    med.setTextSize(dp(15f));
    med.setColor(0x66A9BEDC);
    c.drawText(history, left + pw - dp(28f), top + dp(92f), med);

    thin.setTextAlign(Paint.Align.RIGHT);
    thin.setTextSize(dp(64f));
    thin.setColor(0xFFF5F8FD);
    String shown = display;
    float maxW = pw - dp(52f);
    while (thin.measureText(shown) > maxW && thin.getTextSize() > dp(26f)) {
      thin.setTextSize(thin.getTextSize() * 0.92f);
    }
    c.drawText(shown, left + pw - dp(28f), top + dp(172f), thin);
    thin.setTextAlign(Paint.Align.LEFT);

    // keys
    float gx = left + dp(18f), gy = top + dp(206f);
    float cw = (pw - dp(36f)) / 4f, ch = Math.min(dp(78f), (top + ph - dp(18f) - gy) / 5f);
    float gap = dp(6f);
    for (int i = 0; i < 20; i++) {
      int row = i / 4, col = i % 4;
      float l = gx + col * cw + gap / 2f;
      float t = gy + row * ch + gap / 2f;
      keys[i].set(l, t, l + cw - gap, t + ch - gap);
      String label = LABELS[i];
      boolean isOp = col == 3;
      boolean isEq = label.equals("=");
      boolean isFn = row == 0;
      boolean on = hot == i;
      p.setColor(isEq ? (on ? 0xFF9FC4F2 : 0xFFA1C5FA)
        : isOp ? (on ? 0x33A1C5FA : 0x1F3E5F8C)
        : isFn ? (on ? 0x22FFFFFF : 0x14FFFFFF)
        : (on ? 0x2EFFFFFF : 0x0FFFFFFF));
      c.drawRoundRect(keys[i], dp(16f), dp(16f), p);
      med.setTextAlign(Paint.Align.CENTER);
      med.setTextSize(dp(label.length() > 1 ? 20f : 26f));
      med.setColor(isEq ? 0xFF0B1220 : 0xFFF2F6FC);
      c.drawText(label, keys[i].centerX(), keys[i].centerY() + dp(9f), med);
    }
    med.setTextAlign(Paint.Align.LEFT);

    // footer hint
    med.setTextSize(dp(11f));
    med.setColor(0x4D8FA3BD);
    med.setTextAlign(Paint.Align.CENTER);
    c.drawText("Back closes  \u00B7  number keys work on the remote", w / 2f, top + ph + dp(26f), med);
    med.setTextAlign(Paint.Align.LEFT);
  }

  @Override public boolean onTouchEvent(MotionEvent e) {
    if (e.getAction() == MotionEvent.ACTION_DOWN) {
      hot = hit(e.getX(), e.getY());
      invalidate();
      return true;
    }
    if (e.getAction() == MotionEvent.ACTION_UP) {
      int i = hit(e.getX(), e.getY());
      hot = -1;
      if (winClose.contains(e.getX(), e.getY())) { onExit.run(); return true; }
      if (i >= 0) press(LABELS[i]);
      invalidate();
      return true;
    }
    return true;
  }

  private int hit(float x, float y) {
    for (int i = 0; i < 20; i++) if (keys[i].contains(x, y)) return i;
    return -1;
  }

  @Override public boolean onKeyDown(int k, KeyEvent e) {
    if (k == KeyEvent.KEYCODE_BACK || k == KeyEvent.KEYCODE_ESCAPE) { onExit.run(); return true; }
    if (k >= KeyEvent.KEYCODE_0 && k <= KeyEvent.KEYCODE_9) { press(String.valueOf((char) ('0' + k - KeyEvent.KEYCODE_0))); invalidate(); return true; }
    if (k >= KeyEvent.KEYCODE_NUMPAD_0 && k <= KeyEvent.KEYCODE_NUMPAD_9) { press(String.valueOf((char) ('0' + k - KeyEvent.KEYCODE_NUMPAD_0))); invalidate(); return true; }
    if (k == KeyEvent.KEYCODE_PERIOD || k == KeyEvent.KEYCODE_NUMPAD_DOT) { press("."); invalidate(); return true; }
    if (k == KeyEvent.KEYCODE_ENTER || k == KeyEvent.KEYCODE_DPAD_CENTER || k == KeyEvent.KEYCODE_NUMPAD_ENTER) { press("="); invalidate(); return true; }
    if (k == KeyEvent.KEYCODE_DEL) { press("DEL"); invalidate(); return true; }
    if (k == KeyEvent.KEYCODE_PLUS || k == KeyEvent.KEYCODE_NUMPAD_ADD) { press("+"); invalidate(); return true; }
    if (k == KeyEvent.KEYCODE_MINUS || k == KeyEvent.KEYCODE_NUMPAD_SUBTRACT) { press("\u2212"); invalidate(); return true; }
    if (k == KeyEvent.KEYCODE_STAR || k == KeyEvent.KEYCODE_NUMPAD_MULTIPLY) { press("\u00D7"); invalidate(); return true; }
    if (k == KeyEvent.KEYCODE_SLASH || k == KeyEvent.KEYCODE_NUMPAD_DIVIDE) { press("\u00F7"); invalidate(); return true; }
    return super.onKeyDown(k, e);
  }
}
