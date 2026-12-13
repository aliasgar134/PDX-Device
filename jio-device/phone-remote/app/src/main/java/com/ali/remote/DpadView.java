package com.ali.remote;

import android.content.Context;
import android.graphics.*;
import android.os.Bundle;
import android.view.*;
import android.view.accessibility.AccessibilityNodeInfo;

/** Round control wheel: tap an edge to move, the centre for OK, hold an edge to repeat. */
final class DpadView extends View {
    interface Sender { void send(int keycode, Runnable done); }

    // up, right, down, left, OK
    private static final int[] CODES = {19, 22, 20, 21, 66};
    private static final String[] NAMES = {"Up", "Right", "Down", "Left", "OK"};
    private static final int[] IDS = {android.R.id.button1, android.R.id.button2, android.R.id.button3,
            android.R.id.copy, android.R.id.paste};

    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF oval = new RectF();
    private final Sender sender;
    private final float d;
    private int zone = -1;
    private boolean repeated, busy;
    private float glow;

    private final Runnable repeat = new Runnable() {
        @Override public void run() {
            if (zone < 0 || zone == 4) return;
            repeated = true;
            getParent().requestDisallowInterceptTouchEvent(true);
            if (!busy) {
                busy = true;
                sender.send(CODES[zone], () -> busy = false);
            }
            postDelayed(this, 160);
        }
    };

    DpadView(Context c, Sender sender) {
        super(c);
        this.sender = sender;
        d = c.getResources().getDisplayMetrics().density;
        setContentDescription("Direction wheel");
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_YES);
    }

    @Override protected void onMeasure(int w, int h) {
        int size = Math.min(MeasureSpec.getSize(w), Math.round(290 * d));
        setMeasuredDimension(MeasureSpec.getSize(w), size);
    }

    private float radius() { return Math.min(getWidth(), getHeight()) / 2f - 6 * d; }

    @Override public boolean onTouchEvent(MotionEvent e) {
        float dx = e.getX() - getWidth() / 2f, dy = e.getY() - getHeight() / 2f;
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                double dist = Math.hypot(dx, dy);
                if (dist > radius()) return false;
                zone = dist < radius() * .42f ? 4
                        : Math.abs(dx) > Math.abs(dy) ? (dx > 0 ? 1 : 3) : (dy > 0 ? 2 : 0);
                repeated = false;
                glow = 1;
                performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
                postDelayed(repeat, 420);
                invalidate();
                return true;
            case MotionEvent.ACTION_UP:
                if (zone >= 0 && !repeated) sender.send(CODES[zone], () -> { });
                release();
                return true;
            case MotionEvent.ACTION_CANCEL:
                release();
                return true;
            default:
                return true;
        }
    }

    private void release() {
        removeCallbacks(repeat);
        final int was = zone;
        zone = -1;
        // short fade of the pressed area
        postOnAnimation(new Runnable() {
            @Override public void run() {
                if (zone >= 0) return;
                glow -= .1f;
                lastZone = was;
                invalidate();
                if (glow > 0) postOnAnimation(this);
            }
        });
    }

    private int lastZone = -1;

    @Override protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        zone = -1;
        removeCallbacks(repeat);
    }

    @Override protected void onDraw(Canvas c) {
        float cx = getWidth() / 2f, cy = getHeight() / 2f, r = radius(), in = r * .42f;
        p.setStyle(Paint.Style.FILL);
        p.setShader(new LinearGradient(0, cy - r, 0, cy + r, 0xFF26344D, 0xFF121A29, Shader.TileMode.CLAMP));
        c.drawCircle(cx, cy, r, p);
        p.setShader(null);
        int lit = zone >= 0 ? zone : glow > 0 ? lastZone : -1;
        int tint = Color.argb(Math.round(90 * Math.max(0, glow)), 134, 197, 255);
        if (lit >= 0 && lit < 4) {
            oval.set(cx - r, cy - r, cx + r, cy + r);
            p.setColor(tint);
            c.drawArc(oval, -135 + lit * 90, 90, true, p);
        }
        p.setShader(new LinearGradient(0, cy - in, 0, cy + in, 0xFF0C1220, 0xFF1B2638, Shader.TileMode.CLAMP));
        c.drawCircle(cx, cy, in, p);
        p.setShader(null);
        if (lit == 4) {
            p.setColor(tint);
            c.drawCircle(cx, cy, in, p);
        }
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(d);
        p.setColor(0x33FFFFFF);
        c.drawCircle(cx, cy, r, p);
        c.drawCircle(cx, cy, in, p);
        p.setStyle(Paint.Style.FILL);
        p.setColor(0xFFF2F5FA);
        float mid = (r + in) / 2f;
        c.drawCircle(cx, cy - mid, 4 * d, p);
        c.drawCircle(cx + mid, cy, 4 * d, p);
        c.drawCircle(cx, cy + mid, 4 * d, p);
        c.drawCircle(cx - mid, cy, 4 * d, p);
        p.setTextAlign(Paint.Align.CENTER);
        p.setTextSize(20 * d);
        p.setFakeBoldText(true);
        c.drawText("OK", cx, cy + 7 * d, p);
    }

    @Override public void onInitializeAccessibilityNodeInfo(AccessibilityNodeInfo info) {
        super.onInitializeAccessibilityNodeInfo(info);
        for (int i = 0; i < CODES.length; i++)
            info.addAction(new AccessibilityNodeInfo.AccessibilityAction(IDS[i], NAMES[i]));
    }

    @Override public boolean performAccessibilityAction(int action, Bundle args) {
        for (int i = 0; i < CODES.length; i++)
            if (action == IDS[i]) {
                sender.send(CODES[i], () -> { });
                return true;
            }
        return super.performAccessibilityAction(action, args);
    }
}
