package com.alios.launcher;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.SystemClock;
import org.json.JSONArray;
import java.util.ArrayList;

/** Persistent elapsed-realtime timer and stopwatch state. */
final class ClockChronoStore {
  static final String IDLE="idle", RUNNING="running", PAUSED="paused", DONE="done", INTERRUPTED="interrupted";
  private static final String PREFS="alios_clock_chrono";
  private static final int TIMER_REQUEST=684217;
  private static final long MAX_DURATION=99L*60L*60L*1000L;
  private static final long CHECKPOINT_INTERVAL=15000L;
  private static final long CLOCK_TOLERANCE=120000L;
  private static final Object LOCK=new Object();
  private final Context context;
  private final SharedPreferences prefs;

  static final class TimerState {final String state;final long targetMs,elapsedMs,remainingMs;TimerState(String s,long t,long e){state=s;targetMs=t;elapsedMs=e;remainingMs=Math.max(0,t-e);}}
  static final class StopwatchState {final String state;final long elapsedMs;final ArrayList<Long> laps;StopwatchState(String s,long e,ArrayList<Long> l){state=s;elapsedMs=e;laps=l;}}

  ClockChronoStore(Context value){context=value.getApplicationContext();prefs=context.getSharedPreferences(PREFS,Context.MODE_PRIVATE);}

  TimerState timer(){synchronized(LOCK){ensureTimerBoot();long now=SystemClock.elapsedRealtime();long target=validDuration(prefs.getLong("timer_target",5*60000L));long elapsed=timerElapsed(now);return new TimerState(prefs.getString("timer_state",IDLE),target,Math.min(target,elapsed));}}
  StopwatchState stopwatch(){synchronized(LOCK){ensureStopwatchBoot();long now=SystemClock.elapsedRealtime();return new StopwatchState(prefs.getString("stopwatch_state",IDLE),stopwatchElapsed(now),readLaps());}}

  boolean setTimerMinutes(int minutes){synchronized(LOCK){if(RUNNING.equals(prefs.getString("timer_state",IDLE)))return false;long target=Math.max(60000L,Math.min(MAX_DURATION,minutes*60000L));boolean ok=prefs.edit().putLong("timer_target",target).putLong("timer_accum",0).putLong("timer_started",0).putString("timer_state",IDLE).putBoolean("timer_pending",false).commit();if(ok)cancelTimer();return ok;}}
  boolean startTimer(){synchronized(LOCK){ensureTimerBoot();if(RUNNING.equals(prefs.getString("timer_state",IDLE)))return false;long now=SystemClock.elapsedRealtime();long target=validDuration(prefs.getLong("timer_target",5*60000L));long accumulated=prefs.getLong("timer_accum",0);if(DONE.equals(prefs.getString("timer_state",IDLE)))return false;
      if(!prefs.edit().putLong("timer_target",target).putLong("timer_accum",accumulated).putLong("timer_started",now).putLong("timer_checkpoint_elapsed",now).putLong("timer_checkpoint_wall",System.currentTimeMillis()).putBoolean("timer_pending",false).putString("timer_state",RUNNING).commit())return false;
      scheduleTimer(now+Math.max(0,target-accumulated));return true;}}
  boolean pauseTimer(){synchronized(LOCK){if(!RUNNING.equals(prefs.getString("timer_state",IDLE)))return false;long now=SystemClock.elapsedRealtime(),elapsed=Math.min(validDuration(prefs.getLong("timer_target",300000)),timerElapsed(now));boolean ok=prefs.edit().putLong("timer_accum",elapsed).putLong("timer_started",0).putLong("timer_checkpoint_elapsed",now).putLong("timer_checkpoint_wall",System.currentTimeMillis()).putString("timer_state",PAUSED).commit();if(ok)cancelTimer();return ok;}}
  boolean resumeTimer(){synchronized(LOCK){if(!PAUSED.equals(prefs.getString("timer_state",IDLE)))return false;return startTimer();}}
  boolean resetTimer(){synchronized(LOCK){boolean ok=prefs.edit().putLong("timer_accum",0).putLong("timer_started",0).putLong("timer_checkpoint_elapsed",SystemClock.elapsedRealtime()).putLong("timer_checkpoint_wall",System.currentTimeMillis()).putBoolean("timer_pending",false).putString("timer_state",IDLE).commit();if(ok)cancelTimer();return ok;}}

  /** State changes to DONE in one committed transaction, so repeated receiver delivery cannot ring twice. */
  boolean completeTimerIfDue(){synchronized(LOCK){ensureTimerBoot();if(!RUNNING.equals(prefs.getString("timer_state",IDLE)))return false;long target=validDuration(prefs.getLong("timer_target",300000)),elapsed=timerElapsed(SystemClock.elapsedRealtime());if(elapsed<target)return false;
      boolean saved=prefs.edit().putLong("timer_accum",target).putLong("timer_started",0).putString("timer_state",DONE).putBoolean("timer_pending",true).commit();if(saved)cancelTimer();return saved;}}
  boolean consumeTimerCompletion(){synchronized(LOCK){if(!prefs.getBoolean("timer_pending",false))return false;return prefs.edit().putBoolean("timer_pending",false).commit();}}

  boolean startStopwatch(){synchronized(LOCK){ensureStopwatchBoot();String state=prefs.getString("stopwatch_state",IDLE);if(RUNNING.equals(state))return false;long now=SystemClock.elapsedRealtime();return prefs.edit().putLong("stopwatch_started",now).putLong("stopwatch_checkpoint_elapsed",now).putLong("stopwatch_checkpoint_wall",System.currentTimeMillis()).putString("stopwatch_state",RUNNING).commit();}}
  boolean pauseStopwatch(){synchronized(LOCK){if(!RUNNING.equals(prefs.getString("stopwatch_state",IDLE)))return false;long now=SystemClock.elapsedRealtime(),elapsed=stopwatchElapsed(now);return prefs.edit().putLong("stopwatch_accum",elapsed).putLong("stopwatch_started",0).putLong("stopwatch_checkpoint_elapsed",now).putLong("stopwatch_checkpoint_wall",System.currentTimeMillis()).putString("stopwatch_state",PAUSED).commit();}}
  boolean resetStopwatch(){synchronized(LOCK){return prefs.edit().putLong("stopwatch_accum",0).putLong("stopwatch_started",0).putLong("stopwatch_checkpoint_elapsed",SystemClock.elapsedRealtime()).putLong("stopwatch_checkpoint_wall",System.currentTimeMillis()).putString("stopwatch_state",IDLE).putString("stopwatch_laps","[]").commit();}}
  boolean lap(){synchronized(LOCK){if(!RUNNING.equals(prefs.getString("stopwatch_state",IDLE)))return false;ArrayList<Long> laps=readLaps();if(laps.size()>=200)return false;laps.add(stopwatchElapsed(SystemClock.elapsedRealtime()));return writeLaps(laps);}}

  /** Persist a monotonic baseline periodically; no per-frame wall-clock accumulation or drift. */
  void checkpoint(){checkpoint(false);}
  void checkpoint(boolean force){synchronized(LOCK){long nowElapsed=SystemClock.elapsedRealtime(),nowWall=System.currentTimeMillis();if(RUNNING.equals(prefs.getString("timer_state",IDLE))){long prior=prefs.getLong("timer_checkpoint_elapsed",0);if(force||prior==0||nowElapsed-prior>=CHECKPOINT_INTERVAL){long elapsed=Math.min(validDuration(prefs.getLong("timer_target",300000)),timerElapsed(nowElapsed));if(elapsed>=validDuration(prefs.getLong("timer_target",300000))){completeTimerIfDue();}else{prefs.edit().putLong("timer_accum",elapsed).putLong("timer_started",nowElapsed).putLong("timer_checkpoint_elapsed",nowElapsed).putLong("timer_checkpoint_wall",nowWall).commit();scheduleTimer(nowElapsed+Math.max(0,validDuration(prefs.getLong("timer_target",300000))-elapsed));}}}
      if(RUNNING.equals(prefs.getString("stopwatch_state",IDLE))){long prior=prefs.getLong("stopwatch_checkpoint_elapsed",0);if(force||prior==0||nowElapsed-prior>=CHECKPOINT_INTERVAL){long elapsed=stopwatchElapsed(nowElapsed);prefs.edit().putLong("stopwatch_accum",elapsed).putLong("stopwatch_started",nowElapsed).putLong("stopwatch_checkpoint_elapsed",nowElapsed).putLong("stopwatch_checkpoint_wall",nowWall).commit();}}}}

  /** Reboot never produces a phantom long timer/stopwatch; alarms themselves are wall-clock rescheduled separately. */
  void handleClockOrBootChange(){synchronized(LOCK){ensureTimerBoot();ensureStopwatchBoot();}}

  private void ensureTimerBoot(){if(!RUNNING.equals(prefs.getString("timer_state",IDLE)))return;long nowE=SystemClock.elapsedRealtime(),nowW=System.currentTimeMillis(),savedE=prefs.getLong("timer_checkpoint_elapsed",0),savedW=prefs.getLong("timer_checkpoint_wall",0);if(rebootDetected(nowE,nowW,savedE,savedW)){long elapsed=Math.min(validDuration(prefs.getLong("timer_target",300000)),prefs.getLong("timer_accum",0));prefs.edit().putLong("timer_accum",elapsed).putLong("timer_started",0).putString("timer_state",INTERRUPTED).commit();cancelTimer();}}
  private void ensureStopwatchBoot(){if(!RUNNING.equals(prefs.getString("stopwatch_state",IDLE)))return;long nowE=SystemClock.elapsedRealtime(),nowW=System.currentTimeMillis(),savedE=prefs.getLong("stopwatch_checkpoint_elapsed",0),savedW=prefs.getLong("stopwatch_checkpoint_wall",0);if(rebootDetected(nowE,nowW,savedE,savedW)){long elapsed=Math.max(0,prefs.getLong("stopwatch_accum",0));prefs.edit().putLong("stopwatch_accum",elapsed).putLong("stopwatch_started",0).putString("stopwatch_state",PAUSED).commit();}}
  private long timerElapsed(long now){long elapsed=Math.max(0,prefs.getLong("timer_accum",0));if(RUNNING.equals(prefs.getString("timer_state",IDLE))){long start=prefs.getLong("timer_started",0);if(now>=start)elapsed+=now-start;}return Math.min(validDuration(prefs.getLong("timer_target",300000)),elapsed);}
  private long stopwatchElapsed(long now){long elapsed=Math.max(0,prefs.getLong("stopwatch_accum",0));if(RUNNING.equals(prefs.getString("stopwatch_state",IDLE))){long start=prefs.getLong("stopwatch_started",0);if(now>=start)elapsed+=now-start;}return Math.min(MAX_DURATION,elapsed);}
  private static boolean rebootDetected(long nowE,long nowW,long savedE,long savedW){if(savedE<=0||savedW<=0||nowE<savedE||nowW<savedW)return true;long mono=nowE-savedE,wall=nowW-savedW;return Math.abs(mono-wall)>CLOCK_TOLERANCE;}
  private static long validDuration(long value){return Math.max(60000L,Math.min(MAX_DURATION,value));}

  private void scheduleTimer(long trigger){AlarmManager manager=(AlarmManager)context.getSystemService(Context.ALARM_SERVICE);if(manager==null)return;Intent intent=new Intent(context,ClockTimerReceiver.class).setAction(ClockTimerReceiver.ACTION_COMPLETE);PendingIntent pending=PendingIntent.getBroadcast(context,TIMER_REQUEST,intent,PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);manager.setExactAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP,trigger,pending);}
  private void cancelTimer(){AlarmManager manager=(AlarmManager)context.getSystemService(Context.ALARM_SERVICE);Intent intent=new Intent(context,ClockTimerReceiver.class).setAction(ClockTimerReceiver.ACTION_COMPLETE);PendingIntent pending=PendingIntent.getBroadcast(context,TIMER_REQUEST,intent,PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);if(manager!=null)manager.cancel(pending);pending.cancel();}
  private ArrayList<Long> readLaps(){ArrayList<Long> laps=new ArrayList<Long>();try{JSONArray array=new JSONArray(prefs.getString("stopwatch_laps","[]"));for(int i=0;i<array.length()&&i<200;i++){long value=array.optLong(i,-1);if(value>=0)laps.add(value);}}catch(Exception ignored){}return laps;}
  private boolean writeLaps(ArrayList<Long> laps){JSONArray array=new JSONArray();for(Long value:laps)array.put(value);return prefs.edit().putString("stopwatch_laps",array.toString()).commit();}
}
