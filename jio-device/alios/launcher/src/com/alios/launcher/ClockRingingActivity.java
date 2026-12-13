package com.alios.launcher;

import android.app.Activity;
import android.graphics.Color;
import android.os.Bundle;
import android.os.Handler;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.Locale;

/** Full-screen, restart-safe alarm surface; every ringing alarm can be snoozed or dismissed. */
public final class ClockRingingActivity extends Activity {
  private final Handler handler=new Handler();
  private final Runnable refreshTick=new Runnable(){public void run(){if(isFinishing())return;refresh();handler.postDelayed(this,1000);}};
  private ClockAlarmStore store;
  private LinearLayout list;
  private String ringSignature=null;

  @Override public void onCreate(Bundle saved){super.onCreate(saved);getWindow().addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED|WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON|WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON|WindowManager.LayoutParams.FLAG_DISMISS_KEYGUARD);getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LAYOUT_STABLE|View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN|View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION|View.SYSTEM_UI_FLAG_FULLSCREEN|View.SYSTEM_UI_FLAG_HIDE_NAVIGATION|View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);store=new ClockAlarmStore(this);build();syncService();refresh();handler.postDelayed(refreshTick,1000);}
  @Override protected void onNewIntent(android.content.Intent intent){super.onNewIntent(intent);setIntent(intent);syncService();refresh();}
  @Override protected void onResume(){super.onResume();syncService();refresh();}
  @Override protected void onDestroy(){handler.removeCallbacks(refreshTick);super.onDestroy();}

  private void build(){LinearLayout root=new LinearLayout(this);root.setOrientation(LinearLayout.VERTICAL);root.setGravity(Gravity.CENTER);root.setPadding(48,36,48,36);root.setBackgroundColor(0xff101827);TextView heading=new TextView(this);heading.setText("ALARM");heading.setTextColor(0xfff6c85f);heading.setTextSize(18);heading.setGravity(Gravity.CENTER);root.addView(heading,new LinearLayout.LayoutParams(-1,54));ScrollView scroll=new ScrollView(this);list=new LinearLayout(this);list.setOrientation(LinearLayout.VERTICAL);scroll.addView(list);root.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));setContentView(root);}

  private void refresh(){if(store==null||list==null)return;ArrayList<ClockAlarm> alarms=store.ringing();if(alarms.size()==0){ringSignature=null;list.removeAllViews();stopService(new android.content.Intent(this,ClockAlarmService.class));finish();return;}StringBuilder signature=new StringBuilder();for(ClockAlarm a:alarms)signature.append(a.id).append('|').append(a.label).append('|').append(a.hour).append(':').append(a.minute).append('|').append(a.snoozeMinutes).append(';');if(signature.toString().equals(ringSignature))return;ringSignature=signature.toString();list.removeAllViews();startService(new android.content.Intent(this,ClockAlarmService.class));for(final ClockAlarm alarm:alarms){LinearLayout card=new LinearLayout(this);card.setGravity(Gravity.CENTER_VERTICAL);card.setPadding(20,14,20,14);card.setBackgroundColor(0xff202d40);LinearLayout.LayoutParams cp=new LinearLayout.LayoutParams(-1,104);cp.bottomMargin=12;list.addView(card,cp);LinearLayout labels=new LinearLayout(this);labels.setOrientation(LinearLayout.VERTICAL);TextView label=new TextView(this);label.setText(alarm.label.length()==0?"Alarm":alarm.label);label.setTextColor(Color.WHITE);label.setTextSize(24);TextView time=new TextView(this);time.setText(formatTime(alarm.hour,alarm.minute));time.setTextColor(0xffb8c6d9);time.setTextSize(17);labels.addView(label);labels.addView(time);card.addView(labels,new LinearLayout.LayoutParams(0,-2,1));Button snooze=button("Snooze · "+alarm.snoozeMinutes+" min");card.addView(snooze,new LinearLayout.LayoutParams(210,70));snooze.setOnClickListener(v->{store.snooze(alarm.id);refresh();});Button dismiss=button("Dismiss");LinearLayout.LayoutParams dp=new LinearLayout.LayoutParams(155,70);dp.leftMargin=10;card.addView(dismiss,dp);dismiss.setOnClickListener(v->{store.dismiss(alarm.id);refresh();});}
    TextView hint=new TextView(this);hint.setText("OK to snooze or dismiss · alarms remain saved across restart");hint.setTextColor(0xff9eabc0);hint.setTextSize(15);hint.setGravity(Gravity.CENTER);LinearLayout.LayoutParams hp=new LinearLayout.LayoutParams(-1,50);hp.topMargin=8;list.addView(hint,hp);}

  private Button button(String text){Button button=new Button(this);button.setText(text);button.setTextSize(17);button.setFocusable(true);return button;}
  private void syncService(){if(store!=null&&!store.ringing().isEmpty())startService(new android.content.Intent(this,ClockAlarmService.class));}
  private String formatTime(int hour,int minute){int h=hour%12;if(h==0)h=12;return String.format(Locale.US,"%d:%02d %s",h,minute,hour<12?"AM":"PM");}
  @Override public void onBackPressed(){/* Alarm audio can only stop after explicit Snooze or Dismiss. */}
}
