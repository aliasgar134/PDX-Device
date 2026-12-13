package com.alios.launcher;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.media.AudioManager;
import android.media.ToneGenerator;
import android.os.Handler;
import android.os.Looper;

/** Delivers a background Focus completion only after the persisted deadline. */
public final class FocusAlarmReceiver extends BroadcastReceiver {
  @Override public void onReceive(Context context, Intent intent) {
    if (intent == null || !"com.alios.launcher.FOCUS_COMPLETE".equals(intent.getAction())) return;
    final FocusTimerStore store = new FocusTimerStore(context);
    if (store.completeIfDue()) {
      ring();
    } else {
      FocusSession state = store.load();
      if (FocusSession.RUNNING.equals(state.state)) store.scheduleIfBackgrounded();
    }
  }

  static void ring() {
    final ToneGenerator tone;
    try { tone = new ToneGenerator(AudioManager.STREAM_ALARM, 85); }
    catch (Throwable ignored) { return; }
    tone.startTone(ToneGenerator.TONE_PROP_ACK, 700);
    new Handler(Looper.getMainLooper()).postDelayed(new Runnable() {
      public void run() { try { tone.release(); } catch (Throwable ignored) { } }
    }, 900L);
  }
}
