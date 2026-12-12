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
import android.media.ToneGenerator;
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
 *  - "Jarvis" alone                        -> beep + next utterance is the command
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
    private boolean beepedForUtterance = false;

    @Override
    public void onCreate() {
        super.onCreate();
        createChannel();
        Notification n = buildNotification("Say “Jarvis …”");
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
            broadcastState("listening", "Always listening — say “Jarvis …”");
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
                @Override public void onReadyForSpeech(Bundle p) { beepedForUtterance = false; }
                @Override public void onBeginningOfSpeech() { }
                @Override public void onRmsChanged(float r) { }
                @Override public void onBufferReceived(byte[] b) { }
                @Override public void onEndOfSpeech() { }
                @Override public void onError(int e) {
                    if (running) ui.postDelayed(JarvisListenService.this::startLoop, 1500);
                }
                @Override public void onPartialResults(Bundle p) {
                    ArrayList<String> r = p.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
                    if (r != null && !r.isEmpty() && !beepedForUtterance
                            && r.get(0).toLowerCase(Locale.US).contains("jarvis")) {
                        beepedForUtterance = true;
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
                wakeFeedback();
                broadcastState("wake", "Jarvis heard — speak your command…");
                return;
            }
        } else if (awaitingCommand) {
            command = raw.trim();
        }
        if (command == null || command.isEmpty()) return;
        awaitingCommand = false;
        routeCommand(command, raw);
    }

    private void wakeFeedback() {
        try {
            Vibrator v = (Vibrator) getSystemService(VIBRATOR_SERVICE);
            if (v != null) v.vibrate(VibrationEffect.createOneShot(60, VibrationEffect.DEFAULT_AMPLITUDE));
        } catch (Exception ignored) {
        }
        try {
            ToneGenerator tg = new ToneGenerator(AudioManager.STREAM_MUSIC, 70);
            tg.startTone(ToneGenerator.TONE_PROP_BEEP, 140);
            ui.postDelayed(tg::release, 300);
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
        broadcastState("heard", "“" + raw + "”");
        if (low.startsWith("whatsapp")) {
            String rest = command.substring("whatsapp".length()).trim();
            String name = "", msg = "";
            String restLow = rest.toLowerCase(Locale.US);
            int sayIdx = restLow.indexOf(" say ");
            if (restLow.startsWith("to ") && sayIdx > 3) {
                name = rest.substring(3, sayIdx).trim();
                msg = rest.substring(sayIdx + 5).trim();
            } else if (restLow.startsWith("to ")) {
                String[] parts = rest.substring(3).trim().split("\\s+", 2);
                if (parts.length == 2) {
                    name = parts[0];
                    msg = parts[1];
                }
            }
            if (name.isEmpty() || msg.isEmpty()) {
                broadcastState("result", "Say: Jarvis WhatsApp to <name> say <message>");
                return;
            }
            final String fName = name;
            final String fMsg = msg;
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
        if (low.startsWith("play ") || low.contains("youtube")) {
            String q = command.replaceFirst("(?i)^(play|youtube|search youtube)\\s+", "").trim();
            httpGet("/launch?package=org.smarttube.stable");
            broadcastState("result", "Playing on TV: " + q);
            if (!q.isEmpty()) {
                ui.postDelayed(() -> {
                    try {
                        httpGet("/text?q=" + URLEncoder.encode(q, "UTF-8"));
                    } catch (Exception ignored) {
                    }
                }, 2500);
            }
            return;
        }
        try {
            httpGet("/text?q=" + URLEncoder.encode(command, "UTF-8"));
        } catch (Exception e) {
            broadcastState("result", "Encode failed");
            return;
        }
        broadcastState("result", "Typed on TV: " + command);
    }

    private void openWhatsApp(String name, String msg, String number) {
        try {
            if (!number.isEmpty()) {
                String digits = number.replaceAll("[^0-9]", "");
                Intent wa = new Intent(Intent.ACTION_VIEW,
                        Uri.parse("https://wa.me/" + digits + "?text=" + URLEncoder.encode(msg, "UTF-8")));
                wa.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(wa);
                broadcastState("result", "WhatsApp opened for " + name + " — tap Send there.");
                return;
            }
            Intent share = new Intent(Intent.ACTION_SEND);
            share.setType("text/plain");
            share.putExtra(Intent.EXTRA_TEXT, msg);
            share.setPackage("com.whatsapp");
            share.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(share);
            broadcastState("result", "Contact “" + name + "” not found — pick the chat in WhatsApp.");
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
