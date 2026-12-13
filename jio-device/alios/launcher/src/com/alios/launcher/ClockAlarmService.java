package com.alios.launcher;

import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.media.AudioManager;
import android.media.ToneGenerator;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.Vibrator;

/** Keeps alarm audio/vibration active if the full-screen Activity is recreated or backgrounded. */
public final class ClockAlarmService extends Service {
  private final Handler handler=new Handler(Looper.getMainLooper());
  private ToneGenerator tone;
  private Vibrator vibrator;
  private final Runnable pulse=new Runnable(){public void run(){if(new ClockAlarmStore(ClockAlarmService.this).ringing().isEmpty()){stopSelf();return;}try{if(tone!=null)tone.startTone(ToneGenerator.TONE_CDMA_ALERT_CALL_GUARD,850);}catch(Throwable ignored){}handler.postDelayed(this,1500);}};
  @Override public void onCreate(){super.onCreate();try{tone=new ToneGenerator(AudioManager.STREAM_ALARM,90);}catch(Throwable ignored){}try{vibrator=(Vibrator)getSystemService(Context.VIBRATOR_SERVICE);if(vibrator!=null&&vibrator.hasVibrator())vibrator.vibrate(new long[]{0,700,350,700,700},0);}catch(Throwable ignored){}}
  @Override public int onStartCommand(Intent intent,int flags,int startId){if(new ClockAlarmStore(this).ringing().isEmpty()){stopSelf(startId);return START_NOT_STICKY;}handler.removeCallbacks(pulse);handler.post(pulse);return START_STICKY;}
  @Override public IBinder onBind(Intent intent){return null;}
  @Override public void onDestroy(){handler.removeCallbacks(pulse);try{if(tone!=null){tone.stopTone();tone.release();}}catch(Throwable ignored){}tone=null;try{if(vibrator!=null)vibrator.cancel();}catch(Throwable ignored){}vibrator=null;super.onDestroy();}
}
