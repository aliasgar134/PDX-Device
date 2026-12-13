package com.ali.remote;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.*;
import android.view.View;
import android.view.animation.DecelerateInterpolator;

/** Gradient usage ring that sweeps and counts up to its value. */
final class RingView extends View {
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF box = new RectF();
    private final String label;
    private float shown;
    private ValueAnimator anim;

    RingView(Context c, String label) {
        super(c);
        this.label = label;
    }

    void set(float fraction) {
        if (anim != null) anim.cancel();
        anim = ValueAnimator.ofFloat(shown, Math.max(0, Math.min(1, fraction)));
        anim.setDuration(900);
        anim.setInterpolator(new DecelerateInterpolator(2f));
        anim.addUpdateListener(a -> {
            shown = (float) a.getAnimatedValue();
            invalidate();
        });
        anim.start();
    }

    @Override protected void onDraw(Canvas c) {
        float d = getResources().getDisplayMetrics().density;
        float cx = getWidth() / 2f, cy = getHeight() / 2f;
        float r = Math.min(cx, cy) - 8 * d;
        box.set(cx - r, cy - r, cx + r, cy + r);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(10 * d);
        p.setStrokeCap(Paint.Cap.ROUND);
        p.setShader(null);
        p.setColor(0x22FFFFFF);
        c.drawOval(box, p);
        p.setShader(new LinearGradient(box.left, box.top, box.right, box.bottom,
                0xFF86C5FF, 0xFF8B6CFF, Shader.TileMode.CLAMP));
        c.drawArc(box, -90, 360 * shown, false, p);
        p.setShader(null);
        p.setStyle(Paint.Style.FILL);
        p.setTextAlign(Paint.Align.CENTER);
        p.setColor(0xFFF2F5FA);
        p.setTextSize(22 * d);
        c.drawText(Math.round(shown * 100) + "%", cx, cy + 3 * d, p);
        p.setColor(0xFF93A3BB);
        p.setTextSize(12 * d);
        c.drawText(label, cx, cy + 21 * d, p);
    }
}
