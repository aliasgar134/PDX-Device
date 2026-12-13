package com.alios.launcher;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** Restores wall-clock alarms after reboot, clock changes, timezone changes and app replacement. */
public final class ClockRescheduleReceiver extends BroadcastReceiver {
  @Override public void onReceive(Context context,Intent intent){
    if(intent==null)return;
    String action=intent.getAction();
    if(Intent.ACTION_BOOT_COMPLETED.equals(action)||Intent.ACTION_TIME_CHANGED.equals(action)
        ||Intent.ACTION_TIMEZONE_CHANGED.equals(action)||Intent.ACTION_MY_PACKAGE_REPLACED.equals(action)){
      ClockAlarmStore alarms=new ClockAlarmStore(context);alarms.rescheduleAll();
      new ClockChronoStore(context).handleClockOrBootChange();
      if(!alarms.ringing().isEmpty())try{context.startService(new Intent(context,ClockAlarmService.class));context.startActivity(new Intent(context,ClockRingingActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK|Intent.FLAG_ACTIVITY_SINGLE_TOP|Intent.FLAG_ACTIVITY_CLEAR_TOP));}catch(Throwable error){android.util.Log.e("AliOSClock","Could not resume persisted ringing alarms",error);}
    }
  }
}
