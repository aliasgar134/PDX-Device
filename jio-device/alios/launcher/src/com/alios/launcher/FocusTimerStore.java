package com.alios.launcher;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.SystemClock;

/** Persistence and exactly-once completion boundary for the Focus timer. */
final class FocusTimerStore {
  private static final Object LOCK = new Object();
  private static final String PREFS = "alios_prefs";
  private static final int ALARM_REQUEST = 84025;
  private final Context context;
  private final SharedPreferences prefs;

  FocusTimerStore(Context value) {
    context = value.getApplicationContext();
    prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
  }

  FocusSession load() {
    synchronized (LOCK) {
      FocusSession session = read();
      long nowElapsed = SystemClock.elapsedRealtime();
      long nowWall = System.currentTimeMillis();
      if (FocusSession.RUNNING.equals(session.state)
          && FocusSession.rebootDetected(nowElapsed, nowWall, session.checkpointElapsed, session.checkpointWall)) {
        session.interrupt(nowElapsed, nowWall);
        write(session);
        cancelAlarmLocked();
      }
      return session;
    }
  }

  FocusSession selectTarget(long minutes) {
    synchronized (LOCK) {
      FocusSession session = read();
      session.selectTarget(minutes, SystemClock.elapsedRealtime(), System.currentTimeMillis());
      write(session);
      cancelAlarmLocked();
      return session;
    }
  }

  FocusSession start() {
    synchronized (LOCK) {
      FocusSession session = read();
      if (FocusSession.RUNNING.equals(session.state)) return session;
      session.start(SystemClock.elapsedRealtime(), System.currentTimeMillis());
      write(session);
      cancelAlarmLocked();
      return session;
    }
  }

  FocusSession pause() {
    synchronized (LOCK) {
      FocusSession session = read();
      session.pause(SystemClock.elapsedRealtime(), System.currentTimeMillis());
      write(session);
      cancelAlarmLocked();
      return session;
    }
  }

  FocusSession resume() {
    synchronized (LOCK) {
      FocusSession session = read();
      session.resume(SystemClock.elapsedRealtime(), System.currentTimeMillis());
      write(session);
      cancelAlarmLocked();
      return session;
    }
  }

  FocusSession reset() {
    synchronized (LOCK) {
      FocusSession session = read();
      session.reset(SystemClock.elapsedRealtime(), System.currentTimeMillis());
      write(session);
      cancelAlarmLocked();
      return session;
    }
  }

  /** Checkpoints let restore distinguish process death from a device reboot. */
  FocusSession checkpoint() {
    synchronized (LOCK) {
      FocusSession session = read();
      if (FocusSession.RUNNING.equals(session.state)) {
        session.checkpoint(SystemClock.elapsedRealtime(), System.currentTimeMillis());
        write(session);
      }
      return session;
    }
  }

  /** Exactly one caller can transition RUNNING to DONE and account the session. */
  boolean completeIfDue() {
    synchronized (LOCK) {
      FocusSession session = read();
      long nowElapsed = SystemClock.elapsedRealtime();
      long nowWall = System.currentTimeMillis();
      if (FocusSession.RUNNING.equals(session.state)
          && FocusSession.rebootDetected(nowElapsed, nowWall, session.checkpointElapsed, session.checkpointWall)) {
        session.interrupt(nowElapsed, nowWall);
        write(session);
        cancelAlarmLocked();
        return false;
      }
      if (!session.completeIfDue(nowElapsed, nowWall)) return false;

      String previousDay = prefs.getString("focus_ist_day", "");
      int previousStreak = prefs.getInt("focus_ist_streak", 0);
      int previousToday = prefs.getInt("focus_ist_today", 0);
      FocusSession.Streak stats = FocusSession.recordSession(previousDay, previousStreak, previousToday, nowWall);
      SharedPreferences.Editor edit = editor(session);
      edit.putString("focus_ist_day", stats.day)
          .putInt("focus_ist_streak", stats.consecutiveDays)
          .putInt("focus_ist_today", stats.sessionsToday)
          .putInt("focus_total_sessions", prefs.getInt("focus_total_sessions", 0) + 1)
          .putInt("focus_total", prefs.getInt("focus_total", 0) + (int) (session.targetMs / FocusSession.MINUTE_MS));
      boolean saved = edit.commit();
      cancelAlarmLocked();
      return saved;
    }
  }

  void scheduleIfBackgrounded() {
    synchronized (LOCK) {
      FocusSession session = read();
      if (!FocusSession.RUNNING.equals(session.state)) {
        cancelAlarmLocked();
        return;
      }
      long nowElapsed = SystemClock.elapsedRealtime();
      long nowWall = System.currentTimeMillis();
      if (FocusSession.rebootDetected(nowElapsed, nowWall, session.checkpointElapsed, session.checkpointWall)) {
        session.interrupt(nowElapsed, nowWall);
        write(session);
        cancelAlarmLocked();
        return;
      }
      session.checkpoint(nowElapsed, nowWall);
      write(session);
      AlarmManager alarms = (AlarmManager) context.getSystemService(Context.ALARM_SERVICE);
      if (alarms == null) return;
      long trigger = nowElapsed + session.remainingAt(nowElapsed);
      alarms.setExactAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, trigger, alarmIntent());
    }
  }

  void cancelAlarm() {
    synchronized (LOCK) { cancelAlarmLocked(); }
  }

  private FocusSession read() {
    return new FocusSession(
        prefs.getLong("focus_startedAtElapsed", 0),
        prefs.getLong("focus_accumulatedMs", 0),
        prefs.getLong("focus_targetMs", 25L * FocusSession.MINUTE_MS),
        prefs.getString("focus_state", FocusSession.IDLE),
        prefs.getLong("focus_checkpointElapsed", 0),
        prefs.getLong("focus_checkpointWall", 0));
  }

  private void write(FocusSession session) {
    editor(session).commit();
  }

  private SharedPreferences.Editor editor(FocusSession session) {
    return prefs.edit()
        .putLong("focus_startedAtElapsed", session.startedAtElapsed)
        .putLong("focus_accumulatedMs", session.accumulatedMs)
        .putLong("focus_targetMs", session.targetMs)
        .putString("focus_state", session.state)
        .putLong("focus_checkpointElapsed", session.checkpointElapsed)
        .putLong("focus_checkpointWall", session.checkpointWall);
  }

  private PendingIntent alarmIntent() {
    Intent intent = new Intent(context, FocusAlarmReceiver.class);
    intent.setAction("com.alios.launcher.FOCUS_COMPLETE");
    return PendingIntent.getBroadcast(context, ALARM_REQUEST, intent,
        PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
  }

  private void cancelAlarmLocked() {
    AlarmManager alarms = (AlarmManager) context.getSystemService(Context.ALARM_SERVICE);
    PendingIntent pending = alarmIntent();
    if (alarms != null) alarms.cancel(pending);
    pending.cancel();
  }
}
