package com.alios.launcher;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** Validates the stored schedule before delivering a full-screen alarm. */
public final class ClockAlarmReceiver extends BroadcastReceiver {
  @Override public void onReceive(Context context,Intent intent){
    if(intent==null||!ClockAlarmStore.ACTION_ALARM.equals(intent.getAction()))return;
    long id=intent.getLongExtra("alarm_id",-1),at=intent.getLongExtra("trigger_at",-1);
    boolean snooze=intent.getBooleanExtra("snooze",false);
    if(id<1||at<1)return;
    ClockAlarmStore store=new ClockAlarmStore(context);
    if(!store.processTrigger(id,snooze,at))return;
    try{context.startService(new Intent(context,ClockAlarmService.class));}catch(Throwable error){android.util.Log.e("AliOSClock","Could not start alarm audio service",error);}
    Intent ring=new Intent(context,ClockRingingActivity.class).putExtra("alarm_id",id)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK|Intent.FLAG_ACTIVITY_SINGLE_TOP|Intent.FLAG_ACTIVITY_CLEAR_TOP
            |Intent.FLAG_ACTIVITY_NO_USER_ACTION|Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS);
    try{context.startActivity(ring);}catch(Throwable error){android.util.Log.e("AliOSClock","Could not open alarm screen",error);}
  }
}
