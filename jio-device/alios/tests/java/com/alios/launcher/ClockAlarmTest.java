package com.alios.launcher;

import java.util.Calendar;
import java.util.TimeZone;

/** Dependency-free local-date/repeat/DST checks for ClockAlarm scheduling. */
public final class ClockAlarmTest {
  private static int checks;
  private ClockAlarmTest() { }
  public static void main(String[] args) {
    TimeZone utc=TimeZone.getTimeZone("UTC");
    long tuesday=local(utc,2026,Calendar.OCTOBER,20,9,15);
    ClockAlarm once=new ClockAlarm(1,10,0,new boolean[7],"",true,10,0,0);
    check(once.nextTimeAfter(tuesday,utc)==local(utc,2026,Calendar.OCTOBER,20,10,0),"one-time alarm selects today's upcoming time");
    check(once.nextTimeAfter(local(utc,2026,Calendar.OCTOBER,20,10,0),utc)==local(utc,2026,Calendar.OCTOBER,21,10,0),"one-time alarm skips a time that has passed");
    boolean[] repeat=new boolean[7];repeat[Calendar.WEDNESDAY-Calendar.SUNDAY]=true;
    ClockAlarm weekly=new ClockAlarm(2,10,0,repeat,"",true,10,0,0);
    check(weekly.nextTimeAfter(tuesday,utc)==local(utc,2026,Calendar.OCTOBER,21,10,0),"repeat alarm selects next checked weekday");
    check(weekly.nextTimeAfter(local(utc,2026,Calendar.OCTOBER,21,11,0),utc)==local(utc,2026,Calendar.OCTOBER,28,10,0),"repeat alarm advances one full week after its weekday passes");

    TimeZone eastern=TimeZone.getTimeZone("America/New_York");
    long beforeGap=local(eastern,2026,Calendar.MARCH,8,0,30);
    boolean[] sunday=new boolean[7];sunday[0]=true;
    ClockAlarm skipped=new ClockAlarm(3,2,30,sunday,"DST",true,10,0,0);
    long dst=skipped.nextTimeAfter(beforeGap,eastern);
    Calendar normalized=Calendar.getInstance(eastern);normalized.setTimeInMillis(dst);
    check(dst>beforeGap&&normalized.get(Calendar.HOUR_OF_DAY)>=3,"spring DST gap normalizes forward without losing the repeat alarm");
    System.out.println("ClockAlarmTest: "+checks+" checks passed");
  }
  private static long local(TimeZone zone,int year,int month,int day,int hour,int minute){Calendar c=Calendar.getInstance(zone);c.clear();c.set(year,month,day,hour,minute,0);return c.getTimeInMillis();}
  private static void check(boolean ok,String message){checks++;if(!ok)throw new AssertionError(message);}
}
