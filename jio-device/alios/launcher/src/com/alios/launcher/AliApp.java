package com.alios.launcher;
import android.app.*;
import android.content.*;
import android.os.*;
import java.io.PrintWriter;
import java.io.StringWriter;
public final class AliApp extends Application {
  static boolean cold=true;
  static boolean takeCold(){boolean c=cold;cold=false;return c;}
  @Override public void onCreate(){super.onCreate(); final Thread.UncaughtExceptionHandler previous=Thread.getDefaultUncaughtExceptionHandler();
    Thread.setDefaultUncaughtExceptionHandler(new Thread.UncaughtExceptionHandler(){public void uncaughtException(Thread t,Throwable e){
      try {Prefs p=new Prefs(AliApp.this);StringWriter w=new StringWriter();e.printStackTrace(new PrintWriter(w));String s=w.toString();p.p.edit().putString("last_error",s.substring(0,Math.min(2048,s.length()))).putLong("crash_time",System.currentTimeMillis()).putInt("crashes",System.currentTimeMillis()-p.p.getLong("first_crash",0)<120000?p.number("crashes",0,0,99)+1:1).putLong("first_crash",System.currentTimeMillis()-p.p.getLong("first_crash",0)<120000?p.p.getLong("first_crash",0):System.currentTimeMillis()).commit();
        Intent i=new Intent(AliApp.this,MainActivity.class);i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK|Intent.FLAG_ACTIVITY_CLEAR_TOP);PendingIntent pi=PendingIntent.getActivity(AliApp.this,4,i,PendingIntent.FLAG_UPDATE_CURRENT);((AlarmManager)getSystemService(ALARM_SERVICE)).set(AlarmManager.RTC,System.currentTimeMillis()+800,pi);
      }catch(Throwable ignored){} if(previous!=null)previous.uncaughtException(t,e);else android.os.Process.killProcess(android.os.Process.myPid());
    }});
  }
}
