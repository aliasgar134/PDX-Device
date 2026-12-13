package com.ali.remote;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ContentResolver;
import android.content.Context;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.provider.ContactsContract;
import android.provider.OpenableColumns;
import android.speech.RecognizerIntent;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * AliRemote — phone remote for the Jio box (Ali Launcher).
 * OLED black + frosted cards, thumb-zone controls.
 * Talks plain HTTP to the box control server (jio-device/agent/control_server.py
 * on the STB, port 8765), which drives the TV over its own local adb.
 * Tabs: Remote (touchpad/D-pad/gamepad + keyboard/voice) ·
 * Media (health, apps, sideload, file drop, cast, screen view) ·
 * Jarvis (voice -> WhatsApp compose / TV text / SmartTube play).
 */
public class MainActivity extends Activity {

    private static final int C_BG = Color.parseColor("#070B14");
    private static final int C_CARD = Color.parseColor("#FF111927");
    private static final int C_CARD2 = Color.parseColor("#FF1B2638");
    private static final int C_STROKE = Color.parseColor("#1FFFFFFF");
    private static final int C_TEXT = Color.parseColor("#F2F5FA");
    private static final int C_SUB = Color.parseColor("#93A3BB");
    private static final int C_ACCENT = Color.parseColor("#86C5FF");
    private static final int C_BLUE = Color.parseColor("#2F6BEA");

    private static final int REQ_SPEECH = 2001;
    private static final int REQ_PERM_MIC = 2002;
    private static final int REQ_PERM_CONTACTS = 2003;
    private static final int REQ_PICK_APK = 1001;
    private static final int REQ_PICK_FILE = 1002;
    private static final int TV_W = 1920, TV_H = 1080;

    private final ExecutorService bg = Executors.newSingleThreadExecutor();
    private final ExecutorService reads = Executors.newFixedThreadPool(3);
    private boolean shotBusy;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private SharedPreferences prefs;
    private Vibrator vibrator;

    private View remotePage, mediaPage, jarvisPage;
    private final TextView[] tabBtns = new TextView[3];
    private int currentTab = 0;

    private TextView island;
    private ImageView shotView;
    private TextView shotState;
    private boolean liveView = false;
    private TouchpadView touchpad;
    private LinearLayout dpadBox, gamepadBox;
    private StickView stickL;
    private long lastStickSend = 0;
    private EditText tvText;

    private EditText ipField, portField, castUrl;
    private TextView healthText, serverState, appsState;
    private LinearLayout appsList;
    private TextView uploadState;

    private TextView jarvisTranscript, jarvisResult, listenToggle;
    private EditText jarvisCmd;
    private boolean listenOn = false;
    private boolean pendingOneShot = false;

    private final BroadcastReceiver jarvisStateReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context ctx, Intent intent) {
            String state = intent.getStringExtra("state");
            String text = intent.getStringExtra("text");
            if (text == null) return;
            if ("heard".equals(state) && jarvisTranscript != null) {
                Motion.type(jarvisTranscript, text);
            } else if (jarvisResult != null) {
                Motion.type(jarvisResult, text);
            }
            updateListenToggle();
        }
    };

    private final Runnable liveRunnable = new Runnable() {
        @Override public void run() {
            if (!liveView || currentTab != 0) return;
            fetchScreenshot();
            ui.postDelayed(this, 2500);
        }
    };

    // ------------------------------------------------------------------ setup

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = getSharedPreferences("ali_remote", MODE_PRIVATE);
        vibrator = (Vibrator) getSystemService(VIBRATOR_SERVICE);
        // Opt-in: holding the mic all day should be the owner's choice.
        listenOn = prefs.getBoolean("alwaysListen", false);
        try {
            IntentFilter f = new IntentFilter(JarvisListenService.ACTION_STATE);
            if (Build.VERSION.SDK_INT >= 33) {
                registerReceiver(jarvisStateReceiver, f, RECEIVER_NOT_EXPORTED);
            } else {
                registerReceiver(jarvisStateReceiver, f);
            }
        } catch (Exception ignored) {
        }

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackground(new Motion.Aurora(C_BG));
        getWindow().setStatusBarColor(Color.parseColor("#13213A"));
        getWindow().setNavigationBarColor(C_BG);

        FrameLayout pages = new FrameLayout(this);
        pages.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        remotePage = buildRemotePage();
        mediaPage = buildMediaPage();
        jarvisPage = buildJarvisPage();
        pages.addView(remotePage);
        pages.addView(mediaPage);
        pages.addView(jarvisPage);
        root.addView(pages);
        Motion.fonts(root);

        // sliding tab indicator
        final View pill = new View(this);
        pill.setBackground(cardBg(C_ACCENT, 3, 0));
        root.addView(pill, new LinearLayout.LayoutParams(dp(40), dp(4)));
        tabPill = pill;

        LinearLayout tabs = new LinearLayout(this);
        tabs.setOrientation(LinearLayout.HORIZONTAL);
        tabs.setBackgroundColor(C_CARD2);
        String[] names = {"Remote", "Media", "Jarvis"};
        for (int i = 0; i < 3; i++) {
            final int idx = i;
            TextView t = btn(names[i], C_CARD2);
            t.setLayoutParams(new LinearLayout.LayoutParams(0, dp(56), 1f));
            t.setOnClickListener(v -> switchTab(idx));
            tabBtns[i] = t;
            tabs.addView(t);
        }
        root.addView(tabs);
        setContentView(root);
        switchTab(0);
        handleIntent(getIntent());
        refreshStatus();
    }

    @Override
    protected void onResume() {
        super.onResume();
        // Hands-free: if enabled and mic granted, (re)start the listener.
        if (listenOn && checkSelfPermission(Manifest.permission.RECORD_AUDIO)
                == PackageManager.PERMISSION_GRANTED) {
            startListenService();
        }
        updateListenToggle();
        ui.removeCallbacks(statusLoop);
        ui.post(statusLoop); // keep the status pill truthful
    }

    @Override
    protected void onPause() {
        super.onPause();
        stopLive();
        ui.removeCallbacks(statusLoop);
    }

    private void startListenService() {
        try {
            Intent i = new Intent(this, JarvisListenService.class);
            if (Build.VERSION.SDK_INT >= 26) startForegroundService(i);
            else startService(i);
        } catch (Exception e) {
            toast("Listen start failed: " + e.getMessage());
        }
        updateListenToggle();
        ui.removeCallbacks(statusLoop);
        ui.post(statusLoop); // keep the status pill truthful
    }

    private void stopListenService() {
        try {
            stopService(new Intent(this, JarvisListenService.class));
        } catch (Exception ignored) {
        }
        updateListenToggle();
        ui.removeCallbacks(statusLoop);
        ui.post(statusLoop); // keep the status pill truthful
    }

    private boolean isListenRunning() {
        try {
            android.app.ActivityManager am =
                    (android.app.ActivityManager) getSystemService(ACTIVITY_SERVICE);
            for (android.app.ActivityManager.RunningServiceInfo s : am.getRunningServices(30)) {
                if (s.service.getClassName().equals(JarvisListenService.class.getName())) return true;
            }
        } catch (Exception ignored) {
        }
        return false;
    }

    private void updateListenToggle() {
        if (listenToggle == null) return;
        boolean running = isListenRunning();
        listenToggle.setText(running
                ? "● Always listening — tap to stop"
                : (listenOn ? "○ Always listen — tap to start" : "○ Always listen — OFF"));
        listenToggle.setTextColor(running ? C_ACCENT : C_TEXT);
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleIntent(intent);
    }

    private void handleIntent(Intent intent) {
        if (intent == null) return;
        String text = intent.getStringExtra(Intent.EXTRA_TEXT);
        if (text == null || text.trim().isEmpty()) return;
        text = text.trim();
        if (text.startsWith("http://") || text.startsWith("https://")) {
            if (castUrl != null) castUrl.setText(text);
            switchTab(1);
            toast("Link ready — tap Send to TV");
        } else {
            if (jarvisTranscript != null) Motion.type(jarvisTranscript, text);
            switchTab(2);
            toast("Shared text received in Jarvis tab");
        }
    }

    private int dp(float v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }

    private GradientDrawable cardBg(int fill, int radiusDp, int strokePx) {
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.RECTANGLE);
        d.setCornerRadius(dp(radiusDp));
        // soft top-lit surface
        d.setOrientation(GradientDrawable.Orientation.TOP_BOTTOM);
        d.setColors(new int[]{lift(fill), fill});
        if (strokePx > 0) d.setStroke(dp(1), C_STROKE);
        return d;
    }

    private int lift(int c) {
        return Color.argb(Color.alpha(c), Math.min(255, Color.red(c) + 10),
                Math.min(255, Color.green(c) + 10), Math.min(255, Color.blue(c) + 12));
    }

    private TextView btn(String label, int fill) {
        TextView t = new TextView(this);
        t.setText(label);
        t.setTextColor(C_TEXT);
        t.setTextSize(16);
        t.setGravity(Gravity.CENTER);
        t.setPadding(dp(14), dp(13), dp(14), dp(13));
        t.setMinHeight(dp(50));
        t.setTypeface(android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL));
        t.setBackground(new android.graphics.drawable.RippleDrawable(
                android.content.res.ColorStateList.valueOf(0x4486C5FF), cardBg(fill, 18, 1), null));
        t.setClickable(true);
        Motion.press(t);
        return t;
    }

    private TextView section(String text) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextColor(C_TEXT);
        t.setTextSize(18);
        t.setTypeface(android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(24);
        lp.bottomMargin = dp(10);
        t.setLayoutParams(lp);
        return t;
    }

    private LinearLayout card() {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setBackground(cardBg(C_CARD, 24, 1));
        int p = dp(18);
        c.setPadding(p, p, p, p);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(12);
        c.setLayoutParams(lp);
        return c;
    }

    private LinearLayout rowOf(View... views) {
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.HORIZONTAL);
        for (View v : views) {
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            lp.rightMargin = dp(8);
            v.setLayoutParams(lp);
            r.addView(v);
        }
        return r;
    }

    private void haptic() {
        try {
            if (vibrator != null) vibrator.vibrate(VibrationEffect.createOneShot(12, VibrationEffect.DEFAULT_AMPLITUDE));
        } catch (Exception ignored) {
        }
    }

    private void toast(String msg) {
        ui.post(() -> Toast.makeText(MainActivity.this, msg, Toast.LENGTH_SHORT).show());
    }

    private View tabPill;

    private void switchTab(int idx) {
        currentTab = idx;
        remotePage.setVisibility(idx == 0 ? View.VISIBLE : View.GONE);
        mediaPage.setVisibility(idx == 1 ? View.VISIBLE : View.GONE);
        jarvisPage.setVisibility(idx == 2 ? View.VISIBLE : View.GONE);
        for (int i = 0; i < 3; i++) {
            tabBtns[i].setTextColor(i == idx ? C_ACCENT : C_SUB);
        }
        if (idx != 0) stopLive();
        final View shown = idx == 0 ? remotePage : idx == 1 ? mediaPage : jarvisPage;
        Motion.stagger(shown);
        tabPill.post(() -> {
            float w = ((View) tabPill.getParent()).getWidth() / 3f;
            tabPill.animate().translationX(w * idx + (w - tabPill.getWidth()) / 2f).setDuration(380)
                    .setInterpolator(new android.view.animation.OvershootInterpolator(1.1f)).start();
        });
    }

    // ------------------------------------------------------------------- http

    private String baseUrl() {
        String ip = prefs.getString("ip", "192.168.1.250");
        String port = prefs.getString("port", "8765");
        return "http://" + ip + ":" + port;
    }

    private interface Cb {
        void onResult(int code, byte[] body);
    }

    private void http(String method, String path, byte[] body, String ctype, Cb cb) {
        boolean command = path.matches("/(keyevent|tap|swipe|text|media|power|key|search|open|launch)\\b.*");
        (command ? bg : reads).execute(() -> {
            HttpURLConnection c = null;
            try {
                c = (HttpURLConnection) new URL(baseUrl() + path).openConnection();
                c.setRequestMethod(method);
                c.setConnectTimeout(5000);
                c.setReadTimeout(30000);
                if (body != null) {
                    c.setDoOutput(true);
                    if (ctype != null) c.setRequestProperty("Content-Type", ctype);
                    try (OutputStream os = c.getOutputStream()) {
                        os.write(body);
                    }
                }
                int code = c.getResponseCode();
                InputStream is = code >= 400 ? c.getErrorStream() : c.getInputStream();
                byte[] out = readAll(is);
                final int fc = code;
                ui.post(() -> cb.onResult(fc, out));
            } catch (Exception e) {
                ui.post(() -> cb.onResult(-1, ("ERR:" + e.getMessage()).getBytes(StandardCharsets.UTF_8)));
            } finally {
                if (c != null) c.disconnect();
            }
        });
    }

    private byte[] readAll(InputStream is) throws Exception {
        if (is == null) return new byte[0];
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        try (BufferedInputStream bis = new BufferedInputStream(is)) {
            while ((n = bis.read(buf)) > 0) bos.write(buf, 0, n);
        }
        return bos.toByteArray();
    }

    private String bodyStr(byte[] b) {
        return b == null ? "" : new String(b, StandardCharsets.UTF_8);
    }

    private void get(String path, Cb cb) {
        http("GET", path, null, null, cb);
    }

    private void keyevent(int code) {
        haptic();
        get("/keyevent?code=" + code, (c, b) -> { });
    }

    private void sendText(String text) {
        try {
            String enc = URLEncoder.encode(text, "UTF-8");
            get("/text?q=" + enc, (c, b) -> {
                if (c == 200) toast("Sent to TV");
                else toast("Send failed (" + c + ")");
            });
        } catch (Exception e) {
            toast("Encode failed");
        }
    }

    private void launchPkg(String pkg) {
        haptic();
        get("/launch?package=" + pkg, (c, b) -> {
            if (c != 200) toast("Launch failed: " + bodyStr(b));
        });
    }

    private final Runnable statusLoop = new Runnable() {
        @Override public void run() {
            refreshStatus();
            ui.postDelayed(this, 12000);
        }
    };

    private void showStatus(String text, String color) {
        if (island == null) return;
        island.setText(text);
        island.setTextColor(Color.parseColor(color));
    }

    private void refreshStatus() {
        get("/ping", (c, b) -> {
            if (c != 200) {
                showStatus("● Box unreachable", "#FF453A");
                return;
            }
            get("/nowplaying", (c2, b2) -> {
                String label = "";
                if (c2 == 200) {
                    try {
                        label = new JSONObject(bodyStr(b2)).optString("label", "");
                    } catch (Exception ignored) {
                    }
                }
                showStatus(label.isEmpty() ? "● Box online" : "▶ " + label, "#30D158");
            });
        });
    }

    /** Holding the button repeats the key, one request at a time. */
    private void holdRepeat(View v, int code) {
        v.setOnClickListener(x -> keyevent(code));
        v.setOnLongClickListener(x -> {
            final boolean[] busy = {false};
            ui.post(new Runnable() {
                @Override public void run() {
                    if (!x.isPressed()) return;
                    if (!busy[0]) {
                        busy[0] = true;
                        get("/keyevent?code=" + code, (c, b) -> busy[0] = false);
                    }
                    ui.postDelayed(this, 160);
                }
            });
            return true;
        });
    }

    private TextView liveButton;

    private void stopLive() {
        liveView = false;
        ui.removeCallbacks(liveRunnable);
        if (liveButton != null) {
            liveButton.setText("Live view");
            liveButton.setTextColor(C_TEXT);
        }
    }

    private void fetchScreenshot() {
        if (shotBusy) return;
        shotBusy = true;
        get("/screenshot", (c, b) -> {
            shotBusy = false;
            if (c == 200 && b != null && b.length > 0) {
                BitmapFactory.Options opts = new BitmapFactory.Options();
                opts.inSampleSize = 2;
                Bitmap bmp = BitmapFactory.decodeByteArray(b, 0, b.length, opts);
                if (bmp != null) {
                    shotView.setImageBitmap(bmp);
                    shotState.setText("Live TV screen · tap Refresh");
                }
            } else if (shotState != null) {
                shotState.setText("Screenshot failed (" + c + ") — box adb authorized?");
            }
        });
    }

    // --------------------------------------------------------------- remote page

    private View buildRemotePage() {
        ScrollView scroll = new ScrollView(this);
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        int p = dp(16);
        page.setPadding(p, dp(12), p, dp(24));
        scroll.addView(page);

        // Dynamic Island style pill
        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        TextView title = new TextView(this);
        title.setText("ALI REMOTE");
        title.setTextColor(C_TEXT);
        title.setTextSize(15);
        title.getPaint().setLetterSpacing(0.2f);
        int hour = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY);
        Motion.type(title, hour < 12 ? "Good morning" : hour < 17 ? "Good afternoon" : "Good evening");
        top.addView(title);
        island = new TextView(this);
        island.setText("● checking…");
        island.setTextColor(C_SUB);
        island.setTextSize(14);
        island.setGravity(Gravity.CENTER);
        island.setPadding(dp(16), dp(10), dp(16), dp(10));
        island.setBackground(cardBg(C_CARD2, 24, 1));
        Motion.popOnChange(island);
        LinearLayout.LayoutParams isl = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        isl.leftMargin = dp(16);
        island.setLayoutParams(isl);
        top.addView(island);
        page.addView(top);

        // Screenshot card
        page.addView(section("TV screen"));
        LinearLayout shotCard = card();
        shotView = new ImageView(this);
        shotView.setBackgroundColor(Color.BLACK);
        shotView.setScaleType(ImageView.ScaleType.FIT_CENTER);
        LinearLayout.LayoutParams shotLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(190));
        shotView.setLayoutParams(shotLp);
        shotCard.addView(shotView);
        shotState = new TextView(this);
        shotState.setText("Tap Refresh to see the TV");
        shotState.setTextColor(C_SUB);
        shotState.setTextSize(13);
        shotState.setPadding(0, dp(8), 0, 0);
        shotCard.addView(shotState);
        TextView refreshBtn = btn("Refresh screen", C_CARD2);
        final boolean[] liveOn = {false};
        refreshBtn.setOnClickListener(v -> {
            haptic();
            fetchScreenshot();
        });
        TextView liveBtn = btn("Live view", C_CARD2);
        liveBtn.setOnClickListener(v -> {
            haptic();
            liveView = !liveView;
            liveButton = liveBtn;
            ui.removeCallbacks(liveRunnable);
            liveBtn.setText(liveView ? "Live view ON" : "Live view");
            liveBtn.setTextColor(liveView ? C_ACCENT : C_TEXT);
            if (liveView) {
                fetchScreenshot();
                ui.postDelayed(liveRunnable, 2500);
            }
        });
        shotCard.addView(rowOf(refreshBtn, liveBtn));
        page.addView(shotCard);

        // Mode segmented: Touchpad | D-pad | Gamepad
        page.addView(section("Control mode"));
        TextView[] modeBtns = new TextView[3];
        LinearLayout modes = new LinearLayout(this);
        modes.setOrientation(LinearLayout.HORIZONTAL);
        String[] modeNames = {"Touchpad", "D-pad", "Gamepad"};
        for (int i = 0; i < 3; i++) {
            TextView b = btn(modeNames[i], C_CARD2);
            modeBtns[i] = b;
            final int idx = i;
            b.setOnClickListener(v -> {
                haptic();
                touchpad.setVisibility(idx == 0 ? View.VISIBLE : View.GONE);
                dpadBox.setVisibility(idx == 1 ? View.VISIBLE : View.GONE);
                gamepadBox.setVisibility(idx == 2 ? View.VISIBLE : View.GONE);
                for (int j = 0; j < 3; j++) modeBtns[j].setTextColor(j == idx ? C_ACCENT : C_TEXT);
            });
            modes.addView(b);
            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            blp.rightMargin = dp(8);
            b.setLayoutParams(blp);
        }
        page.addView(modes);

        // Touchpad
        touchpad = new TouchpadView(this);
        LinearLayout.LayoutParams tpLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(220));
        tpLp.topMargin = dp(12);
        touchpad.setLayoutParams(tpLp);
        touchpad.setBackground(cardBg(C_CARD, 20, 1));
        page.addView(touchpad);

        // D-pad + thumb-zone actions
        dpadBox = buildDpad();
        dpadBox.setVisibility(View.GONE);
        page.addView(dpadBox);

        // Gamepad
        gamepadBox = buildGamepad();
        gamepadBox.setVisibility(View.GONE);
        page.addView(gamepadBox);

        // Media transport
        page.addView(section("Playback"));
        TextView prev = btn("⏮", C_CARD2);
        TextView play = btn("▶❚❚", C_CARD2);
        TextView next = btn("⏭", C_CARD2);
        prev.setOnClickListener(v -> { haptic(); get("/media?code=88", (c, b) -> { }); });
        play.setOnClickListener(v -> { haptic(); get("/media?code=85", (c, b) -> { }); });
        next.setOnClickListener(v -> { haptic(); get("/media?code=87", (c, b) -> { }); });
        page.addView(rowOf(prev, play, next));

        // App shortcuts
        page.addView(section("Open app"));
        LinearLayout appsRow = new LinearLayout(this);
        appsRow.setOrientation(LinearLayout.HORIZONTAL);
        String[][] shortcuts = {
                {"SmartTube", "org.smarttube.stable"},
                {"DuckDuckGo", "com.duckduckgo.mobile.android"},
                {"Lemuroid", "com.swordfish.lemuroid"},
                {"Termux", "com.termux"},
                {"Projectivy", "com.spocky.projengmenu"},
        };
        for (String[] s : shortcuts) {
            TextView b = btn(s[0], C_CARD2);
            b.setTextSize(13);
            b.setOnClickListener(v -> launchPkg(s[1]));
            appsRow.addView(b);
            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            blp.rightMargin = dp(6);
            b.setLayoutParams(blp);
        }
        page.addView(appsRow);

        // Keyboard bridge
        page.addView(section("Type on TV"));
        tvText = new EditText(this);
        Motion.typeHints(tvText, "Search for a movie…", "Type a password for the TV…", "Paste a link, then Send");
        tvText.setHintTextColor(C_SUB);
        tvText.setTextColor(C_TEXT);
        tvText.setSingleLine(true);
        tvText.setBackground(cardBg(C_CARD, 16, 1));
        tvText.setPadding(dp(14), dp(12), dp(14), dp(12));
        page.addView(tvText);
        TextView micBtn = btn("🎤 Voice", C_CARD2);
        TextView pasteBtn = btn("Paste", C_CARD2);
        TextView sendBtn = btn("Send ➤", C_BLUE);
        micBtn.setOnClickListener(v -> startSpeech(tvText, false));
        pasteBtn.setOnClickListener(v -> {
            haptic();
            ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            ClipData cd = cm == null ? null : cm.getPrimaryClip();
            if (cd != null && cd.getItemCount() > 0) {
                CharSequence t = cd.getItemAt(0).coerceToText(this);
                if (t != null) tvText.setText(t.toString());
            }
        });
        sendBtn.setOnClickListener(v -> {
            haptic();
            String t = tvText.getText().toString().trim();
            if (!t.isEmpty()) sendText(t);
        });
        LinearLayout kbRow = rowOf(micBtn, pasteBtn, sendBtn);
        LinearLayout.LayoutParams kbLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        kbLp.topMargin = dp(10);
        kbRow.setLayoutParams(kbLp);
        page.addView(kbRow);

        modeBtns[0].setTextColor(C_ACCENT);
        return scroll;
    }

    private LinearLayout buildDpad() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams boxLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        boxLp.topMargin = dp(12);
        box.setLayoutParams(boxLp);

        LinearLayout cardBox = card();
        cardBox.addView(new DpadView(this, (code, done) ->
                get("/keyevent?code=" + code, (c, b) -> done.run())),
                new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT));
        box.addView(cardBox);

        TextView back = btn("Back", C_CARD2);
        TextView home = btn("⌂ Home", C_CARD2);
        TextView menu = btn("Menu", C_CARD2);
        back.setOnClickListener(v -> keyevent(4));
        home.setOnClickListener(v -> keyevent(3));
        menu.setOnClickListener(v -> keyevent(82));
        box.addView(rowOf(back, home, menu));

        TextView volDown = btn("Vol −", C_CARD2);
        TextView mute = btn("Mute", C_CARD2);
        TextView volUp = btn("Vol +", C_CARD2);
        holdRepeat(volDown, 25);
        holdRepeat(volUp, 24);
        mute.setOnClickListener(v -> keyevent(164));
        LinearLayout volRow = rowOf(volDown, mute, volUp);
        LinearLayout.LayoutParams volLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        volLp.topMargin = dp(10);
        volRow.setLayoutParams(volLp);
        box.addView(volRow);

        TextView wake = btn("⏻ Wake TV", C_CARD2);
        TextView sleep = btn("Sleep", C_CARD2);
        wake.setOnClickListener(v -> { haptic(); wakeLan(); get("/power?action=wake", (c, b) -> { }); });
        sleep.setOnClickListener(v -> { haptic(); get("/power?action=sleep", (c, b) -> { }); });
        LinearLayout powRow = rowOf(wake, sleep);
        LinearLayout.LayoutParams powLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        powLp.topMargin = dp(10);
        powRow.setLayoutParams(powLp);
        box.addView(powRow);
        return box;
    }

    private View emptySpace() {
        View v = new View(this);
        return v;
    }

    private LinearLayout buildGamepad() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams boxLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        boxLp.topMargin = dp(12);
        box.setLayoutParams(boxLp);
        LinearLayout cardBox = card();

        LinearLayout mid = new LinearLayout(this);
        mid.setOrientation(LinearLayout.HORIZONTAL);
        mid.setGravity(Gravity.CENTER_VERTICAL);

        stickL = new StickView(this);
        LinearLayout.LayoutParams stickLp = new LinearLayout.LayoutParams(dp(150), dp(150));
        stickL.setLayoutParams(stickLp);
        mid.addView(stickL);

        LinearLayout pad = new LinearLayout(this);
        pad.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams padLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        pad.setLayoutParams(padLp);
        TextView y = btn("Y", C_CARD2);
        TextView x = btn("X", C_CARD2);
        TextView a = btn("A", C_BLUE);
        TextView bBtn = btn("B", C_CARD2);
        holdRepeat(y, 19);
        holdRepeat(x, 21);
        a.setOnClickListener(v -> keyevent(66));
        bBtn.setOnClickListener(v -> keyevent(4));
        pad.addView(rowOf(emptySpace(), y, emptySpace()));
        pad.addView(rowOf(x, a, bBtn));
        mid.addView(pad);
        cardBox.addView(mid);

        TextView l1 = btn("L1 Vol−", C_CARD2);
        TextView start = btn("Start", C_CARD2);
        TextView r1 = btn("R1 Vol+", C_CARD2);
        holdRepeat(l1, 25);
        holdRepeat(r1, 24);
        start.setOnClickListener(v -> keyevent(82));
        LinearLayout shRow = rowOf(l1, start, r1);
        LinearLayout.LayoutParams shLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        shLp.topMargin = dp(10);
        shRow.setLayoutParams(shLp);
        cardBox.addView(shRow);

        TextView hint = new TextView(this);
        hint.setText("Left stick = navigation · A = OK · B = Back · shoulders = volume");
        hint.setTextColor(C_SUB);
        hint.setTextSize(12);
        hint.setPadding(0, dp(10), 0, 0);
        cardBox.addView(hint);
        box.addView(cardBox);
        return box;
    }

    private void onStickDir(int keycode) {
        long now = System.currentTimeMillis();
        if (now - lastStickSend < 350) return;
        lastStickSend = now;
        keyevent(keycode);
    }

    private void wakeLan() {
        bg.execute(() -> {
            try {
                String ip = prefs.getString("ip", "192.168.1.250");
                String prefix = ip.contains(".") ? ip.substring(0, ip.lastIndexOf('.')) : "192.168.1";
                byte[] mac = new byte[6];
                mac[0] = (byte) 0xFF; mac[1] = (byte) 0xFF; mac[2] = (byte) 0xFF;
                mac[3] = (byte) 0xFF; mac[4] = (byte) 0xFF; mac[5] = (byte) 0xFF;
                byte[] pkt = new byte[102];
                System.arraycopy(mac, 0, pkt, 0, 6);
                for (int i = 1; i <= 16; i++) System.arraycopy(mac, 0, pkt, i * 6, 6);
                DatagramSocket s = new DatagramSocket();
                s.setBroadcast(true);
                s.send(new DatagramPacket(pkt, pkt.length, InetAddress.getByName(prefix + ".255"), 9));
                s.close();
            } catch (Exception ignored) {
            }
        });
    }

    // --------------------------------------------------------------- media page

    private View buildMediaPage() {
        ScrollView scroll = new ScrollView(this);
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        int p = dp(16);
        page.setPadding(p, dp(12), p, dp(24));
        scroll.addView(page);

        page.addView(section("TV box server"));
        LinearLayout srv = card();
        ipField = new EditText(this);
        ipField.setText(prefs.getString("ip", "192.168.1.250"));
        ipField.setHint("Box IP");
        ipField.setHintTextColor(C_SUB);
        ipField.setTextColor(C_TEXT);
        portField = new EditText(this);
        portField.setText(prefs.getString("port", "8765"));
        portField.setHint("Port");
        portField.setHintTextColor(C_SUB);
        portField.setTextColor(C_TEXT);
        serverState = new TextView(this);
        serverState.setText("Server: not tested yet");
        serverState.setTextColor(C_SUB);
        serverState.setPadding(0, dp(8), 0, dp(8));
        srv.addView(ipField);
        srv.addView(portField);
        srv.addView(serverState);
        TextView saveBtn = btn("Save & test connection", C_BLUE);
        saveBtn.setOnClickListener(v -> {
            haptic();
            prefs.edit().putString("ip", ipField.getText().toString().trim())
                    .putString("port", portField.getText().toString().trim()).apply();
            get("/ping", (c, b) -> {
                serverState.setText(c == 200 ? "Server: online ✔" : "Server: unreachable (" + c + ") — same Wi-Fi?");
                serverState.setTextColor(c == 200 ? Color.parseColor("#30D158") : Color.parseColor("#FF453A"));
                refreshStatus();
            });
        });
        srv.addView(saveBtn);
        page.addView(srv);

        page.addView(section("System health"));
        LinearLayout health = card();
        healthText = new TextView(this);
        healthText.setText("Tap Refresh health");
        healthText.setTextColor(C_TEXT);
        healthText.setTextSize(15);
        health.addView(healthText);
        TextView cleanBtn = btn("Clean cache (2 GB trim)", C_CARD2);
        cleanBtn.setOnClickListener(v -> {
            haptic();
            get("/clean", (c, b) -> toast(c == 200 ? "Cache clean requested" : "Clean failed (" + c + ")"));
        });
        TextView healthBtn = btn("Refresh health", C_CARD2);
        healthBtn.setOnClickListener(v -> refreshHealth());
        health.addView(rowOf(healthBtn, cleanBtn));
        page.addView(health);

        page.addView(section("Apps on TV"));
        LinearLayout appsCard = card();
        appsState = new TextView(this);
        appsState.setText("Load the TV app list");
        appsState.setTextColor(C_SUB);
        appsCard.addView(appsState);
        appsList = new LinearLayout(this);
        appsList.setOrientation(LinearLayout.VERTICAL);
        appsCard.addView(appsList);
        TextView loadApps = btn("Load TV apps", C_BLUE);
        loadApps.setOnClickListener(v -> loadApps());
        appsCard.addView(loadApps);
        page.addView(appsCard);

        page.addView(section("Push to TV"));
        LinearLayout push = card();
        uploadState = new TextView(this);
        uploadState.setText("APK sideload installs on the box; file drop goes to Download/");
        uploadState.setTextColor(C_SUB);
        uploadState.setTextSize(13);
        uploadState.setPadding(0, 0, 0, dp(10));
        push.addView(uploadState);
        TextView apkBtn = btn("Push APK to TV (install)", C_BLUE);
        apkBtn.setOnClickListener(v -> pickFile(REQ_PICK_APK, "application/vnd.android.package-archive"));
        TextView fileBtn = btn("Drop any file to TV", C_CARD2);
        fileBtn.setOnClickListener(v -> pickFile(REQ_PICK_FILE, "*/*"));
        push.addView(apkBtn);
        push.addView(fileBtn);
        page.addView(push);

        page.addView(section("Cast link to TV"));
        LinearLayout cast = card();
        castUrl = new EditText(this);
        castUrl.setHint("YouTube / web link");
        castUrl.setHintTextColor(C_SUB);
        castUrl.setTextColor(C_TEXT);
        castUrl.setSingleLine(true);
        cast.addView(castUrl);
        TextView castBtn = btn("Send to TV ▶", C_BLUE);
        castBtn.setOnClickListener(v -> {
            String u = castUrl.getText().toString().trim();
            if (u.isEmpty()) return;
            try {
                String enc = URLEncoder.encode(u, "UTF-8");
                get("/cast?url=" + enc, (c, b) -> toast(c == 200 ? "Cast sent" : "Cast failed (" + c + ")"));
            } catch (Exception e) {
                toast("Bad link");
            }
        });
        cast.addView(castBtn);
        TextView castNote = new TextView(this);
        castNote.setText("Tip: in any app use Share → Ali Remote to send a link here. Phone→TV screen mirroring is not in this build; TV→phone screen view is on the Remote tab.");
        castNote.setTextColor(C_SUB);
        castNote.setTextSize(12);
        castNote.setPadding(0, dp(10), 0, 0);
        cast.addView(castNote);
        page.addView(cast);
        return scroll;
    }

    private RingView ramRing, storageRing;

    private void showRings(long memFree, long memTotal, long stoFree, long stoTotal) {
        if (ramRing == null) {
            LinearLayout row = new LinearLayout(this);
            ramRing = new RingView(this, "RAM used");
            storageRing = new RingView(this, "Storage used");
            row.addView(ramRing, new LinearLayout.LayoutParams(0, dp(140), 1));
            row.addView(storageRing, new LinearLayout.LayoutParams(0, dp(140), 1));
            ViewGroup parent = (ViewGroup) healthText.getParent();
            parent.addView(row, parent.indexOfChild(healthText));
        }
        if (memTotal > 0) ramRing.set(1f - (float) memFree / memTotal);
        if (stoTotal > 0) storageRing.set(1f - (float) stoFree / stoTotal);
    }

    private void refreshHealth() {
        get("/health", (c, b) -> {
            if (c != 200) {
                healthText.setText("Health unavailable (" + c + ")");
                return;
            }
            try {
                JSONObject o = new JSONObject(bodyStr(b));
                long memT = o.optLong("memTotalKb", 0) * 1024;
                long memA = o.optLong("memAvailKb", 0) * 1024;
                long stoT = o.optLong("storageTotalBytes", 0);
                long stoF = o.optLong("storageFreeBytes", 0);
                StringBuilder sb = new StringBuilder();
                sb.append("RAM: ").append(fmtBytes(memA)).append(" free / ").append(fmtBytes(memT));
                sb.append("\nStorage: ").append(fmtBytes(stoF)).append(" free / ").append(fmtBytes(stoT));
                if (o.has("tempC")) sb.append("\nTemp: ").append(o.optDouble("tempC")).append(" °C");
                sb.append("\nUptime: ").append(o.optLong("uptimeSec", 0) / 3600).append(" h");
                sb.append("\nBox ADB: ").append(o.optBoolean("adbAuthorized", false) ? "authorized ✔" : "NOT authorized — tap Allow on TV");
                healthText.setText(sb.toString());
                showRings(memA, memT, stoF, stoT);
            } catch (Exception e) {
                healthText.setText("Parse error");
            }
        });
    }

    private String fmtBytes(long bytes) {
        if (bytes <= 0) return "—";
        double v = bytes;
        String[] units = {"B", "KB", "MB", "GB"};
        int i = 0;
        while (v >= 1024 && i < units.length - 1) {
            v /= 1024;
            i++;
        }
        return String.format(Locale.US, "%.1f %s", v, units[i]);
    }

    private void loadApps() {
        appsState.setText("Loading…");
        Motion.pulse(appsState);
        get("/apps", (c, b) -> {
            appsList.removeAllViews();
            if (c != 200) {
                appsState.setText("Apps unavailable (" + c + ")");
                return;
            }
            try {
                JSONArray arr = new JSONObject(bodyStr(b)).optJSONArray("apps");
                appsState.setText(arr.length() + " user apps on TV");
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject o = arr.optJSONObject(i);
                    appsList.addView(appRow(o.optString("label"), o.optString("package"), o.optString("version")));
                }
            } catch (Exception e) {
                appsState.setText("Parse error");
            }
        });
    }

    private View appRow(String label, String pkg, String version) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setPadding(0, dp(8), 0, dp(8));
        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView name = new TextView(this);
        name.setText(label);
        name.setTextColor(C_TEXT);
        name.setTextSize(16);
        TextView sub = new TextView(this);
        sub.setText(pkg + (version.isEmpty() ? "" : " · " + version));
        sub.setTextColor(C_SUB);
        sub.setTextSize(12);
        texts.addView(name);
        texts.addView(sub);
        row.addView(texts);

        TextView launch = btn("Open", C_CARD2);
        launch.setTextSize(13);
        launch.setOnClickListener(v -> launchPkg(pkg));
        TextView stop = btn("Stop", C_CARD2);
        stop.setTextSize(13);
        stop.setOnClickListener(v -> appAction("forcestop", pkg));
        TextView un = btn("Remove", C_CARD2);
        un.setTextSize(13);
        un.setTextColor(Color.parseColor("#FF453A"));
        un.setOnClickListener(v -> new AlertDialog.Builder(this)
                .setTitle("Uninstall " + label + "?")
                .setMessage(pkg + " will be removed from the TV box.")
                .setPositiveButton("Uninstall", (d, w) -> appAction("uninstall", pkg))
                .setNegativeButton("Cancel", null).show());
        row.addView(launch);
        row.addView(stop);
        row.addView(un);
        return row;
    }

    private void appAction(String action, String pkg) {
        haptic();
        bg.execute(() -> {
            try {
                String body = "action=" + URLEncoder.encode(action, "UTF-8")
                        + "&package=" + URLEncoder.encode(pkg, "UTF-8");
                http("POST", "/appaction", body.getBytes(StandardCharsets.UTF_8),
                        "application/x-www-form-urlencoded", (c, b) -> {
                            toast(action + " " + pkg + ": " + (c == 200 ? "done" : "failed (" + c + ")"));
                            loadApps();
                        });
            } catch (Exception e) {
                toast("Action failed");
            }
        });
    }

    private void pickFile(int req, String mime) {
        haptic();
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.setType(mime);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        try {
            startActivityForResult(i, req);
        } catch (Exception e) {
            toast("No file picker available");
        }
    }

    private String queryName(Uri uri) {
        String name = "file.bin";
        try (Cursor cur = getContentResolver().query(uri, null, null, null, null)) {
            if (cur != null && cur.moveToFirst()) {
                int idx = cur.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (idx >= 0) {
                    String v = cur.getString(idx);
                    if (v != null && !v.isEmpty()) name = v;
                }
            }
        } catch (Exception ignored) {
        }
        return name;
    }

    private void uploadUri(Uri uri, boolean installApk) {
        String name = queryName(uri);
        uploadState.setText("Pushing " + name + "…");
        reads.execute(() -> {
            HttpURLConnection c = null;
            try {
                String path = "/upload?name=" + URLEncoder.encode(name, "UTF-8")
                        + "&dir=Download" + (installApk ? "&install=1" : "");
                c = (HttpURLConnection) new URL(baseUrl() + path).openConnection();
                c.setRequestMethod("POST");
                c.setConnectTimeout(5000);
                c.setReadTimeout(300000);
                c.setDoOutput(true);
                c.setRequestProperty("Content-Type", "application/octet-stream");
                try (InputStream is = getContentResolver().openInputStream(uri);
                     OutputStream os = c.getOutputStream()) {
                    byte[] buf = new byte[8192];
                    int n;
                    while (is != null && (n = is.read(buf)) > 0) os.write(buf, 0, n);
                }
                int code = c.getResponseCode();
                String out = bodyStr(readAll(code >= 400 ? c.getErrorStream() : c.getInputStream()));
                ui.post(() -> uploadState.setText("Result (" + code + "): " + out));
                if (code == 200 && !installApk && (name.toLowerCase().endsWith(".mp4")
                        || name.toLowerCase().endsWith(".mkv") || name.toLowerCase().endsWith(".jpg")
                        || name.toLowerCase().endsWith(".png"))) {
                    try {
                        JSONObject o = new JSONObject(out);
                        String dest = o.optString("path", "");
                        if (!dest.isEmpty()) {
                            String enc = URLEncoder.encode(dest, "UTF-8");
                            get("/castfile?path=" + enc, (c2, b2) -> { });
                        }
                    } catch (Exception ignored) {
                    }
                }
            } catch (Exception e) {
                ui.post(() -> uploadState.setText("Push failed: " + e.getMessage()));
            } finally {
                if (c != null) c.disconnect();
            }
        });
    }

    // --------------------------------------------------------------- jarvis page

    private View buildJarvisPage() {
        ScrollView scroll = new ScrollView(this);
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        int p = dp(16);
        page.setPadding(p, dp(12), p, dp(24));
        scroll.addView(page);

        page.addView(section("Jarvis voice"));
        LinearLayout card = card();
        TextView desc = new TextView(this);
        desc.setText("Say it, or type it below:\n• “Jarvis play funny videos” — SmartTube search\n• “Jarvis open YouTube” · “Jarvis home” · “Jarvis pause”\n• “Jarvis WhatsApp to Ali say reaching at 8”\n• anything else searches YouTube");
        desc.setTextColor(C_SUB);
        desc.setTextSize(14);
        desc.setPadding(0, 0, 0, dp(12));
        card.addView(desc);
        listenToggle = btn("○ Always listen — OFF", C_CARD2);
        LinearLayout.LayoutParams togLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(54));
        togLp.bottomMargin = dp(10);
        listenToggle.setLayoutParams(togLp);
        listenToggle.setSingleLine(true);
        listenToggle.setOnClickListener(v -> {
            haptic();
            if (isListenRunning()) {
                listenOn = false;
                prefs.edit().putBoolean("alwaysListen", false).apply();
                stopListenService();
            } else {
                listenOn = true;
                prefs.edit().putBoolean("alwaysListen", true).apply();
                if (checkSelfPermission(Manifest.permission.RECORD_AUDIO)
                        != PackageManager.PERMISSION_GRANTED) {
                    requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, REQ_PERM_MIC);
                    toast("Allow microphone — listening starts right after");
                } else {
                    startListenService();
                }
            }
            updateListenToggle();
        });
        card.addView(listenToggle);

        TextView mic = btn("🎤 Tap & speak", C_BLUE);
        mic.setTextSize(18);
        LinearLayout.LayoutParams micLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(60));
        mic.setLayoutParams(micLp);
        mic.setOnClickListener(v -> startSpeech(null, true));
        card.addView(mic);

        // Typed fallback: works in noisy rooms and proves the whole path
        // without needing the mic (also the quickest way to test a command).
        LinearLayout cmdRow = new LinearLayout(this);
        cmdRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rowLp.topMargin = dp(10);
        cmdRow.setLayoutParams(rowLp);
        jarvisCmd = new EditText(this);
        jarvisCmd.setHint("Or type a command…");
        jarvisCmd.setSingleLine(true);
        jarvisCmd.setTextSize(15);
        jarvisCmd.setTextColor(C_TEXT);
        jarvisCmd.setHintTextColor(C_SUB);
        jarvisCmd.setPadding(dp(14), 0, dp(14), 0);
        jarvisCmd.setBackground(cardBg(C_CARD2, 16, 1));
        LinearLayout.LayoutParams cmdLp = new LinearLayout.LayoutParams(0, dp(52), 1f);
        jarvisCmd.setLayoutParams(cmdLp);
        cmdRow.addView(jarvisCmd);
        TextView go = btn("Send", C_BLUE);
        LinearLayout.LayoutParams goLp = new LinearLayout.LayoutParams(dp(84), dp(52));
        goLp.leftMargin = dp(8);
        go.setLayoutParams(goLp);
        go.setOnClickListener(v -> {
            String text = jarvisCmd.getText().toString().trim();
            if (text.isEmpty()) return;
            jarvisCmd.setText("");
            haptic();
            routeJarvisText(text);
        });
        cmdRow.addView(go);
        card.addView(cmdRow);

        jarvisTranscript = new TextView(this);
        Motion.type(jarvisTranscript, "Nothing heard yet");
        jarvisTranscript.setTextColor(C_TEXT);
        jarvisTranscript.setTextSize(16);
        jarvisTranscript.setPadding(0, dp(14), 0, 0);
        card.addView(jarvisTranscript);
        jarvisResult = new TextView(this);
        jarvisResult.setTextColor(C_ACCENT);
        jarvisResult.setTextSize(14);
        jarvisResult.setPadding(0, dp(8), 0, 0);
        card.addView(jarvisResult);
        page.addView(card);

        page.addView(section("Commands"));
        TextView note = new TextView(this);
        note.setText("Play / watch / search <words> — opens SmartTube search results on the TV.\nOpen <app> — YouTube, Termux, browser, games, launcher, settings.\nHome · back · pause · resume · next · previous · volume up/down · mute · sleep TV.\nType <words> — sends text to a focused field on the TV.\nWhatsApp to <name> say <message> — opens the chat ready to send (Android blocks silent auto-send).\n\nHands-free: turn on “Always listen”, say “Jarvis …” once, and the beep confirms the wake word. It uses Android speech recognition in a foreground service (persistent notification with Stop).");
        note.setTextColor(C_SUB);
        note.setTextSize(13);
        page.addView(note);
        return scroll;
    }

    private void startSpeech(EditText target, boolean jarvisMode) {
        haptic();
        // The wake-word service and Google's one-shot recognizer can't share
        // the mic; pause the service (onResume restarts it afterwards).
        if (isListenRunning()) stopListenService();
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            pendingOneShot = jarvisMode;
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, REQ_PERM_MIC);
            toast("Allow microphone — the mic opens right after");
            return;
        }
        Intent i = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
        i.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
        i.putExtra(RecognizerIntent.EXTRA_LANGUAGE, "en-IN");
        i.putExtra(RecognizerIntent.EXTRA_PROMPT, jarvisMode ? "Say: Jarvis …" : "Speak to type on TV");
        try {
            startActivityForResult(i, REQ_SPEECH);
            speechTarget = target;
            speechJarvis = jarvisMode;
        } catch (Exception e) {
            toast("Voice input not available on this phone");
        }
    }

    private EditText speechTarget;
    private boolean speechJarvis = false;

    private void routeJarvisText(String raw) {
        if (raw == null) return;
        String heard = raw.trim();
        if (heard.isEmpty()) return;
        Motion.type(jarvisTranscript, "“" + heard + "”");
        String cmd = heard.replaceFirst("(?i)^\\s*(?:hey\\s+|ok\\s+)?jarvis\\s*[,!.]?\\s*", "").trim();
        if (cmd.isEmpty()) {
            Motion.type(jarvisResult, "Say “Jarvis” + a command — e.g. “Jarvis play funny videos”.");
            return;
        }
        String low = cmd.toLowerCase(Locale.US);

        // WhatsApp: "whatsapp to Ali say reaching at 8" / "send to Ali hello"
        if (low.startsWith("whatsapp") || low.startsWith("message ") || low.startsWith("send ")) {
            java.util.regex.Matcher m = java.util.regex.Pattern.compile(
                    "(?i)^(?:whatsapp|message|send)\\s+(?:to\\s+)?(.+?)\\s+say(?:ing)?\\s+(.+)$")
                    .matcher(cmd);
            String name = "", msg = "";
            if (m.matches()) {
                name = m.group(1).trim();
                msg = m.group(2).trim();
            } else {
                m = java.util.regex.Pattern.compile(
                        "(?i)^(?:whatsapp|message|send)\\s+to\\s+(\\S+)\\s+(.+)$").matcher(cmd);
                if (!m.matches()) {
                    m = java.util.regex.Pattern.compile(
                            "(?i)^(?:whatsapp|message|send)\\s+(\\S+)\\s+(.+)$").matcher(cmd);
                }
                if (m.matches()) {
                    name = m.group(1).trim();
                    msg = m.group(2).trim();
                }
            }
            name = name.replaceFirst("(?i)\\s+on\\s+whatsapp$", "")
                    .replaceAll("[,.]$", "").trim();
            if (name.isEmpty() || msg.isEmpty()) {
                Motion.type(jarvisResult, "Say: “Jarvis WhatsApp to Ali say reaching at 8”.");
                return;
            }
            final String fName = name, fMsg = msg;
            Motion.type(jarvisResult, "Finding " + fName + " in contacts…");
            bg.execute(() -> {
                String number = "";
                try {
                    number = lookupContactNumber(fName);
                } catch (Exception ignored) {
                }
                final String num = number;
                ui.post(() -> openWhatsApp(fName, fMsg, num));
            });
            return;
        }

        // Open an app on the TV (WhatsApp opens on the phone).
        if (low.startsWith("open ") || low.startsWith("launch ") || low.startsWith("start ")) {
            String name = cmd.replaceFirst("(?i)^(open|launch|start)\\s+", "").trim()
                    .replaceFirst("(?i)\\s+(app|on\\s+(the\\s+)?tv)$", "").trim();
            if (name.isEmpty()) {
                Motion.type(jarvisResult, "Say: “Jarvis open YouTube”.");
                return;
            }
            if (name.toLowerCase(Locale.US).contains("whatsapp")) {
                try {
                    Intent wa = new Intent(Intent.ACTION_MAIN).setPackage("com.whatsapp");
                    wa.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    startActivity(wa);
                    Motion.type(jarvisResult, "Opening WhatsApp on the phone…");
                } catch (Exception e) {
                    Motion.type(jarvisResult, "WhatsApp isn't installed on this phone.");
                }
                return;
            }
            final String fName = name;
            Motion.type(jarvisResult, "Opening " + fName + " on the TV…");
            try {
                get("/open?name=" + URLEncoder.encode(fName, "UTF-8"), (c, b) -> {
                    if (c == 200) Motion.type(jarvisResult, "Opened " + fName + " on the TV.");
                    else Motion.type(jarvisResult, "TV: no app called “" + fName + "”.");
                });
            } catch (Exception e) {
                Motion.type(jarvisResult, "Encode failed");
            }
            return;
        }

        // TV keys (checked before search so "play" alone means resume).
        String key = null;
        if (low.matches("^(pause|stop|hold on)\\b.*")) key = "pause";
        else if (low.matches("^(resume|continue|unpause|play)$")) key = "playpause";
        else if (low.matches("^(next|next video|skip)\\b.*")) key = "next";
        else if (low.matches("^(previous|prev|previous video|last video)\\b.*")) key = "previous";
        else if (low.matches(".*\\b(volume up|louder|turn it up|turn up)\\b.*")) key = "volumeup";
        else if (low.matches(".*\\b(volume down|quieter|turn it down|turn down|lower)\\b.*")) key = "volumedown";
        else if (low.matches("^(mute|unmute|silence)\\b.*")) key = "mute";
        else if (low.matches("^(home|go home|main screen)\\b.*")) key = "home";
        else if (low.matches("^(back|go back)\\b.*")) key = "back";
        else if (low.matches(".*\\b(sleep tv|turn off (the )?tv|tv off)\\b.*")) key = "sleep";
        else if (low.matches(".*\\b(wake tv|turn on (the )?tv|tv on)\\b.*")) key = "wake";
        if (key != null) {
            final String fKey = key;
            Motion.type(jarvisResult, "TV: " + fKey);
            // This box's ROM ignores KEYCODE_HOME, so launch the launcher.
            String path = "home".equals(fKey)
                    ? "/open?name=launcher"
                    : "/key?name=" + fKey;
            get(path, (c, b) -> {
                if (c != 200) Motion.type(jarvisResult, "TV did not answer (" + c + ").");
            });
            return;
        }

        // Explicit typing into a focused TV field.
        if (low.startsWith("type ") || low.startsWith("write ") || low.startsWith("enter ")) {
            String text = cmd.replaceFirst("(?i)^(type|write|enter)\\s+", "").trim();
            if (text.isEmpty()) {
                Motion.type(jarvisResult, "Say: “Jarvis type hello world”.");
                return;
            }
            Motion.type(jarvisResult, "Typing on TV: " + text);
            sendText(text);
            return;
        }

        // YouTube / SmartTube search.
        if (low.startsWith("play ") || low.startsWith("watch ") || low.startsWith("search ")
                || low.startsWith("find ") || low.startsWith("youtube ")) {
            String q = cmd.replaceFirst("(?i)^(play|watch|search|find|youtube)\\s+", "")
                    .replaceFirst("(?i)\\s+on\\s+(youtube|smarttube|tv)$", "").trim();
            if (q.isEmpty()) {
                searchYouTube("trending videos");
            } else {
                searchYouTube(q);
            }
            return;
        }

        // Anything else searches YouTube — much more useful than blind typing.
        searchYouTube(cmd);
    }

    private void searchYouTube(String q) {
        Motion.type(jarvisResult, "Searching YouTube: " + q);
        try {
            get("/search?q=" + URLEncoder.encode(q, "UTF-8"), (c, b) -> {
                if (c != 200) Motion.type(jarvisResult, "TV search failed (" + c + ").");
            });
        } catch (Exception e) {
            Motion.type(jarvisResult, "Encode failed");
        }
    }

    private void openWhatsApp(String name, String msg, String number) {
        try {
            if (!number.isEmpty()) {
                String digits = number.replaceAll("[^0-9]", "");
                Intent wa = new Intent(Intent.ACTION_VIEW,
                        Uri.parse("https://wa.me/" + digits + "?text="
                                + URLEncoder.encode(msg, "UTF-8")));
                wa.setPackage("com.whatsapp");
                wa.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(wa);
                Motion.type(jarvisResult, "WhatsApp opened for " + name + " — tap Send there.");
            } else {
                Intent share = new Intent(Intent.ACTION_SEND);
                share.setType("text/plain");
                share.putExtra(Intent.EXTRA_TEXT, msg);
                share.setPackage("com.whatsapp");
                startActivity(share);
                Motion.type(jarvisResult, "Contact “" + name + "” not found — pick the chat, message pre-filled.");
            }
        } catch (Exception e) {
            Motion.type(jarvisResult, "WhatsApp open failed: " + e.getMessage());
        }
    }

    private String lookupContactNumber(String name) {
        if (checkSelfPermission(Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.READ_CONTACTS}, REQ_PERM_CONTACTS);
            return "";
        }
        String number = "";
        Cursor cur = getContentResolver().query(
                ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                new String[]{ContactsContract.CommonDataKinds.Phone.NUMBER},
                ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME + " LIKE ?",
                new String[]{name + "%"}, null);
        if (cur != null) {
            if (cur.moveToFirst()) number = cur.getString(0);
            cur.close();
        }
        return number == null ? "" : number;
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req == REQ_SPEECH && res == RESULT_OK && data != null) {
            ArrayList<String> results = data.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS);
            if (results != null && !results.isEmpty()) {
                String text = results.get(0);
                if (speechJarvis) {
                    routeJarvisText(text);
                } else if (speechTarget != null) {
                    speechTarget.setText(text);
                }
            }
        } else if ((req == REQ_PICK_APK || req == REQ_PICK_FILE) && res == RESULT_OK && data != null) {
            Uri uri = data.getData();
            if (uri != null) uploadUri(uri, req == REQ_PICK_APK);
        }
    }

    @Override
    public void onRequestPermissionsResult(int req, String[] perms, int[] results) {
        super.onRequestPermissionsResult(req, perms, results);
        if (req == REQ_PERM_MIC) {
            boolean granted = results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED;
            if (granted) {
                if (listenOn) startListenService();
                if (pendingOneShot) {
                    pendingOneShot = false;
                    startSpeech(null, true);
                }
            } else {
                pendingOneShot = false;
                listenOn = false;
                prefs.edit().putBoolean("alwaysListen", false).apply();
                toast("Microphone denied — allow it in Settings to use Jarvis");
            }
        } else if (req == REQ_PERM_CONTACTS) {
            if (results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED) {
                toast("Contacts allowed — say the WhatsApp command again");
            }
        }
        updateListenToggle();
        ui.removeCallbacks(statusLoop);
        ui.post(statusLoop); // keep the status pill truthful
    }

    @Override
    protected void onDestroy() {
        try {
            unregisterReceiver(jarvisStateReceiver);
        } catch (Exception ignored) {
        }
        bg.shutdownNow();
        reads.shutdownNow();
        super.onDestroy();
    }

    // ------------------------------------------------------------- touch views

    private class TouchpadView extends View {
        private float downX, downY, lastX, lastY, glowX = -1, glowY = -1;
        private long downTime;
        private boolean twoFinger = false;
        private final Paint glowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

        TouchpadView(Context c) {
            super(c);
            setBackground(null);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            if (glowX >= 0) {
                glowPaint.setColor(Color.parseColor("#3386C5FF"));
                canvas.drawCircle(glowX, glowY, dp(34), glowPaint);
                glowPaint.setColor(Color.parseColor("#5586C5FF"));
                canvas.drawCircle(glowX, glowY, dp(16), glowPaint);
            }
            glowPaint.setColor(C_SUB);
            glowPaint.setTextSize(dp(14));
            glowPaint.setAlpha(180);
            canvas.drawText("Swipe = move/scroll · Tap = OK", dp(14), getHeight() - dp(12), glowPaint);
            glowPaint.setAlpha(255);
        }

        @Override
        public boolean onTouchEvent(MotionEvent e) {
            float x = e.getX(), y = e.getY();
            glowX = x;
            glowY = y;
            invalidate();
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    downX = lastX = x;
                    downY = lastY = y;
                    downTime = System.currentTimeMillis();
                    twoFinger = false;
                    break;
                case MotionEvent.ACTION_POINTER_DOWN:
                    twoFinger = true;
                    break;
                case MotionEvent.ACTION_MOVE:
                    if (twoFinger) {
                        float dy = y - lastY;
                        if (Math.abs(dy) > dp(60)) {
                            int sx = (int) (x / getWidth() * TV_W);
                            int sy1 = (int) (lastY / getHeight() * TV_H);
                            int sy2 = (int) ((lastY + dy * 2) / getHeight() * TV_H);
                            sendSwipe(sx, sy1, sx, sy2, 250);
                            lastY = y;
                        }
                    }
                    lastX = x;
                    lastY = y;
                    break;
                case MotionEvent.ACTION_UP: {
                    long dt = System.currentTimeMillis() - downTime;
                    float dx = x - downX, dy = y - downY;
                    float dist = (float) Math.hypot(dx, dy);
                    if (dt < 250 && dist < dp(24)) {
                        int tx = (int) (x / getWidth() * TV_W);
                        int ty = (int) (y / getHeight() * TV_H);
                        get("/tap?x=" + tx + "&y=" + ty, (c, b) -> { });
                        haptic();
                    } else if (dist > dp(36)) {
                        int x1 = (int) (downX / getWidth() * TV_W);
                        int y1 = (int) (downY / getHeight() * TV_H);
                        int x2 = (int) (x / getWidth() * TV_W);
                        int y2 = (int) (y / getHeight() * TV_H);
                        sendSwipe(x1, y1, x2, y2, 300);
                    }
                    glowX = glowY = -1;
                    invalidate();
                    break;
                }
            }
            return true;
        }

        private void sendSwipe(int x1, int y1, int x2, int y2, int dur) {
            get("/swipe?x1=" + clampTv(x1) + "&y1=" + clampTv(y1) + "&x2=" + clampTv(x2)
                    + "&y2=" + clampTv(y2) + "&dur=" + dur, (c, b) -> { });
        }

        private int clampTv(int v) {
            return Math.max(0, Math.min(TV_W, v));
        }
    }

    private class StickView extends View {
        private float ox = 0, oy = 0;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);

        StickView(Context c) {
            super(c);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float cx = getWidth() / 2f, cy = getHeight() / 2f;
            paint.setColor(C_CARD2);
            canvas.drawCircle(cx, cy, dp(58), paint);
            paint.setColor(C_STROKE);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(dp(1));
            canvas.drawCircle(cx, cy, dp(58), paint);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(C_ACCENT);
            canvas.drawCircle(cx + ox, cy + oy, dp(26), paint);
        }

        @Override
        public boolean onTouchEvent(MotionEvent e) {
            float cx = getWidth() / 2f, cy = getHeight() / 2f;
            float maxR = dp(42);
            if (e.getAction() == MotionEvent.ACTION_UP || e.getAction() == MotionEvent.ACTION_CANCEL) {
                ox = oy = 0;
                invalidate();
                return true;
            }
            if (e.getAction() == MotionEvent.ACTION_MOVE || e.getAction() == MotionEvent.ACTION_DOWN) {
                float dx = e.getX() - cx, dy = e.getY() - cy;
                float len = (float) Math.hypot(dx, dy);
                if (len > maxR) {
                    dx = dx / len * maxR;
                    dy = dy / len * maxR;
                    len = maxR;
                }
                ox = dx;
                oy = dy;
                invalidate();
                if (len > dp(28)) {
                    if (Math.abs(dx) > Math.abs(dy)) onStickDir(dx > 0 ? 22 : 21);
                    else onStickDir(dy > 0 ? 20 : 19);
                }
            }
            return true;
        }
    }
}
