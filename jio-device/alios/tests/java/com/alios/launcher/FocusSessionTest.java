package com.alios.launcher;

import java.util.Calendar;
import java.util.TimeZone;

/** Dependency-free Java 8 regression tests; run its main method with FocusSession.java. */
public final class FocusSessionTest {
  public static void main(String[] args) {
    transitionsAndElapsedMath();
    rebootDetection();
    istStreakUsesDaysAndCountsSessions();
    System.out.println("FocusSessionTest: PASS");
  }

  private static void transitionsAndElapsedMath() {
    FocusSession s = new FocusSession();
    s.selectTarget(1, 1000L, 100000L);
    s.start(2000L, 101000L);
    equal(FocusSession.RUNNING, s.state);
    equal(30000L, s.elapsedAt(32000L));
    s.pause(32000L, 131000L);
    equal(FocusSession.PAUSED, s.state);
    equal(30000L, s.accumulatedMs);
    s.resume(50000L, 149000L);
    equal(60000L, s.elapsedAt(80000L));
    check(s.completeIfDue(80000L, 179000L), "first due completion transitions");
    equal(FocusSession.DONE, s.state);
    check(!s.completeIfDue(90000L, 189000L), "completion can only transition once");
    s.reset(91000L, 190000L);
    equal(FocusSession.IDLE, s.state);
    equal(0L, s.accumulatedMs);
  }

  private static void rebootDetection() {
    check(!FocusSession.rebootDetected(20000L, 120000L, 10000L, 110000L), "matching clocks mean same boot");
    check(FocusSession.rebootDetected(1000L, 120000L, 10000L, 110000L), "elapsed reset means reboot");
    check(FocusSession.rebootDetected(30000L, 130000L, 10000L, 110000L), "clock divergence means interruption");
    FocusSession running = new FocusSession();
    running.selectTarget(25, 0L, 90000L);
    running.start(10000L, 100000L);
    running.checkpoint(20000L, 110000L);
    running.interrupt(500L, 200000L);
    equal(FocusSession.INTERRUPTED, running.state);
    equal(10000L, running.accumulatedMs);
  }

  private static void istStreakUsesDaysAndCountsSessions() {
    long beforeIstMidnight = utc(2026, Calendar.JANUARY, 1, 18, 29, 59);
    long afterIstMidnight = utc(2026, Calendar.JANUARY, 1, 18, 30, 0);
    FocusSession.Streak first = FocusSession.recordSession("", 0, 0, beforeIstMidnight);
    FocusSession.Streak secondSameDay = FocusSession.recordSession(first.day, first.consecutiveDays, first.sessionsToday, beforeIstMidnight + 1000L);
    equal(1, first.consecutiveDays);
    equal(2, secondSameDay.sessionsToday);
    equal(first.day, secondSameDay.day);
    FocusSession.Streak nextDay = FocusSession.recordSession(secondSameDay.day, secondSameDay.consecutiveDays, secondSameDay.sessionsToday, afterIstMidnight);
    equal(2, nextDay.consecutiveDays);
    equal(1, nextDay.sessionsToday);
  }

  private static long utc(int year, int month, int day, int hour, int minute, int second) {
    Calendar c = Calendar.getInstance(TimeZone.getTimeZone("UTC"));
    c.clear();
    c.set(year, month, day, hour, minute, second);
    return c.getTimeInMillis();
  }

  private static void check(boolean value, String message) {
    if (!value) throw new AssertionError(message);
  }

  private static void equal(long expected, long actual) {
    if (expected != actual) throw new AssertionError("expected " + expected + " but was " + actual);
  }

  private static void equal(String expected, String actual) {
    if (!expected.equals(actual)) throw new AssertionError("expected " + expected + " but was " + actual);
  }
}
