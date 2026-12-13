package com.alios.launcher;

import java.util.Calendar;
import java.util.TimeZone;

/** Persistable local-time alarm definition; repeatDays indexes Sunday through Saturday. */
final class ClockAlarm {
  final long id;
  final int hour, minute, snoozeMinutes;
  final boolean[] repeatDays;
  final String label;
  final boolean enabled;
  final long nextAtMillis, snoozeAtMillis;

  ClockAlarm(long key, int h, int m, boolean[] repeats, String title, boolean active,
      int snooze, long nextAt, long snoozeAt) {
    id=key; hour=Math.max(0,Math.min(23,h)); minute=Math.max(0,Math.min(59,m));
    repeatDays=new boolean[7]; if(repeats!=null)System.arraycopy(repeats,0,repeatDays,0,Math.min(7,repeats.length));
    label=title==null?"":(title.length()>80?title.substring(0,80):title); enabled=active; snoozeMinutes=Math.max(1,Math.min(60,snooze));
    nextAtMillis=Math.max(0,nextAt); snoozeAtMillis=Math.max(0,snoozeAt);
  }

  boolean repeats(){for(boolean day:repeatDays)if(day)return true;return false;}

  long nextTimeAfter(long nowMillis, TimeZone zone) {
    Calendar base=Calendar.getInstance(zone); base.setTimeInMillis(nowMillis);
    int today=base.get(Calendar.DAY_OF_WEEK)-Calendar.SUNDAY;
    int maxDays=repeats()?7:1;
    for(int offset=0;offset<=maxDays;offset++){
      int day=(today+offset)%7;
      if(repeats()&&!repeatDays[day])continue;
      Calendar candidate=(Calendar)base.clone();
      candidate.add(Calendar.DAY_OF_MONTH,offset);
      candidate.set(Calendar.HOUR_OF_DAY,hour);candidate.set(Calendar.MINUTE,minute);
      candidate.set(Calendar.SECOND,0);candidate.set(Calendar.MILLISECOND,0);
      long time=candidate.getTimeInMillis();
      if(time>nowMillis)return time;
    }
    return 0;
  }

  ClockAlarm with(boolean active,long nextAt,long snoozeAt){return new ClockAlarm(id,hour,minute,repeatDays,label,active,snoozeMinutes,nextAt,snoozeAt);}
}
