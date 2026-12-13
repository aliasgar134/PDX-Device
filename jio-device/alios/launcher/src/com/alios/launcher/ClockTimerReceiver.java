package com.alios.launcher;

import android.app.Notification;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.media.AudioManager;
import android.media.ToneGenerator;
import android.os.Handler;
import android.os.Looper;
import android.os.Vibrator;

/** Exactly-once timer completion delivery after the persisted RUNNING→DONE transition. */
public final class ClockTimerReceiver extends BroadcastReceiver {
  static final String ACTION_COMPLETE="com.alios.launcher.CLOCK_TIMER_COMPLETE";
  @Override public void onReceive(Context context,Intent intent){
    if(intent==null||!ACTION_COMPLETE.equals(intent.getAction()))return;
    ClockChronoStore store=new ClockChronoStore(context);
    store.completeTimerIfDue();
    if(store.consumeTimerCompletion())notifyCompletion(context);
  }

  static void notifyCompletion(Context context){
    try{ToneGenerator tone=new ToneGenerator(AudioManager.STREAM_ALARM,85);tone.startTone(ToneGenerator.TONE_PROP_ACK,1100);new Handler(Looper.getMainLooper()).postDelayed(new Runnable(){public void run(){try{tone.release();}catch(Throwable ignored){}}},1400L);}catch(Throwable ignored){}
    try{Vibrator vibrator=(Vibrator)context.getSystemService(Context.VIBRATOR_SERVICE);if(vibrator!=null&&vibrator.hasVibrator())vibrator.vibrate(new long[]{0,300,200,300},-1);}catch(Throwable ignored){}
    try{Intent open=new Intent(context,ClockActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK|Intent.FLAG_ACTIVITY_CLEAR_TOP);PendingIntent content=PendingIntent.getActivity(context,684218,open,PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);Notification note=new Notification.Builder(context).setSmallIcon(android.R.drawable.ic_lock_idle_alarm).setContentTitle("Timer complete").setContentText("Your AliOS timer has finished.").setContentIntent(content).setAutoCancel(true).setWhen(System.currentTimeMillis()).build();((NotificationManager)context.getSystemService(Context.NOTIFICATION_SERVICE)).notify(684218,note);}catch(Throwable error){android.util.Log.w("AliOSClock","Timer notification unavailable",error);}
  }
}
