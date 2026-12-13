package com.alios.launcher;

import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Date;
import java.util.Locale;
import java.util.TimeZone;

/** Pure-Java Focus timer state and IST session-streak calculations. */
final class FocusSession {
  static final String IDLE = "idle";
  static final String RUNNING = "running";
  static final String PAUSED = "paused";
  static final String DONE = "done";
  static final String INTERRUPTED = "interrupted";
  static final long MINUTE_MS = 60000L;
  static final long CLOCK_DRIFT_TOLERANCE_MS = 5000L;

  long startedAtElapsed;
  long accumulatedMs;
  long targetMs = 25L * MINUTE_MS;
  String state = IDLE;
  long checkpointElapsed;
  long checkpointWall;

  FocusSession() { }

  FocusSession(long started, long accumulated, long target, String value,
               long checkpointMono, long checkpointClock) {
    startedAtElapsed = Math.max(0, started);
    accumulatedMs = Math.max(0, accumulated);
    targetMs = Math.max(MINUTE_MS, target);
    state = validState(value) ? value : IDLE;
    checkpointElapsed = Math.max(0, checkpointMono);
    checkpointWall = Math.max(0, checkpointClock);
  }

  static boolean validState(String value) {
    return IDLE.equals(value) || RUNNING.equals(value) || PAUSED.equals(value)
        || DONE.equals(value) || INTERRUPTED.equals(value);
  }

  long elapsedAt(long nowElapsed) {
    long elapsed = accumulatedMs;
    if (RUNNING.equals(state) && nowElapsed >= startedAtElapsed)
      elapsed += nowElapsed - startedAtElapsed;
    return Math.min(Math.max(0, elapsed), Math.max(0, targetMs));
  }

  long remainingAt(long nowElapsed) { return Math.max(0, targetMs - elapsedAt(nowElapsed)); }

  void selectTarget(long minutes, long nowElapsed, long nowWall) {
    targetMs = Math.max(MINUTE_MS, minutes * MINUTE_MS);
    startedAtElapsed = 0;
    accumulatedMs = 0;
    state = IDLE;
    checkpoint(nowElapsed, nowWall);
  }

  void start(long nowElapsed, long nowWall) {
    accumulatedMs = 0;
    startedAtElapsed = Math.max(0, nowElapsed);
    state = RUNNING;
    checkpoint(nowElapsed, nowWall);
  }

  void pause(long nowElapsed, long nowWall) {
    if (!RUNNING.equals(state)) return;
    accumulatedMs = Math.min(targetMs, accumulatedMs + Math.max(0, nowElapsed - startedAtElapsed));
    startedAtElapsed = 0;
    state = PAUSED;
    checkpoint(nowElapsed, nowWall);
  }

  void resume(long nowElapsed, long nowWall) {
    if (!PAUSED.equals(state)) return;
    startedAtElapsed = Math.max(0, nowElapsed);
    state = RUNNING;
    checkpoint(nowElapsed, nowWall);
  }

  boolean completeIfDue(long nowElapsed, long nowWall) {
    if (!RUNNING.equals(state) || remainingAt(nowElapsed) > 0) return false;
    accumulatedMs = targetMs;
    startedAtElapsed = 0;
    state = DONE;
    checkpoint(nowElapsed, nowWall);
    return true;
  }

  void reset(long nowElapsed, long nowWall) {
    accumulatedMs = 0;
    startedAtElapsed = 0;
    state = IDLE;
    checkpoint(nowElapsed, nowWall);
  }

  void interrupt(long nowElapsed, long nowWall) {
    if (!RUNNING.equals(state)) return;
    accumulatedMs = elapsedAt(checkpointElapsed);
    state = INTERRUPTED;
    startedAtElapsed = 0;
    checkpoint(nowElapsed, nowWall);
  }

  void checkpoint(long nowElapsed, long nowWall) {
    checkpointElapsed = Math.max(0, nowElapsed);
    checkpointWall = Math.max(0, nowWall);
  }

  static boolean rebootDetected(long nowElapsed, long nowWall, long savedElapsed, long savedWall) {
    if (savedElapsed <= 0 || savedWall <= 0 || nowElapsed < savedElapsed || nowWall < savedWall) return true;
    long monoDelta = nowElapsed - savedElapsed;
    long wallDelta = nowWall - savedWall;
    return absoluteDifference(monoDelta, wallDelta) > CLOCK_DRIFT_TOLERANCE_MS;
  }

  private static long absoluteDifference(long a, long b) {
    if (a >= b) return a - b;
    return b - a;
  }

  static String istDay(long wallTimeMillis) {
    SimpleDateFormat fmt = new SimpleDateFormat("yyyyMMdd", Locale.US);
    fmt.setTimeZone(TimeZone.getTimeZone("Asia/Kolkata"));
    return fmt.format(new Date(wallTimeMillis));
  }

  static final class Streak {
    final String day;
    final int consecutiveDays;
    final int sessionsToday;
    Streak(String valueDay, int valueStreak, int valueToday) {
      day = valueDay;
      consecutiveDays = valueStreak;
      sessionsToday = valueToday;
    }
  }

  static Streak recordSession(String lastDay, int streak, int sessionsToday, long nowWall) {
    String today = istDay(nowWall);
    if (today.equals(lastDay)) return new Streak(today, Math.max(0, streak), Math.max(0, sessionsToday) + 1);
    Calendar yesterday = Calendar.getInstance(TimeZone.getTimeZone("Asia/Kolkata"), Locale.US);
    yesterday.setTimeInMillis(nowWall);
    yesterday.add(Calendar.DAY_OF_MONTH, -1);
    String priorDay = istDay(yesterday.getTimeInMillis());
    int nextStreak = priorDay.equals(lastDay) ? Math.max(0, streak) + 1 : 1;
    return new Streak(today, nextStreak, 1);
  }
}
