package com.alios.bridge;

import android.app.Activity;
import android.graphics.Color;
import android.os.Bundle;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * AliOS Bridge: a tiny recovery app.
 *  - restarts adbd (fixes the wedged adb daemon after standby)
 *  - intentionally exposes no LAN command server (root shell remains on-screen only)
 *  - can reboot the box
 * No adb required to operate it: recovery controls are on-screen.
 */
public class MainActivity extends Activity {
  private TextView log;
  private final ExecutorService pool = Executors.newCachedThreadPool();

  @Override protected void onCreate(Bundle b) {
    super.onCreate(b);
    LinearLayout root = new LinearLayout(this);
    root.setOrientation(LinearLayout.VERTICAL);
    root.setBackgroundColor(Color.rgb(5, 11, 19));

    LinearLayout bar1 = new LinearLayout(this);
    bar1.setOrientation(LinearLayout.HORIZONTAL);
    bar1.addView(btn("Fix ADB", new Runnable() { public void run() {
      pool.execute(new Runnable() { public void run() {
        say("fix adb: " + sh("setprop service.adb.tcp.port 5555; stop adbd; sleep 1; start adbd; sleep 2; getprop service.adb.tcp.port"));
        say("adbd procs: " + sh("ps | grep adbd | grep -v grep"));
      }});
    }}));
    bar1.addView(btn("Reboot", new Runnable() { public void run() {
      pool.execute(new Runnable() { public void run() { say("rebooting: " + sh("reboot")); }});
    }}));
    bar1.addView(btn("Root + env", new Runnable() { public void run() {
      pool.execute(new Runnable() { public void run() {
        say("id: " + sh("id"));
        say("PATH: " + sh("echo $PATH"));
        say("ANDROID_ROOT: [" + sh("echo $ANDROID_ROOT") + "]  ANDROID_DATA: [" + sh("echo $ANDROID_DATA") + "]");
      }});
    }}));
    bar1.addView(btn("Test pm", new Runnable() { public void run() {
      pool.execute(new Runnable() { public void run() {
        say("pm plain: " + sh("/system/bin/pm install -r -d /data/local/tmp/alios-update.apk"));
        say("pm env: " + sh("ANDROID_ROOT=/system ANDROID_DATA=/data /system/bin/pm install -r -d /data/local/tmp/alios-update.apk"));
        say("am test: " + sh("ANDROID_ROOT=/system ANDROID_DATA=/data /system/bin/am start -n com.alios.launcher/.MainActivity"));
      }});
    }}));
    root.addView(bar1, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

    ScrollView sc = new ScrollView(this);
    log = new TextView(this);
    log.setTextSize(13f);
    log.setTextColor(0xFFD9E6F5);
    log.setPadding(26, 18, 26, 18);
    sc.addView(log, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
    root.addView(sc, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
    setContentView(root);

    say("AliOS Bridge 0.1 - " + getPackageName());
    pool.execute(new Runnable() { public void run() {
      say("id: " + sh("id"));
      say("LAN command service disabled; use the on-screen recovery controls.");
    }});
  }

  private Button btn(String label, final Runnable action) {
    Button b = new Button(this);
    b.setText(label);
    b.setTextSize(12f);
    b.setPadding(6, 2, 6, 2);
    b.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { action.run(); } });
    return b;
  }

  private void say(final String s) {
    runOnUiThread(new Runnable() { public void run() {
      log.append("- " + s + "\n");
    }});
  }

  /** Runs a command as root, merging stdout and stderr. */
  private String sh(String cmd) {
    Process p = null;
    try {
      p = Runtime.getRuntime().exec(new String[] { "su", "-c", cmd });
      final ByteArrayOutputStream buf = new ByteArrayOutputStream();
      final InputStream out = p.getInputStream(), err = p.getErrorStream();
      Thread t1 = drain(out, buf), t2 = drain(err, buf);
      int rc = p.waitFor();
      t1.join(2000); t2.join(2000);
      String s = buf.toString("UTF-8").trim();
      return "rc=" + rc + (s.length() > 0 ? " " + s : " (no output)");
    } catch (Throwable t) {
      return "error: " + t;
    } finally {
      if (p != null) { try { p.destroy(); } catch (Throwable ignored) {} }
    }
  }

  private Thread drain(final InputStream in, final ByteArrayOutputStream buf) {
    Thread t = new Thread(new Runnable() { public void run() {
      try {
        byte[] b = new byte[4096];
        int n;
        while ((n = in.read(b)) > 0) { synchronized (buf) { buf.write(b, 0, n); } }
      } catch (Throwable ignored) {}
    }});
    t.setDaemon(true);
    t.start();
    return t;
  }


}
