package com.alios.launcher;

import android.app.Activity;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.method.ScrollingMovementMethod;
import android.text.style.ForegroundColorSpan;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.util.ArrayList;

/**
 * AliOS Terminal: a root console plus a small script editor, made for a TV.
 * Type with the phone's Keyboard tab (or the on-screen keys); commands run
 * through su with the Android environment filled in.
 */
public class TerminalActivity extends Activity {
  private static final int BG = 0xFF070C13;
  private static final int PANEL = 0xFF111B28;
  private static final int EDGE = 0xFF223349;
  private static final int FG = 0xFFDCE7F5;
  private static final int DIM = 0xFF8BA0B9;
  private static final int GREEN = 0xFF7EE787;
  private static final int BLUE = 0xFF8AB4FF;
  private static final int RED = 0xFFFFA198;

  private final Handler ui = new Handler(Looper.getMainLooper());
  private final SpannableStringBuilder buffer = new SpannableStringBuilder();
  private final ArrayList<String> history = new ArrayList<String>();

  private TextView out, status, consoleBtn, editorBtn;
  private EditText input, pathBox, editor;
  private ScrollView scroll;
  private LinearLayout consolePane, editorPane;
  private boolean busy;

  @Override protected void onCreate(Bundle b) {
    super.onCreate(b);
    getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    getWindow().setFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN, WindowManager.LayoutParams.FLAG_FULLSCREEN);
    getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN);
    build();
    welcome();
  }

  // ── layout ──────────────────────────────────────────────────────────────
  private void build() {
    LinearLayout root = new LinearLayout(this);
    root.setOrientation(LinearLayout.VERTICAL);
    root.setBackgroundColor(BG);
    root.setPadding(dp(26), dp(16), dp(26), dp(14));
    setContentView(root);

    LinearLayout head = new LinearLayout(this);
    head.setOrientation(LinearLayout.HORIZONTAL);
    head.setGravity(Gravity.CENTER_VERTICAL);
    TextView title = label("Terminal", 22, FG, true);
    head.addView(title, new LinearLayout.LayoutParams(0, -2, 1f));
    status = label("root@alios", 12, DIM, false);
    head.addView(status, new LinearLayout.LayoutParams(-2, -2));
    root.addView(head, new LinearLayout.LayoutParams(-1, dp(34)));

    TextView sub = label("Type with the phone's Keyboard tab \u00B7 Enter runs the command", 12, DIM, false);
    root.addView(sub, new LinearLayout.LayoutParams(-1, dp(24)));

    LinearLayout seg = new LinearLayout(this);
    seg.setOrientation(LinearLayout.HORIZONTAL);
    consoleBtn = chip("Console", true);
    editorBtn = chip("Editor", false);
    consoleBtn.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { showPane(0); } });
    editorBtn.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { showPane(1); } });
    LinearLayout.LayoutParams sp1 = new LinearLayout.LayoutParams(0, dp(40), 1f); sp1.rightMargin = dp(5);
    LinearLayout.LayoutParams sp2 = new LinearLayout.LayoutParams(0, dp(40), 1f); sp2.leftMargin = dp(5);
    seg.addView(consoleBtn, sp1);
    seg.addView(editorBtn, sp2);
    LinearLayout.LayoutParams segp = new LinearLayout.LayoutParams(-1, dp(44));
    segp.topMargin = dp(8);
    root.addView(seg, segp);

    buildConsole();
    root.addView(consolePane, new LinearLayout.LayoutParams(-1, 0, 1f));

    buildEditor();
    root.addView(editorPane, new LinearLayout.LayoutParams(-1, 0, 1f));
    showPane(0);
  }

  private void buildConsole() {
    consolePane = new LinearLayout(this);
    consolePane.setOrientation(LinearLayout.VERTICAL);

    scroll = new ScrollView(this);
    scroll.setBackground(bg(PANEL, 12, EDGE));
    scroll.setPadding(dp(12), dp(10), dp(12), dp(10));
    scroll.setClipToPadding(false);
    out = label("", 13, FG, false);
    out.setTypeface(Typeface.MONOSPACE);
    out.setTextIsSelectable(true);
    out.setLineSpacing(dp(3), 1f);
    out.setMovementMethod(new ScrollingMovementMethod());
    scroll.addView(out, new LinearLayout.LayoutParams(-1, -2));
    LinearLayout.LayoutParams scp = new LinearLayout.LayoutParams(-1, 0, 1f);
    scp.topMargin = dp(8);
    consolePane.addView(scroll, scp);

    HorizontalScrollView hs = new HorizontalScrollView(this);
    hs.setHorizontalScrollBarEnabled(false);
    LinearLayout chips = new LinearLayout(this);
    chips.setOrientation(LinearLayout.HORIZONTAL);
    String[] quick = {"ls /sdcard", "df -h", "ps", "top -n 1", "getprop", "logcat -d -t 60", "pm list packages", "clear"};
    for (int i = 0; i < quick.length; i++) {
      final String q = quick[i];
      TextView c = chip(q, false);
      c.setTextSize(12);
      LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, dp(34));
      lp.rightMargin = dp(6);
      chips.addView(c, lp);
      c.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { run(q); } });
    }
    hs.addView(chips);
    LinearLayout.LayoutParams hsp = new LinearLayout.LayoutParams(-1, dp(42));
    hsp.topMargin = dp(8);
    consolePane.addView(hs, hsp);

    LinearLayout row = new LinearLayout(this);
    row.setOrientation(LinearLayout.HORIZONTAL);
    row.setGravity(Gravity.CENTER_VERTICAL);
    TextView prompt = label("$", 17, GREEN, true);
    prompt.setTypeface(Typeface.MONOSPACE);
    row.addView(prompt, new LinearLayout.LayoutParams(dp(20), -2));

    input = new EditText(this);
    input.setHint("command\u2026");
    input.setHintTextColor(DIM);
    input.setTextColor(FG);
    input.setTypeface(Typeface.MONOSPACE);
    input.setTextSize(15);
    input.setSingleLine(true);
    input.setBackground(bg(PANEL, 11, EDGE));
    input.setPadding(dp(14), dp(4), dp(14), dp(4));
    input.setImeOptions(EditorInfo.IME_ACTION_DONE);
    input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
    input.setOnEditorActionListener(new TextView.OnEditorActionListener() {
      public boolean onEditorAction(TextView v, int action, KeyEvent e) {
        run(input.getText().toString());
        return true;
      }
    });
    input.setOnKeyListener(new View.OnKeyListener() {
      public boolean onKey(View v, int code, KeyEvent e) {
        if ((code == KeyEvent.KEYCODE_ENTER || code == KeyEvent.KEYCODE_DPAD_CENTER) && e.getAction() == KeyEvent.ACTION_DOWN) {
          run(input.getText().toString());
          return true;
        }
        return false;
      }
    });
    LinearLayout.LayoutParams ip = new LinearLayout.LayoutParams(0, dp(46), 1f);
    ip.rightMargin = dp(8);
    row.addView(input, ip);

    TextView runBtn = chip("Run", true);
    row.addView(runBtn, new LinearLayout.LayoutParams(dp(96), dp(46)));
    runBtn.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { run(input.getText().toString()); } });
    LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(-1, dp(52));
    rp.topMargin = dp(8);
    consolePane.addView(row, rp);
  }

  private void buildEditor() {
    editorPane = new LinearLayout(this);
    editorPane.setOrientation(LinearLayout.VERTICAL);
    editorPane.setVisibility(View.GONE);

    LinearLayout prow = new LinearLayout(this);
    prow.setOrientation(LinearLayout.HORIZONTAL);
    prow.setGravity(Gravity.CENTER_VERTICAL);
    pathBox = new EditText(this);
    pathBox.setText("/sdcard/alios/script.sh");
    pathBox.setTextColor(FG);
    pathBox.setTypeface(Typeface.MONOSPACE);
    pathBox.setTextSize(13);
    pathBox.setSingleLine(true);
    pathBox.setBackground(bg(PANEL, 11, EDGE));
    pathBox.setPadding(dp(12), dp(4), dp(12), dp(4));
    pathBox.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
    LinearLayout.LayoutParams pp = new LinearLayout.LayoutParams(0, dp(42), 1f);
    pp.rightMargin = dp(6);
    prow.addView(pathBox, pp);

    TextView load = chip("Load", false);
    TextView save = chip("Save", false);
    LinearLayout.LayoutParams lb = new LinearLayout.LayoutParams(dp(80), dp(42)); lb.rightMargin = dp(6);
    LinearLayout.LayoutParams sb = new LinearLayout.LayoutParams(dp(80), dp(42));
    prow.addView(load, lb);
    prow.addView(save, sb);
    load.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { loadFile(); } });
    save.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { saveFile(); } });
    LinearLayout.LayoutParams prp = new LinearLayout.LayoutParams(-1, dp(44));
    prp.topMargin = dp(8);
    editorPane.addView(prow, prp);

    editor = new EditText(this);
    editor.setGravity(Gravity.TOP | Gravity.START);
    editor.setTypeface(Typeface.MONOSPACE);
    editor.setTextSize(14);
    editor.setTextColor(FG);
    editor.setBackground(bg(PANEL, 12, EDGE));
    editor.setPadding(dp(14), dp(10), dp(14), dp(10));
    editor.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
    editor.setHorizontallyScrolling(false);
    editor.setHint("# write a script, save it, then Run file\n# for example:\n#   echo hello from AliOS\n#   getprop ro.product.model\n");
    editor.setHintTextColor(0x668BA0B9);
    LinearLayout.LayoutParams ep = new LinearLayout.LayoutParams(-1, 0, 1f);
    ep.topMargin = dp(8);
    editorPane.addView(editor, ep);

    LinearLayout brow = new LinearLayout(this);
    brow.setOrientation(LinearLayout.HORIZONTAL);
    TextView runFile = chip("Run file", true);
    TextView toConsole = chip("Back to console", false);
    LinearLayout.LayoutParams rb = new LinearLayout.LayoutParams(0, dp(46), 1f); rb.rightMargin = dp(6);
    LinearLayout.LayoutParams cb = new LinearLayout.LayoutParams(0, dp(46), 1f); cb.leftMargin = dp(6);
    brow.addView(runFile, rb);
    brow.addView(toConsole, cb);
    runFile.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { runFile(); } });
    toConsole.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { showPane(0); } });
    LinearLayout.LayoutParams brp = new LinearLayout.LayoutParams(-1, dp(50));
    brp.topMargin = dp(8);
    editorPane.addView(brow, brp);
  }

  private void showPane(int i) {
    if (consolePane == null || editorPane == null) return;
    consolePane.setVisibility(i == 0 ? View.VISIBLE : View.GONE);
    editorPane.setVisibility(i == 1 ? View.VISIBLE : View.GONE);
    styleChip(consoleBtn, i == 0);
    styleChip(editorBtn, i == 1);
    if (i == 0 && input != null) input.requestFocus();
  }

  // ── console ─────────────────────────────────────────────────────────────
  private void welcome() {
    append("AliOS Terminal " + version() + "\n", BLUE);
    append("root shell over su \u00B7 Enter runs \u00B7 Back leaves\n\n", DIM);
  }

  private void run(String raw) {
    final String cmd = raw == null ? "" : raw.trim();
    if (cmd.length() == 0) return;
    if ("clear".equals(cmd)) { buffer.clear(); out.setText(""); return; }
    if ("exit".equals(cmd)) { finish(); return; }
    if (busy) { toast("A command is still running"); return; }
    busy = true;
    if (history.size() == 0 || !history.get(history.size() - 1).equals(cmd)) history.add(cmd);
    status.setText("running\u2026");
    append("$ " + cmd + "\n", GREEN);
    input.setText("");
    new Thread(new Runnable() {
      public void run() {
        final String res = exec(cmd);
        ui.post(new Runnable() {
          public void run() {
            append(res, FG);
            busy = false;
            status.setText("root@alios");
            scroll.post(new Runnable() { public void run() { scroll.fullScroll(View.FOCUS_DOWN); } });
          }
        });
      }
    }).start();
  }

  private String exec(String cmd) {
    StringBuilder sb = new StringBuilder();
    try {
      String full = "export PATH=/sbin:/system/sbin:/system/bin:/system/xbin:$PATH; "
        + "export ANDROID_ROOT=/system; export ANDROID_DATA=/data; "
        + "cd /sdcard 2>/dev/null; " + cmd + " 2>&1";
      final Process p = Runtime.getRuntime().exec(new String[]{"su", "-c", full});
      ui.postDelayed(new Runnable() { public void run() { try { p.destroy(); } catch (Throwable ignored) { } } }, 30000);
      BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream()));
      String line;
      int n = 0;
      while ((line = r.readLine()) != null) {
        if (++n > 3000) { sb.append("\u2026 output truncated\n"); break; }
        sb.append(line).append('\n');
      }
      r.close();
      int code = p.waitFor();
      if (code != 0) sb.append("[exit ").append(code).append("]\n");
    } catch (Throwable t) {
      sb.append("\u2717 ").append(t.toString()).append('\n');
    }
    if (sb.length() == 0) sb.append("(no output)\n");
    return sb.toString();
  }

  private void append(String s, int color) {
    int start = buffer.length();
    buffer.append(s);
    buffer.setSpan(new ForegroundColorSpan(color), start, buffer.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
    if (buffer.length() > 180000) buffer.delete(0, buffer.length() - 140000);
    out.setText(buffer);
  }

  // ── editor ──────────────────────────────────────────────────────────────
  private void loadFile() {
    String p = pathBox.getText().toString().trim();
    try {
      File f = new File(p);
      if (!f.exists()) { toast("No such file"); return; }
      if (f.length() > 400000) { toast("File is too large to edit"); return; }
      byte[] data = new byte[(int) f.length()];
      FileInputStream in = new FileInputStream(f);
      int off = 0;
      while (off < data.length) {
        int got = in.read(data, off, data.length - off);
        if (got < 0) break;
        off += got;
      }
      in.close();
      editor.setText(new String(data, "UTF-8"));
      status.setText(f.getName() + " \u00B7 " + data.length + " B");
      showPane(1);
    } catch (Throwable t) { toast("Load failed: " + t.getMessage()); }
  }

  private void saveFile() {
    String p = pathBox.getText().toString().trim();
    try {
      File f = new File(p);
      File dir = f.getParentFile();
      if (dir != null && !dir.exists()) dir.mkdirs();
      FileOutputStream o = new FileOutputStream(f);
      o.write(editor.getText().toString().getBytes("UTF-8"));
      o.close();
      toast("Saved " + p);
      status.setText("saved");
    } catch (Throwable t) { toast("Save failed: " + t.getMessage()); }
  }

  private void runFile() {
    saveFile();
    showPane(0);
    run("sh " + pathBox.getText().toString().trim());
  }

  // ── styling helpers ─────────────────────────────────────────────────────
  private String version() {
    try { return getPackageManager().getPackageInfo(getPackageName(), 0).versionName; }
    catch (Throwable t) { return "0.8"; }
  }

  private float d() { return getResources().getDisplayMetrics().density; }
  private int dp(float v) { return (int) (v * d() + 0.5f); }

  private TextView label(String s, float sp, int color, boolean medium) {
    TextView t = new TextView(this);
    t.setText(s);
    t.setTextSize(sp);
    t.setTextColor(color);
    t.setTypeface(Typeface.create("sans-serif" + (medium ? "-medium" : ""), Typeface.NORMAL));
    t.setIncludeFontPadding(false);
    return t;
  }

  private GradientDrawable bg(int fill, float radius, int stroke) {
    GradientDrawable g = new GradientDrawable();
    g.setColor(fill);
    g.setCornerRadius(dp(radius));
    if (stroke != 0) g.setStroke(dp(1), stroke);
    return g;
  }

  private TextView chip(String s, boolean accent) {
    TextView t = label(s, 13, accent ? 0xFF0B1420 : FG, accent);
    t.setGravity(Gravity.CENTER);
    t.setPadding(dp(12), 0, dp(12), 0);
    t.setFocusable(true);
    t.setClickable(true);
    StateListDrawable sl = new StateListDrawable();
    sl.addState(new int[]{android.R.attr.state_focused}, bg(0xFF26405F, 10, BLUE));
    sl.addState(new int[]{}, bg(accent ? BLUE : PANEL, 10, accent ? 0 : EDGE));
    t.setBackground(sl);
    return t;
  }

  private void styleChip(TextView t, boolean on) {
    if (t == null) return;
    GradientDrawable g = bg(on ? BLUE : PANEL, 10, on ? 0 : EDGE);
    t.setBackground(g);
    t.setTextColor(on ? 0xFF0B1420 : FG);
  }

  private void toast(String s) {
    Toast.makeText(this, s, Toast.LENGTH_SHORT).show();
  }
}
