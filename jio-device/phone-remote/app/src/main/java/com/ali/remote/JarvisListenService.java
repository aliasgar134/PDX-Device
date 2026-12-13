package com.ali.remote;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ServiceInfo;
import android.database.Cursor;
import android.media.AudioManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.provider.ContactsContract;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.util.Log;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Hands-free "Jarvis" listening (Siri-style, interim):
 * a microphone foreground service that loops the Android speech
 * recognizer and watches for the wake word "Jarvis".
 *  - "Jarvis <command>" in one utterance  -> executes immediately
 *  - "Jarvis" alone                        -> vibrate + next utterance is the command
 * Commands route exactly like the in-app Jarvis tab:
 * WhatsApp compose (wa.me / share), SmartTube play, or TV text input
 * through the box control server.
 * NOTE: Android SpeechRecognizer needs Google services + network.
 * The long-term aligned design (PerJarvis feat/milestone-1-voice-automation)
 * is a Wyoming satellite streaming to wake(:10400)/STT(:10300) services;
 * this loop is the working interim until those are hosted.
 */
public class JarvisListenService extends Service {

    public static final String ACTION_STATE = "com.ali.remote.JARVIS_STATE";
    public static final String ACTION_STOP = "com.ali.remote.STOP_LISTEN";
    private static final String TAG = "JarvisListen";
    private static final int NOTIF_ID = 42;
    private static final String CHANNEL = "jarvis_listen";

    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ExecutorService bg = Executors.newSingleThreadExecutor();
    private SpeechRecognizer recognizer;
    private boolean running = false;
    private boolean awaitingCommand = false;
    private long awaitingSince = 0;
    private boolean wakeHandledForUtterance = false;

    @Override
    public void onCreate() {
        super.onCreate();
        createChannel();
        Notification n = buildNotification("Say â€œJarvis â€¦â€");
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE);
            } else {
                startForeground(NOTIF_ID, n);
            }
        } catch (Exception e) {
            Log.e(TAG, "startForeground failed", e);
            startForeground(NOTIF_ID, n);
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && ACTION_STOP.equals(intent.getAction())) {
            stopSelf();
            return START_NOT_STICKY;
        }
        if (!running) {
            running = true;
            startLoop();
            broadcastState("listening", "Always listening â€” say â€œJarvis â€¦â€");
        }
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        running = false;
        stopRecognizer();
        bg.shutdownNow();
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    // ------------------------------------------------------------ listen loop

    private void startLoop() {
        if (!running) return;
        stopRecognizer();
        try {
            recognizer = SpeechRecognizer.createSpeechRecognizer(this);
            recognizer.setRecognitionListener(new RecognitionListener() {
                @Override public void onReadyForSpeech(Bundle p) { wakeHandledForUtterance = false; }
                @Override public void onBeginningOfSpeech() { }
                @Override public void onRmsChanged(float r) { }
                @Override public void onBufferReceived(byte[] b) { }
                @Override public void onEndOfSpeech() { }
                @Override public void onError(int e) {
                    if (running) ui.postDelayed(JarvisListenService.this::startLoop, 1500);
                }
                @Override public void onPartialResults(Bundle p) {
                    ArrayList<String> r = p.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
                    if (r != null && !r.isEmpty() && !wakeHandledForUtterance
                            && r.get(0).toLowerCase(Locale.US).contains("jarvis")) {
                        wakeHandledForUtterance = true;
                        wakeFeedback();
                    }
                }
                @Override public void onResults(Bundle p) {
                    ArrayList<String> r = p.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
                    String text = (r != null && !r.isEmpty()) ? r.get(0) : "";
                    handleTranscript(text);
                    if (running) ui.postDelayed(JarvisListenService.this::startLoop, 300);
                }
                @Override public void onEvent(int t, Bundle p) { }
            });
            Intent i = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
            i.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
            i.putExtra(RecognizerIntent.EXTRA_LANGUAGE, "en-IN");
            i.putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true);
            i.putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3);
            recognizer.startListening(i);
        } catch (Exception e) {
            Log.e(TAG, "startListening failed", e);
            if (running) ui.postDelayed(this::startLoop, 2500);
        }
    }

    private void stopRecognizer() {
        try {
            if (recognizer != null) {
                recognizer.cancel();
                recognizer.destroy();
                recognizer = null;
            }
        } catch (Exception ignored) {
        }
    }

    private void handleTranscript(String raw) {
        if (raw == null || raw.trim().isEmpty()) return;
        String low = raw.toLowerCase(Locale.US);
        int wakeIdx = low.indexOf("jarvis");
        String command = null;
        if (wakeIdx >= 0) {
            command = raw.substring(wakeIdx + "jarvis".length()).trim();
            command = command.replaceFirst("^[,\\s]+", "");
            if (command.isEmpty()) {
                awaitingCommand = true;
                awaitingSince = System.currentTimeMillis();
                wakeFeedback();
                broadcastState("wake", "Jarvis heard â€” speak your commandâ€¦");
                return;
            }
        } else if (awaitingCommand) {
            // Don't treat random speech minutes later as a command.
            if (System.currentTimeMillis() - awaitingSince > 12000) {
                awaitingCommand = false;
                return;
            }
            command = raw.trim();
        }
        if (command == null || command.isEmpty()) return;
        awaitingCommand = false;
        routeCommand(command, raw);
    }

    private void wakeFeedback() {
        // Owner request 2026-12-13: no beeping sound. A short vibration is
        // enough feedback and stays silent in a quiet room.
        try {
            Vibrator v = (Vibrator) getSystemService(VIBRATOR_SERVICE);
            if (v != null) v.vibrate(VibrationEffect.createOneShot(45, VibrationEffect.DEFAULT_AMPLITUDE));
        } catch (Exception ignored) {
        }
    }

    // --------------------------------------------------------------- routing

    private String baseUrl() {
        SharedPreferences p = getSharedPreferences("ali_remote", MODE_PRIVATE);
        return "http://" + p.getString("ip", "192.168.1.250") + ":" + p.getString("port", "8765");
    }

    private void httpGet(String path) {
        bg.execute(() -> {
            HttpURLConnection c = null;
            try {
                c = (HttpURLConnection) new URL(baseUrl() + path).openConnection();
                c.setConnectTimeout(5000);
                c.setReadTimeout(15000);
                c.getResponseCode();
            } catch (Exception e) {
                Log.e(TAG, "http failed", e);
            } finally {
                if (c != null) c.disconnect();
            }
        });
    }

    private void routeCommand(String command, String raw) {
        String low = command.toLowerCase(Locale.US);
        broadcastState("heard", "â€œ" + raw + "â€");

        // WhatsApp: "whatsapp to Ali say reaching at 8" / "send to Ali hello"
        if (low.startsWith("whatsapp") || low.startsWith("message ") || low.startsWith("send ")) {
            java.util.regex.Matcher m = java.util.regex.Pattern.compile(
                    "(?i)^(?:whatsapp|message|send)\\s+(?:to\\s+)?(.+?)\\s+say(?:ing)?\\s+(.+)$")
                    .matcher(command);
            String name = "", msg = "";
            if (m.matches()) {
                name = m.group(1).trim();
                msg = m.group(2).trim();
            } else {
                m = java.util.regex.Pattern.compile(
                        "(?i)^(?:whatsapp|message|send)\\s+to\\s+(\\S+)\\s+(.+)$").matcher(command);
                if (!m.matches()) {
                    m = java.util.regex.Pattern.compile(
                            "(?i)^(?:whatsapp|message|send)\\s+(\\S+)\\s+(.+)$").matcher(command);
                }
                if (m.matches()) {
                    name = m.group(1).trim();
                    msg = m.group(2).trim();
                }
            }
            name = name.replaceFirst("(?i)\\s+on\\s+whatsapp$", "")
                    .replaceAll("[,.]$", "").trim();
            if (name.isEmpty() || msg.isEmpty()) {
                broadcastState("result", "Say: Jarvis WhatsApp to <name> say <message>");
                return;
            }
            final String fName = name, fMsg = msg;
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

        // Open an app on the TV (or WhatsApp on this phone).
        if (low.startsWith("open ") || low.startsWith("launch ") || low.startsWith("start ")) {
            String name = command.replaceFirst("(?i)^(open|launch|start)\\s+", "").trim()
                    .replaceFirst("(?i)\\s+(app|on\\s+(the\\s+)?tv)$", "").trim();
            if (name.isEmpty()) {
                broadcastState("result", "Say: Jarvis open YouTube");
                return;
            }
            if (name.toLowerCase(Locale.US).contains("whatsapp")) {
                try {
                    Intent wa = new Intent(Intent.ACTION_MAIN).setPackage("com.whatsapp");
                    wa.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    startActivity(wa);
                    broadcastState("result", "Opening WhatsApp on the phone");
                } catch (Exception e) {
                    broadcastState("result", "WhatsApp isn't installed");
                }
                return;
            }
            try {
                httpGet("/open?name=" + URLEncoder.encode(name, "UTF-8"));
                broadcastState("result", "Opening " + name + " on the TV");
            } catch (Exception e) {
                broadcastState("result", "Encode failed");
            }
            return;
        }

        // TV keys.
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
            // This box's ROM ignores KEYCODE_HOME, so launch the launcher.
            httpGet("home".equals(key) ? "/open?name=launcher" : "/key?name=" + key);
            broadcastState("result", "TV: " + key);
            return;
        }

        // Explicit typing into a focused TV field.
        if (low.startsWith("type ") || low.startsWith("write ") || low.startsWith("enter ")) {
            String text = command.replaceFirst("(?i)^(type|write|enter)\\s+", "").trim();
            if (text.isEmpty()) {
                broadcastState("result", "Say: Jarvis type hello world");
                return;
            }
            try {
                httpGet("/text?q=" + URLEncoder.encode(text, "UTF-8"));
                broadcastState("result", "Typed on TV: " + text);
            } catch (Exception e) {
                broadcastState("result", "Encode failed");
            }
            return;
        }

        // YouTube / SmartTube search.
        if (low.startsWith("play ") || low.startsWith("watch ") || low.startsWith("search ")
                || low.startsWith("find ") || low.startsWith("youtube ")) {
            String q = command.replaceFirst("(?i)^(play|watch|search|find|youtube)\\s+", "")
                    .replaceFirst("(?i)\\s+on\\s+(youtube|smarttube|tv)$", "").trim();
            if (q.isEmpty()) q = "trending videos";
            try {
                httpGet("/search?q=" + URLEncoder.encode(q, "UTF-8"));
                broadcastState("result", "YouTube: " + q);
            } catch (Exception e) {
                broadcastState("result", "Encode failed");
            }
            return;
        }

        // Anything else searches YouTube instead of typing into nothing.
        try {
            httpGet("/search?q=" + URLEncoder.encode(command, "UTF-8"));
            broadcastState("result", "YouTube: " + command);
        } catch (Exception e) {
            broadcastState("result", "Encode failed");
        }
    }

    private void openWhatsApp(String name, String msg, String number) {
        try {
            if (!number.isEmpty()) {
                String digits = number.replaceAll("[^0-9]", "");
                Intent wa = new Intent(Intent.ACTION_VIEW,
                        Uri.parse("https://wa.me/" + digits + "?text=" + URLEncoder.encode(msg, "UTF-8")));
                wa.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(wa);
                broadcastState("result", "WhatsApp opened for " + name + " â€” tap Send there.");
                return;
            }
            Intent share = new Intent(Intent.ACTION_SEND);
            share.setType("text/plain");
            share.putExtra(Intent.EXTRA_TEXT, msg);
            share.setPackage("com.whatsapp");
            share.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(share);
            broadcastState("result", "Contact â€œ" + name + "â€ not found â€” pick the chat in WhatsApp.");
        } catch (Exception e) {
            broadcastState("result", "WhatsApp open failed: " + e.getMessage());
        }
    }

    private String lookupContactNumber(String name) {
        String number = "";
        ContentResolver cr = getContentResolver();
        Cursor cur = cr.query(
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

    // ------------------------------------------------------------ notification

    private void createChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationChannel ch = new NotificationChannel(CHANNEL, "Jarvis listening",
                    NotificationManager.IMPORTANCE_LOW);
            ch.setDescription("Always-on Jarvis wake-word listener");
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm != null) nm.createNotificationChannel(ch);
        }
    }

    private Notification buildNotification(String text) {
        Intent open = new Intent(this, MainActivity.class);
        open.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent content = PendingIntent.getActivity(this, 1, open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        PendingIntent stop = PendingIntent.getService(this, 2,
                new Intent(this, JarvisListenService.class).setAction(ACTION_STOP),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Notification.Builder b = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(this, CHANNEL)
                : new Notification.Builder(this);
        return b.setSmallIcon(android.R.drawable.ic_btn_speak_now)
                .setContentTitle("Jarvis is listening")
                .setContentText(text)
                .setContentIntent(content)
                .addAction(new Notification.Action(android.R.drawable.ic_menu_close_clear_cancel, "Stop", stop))
                .setOngoing(true)
                .build();
    }

    private void broadcastState(String state, String text) {
        Intent i = new Intent(ACTION_STATE);
        i.setPackage(getPackageName());
        i.putExtra("state", state);
        i.putExtra("text", text);
        sendBroadcast(i);
        Log.i(TAG, state + ": " + text);
    }
}

