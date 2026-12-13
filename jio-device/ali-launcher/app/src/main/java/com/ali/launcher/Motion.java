package com.ali.launcher;

import android.animation.ValueAnimator;
import android.graphics.*;
import android.graphics.drawable.Drawable;
import android.os.SystemClock;
import android.text.*;
import android.view.*;
import android.view.animation.*;
import android.widget.*;

/** Shared motion kit. Everything goes still when the system turns animations off. */
final class Motion {
    static boolean on() { return ValueAnimator.areAnimatorsEnabled(); }

    private static final java.util.Map<Integer, Typeface> FONTS = new java.util.HashMap<>();

    private static int family; // 0 Inter, 1 system, 2 serif, 3 mono

    static void setFamily(int value) {
        if (value != family) FONTS.clear();
        family = value;
    }

    private static Typeface inter(android.content.Context c, int weight) {
        Typeface f = FONTS.get(weight);
        if (f == null && family > 0) {
            Typeface face = family == 2 ? Typeface.SERIF : family == 3 ? Typeface.MONOSPACE : Typeface.SANS_SERIF;
            f = Typeface.create(face, weight > 500 ? Typeface.BOLD : Typeface.NORMAL);
            FONTS.put(weight, f);
        }
        if (f == null) {
            f = new Typeface.Builder(c.getAssets(), "fonts/Inter.ttf")
                    .setFontVariationSettings("'wght' " + weight).build();
            if (f != null) FONTS.put(weight, f);
        }
        return f;
    }

    /** Applies Inter to every label under root, including rows added later. */
    static void fonts(View root) {
        root.getViewTreeObserver().addOnGlobalLayoutListener(() -> apply(root));
    }

    private static void apply(View v) {
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) apply(g.getChildAt(i));
        } else if (v instanceof TextView) {
            TextView t = (TextView) v;
            Typeface now = t.getTypeface();
            if (now != null && FONTS.containsValue(now)) return;
            float sp = t.getTextSize() / t.getResources().getDisplayMetrics().scaledDensity;
            boolean strong = (now != null && now.isBold()) || sp >= 17;
            Typeface f = inter(t.getContext(), strong ? 650 : 450);
            if (f != null) t.setTypeface(f);
        }
    }

    /** Breathes while a label still says it is loading. */
    static void pulse(TextView t) {
        if (!on()) return;
        t.post(new Runnable() {
            boolean dim;
            @Override public void run() {
                if (!t.isAttachedToWindow() || !t.getText().toString().endsWith("…")) {
                    t.animate().alpha(1).setDuration(150).start();
                    return;
                }
                dim = !dim;
                t.animate().alpha(dim ? .35f : 1).setDuration(500).start();
                t.postDelayed(this, 500);
            }
        });
    }

    /** One diagonal band of light sweeping across a focused tile. */
    static void sheen(View v) {
        v.post(() -> {
            int w = v.getWidth(), h = v.getHeight();
            if (w == 0 || !on() || !v.isFocused()) return;
            Paint paint = new Paint();
            paint.setShader(new LinearGradient(0, 0, w * .4f, h * .25f,
                    new int[]{0x00FFFFFF, 0x38FFFFFF, 0x00FFFFFF}, null, Shader.TileMode.CLAMP));
            final float[] x = {-w};
            Drawable band = new Drawable() {
                @Override public void draw(Canvas c) {
                    c.save();
                    c.clipRect(getBounds());
                    c.translate(x[0], 0);
                    c.drawRect(0, 0, w * .4f, h, paint);
                    c.restore();
                }
                @Override public void setAlpha(int a) { }
                @Override public void setColorFilter(ColorFilter f) { }
                @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
            };
            band.setBounds(0, 0, w, h);
            v.getOverlay().add(band);
            ValueAnimator a = ValueAnimator.ofFloat(-w * .4f, w);
            a.setDuration(650);
            a.addUpdateListener(u -> { x[0] = (float) u.getAnimatedValue(); v.invalidate(); });
            a.addListener(new android.animation.AnimatorListenerAdapter() {
                @Override public void onAnimationEnd(android.animation.Animator an) { v.getOverlay().remove(band); }
            });
            a.start();
        });
    }

    /** Springy press with a haptic tick. Returns false so clicks still fire. */
    static void press(View v) {
        v.setOnTouchListener((x, e) -> {
            int a = e.getActionMasked();
            if (a == MotionEvent.ACTION_DOWN) {
                x.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
                if (on()) x.animate().scaleX(.94f).scaleY(.94f).setDuration(90).start();
            } else if (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL) {
                x.animate().scaleX(1).scaleY(1).setDuration(320)
                        .setInterpolator(new OvershootInterpolator(3f)).start();
            }
            return false;
        });
    }

    /** Children rise and fade in one after another. ScrollViews are looked through. */
    static void stagger(View v) {
        if (v instanceof ScrollView && ((ScrollView) v).getChildCount() > 0) v = ((ScrollView) v).getChildAt(0);
        if (!on() || !(v instanceof ViewGroup)) return;
        ViewGroup g = (ViewGroup) v;
        float d = g.getResources().getDisplayMetrics().density;
        for (int i = 0; i < g.getChildCount(); i++) {
            View c = g.getChildAt(i);
            c.animate().cancel();
            c.setAlpha(0); c.setTranslationY(22 * d);
            c.animate().alpha(1).translationY(0).setStartDelay(Math.min(i, 10) * 45L)
                    .setDuration(420).setInterpolator(new DecelerateInterpolator(2f))
                    .withEndAction(() -> c.animate().setStartDelay(0)).start();
        }
    }

    /** Types text out with a caret. A newer call on the same view takes over. */
    static void type(TextView t, CharSequence value) {
        String s = String.valueOf(value);
        Object token = new Object();
        t.setTag(android.R.id.text1, token);
        if (!on()) { t.setText(s); return; }
        String old = t.getText().toString().replace("▍", "");
        int same = 0;
        while (same < old.length() && same < s.length() && old.charAt(same) == s.charAt(same)) same++;
        if (same > 0 && Character.isHighSurrogate(s.charAt(same - 1))) same--;
        final int start = same;
        final String before = t.getText().toString();
        long step = Math.max(12, Math.min(45, 900 / Math.max(1, s.length() - start)));
        t.post(new Runnable() {
            int n = start;
            String wrote = before;
            @Override public void run() {
                if (t.getTag(android.R.id.text1) != token || !t.getText().toString().equals(wrote)) return;
                if (n < s.length()) n += Character.charCount(s.codePointAt(n));
                wrote = n < s.length() ? s.substring(0, n) + "▍" : s;
                t.setText(wrote);
                if (n < s.length()) t.postDelayed(this, step);
            }
        });
    }

    /** Placeholder that types, waits, erases and moves to the next idea. */
    static void typeHints(EditText e, String... hints) {
        if (!on()) { e.setHint(hints[0]); return; }
        e.post(new Runnable() {
            int word = 0, n = 0, dir = 1;
            @Override public void run() {
                if (!e.isAttachedToWindow()) return;
                long wait = 500;
                if (e.isShown() && e.length() == 0) {
                    n += dir;
                    e.setHint(hints[word].substring(0, n));
                    wait = dir > 0 ? 55 : 25;
                    if (n == hints[word].length()) { dir = -1; wait = 1800; }
                    else if (n == 0) { dir = 1; word = (word + 1) % hints.length; }
                }
                e.postDelayed(this, wait);
            }
        });
    }

    /** Small fade-up whenever a label's text really changes. */
    static void popOnChange(TextView t) {
        t.addTextChangedListener(new TextWatcher() {
            String last = "";
            public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
            public void onTextChanged(CharSequence s, int a, int b, int c) { }
            public void afterTextChanged(Editable s) {
                if (!on() || last.equals(s.toString())) return;
                last = s.toString();
                t.setAlpha(.2f); t.setTranslationY(8);
                t.animate().alpha(1).translationY(0).setDuration(280).start();
            }
        });
    }

    /** Slow drifting colour light behind the content, about 20 fps, only while visible. */
    static final class Aurora extends Drawable implements Runnable {
        private final Paint p = new Paint();
        private final int base;
        private final Matrix move = new Matrix();
        private final Shader[] glow = new Shader[3];
        private float width;
        Aurora(int base) { this.base = base; }
        @Override public void draw(Canvas c) {
            c.drawColor(base);
            float w = getBounds().width(), h = getBounds().height();
            if (w == 0) return;
            double t = on() ? SystemClock.uptimeMillis() / 6000.0 : 0;
            if (w != width) {
                width = w;
                int[] colors = {0x552F6BEA, 0x3D7B4DFF, 0x3322C7C0};
                for (int i = 0; i < 3; i++)
                    glow[i] = new RadialGradient(0, 0, w * .75f, colors[i], colors[i] & 0xFFFFFF, Shader.TileMode.CLAMP);
            }
            for (int i = 0; i < 3; i++) {
                move.setTranslate(w * (.5f + .45f * (float) Math.sin(t * (1 + i * .3) + i * 2)),
                        h * (.15f + .3f * i + .08f * (float) Math.cos(t + i)));
                glow[i].setLocalMatrix(move);
                p.setShader(glow[i]);
                c.drawRect(0, 0, w, h, p);
            }
            unscheduleSelf(this);
            if (on() && isVisible()) scheduleSelf(this, SystemClock.uptimeMillis() + 50);
        }
        @Override public void run() { invalidateSelf(); }
        @Override public boolean setVisible(boolean visible, boolean restart) {
            boolean changed = super.setVisible(visible, restart);
            if (visible) invalidateSelf(); else unscheduleSelf(this);
            return changed;
        }
        @Override public void setAlpha(int a) { }
        @Override public void setColorFilter(ColorFilter f) { }
        @Override public int getOpacity() { return PixelFormat.OPAQUE; }
    }
}
