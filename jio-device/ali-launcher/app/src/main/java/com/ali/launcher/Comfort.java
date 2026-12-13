package com.ali.launcher;

import android.app.Activity;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.os.Handler;
import android.os.Looper;
import android.speech.tts.TextToSpeech;
import android.view.*;
import android.widget.*;

/** Comfort and accessibility: spoken focus, night light and an idle clock screen. */
final class Comfort {
    private static final int[] IDLE_MINUTES = {0, 2, 5, 10};

    private final Activity activity;
    private final SharedPreferences prefs;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final View night;
    private FrameLayout saver;
    private TextToSpeech tts;
    private boolean ttsReady;
    private int swallowKey;

    Comfort(Activity activity, View root, SharedPreferences prefs) {
        this.activity = activity;
        this.prefs = prefs;
        night = new View(activity);
        night.setBackgroundColor(Color.argb(55, 255, 120, 0));
        night.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        ((ViewGroup) activity.getWindow().getDecorView()).addView(night);
        root.getViewTreeObserver().addOnGlobalFocusChangeListener((before, now) -> speak(now));
        apply();
    }

    void apply() {
        night.setVisibility(prefs.getBoolean("night", false) ? View.VISIBLE : View.GONE);
        if (prefs.getBoolean("speak", false) && tts == null)
            tts = new TextToSpeech(activity, status -> ttsReady = status == TextToSpeech.SUCCESS);
    }

    int idleMinutes() { return IDLE_MINUTES[prefs.getInt("idle", 0) % IDLE_MINUTES.length]; }

    void nextIdle() {
        prefs.edit().putInt("idle", (prefs.getInt("idle", 0) + 1) % IDLE_MINUTES.length).apply();
        restartTimer();
    }

    private void speak(View v) {
        if (v == null || !ttsReady || !prefs.getBoolean("speak", false)) return;
        StringBuilder words = new StringBuilder();
        if (v.getContentDescription() != null) words.append(v.getContentDescription());
        else collect(v, words);
        if (words.length() > 0) tts.speak(words.toString(), TextToSpeech.QUEUE_FLUSH, null, "focus");
    }

    private void collect(View v, StringBuilder out) {
        if (v instanceof TextView) out.append(((TextView) v).getText()).append(". ");
        else if (v instanceof ViewGroup)
            for (int i = 0; i < ((ViewGroup) v).getChildCount(); i++) collect(((ViewGroup) v).getChildAt(i), out);
    }

    void restartTimer() {
        handler.removeCallbacksAndMessages(null);
        if (idleMinutes() > 0) handler.postDelayed(this::showSaver, idleMinutes() * 60000L);
    }

    void stop() {
        handler.removeCallbacksAndMessages(null);
        hideSaver();
    }

    void destroy() {
        stop();
        if (tts != null) tts.shutdown();
    }

    /** Any input restarts the idle timer. Returns true when it only woke the screen. */
    boolean consume(KeyEvent e) {
        if (e.getAction() == KeyEvent.ACTION_UP && e.getKeyCode() == swallowKey) {
            swallowKey = 0;
            return true;
        }
        boolean woke = wake();
        if (woke) swallowKey = e.getKeyCode();
        return woke;
    }

    boolean wake() {
        boolean was = saver != null;
        hideSaver();
        restartTimer();
        return was;
    }

    private void showSaver() {
        if (saver != null) return;
        saver = new FrameLayout(activity);
        saver.setBackgroundColor(0xF2000000);
        TextClock clock = new TextClock(activity);
        clock.setTextSize(72);
        clock.setTextColor(0xFFB8C4D6);
        saver.addView(clock, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));
        ((ViewGroup) activity.getWindow().getDecorView()).addView(saver);
        saver.setAlpha(0);
        saver.animate().alpha(1).setDuration(900).start();
        drift(clock, 1);
    }

    /** Moves the clock now and then so it never sits on the same pixels. */
    private void drift(View clock, int step) {
        handler.postDelayed(() -> {
            if (saver == null) return;
            clock.animate().translationX((step % 3 - 1) * saver.getWidth() * .22f)
                    .translationY((step % 2 * 2 - 1) * saver.getHeight() * .18f).setDuration(1500).start();
            drift(clock, step + 1);
        }, 30000);
    }

    private void hideSaver() {
        if (saver == null) return;
        ((ViewGroup) saver.getParent()).removeView(saver);
        saver = null;
    }
}
