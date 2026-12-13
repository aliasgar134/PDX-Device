package com.alios.launcher;
import android.service.dreams.DreamService;
import android.widget.TextView;
import android.graphics.Color;
import android.view.Gravity;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
public final class AmbientDream extends DreamService {
 private TextView clock; private final android.os.Handler handler=new android.os.Handler();
 private final SimpleDateFormat clockFmt=new SimpleDateFormat("h:mm a\nEEEE, d MMMM",Locale.getDefault());
 private final Runnable tick=new Runnable(){public void run(){if(clock!=null){clock.setText(clockFmt.format(new Date()));handler.postDelayed(this,60000-System.currentTimeMillis()%60000);}}};
 @Override public void onAttachedToWindow(){super.onAttachedToWindow();clockFmt.setTimeZone(java.util.TimeZone.getTimeZone("Asia/Kolkata"));setInteractive(false);setFullscreen(true);clock=new TextView(this);clock.setGravity(Gravity.CENTER);clock.setTextColor(Color.WHITE);clock.setTextSize(72);clock.setBackgroundColor(0xff0b1422);setContentView(clock);tick.run();}
 @Override public void onDetachedFromWindow(){handler.removeCallbacks(tick);super.onDetachedFromWindow();}
}
