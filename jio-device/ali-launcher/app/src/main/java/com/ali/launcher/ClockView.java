package com.ali.launcher;

import android.content.Context;
import android.graphics.*;
import android.view.View;
import java.util.Calendar;

/** Large home clock: thin digits inside a seconds ring, or an analog face. */
final class ClockView extends View {
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF box = new RectF();
    private final Typeface thin;
    private final boolean analog, day24;
    private final int accent;

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            invalidate();
            postDelayed(this, 1000 - System.currentTimeMillis() % 1000);
        }
    };

    ClockView(Context c, boolean analog, boolean day24, int accent) {
        super(c);
        this.analog = analog;
        this.day24 = day24;
        this.accent = accent;
        thin = new Typeface.Builder(c.getAssets(), "fonts/Inter.ttf").setFontVariationSettings("'wght' 250").build();
        p.setStrokeCap(Paint.Cap.ROUND);
    }

    @Override protected void onWindowVisibilityChanged(int visibility) {
        super.onWindowVisibilityChanged(visibility);
        removeCallbacks(tick);
        if (visibility == VISIBLE) post(tick);
    }

    @Override protected void onDetachedFromWindow() {
        removeCallbacks(tick);
        super.onDetachedFromWindow();
    }

    @Override protected void onDraw(Canvas c) {
        Calendar now = Calendar.getInstance();
        float cx = getWidth() / 2f, cy = getHeight() / 2f, r = Math.min(cx, cy) * .92f;
        float sec = now.get(Calendar.SECOND), min = now.get(Calendar.MINUTE);
        int hour = now.get(Calendar.HOUR_OF_DAY);
        p.setStyle(Paint.Style.FILL);
        p.setColor(0x73101828);
        c.drawCircle(cx, cy, r, p);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(r * .035f);
        p.setColor(0x26FFFFFF);
        c.drawCircle(cx, cy, r, p);
        p.setColor(accent);
        box.set(cx - r, cy - r, cx + r, cy + r);
        c.drawArc(box, -90, sec * 6, false, p);
        if (analog) {
            hand(c, cx, cy, r * .48f, (hour % 12) * 30 + min * .5f, r * .065f, Color.WHITE);
            hand(c, cx, cy, r * .70f, min * 6, r * .045f, Color.WHITE);
            hand(c, cx, cy, r * .78f, sec * 6, r * .018f, accent);
            return;
        }
        int shown = day24 ? hour : (hour % 12 == 0 ? 12 : hour % 12);
        p.setStyle(Paint.Style.FILL);
        p.setTypeface(thin);
        p.setTextAlign(Paint.Align.CENTER);
        p.setColor(Color.WHITE);
        p.setTextSize(r * .55f);
        c.drawText(String.format(java.util.Locale.getDefault(), "%d:%02d", shown, (int) min), cx, cy + r * .18f, p);
        if (!day24) {
            p.setColor(accent);
            p.setTextSize(r * .18f);
            c.drawText(hour < 12 ? "AM" : "PM", cx, cy + r * .48f, p);
        }
    }

    private void hand(Canvas c, float cx, float cy, float length, float degrees, float width, int color) {
        double a = Math.toRadians(degrees - 90);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(width);
        p.setColor(color);
        c.drawLine(cx, cy, cx + (float) Math.cos(a) * length, cy + (float) Math.sin(a) * length, p);
    }
}
