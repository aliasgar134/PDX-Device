package com.alios.launcher;

import android.graphics.Matrix;
import android.graphics.Path;
import android.graphics.RectF;

/**
 * Vector glyphs for the Golden Gate home. The Apple mark is parsed from the
 * exact SVG path used by the reference project (viewBox 0 0 24 24); gear,
 * trash and launchpad marks are simple procedurally built paths.
 */
final class Glyphs {

  private static Path APPLE;

  /** Apple mark, viewBox 0 0 24 24. Cached. */
  static Path apple() {
    if (APPLE == null) {
      APPLE = svg("M17.05 12.54c-.02-2.2 1.8-3.26 1.88-3.31-1.02-1.5-2.62-1.7-3.19-1.72"
        + "-1.36-.14-2.65.8-3.34.8-.69 0-1.75-.78-2.87-.76-1.48.02-2.84.86-3.6 2.18"
        + "-1.53 2.66-.39 6.6 1.11 8.76.73 1.06 1.6 2.24 2.75 2.2 1.1-.04 1.52-.71 2.85-.71"
        + "1.33 0 1.7.71 2.86.69 1.18-.02 1.93-1.07 2.65-2.14.84-1.22 1.18-2.41 1.2-2.47"
        + "-.03-.01-2.28-.88-2.3-3.52Z"
        + "M14.87 6.2c.6-.74.99-1.75.88-2.76-.85.04-1.9.58-2.52 1.29-.56.64-1.05 1.68-.92 2.67"
        + ".96.06 1.94-.48 2.56-1.2Z");
    }
    return APPLE;
  }

  /** Minimal SVG path reader: M/m, L/l, C/c, Z/z with implicit repeats. */
  static Path svg(String d) {
    Path p = new Path();
    Scan sc = new Scan(d);
    char cmd = 0;
    float cx = 0, cy = 0, sx = 0, sy = 0;
    while (sc.more()) {
      char ch = sc.peek();
      if (isCmd(ch)) {
        cmd = ch;
        sc.i++;
        if (ch == 'Z' || ch == 'z') { p.close(); cx = sx; cy = sy; }
        continue;
      }
      try {
        switch (cmd) {
          case 'M': cx = sc.read(); cy = sc.read(); p.moveTo(cx, cy); sx = cx; sy = cy; cmd = 'L'; break;
          case 'm': cx += sc.read(); cy += sc.read(); p.moveTo(cx, cy); sx = cx; sy = cy; cmd = 'l'; break;
          case 'L': cx = sc.read(); cy = sc.read(); p.lineTo(cx, cy); break;
          case 'l': cx += sc.read(); cy += sc.read(); p.lineTo(cx, cy); break;
          case 'C': {
            float x1 = sc.read(), y1 = sc.read(), x2 = sc.read(), y2 = sc.read(), x = sc.read(), y = sc.read();
            p.cubicTo(x1, y1, x2, y2, x, y); cx = x; cy = y; break;
          }
          case 'c': {
            float x1 = cx + sc.read(), y1 = cy + sc.read(), x2 = cx + sc.read(), y2 = cy + sc.read();
            float x = cx + sc.read(), y = cy + sc.read();
            p.cubicTo(x1, y1, x2, y2, x, y); cx = x; cy = y; break;
          }
          default: sc.i++; break;
        }
      } catch (Throwable bad) { break; }
    }
    return p;
  }

  /** Gear silhouette, radius r around (0,0). Winding fill knocks out the hub. */
  static Path gear(float r) {
    Path p = new Path();
    int teeth = 8;
    float inner = r * 0.66f, toothW = r * 0.34f;
    for (int i = 0; i < teeth; i++) {
      Path tooth = new Path();
      tooth.addRoundRect(new RectF(-toothW / 2f, -r * 1.08f, toothW / 2f, -inner * 0.72f),
        toothW * 0.4f, toothW * 0.4f, Path.Direction.CW);
      Matrix m = new Matrix();
      m.setRotate((float) Math.toDegrees(i * (2 * Math.PI / teeth)));
      tooth.transform(m);
      p.addPath(tooth);
    }
    p.addCircle(0, 0, inner, Path.Direction.CW);
    p.addCircle(0, 0, r * 0.30f, Path.Direction.CCW);
    return p;
  }

  /** Trash can, width w around (0,0) (body below origin, lid above). */
  static Path trash(float w) {
    Path p = new Path();
    float h = w * 1.05f;
    p.addRoundRect(new RectF(-w * 0.42f, -h * 0.32f, w * 0.42f, h * 0.52f), w * 0.10f, w * 0.10f, Path.Direction.CW);
    p.addRoundRect(new RectF(-w * 0.58f, -h * 0.44f, w * 0.58f, -h * 0.32f), w * 0.05f, w * 0.05f, Path.Direction.CW);
    p.addRoundRect(new RectF(-w * 0.16f, -h * 0.54f, w * 0.16f, -h * 0.44f), w * 0.04f, w * 0.04f, Path.Direction.CW);
    return p;
  }

  /** Launchpad mark: 3x3 rounded squares inside a square of size s around (0,0). */
  static Path launchpad(float s) {
    Path p = new Path();
    float gap = s * 0.11f;
    float cell = (s - 2 * gap) / 3f;
    float x0 = -s / 2f, y0 = -s / 2f;
    for (int i = 0; i < 3; i++) {
      for (int j = 0; j < 3; j++) {
        float x = x0 + j * (cell + gap), y = y0 + i * (cell + gap);
        p.addRoundRect(new RectF(x, y, x + cell, y + cell), cell * 0.30f, cell * 0.30f, Path.Direction.CW);
      }
    }
    return p;
  }

  /** Focus timer: stopwatch ring with a top button and hands. Unit 24-box. */
  static Path timer() {
    Path p = new Path();
    p.addCircle(0f, 1.8f, 8.2f, Path.Direction.CW);
    p.addCircle(0f, 1.8f, 6.3f, Path.Direction.CCW);
    p.addRoundRect(new RectF(-2.1f, -10.2f, 2.1f, -7.4f), 1f, 1f, Path.Direction.CW);
    p.addRoundRect(new RectF(-0.65f, -4.6f, 0.65f, 1.5f), 0.6f, 0.6f, Path.Direction.CW);
    p.addRoundRect(new RectF(0.2f, 1.15f, 4.8f, 2.45f), 0.6f, 0.6f, Path.Direction.CW);
    return p;
  }

  /** Phone cast: a screen with broadcast waves in the corner. Unit 24-box. */
  static Path cast() {
    Path p = new Path();
    p.addRoundRect(new RectF(-11f, -9f, 11f, 3.4f), 2.2f, 2.2f, Path.Direction.CW);
    p.addRoundRect(new RectF(-8.7f, -6.7f, 8.7f, 1.1f), 1.3f, 1.3f, Path.Direction.CCW);
    p.addCircle(-8.4f, 5.2f, 1.7f, Path.Direction.CW);
    float[] rr = {4.4f, 7.4f};
    for (float r : rr) {
      p.moveTo(-8.4f, 5.2f);
      p.arcTo(new RectF(-8.4f - r, 5.2f - r, -8.4f + r, 5.2f + r), 270f, 90f);
      p.close();
    }
    return p;
  }

  private static boolean isCmd(char c) {
    return (c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z');
  }

  private static final class Scan {
    final String s;
    int i;
    Scan(String s) { this.s = s; }
    void skip() {
      while (i < s.length()) {
        char c = s.charAt(i);
        if (c == ' ' || c == ',' || c == '\n' || c == '\r' || c == '\t') i++; else break;
      }
    }
    boolean more() { skip(); return i < s.length(); }
    char peek() { skip(); return i < s.length() ? s.charAt(i) : 0; }
    float read() {
      skip();
      int begin = i;
      if (i < s.length() && (s.charAt(i) == '-' || s.charAt(i) == '+')) i++;
      while (i < s.length() && isDigit(s.charAt(i))) i++;
      if (i < s.length() && s.charAt(i) == '.') {
        i++;
        while (i < s.length() && isDigit(s.charAt(i))) i++;
      }
      if (i == begin) throw new NumberFormatException();
      return Float.parseFloat(s.substring(begin, i));
    }
    private static boolean isDigit(char c) { return c >= '0' && c <= '9'; }
  }
}
