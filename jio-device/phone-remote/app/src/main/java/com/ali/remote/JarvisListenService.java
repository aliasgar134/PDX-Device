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
import android.speech.tts.TextToSpeech;
import android.util.Log;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import org.json.JSONArray;
import org.json.JSONObject;

import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Hands-free "Jarvis" listening (Siri-style, interim):
 * a microphone foreground service that loops the Android speech
 * recognizer and watches for the wake word "Jarvis".
 *  - "Jarvis <command>" in one utterance  -> executes immediately
 *  - "Jarvis" alone                        -> vibration + next utterance is the command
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
    /** Test/automation hook: route a text command without speech (adb). */
    public static final String ACTION_TEST = "com.ali.remote.TEST_COMMAND";
    private static final String TAG = "JarvisListen";
    private static final int NOTIF_ID = 42;
    private static final String CHANNEL = "jarvis_listen";

    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ExecutorService bg = Executors.newSingleThreadExecutor();
    private SpeechRecognizer recognizer;
    private TextToSpeech tts;
    private boolean ttsReady = false;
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
        if (intent != null && ACTION_TEST.equals(intent.getAction())) {
            if (!running) {
                running = true;
                startLoop();
                broadcastState("listening", "Always listening — say “Jarvis …”");
            }
            String cmd = intent.getStringExtra("command");
            if (cmd != null && !cmd.trim().isEmpty()) {
                routeCommand(cmd.trim(), cmd.trim());
            }
            return START_STICKY;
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
        try {
            if (tts != null) tts.shutdown();
        } catch (Exception ignored) {
        }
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
        // Vibration only — no tone. Mic-open/close chimes were disabled in
        // Google Assistant accessibility settings on the phone as well.
        try {
            Vibrator v = (Vibrator) getSystemService(VIBRATOR_SERVICE);
            if (v != null) v.vibrate(VibrationEffect.createOneShot(60, VibrationEffect.DEFAULT_AMPLITUDE));
        } catch (Exception ignored) {
        }
    }

    // --------------------------------------------------------------- routing

    private String baseUrl() {
        SharedPreferences p = getSharedPreferences("ali_remote", MODE_PRIVATE);
        return "http://" + p.getString("ip", "192.168.1.145") + ":" + p.getString("port", "8765");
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
        broadcastState("heard", "“" + raw + "”");
        // 1) Exact app-label open/close commands run deterministically
        //    (instant, cannot be misrouted by the tiny model).
        // 2) Everything else goes to the LAN llama-servers to think about.
        // 3) Deterministic patterns are the last-resort fallback.
        bg.execute(() -> {
            if (tryExactAppCommand(command)) return;
            if (trySynonymAppCommand(command)) return;
            if (tryQuestionChat(command)) return;
            if (localLlmRoute(command, raw)) return;
            routeByPattern(command, raw);
        });
    }

    private void routeByPattern(String command, String raw) {
        String low = command.toLowerCase(Locale.US);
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
        String openTarget = matchOpenClose(low);
        if (openTarget != null) {
            final boolean closing = low.startsWith("close") || low.startsWith("stop")
                    || low.startsWith("exit") || low.startsWith("quit");
            final String target = openTarget;
            bg.execute(() -> doOpenClose(target, closing, command));
            return;
        }
        // No pattern matched and no local model answered: type it on the TV.
        typeOnTv(command);
    }

    private boolean tryExactAppCommand(String command) {
        String low = command.toLowerCase(Locale.US).trim();
        boolean closing = low.startsWith("close ") || low.startsWith("stop ")
                || low.startsWith("exit ") || low.startsWith("quit ");
        String target = matchOpenClose(low);
        if (target == null) return false;
        try {
            JSONArray apps = new JSONObject(httpGetSync("/apps")).optJSONArray("apps");
            if (apps == null) return false;
            for (int i = 0; i < apps.length(); i++) {
                JSONObject a = apps.optJSONObject(i);
                if (a == null) continue;
                String label = a.optString("label", "");
                if (label.equalsIgnoreCase(target)) {
                    doOpenClose(label, closing, command);
                    return true;
                }
            }
        } catch (Exception e) {
            Log.e(TAG, "tryExactAppCommand failed", e);
        }
        return false;
    }

    private boolean trySynonymAppCommand(String command) {
        String low = command.toLowerCase(Locale.US).trim();
        boolean closing = low.startsWith("close ") || low.startsWith("stop ")
                || low.startsWith("exit ") || low.startsWith("quit ");
        boolean opening = low.contains("open") || low.contains("launch")
                || low.contains("start") || low.contains("switch") || low.contains("turn on");
        if (!closing && !opening) return false;
        String[][] synonyms = {
                {"browser", "Gecko", "DuckDuckGo", "TV Bro"},
                {"youtube", "SmartTube", "YouTube"},
        };
        for (String[] row : synonyms) {
            if (!low.contains(row[0])) continue;
            try {
                JSONArray apps = new JSONObject(httpGetSync("/apps")).optJSONArray("apps");
                if (apps == null) continue;
                for (int k = 1; k < row.length; k++) {
                    for (int i = 0; i < apps.length(); i++) {
                        JSONObject a = apps.optJSONObject(i);
                        if (a != null && a.optString("label", "").equalsIgnoreCase(row[k])) {
                            doOpenClose(row[k], closing, command);
                            return true;
                        }
                    }
                }
            } catch (Exception e) {
                Log.e(TAG, "trySynonymAppCommand failed", e);
            }
        }
        return false;
    }

    private String matchOpenClose(String low) {
        String[] prefixes = {"open ", "launch ", "start ", "close ", "stop ", "exit ", "quit "};
        for (String p : prefixes) {
            if (low.startsWith(p)) {
                String t = low.substring(p.length()).trim();
                if (t.endsWith(" app")) t = t.substring(0, t.length() - 4).trim();
                return t.isEmpty() ? null : t;
            }
        }
        return null;
    }

    private void doOpenClose(String target, boolean closing, String rawCommand) {
        String pkg = findPackage(target);
        if (pkg.isEmpty()) {
            broadcastState("result", "App not found on TV: " + target);
            return;
        }
        if (closing) {
            httpPostSync("/appaction", "action=forcestop&package=" + pkg);
            broadcastState("result", "Closed on TV: " + target);
        } else {
            httpGet("/launch?package=" + pkg);
            broadcastState("result", "Opening on TV: " + target);
        }
    }

    private void typeOnTv(String command) {
        try {
            httpGet("/text?q=" + URLEncoder.encode(command, "UTF-8"));
            broadcastState("result", "Typed on TV: " + command);
        } catch (Exception e) {
            broadcastState("result", "Encode failed");
        }
    }

    private String findPackage(String query) {
        try {
            String body = httpGetSync("/apps");
            JSONArray apps = new JSONObject(body).optJSONArray("apps");
            if (apps == null) return "";
            String q = query.toLowerCase(Locale.US).trim();
            String containsLabel = "", containsPkg = "";
            for (int i = 0; i < apps.length(); i++) {
                JSONObject a = apps.optJSONObject(i);
                if (a == null) continue;
                String pkg = a.optString("package", "");
                String label = a.optString("label", "");
                if (label.equalsIgnoreCase(query.trim())) return pkg;
                if (containsLabel.isEmpty() && label.toLowerCase(Locale.US).contains(q)) containsLabel = pkg;
                if (containsPkg.isEmpty() && pkg.toLowerCase(Locale.US).contains(q.replace(" ", ""))) containsPkg = pkg;
            }
            return !containsLabel.isEmpty() ? containsLabel : containsPkg;
        } catch (Exception e) {
            Log.e(TAG, "findPackage failed", e);
            return "";
        }
    }

    private String httpRequestSync(String method, String path, String formBody, int readTimeoutMs) {
        HttpURLConnection c = null;
        try {
            c = (HttpURLConnection) new URL(baseUrl() + path).openConnection();
            c.setConnectTimeout(5000);
            c.setReadTimeout(readTimeoutMs);
            if ("POST".equals(method)) {
                c.setRequestMethod("POST");
                c.setDoOutput(true);
                c.setRequestProperty("Content-Type", "application/x-www-form-urlencoded");
                try (OutputStream os = c.getOutputStream()) {
                    os.write(formBody.getBytes(StandardCharsets.UTF_8));
                }
            }
            InputStream in = new BufferedInputStream(c.getInputStream());
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            in.close();
            return out.toString(StandardCharsets.UTF_8.name());
        } catch (Exception e) {
            Log.e(TAG, "httpRequestSync failed", e);
            return "";
        } finally {
            if (c != null) c.disconnect();
        }
    }

    private String httpGetSync(String path) {
        return httpRequestSync("GET", path, null, 15000);
    }

    private void httpPostSync(String path, String formBody) {
        httpRequestSync("POST", path, formBody, 15000);
    }

    private java.util.List<String> aiHosts() {
        SharedPreferences p = getSharedPreferences("ali_remote", MODE_PRIVATE);
        String ip = p.getString("ip", "192.168.1.145");
        String port = p.getString("aiport", "8080");
        java.util.List<String> hosts = new ArrayList<>();
        // Fastest host first (measured 2026-12-13: Redmi ~3s, STB ~21s for the
        // same short chat). The STB still hosts Jarvis/control; the phones do
        // the heavy thinking as its servers.
        String[] candidates = {"http://192.168.1.110:8080",
                "http://" + ip + ":" + port, "http://192.168.1.136:8080"};
        for (String h : candidates) if (!hosts.contains(h)) hosts.add(h);
        return hosts;
    }

    private String tvAppsContext() {
        try {
            JSONArray apps = new JSONObject(httpGetSync("/apps")).optJSONArray("apps");
            if (apps == null) return "(unknown)";
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < apps.length() && i < 16; i++) {
                JSONObject a = apps.optJSONObject(i);
                if (a == null) continue;
                if (sb.length() > 0) sb.append(", ");
                String label = a.optString("label", a.optString("package", ""));
                String pkg = a.optString("package", "");
                if (pkg.contains("phlox") || label.equals("Gecko")) label += " (TV web browser)";
                if (pkg.contains("smarttube")) label += " (YouTube TV app)";
                sb.append(label);
            }
            return sb.length() > 0 ? sb.toString() : "(unknown)";
        } catch (Exception e) {
            return "(unknown)";
        }
    }

    private void speakReply(String text) {
        try {
            if (tts == null) {
                tts = new TextToSpeech(this, status -> {
                    if (status == TextToSpeech.SUCCESS) {
                        ttsReady = true;
                        tts.setLanguage(Locale.US);
                    }
                });
                return; // initializing; the broadcast still shows the reply
            }
            if (ttsReady) {
                tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, "jarvis-chat");
            }
        } catch (Exception ignored) {
        }
    }

    private boolean tryQuestionChat(String command) {
        String low = command.toLowerCase(Locale.US).trim();
        String[] starters = {"what ", "who ", "when ", "where ", "why ", "how ",
                "can you ", "could you ", "tell me ", "do you know", "is it ", "are you "};
        boolean question = low.endsWith("?");
        if (!question) {
            for (String p : starters) if (low.startsWith(p)) { question = true; break; }
        }
        if (!question) return false;
        String now = new java.text.SimpleDateFormat("EEE d MMM yyyy, h:mm a", Locale.US)
                .format(new java.util.Date());
        String sys = "You are JARVIS: loyal, efficient and calm, the brain of a home cluster. "
                + "The Jio STB (TV) plays apps, search and WhatsApp messages; the phones are local AI servers and your ears. "
                + "Never invent facts or claim an action worked unless verified. "
                + "Answer concisely in at most two sentences, in the user's language. Now: " + now + ".";
        for (String host : aiHosts()) {
            try {
                String answer = chatCompletion(host, sys, command, 128, 0.3, false);
                if (answer == null || answer.trim().isEmpty()) continue;
                Log.i(TAG, "local chat via " + host + ": " + answer.trim());
                broadcastState("result", answer.trim());
                speakReply(answer.trim());
                return true;
            } catch (Exception ex) {
                Log.e(TAG, "tryQuestionChat via " + host + " failed", ex);
            }
        }
        return false;
    }

    private boolean localLlmRoute(String command, String raw) {
        String now = new java.text.SimpleDateFormat("EEE d MMM yyyy, h:mm a", Locale.US)
                .format(new java.util.Date());
        String sys = "You are the brain of a TV voice assistant. Convert the command to one JSON action. "
                + "Now: " + now + ". "
                + "TV apps (exact names): " + tvAppsContext() + ". "
                + "Actions: open/close (target=app name), play (text=search words), "
                + "whatsapp (target=contact name, text=message), chat (reply=your answer), "
                + "type (text=words to type on the TV).";
        for (String host : aiHosts()) {
            try {
                String reply = chatCompletion(host, sys, command, 96, 0, true);
                if (reply == null || reply.isEmpty()) continue;
                int s = reply.indexOf('{'), e = reply.lastIndexOf('}');
                if (s < 0 || e <= s) continue;
                JSONObject intent = new JSONObject(reply.substring(s, e + 1));
                String action = intent.optString("action", "").toLowerCase(Locale.US);
                if (!isValidIntent(action, intent.optString("target", ""),
                        intent.optString("text", ""), intent.optString("reply", ""))) {
                    Log.e(TAG, "local intent via " + host + " invalid: " + intent);
                    continue;
                }
                Log.i(TAG, "local intent via " + host + ": " + intent);
                dispatchIntent(action, intent.optString("target", ""), intent.optString("text", ""),
                        intent.optString("reply", ""), command);
                return true;
            } catch (Exception ex) {
                Log.e(TAG, "localLlmRoute via " + host + " failed", ex);
            }
        }
        return false;
    }

    private boolean isValidIntent(String action, String target, String text, String reply) {
        switch (action) {
            case "open":
            case "close":
                return !target.isEmpty();
            case "play":
                return !text.isEmpty() || !target.isEmpty();
            case "whatsapp":
                return !target.isEmpty() && !text.isEmpty();
            case "chat":
                return !reply.isEmpty() || !text.isEmpty();
            case "type":
                return !text.isEmpty();
            default:
                return false;
        }
    }

    private String chatCompletion(String host, String sys, String user,
                                    int maxTokens, double temperature, boolean useSchema) throws Exception {
        JSONObject body = new JSONObject();
        body.put("model", "jarvis-local");
        body.put("max_tokens", maxTokens);
        body.put("temperature", temperature);
        body.put("stream", false);
        if (useSchema) {
            // Grammar-constrained JSON: a 0.5B model cannot be trusted to obey a
            // prose schema, but llama.cpp can force the enum shape mechanically.
            JSONObject schemaProps = new JSONObject();
            schemaProps.put("action", new JSONObject().put("type", "string")
                    .put("enum", new JSONArray().put("open").put("close").put("type")
                            .put("whatsapp").put("play").put("chat")));
            schemaProps.put("target", new JSONObject().put("type", "string"));
            schemaProps.put("text", new JSONObject().put("type", "string"));
            schemaProps.put("reply", new JSONObject().put("type", "string"));
            JSONObject schema = new JSONObject().put("type", "object").put("properties", schemaProps)
                    .put("required", new JSONArray().put("action"));
            body.put("response_format", new JSONObject().put("type", "json_schema")
                    .put("json_schema", new JSONObject().put("name", "intent")
                            .put("strict", true).put("schema", schema)));
        }
        JSONArray msgs = new JSONArray();
        msgs.put(new JSONObject().put("role", "system").put("content", sys));
        msgs.put(new JSONObject().put("role", "user").put("content", user));
        body.put("messages", msgs);
        HttpURLConnection c = (HttpURLConnection) new URL(host + "/v1/chat/completions").openConnection();
        c.setConnectTimeout(5000);
        c.setReadTimeout(90000);
        c.setRequestMethod("POST");
        c.setDoOutput(true);
        c.setRequestProperty("Content-Type", "application/json");
        try (OutputStream os = c.getOutputStream()) {
            os.write(body.toString().getBytes(StandardCharsets.UTF_8));
        }
        int code = c.getResponseCode();
        InputStream in = new BufferedInputStream(code >= 200 && code < 300 ? c.getInputStream() : c.getErrorStream());
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        if (in != null) {
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            in.close();
        }
        c.disconnect();
        if (code < 200 || code >= 300) return null;
        JSONObject resp = new JSONObject(out.toString(StandardCharsets.UTF_8.name()));
        JSONArray choices = resp.optJSONArray("choices");
        if (choices == null || choices.length() == 0) return null;
        JSONObject message = choices.optJSONObject(0).optJSONObject("message");
        return message == null ? null : message.optString("content", "");
    }

    private void dispatchIntent(String action, String target, String text, String reply, String command) {
        if ("open".equals(action) && !target.isEmpty()) {
            doOpenClose(target, false, command);
            return;
        }
        if ("close".equals(action) && !target.isEmpty()) {
            doOpenClose(target, true, command);
            return;
        }
        if ("play".equals(action)) {
            String q = !text.isEmpty() ? text : target;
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
        if ("whatsapp".equals(action) && !target.isEmpty() && !text.isEmpty()) {
            String number = "";
            try {
                number = lookupContactNumber(target);
            } catch (Exception ignored) {
            }
            openWhatsApp(target, text, number);
            return;
        }
        if ("chat".equals(action)) {
            String answer = !reply.isEmpty() ? reply : (!text.isEmpty() ? text : "Local model: no reply");
            broadcastState("result", answer);
            speakReply(answer);
            return;
        }
        typeOnTv(!text.isEmpty() ? text : command);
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
