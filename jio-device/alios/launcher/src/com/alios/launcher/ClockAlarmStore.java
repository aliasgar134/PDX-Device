package com.alios.launcher;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import org.json.JSONArray;
import org.json.JSONObject;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.TimeZone;

/** Atomic local alarm persistence and API-23 exact-alarm scheduling. */
final class ClockAlarmStore {
  static final String ACTION_ALARM="com.alios.launcher.CLOCK_ALARM";
  private static final String PREFS="alios_clock_alarms";
  private static final String KEY="alarms_v1", RINGING="ringing_v1", NEXT_ID="next_id";
  private static final Object LOCK=new Object();
  private static final int MAX_ID=1000000000;
  private final Context context;
  private final SharedPreferences prefs;
  ClockAlarmStore(Context value){context=value.getApplicationContext();prefs=context.getSharedPreferences(PREFS,Context.MODE_PRIVATE);}

  ArrayList<ClockAlarm> list(){synchronized(LOCK){return read();}}
  ClockAlarm get(long id){for(ClockAlarm alarm:list())if(alarm.id==id)return alarm;return null;}

  ClockAlarm create(int hour,int minute,boolean[] days,String label,int snoozeMinutes){
    synchronized(LOCK){int next=prefs.getInt(NEXT_ID,10000);if(next<10000||next>MAX_ID)next=10000;ArrayList<ClockAlarm> all=read();if(all.size()>=100)return null;
      int attempts=0;while(hasId(all,next)&&attempts++<=all.size())next=next>=MAX_ID?10000:next+1;
      if(hasId(all,next))return null;
      ClockAlarm alarm=compute(new ClockAlarm(next,hour,minute,days,label,true,snoozeMinutes,0,0),System.currentTimeMillis());
      all.add(alarm);if(!write(all,prefs.edit().putInt(NEXT_ID,next>=MAX_ID?10000:next+1)))return null;
      scheduleOne(alarm);return alarm;}
  }

  boolean update(ClockAlarm edited){if(edited==null)return false;synchronized(LOCK){ArrayList<ClockAlarm> all=read();boolean found=false;
      for(int i=0;i<all.size();i++)if(all.get(i).id==edited.id){ClockAlarm changed=new ClockAlarm(edited.id,edited.hour,edited.minute,edited.repeatDays,edited.label,edited.enabled,edited.snoozeMinutes,0,0);all.set(i,compute(changed,System.currentTimeMillis()));found=true;break;}
      if(!found||!write(all,prefs.edit()))return false;cancel(edited.id);ClockAlarm saved=getFrom(all,edited.id);if(saved!=null){scheduleOne(saved);scheduleSnooze(saved);}return true;}}

  boolean setEnabled(long id,boolean enabled){synchronized(LOCK){ArrayList<ClockAlarm> all=read();for(int i=0;i<all.size();i++){ClockAlarm a=all.get(i);if(a.id==id){ClockAlarm changed=a.with(enabled,0,0);if(enabled)changed=compute(changed,System.currentTimeMillis());all.set(i,changed);SharedPreferences.Editor edit=prefs.edit();if(!enabled)edit.putString(RINGING,removeId(prefs.getString(RINGING,"[]"),id));if(!write(all,edit))return false;cancel(id);if(enabled)scheduleOne(changed);return true;}}return false;}}

  boolean delete(long id){synchronized(LOCK){ArrayList<ClockAlarm> all=read();boolean removed=false;for(int i=all.size()-1;i>=0;i--)if(all.get(i).id==id){all.remove(i);removed=true;}
      if(!removed||!write(all,prefs.edit().putString(RINGING,removeId(prefs.getString(RINGING,"[]"),id))))return false;cancel(id);return true;}}

  /** Recompute local dates after boot, wall-clock or timezone changes (including DST). */
  void rescheduleAll(){synchronized(LOCK){ArrayList<ClockAlarm> all=read();long now=System.currentTimeMillis();for(int i=0;i<all.size();i++){ClockAlarm a=all.get(i);cancel(a.id);all.set(i,a.with(a.enabled,a.enabled?a.nextTimeAfter(now,TimeZone.getDefault()):0,a.snoozeAtMillis));}
      if(!write(all,prefs.edit()))return;for(ClockAlarm a:all){scheduleOne(a);scheduleSnooze(a);}}}

  boolean processTrigger(long id,boolean snooze,long triggerAt){synchronized(LOCK){ArrayList<ClockAlarm> all=read();int index=indexOf(all,id);if(index<0)return false;ClockAlarm a=all.get(index);long now=System.currentTimeMillis();
      if(snooze){if(a.snoozeAtMillis<=0||a.snoozeAtMillis!=triggerAt)return false;if(now+1000<a.snoozeAtMillis){scheduleSnooze(a);return false;}all.set(index,a.with(a.enabled,a.nextAtMillis,0));}
      else {if(!a.enabled||a.nextAtMillis<=0||a.nextAtMillis!=triggerAt)return false;if(now+1000<a.nextAtMillis){scheduleOne(a);return false;}
        ClockAlarm next=a.repeats()?a.with(true,a.nextTimeAfter(now,TimeZone.getDefault()),a.snoozeAtMillis):a.with(false,0,a.snoozeAtMillis);all.set(index,next);}
      String ringing=addId(prefs.getString(RINGING,"[]"),id);if(!write(all,prefs.edit().putString(RINGING,ringing)))return false;
      if(!snooze)scheduleOne(all.get(index));return true;}}

  boolean snooze(long id){synchronized(LOCK){ArrayList<ClockAlarm> all=read();int i=indexOf(all,id);if(i<0||!containsId(prefs.getString(RINGING,"[]"),id))return false;ClockAlarm a=all.get(i);long at=System.currentTimeMillis()+a.snoozeMinutes*60000L;all.set(i,a.with(a.enabled,a.nextAtMillis,at));if(!write(all,prefs.edit().putString(RINGING,removeId(prefs.getString(RINGING,"[]"),id))))return false;scheduleSnooze(all.get(i));return true;}}

  boolean dismiss(long id){synchronized(LOCK){ArrayList<ClockAlarm> all=read();int i=indexOf(all,id);if(i>=0)all.set(i,all.get(i).with(all.get(i).enabled,all.get(i).nextAtMillis,0));String next=removeId(prefs.getString(RINGING,"[]"),id);boolean ok=i<0?prefs.edit().putString(RINGING,next).commit():write(all,prefs.edit().putString(RINGING,next));cancelSnooze(id);return ok;}}

  ArrayList<ClockAlarm> ringing(){synchronized(LOCK){ArrayList<Long> ids=parseIds(prefs.getString(RINGING,"[]"));ArrayList<ClockAlarm> all=read(),out=new ArrayList<ClockAlarm>();for(Long id:ids){ClockAlarm a=getFrom(all,id);if(a!=null)out.add(a);}if(out.size()!=ids.size())prefs.edit().putString(RINGING,idsFor(out)).commit();return out;}}

  private ArrayList<ClockAlarm> read(){ArrayList<ClockAlarm> out=new ArrayList<ClockAlarm>();try{JSONArray arr=new JSONArray(prefs.getString(KEY,"[]"));for(int i=0;i<arr.length()&&i<500;i++){JSONObject o=arr.optJSONObject(i);if(o==null)continue;long id=o.optLong("id",-1);int h=o.optInt("hour",-1),m=o.optInt("minute",-1);if(id<1||id>MAX_ID||h<0||h>23||m<0||m>59)continue;JSONArray ds=o.optJSONArray("days");boolean[] days=new boolean[7];if(ds!=null)for(int d=0;d<7;d++)days[d]=ds.optBoolean(d,false);out.add(new ClockAlarm(id,h,m,days,o.optString("label",""),o.optBoolean("enabled",false),o.optInt("snooze",10),o.optLong("next",0),o.optLong("snoozeAt",0)));}}catch(Exception ignored){}Collections.sort(out,new Comparator<ClockAlarm>(){public int compare(ClockAlarm a,ClockAlarm b){return a.hour==b.hour?(a.minute==b.minute?Long.compare(a.id,b.id):a.minute-b.minute):a.hour-b.hour;}});return out;}

  private boolean write(ArrayList<ClockAlarm> alarms,SharedPreferences.Editor editor){JSONArray arr=new JSONArray();for(ClockAlarm a:alarms){JSONObject o=new JSONObject();try{o.put("id",a.id);o.put("hour",a.hour);o.put("minute",a.minute);JSONArray days=new JSONArray();for(boolean d:a.repeatDays)days.put(d);o.put("days",days);o.put("label",a.label);o.put("enabled",a.enabled);o.put("snooze",a.snoozeMinutes);o.put("next",a.nextAtMillis);o.put("snoozeAt",a.snoozeAtMillis);arr.put(o);}catch(Exception ignored){return false;}}return editor.putString(KEY,arr.toString()).commit();}
  private ClockAlarm compute(ClockAlarm a,long now){return a.with(a.enabled,a.enabled?a.nextTimeAfter(now,TimeZone.getDefault()):0,a.snoozeAtMillis);}
  private void scheduleOne(ClockAlarm a){if(a==null)return;if(!a.enabled||a.nextAtMillis<=0){cancelNormal(a.id);return;}schedule(a.id,false,a.nextAtMillis);}
  private void scheduleSnooze(ClockAlarm a){if(a!=null&&a.snoozeAtMillis>0)schedule(a.id,true,a.snoozeAtMillis);else if(a!=null)cancelSnooze(a.id);}
  private void schedule(long id,boolean snooze,long at){AlarmManager manager=(AlarmManager)context.getSystemService(Context.ALARM_SERVICE);if(manager==null)return;Intent intent=new Intent(context,ClockAlarmReceiver.class).setAction(ACTION_ALARM).putExtra("alarm_id",id).putExtra("snooze",snooze).putExtra("trigger_at",at);PendingIntent pi=PendingIntent.getBroadcast(context,requestCode(id,snooze),intent,PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);manager.setExact(AlarmManager.RTC_WAKEUP,at,pi);}
  private void cancel(long id){cancelNormal(id);cancelSnooze(id);}
  private void cancelNormal(long id){cancelPi(id,false);}
  private void cancelSnooze(long id){cancelPi(id,true);}
  private void cancelPi(long id,boolean snooze){AlarmManager manager=(AlarmManager)context.getSystemService(Context.ALARM_SERVICE);Intent intent=new Intent(context,ClockAlarmReceiver.class).setAction(ACTION_ALARM);PendingIntent pi=PendingIntent.getBroadcast(context,requestCode(id,snooze),intent,PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);if(manager!=null)manager.cancel(pi);pi.cancel();}
  private static int requestCode(long id,boolean snooze){return (int)(id*2+(snooze?1:0));}
  private static int indexOf(ArrayList<ClockAlarm> a,long id){for(int i=0;i<a.size();i++)if(a.get(i).id==id)return i;return -1;}
  private static boolean hasId(ArrayList<ClockAlarm> a,long id){return indexOf(a,id)>=0;}
  private static ClockAlarm getFrom(ArrayList<ClockAlarm> a,long id){int i=indexOf(a,id);return i<0?null:a.get(i);}
  private static void replace(ArrayList<ClockAlarm> a,ClockAlarm v){int i=indexOf(a,v.id);if(i>=0)a.set(i,v);}
  private static ArrayList<Long> parseIds(String value){ArrayList<Long> out=new ArrayList<Long>();try{JSONArray arr=new JSONArray(value);for(int i=0;i<arr.length()&&out.size()<500;i++){long id=arr.optLong(i,-1);if(id>0&&!out.contains(id))out.add(id);}}catch(Exception ignored){}return out;}
  private static String addId(String json,long id){ArrayList<Long> ids=parseIds(json);if(!ids.contains(id))ids.add(id);JSONArray a=new JSONArray();for(Long value:ids)a.put(value);return a.toString();}
  private static String removeId(String json,long id){ArrayList<Long> ids=parseIds(json);ids.remove(id);JSONArray a=new JSONArray();for(Long value:ids)a.put(value);return a.toString();}
  private static boolean containsId(String json,long id){return parseIds(json).contains(id);}
  private static String idsFor(ArrayList<ClockAlarm> alarms){JSONArray a=new JSONArray();for(ClockAlarm value:alarms)a.put(value.id);return a.toString();}
}
