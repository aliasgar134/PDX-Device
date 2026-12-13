package com.alios.cast;

import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.media.projection.MediaProjectionManager;
import android.os.Bundle;
import android.os.Handler;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;

/** UI and MediaProjection permission broker; the foreground service owns capture and LAN streaming. */
public final class MainActivity extends Activity {
  private static final int REQ_CAPTURE = 4711;
  private EditText addressField, pinField;
  private Button actionButton, stopButton;
  private TextView statusView, logView;
  private final Handler ui = new Handler();
  private String hostPort = "192.168.31.253:8090";
  private String pin = "5253";
  private String cookie = "";
  private String state = CastService.IDLE;
  private boolean receiverRegistered;
  private volatile boolean pairing, cancelled;
  private volatile HttpURLConnection pairConnection;
  private final StringBuilder logBuffer = new StringBuilder();

  private final BroadcastReceiver serviceEvents = new BroadcastReceiver() {
    @Override public void onReceive(Context context, Intent intent) {
      if (intent == null || !CastService.ACTION_STATE.equals(intent.getAction())) return;
      String next = intent.getStringExtra(CastService.EXTRA_STATE);
      String message = intent.getStringExtra(CastService.EXTRA_MESSAGE);
      if (next != null) state = next;
      renderState(message == null ? "" : message);
    }
  };

  @Override protected void onCreate(Bundle saved) {
    super.onCreate(saved);
    if (saved != null) {
      hostPort = saved.getString("hostPort", hostPort);
      pin = saved.getString("pin", pin);
      state = saved.getString("state", CastService.IDLE);
    }
    buildUi();
    if (saved != null) {
      addressField.setText(hostPort);
      pinField.setText(pin);
    }
    renderState("Ready. Pair with the TV over the same local network.");
  }

  private void buildUi() {
    ScrollView scroll = new ScrollView(this);
    LinearLayout root = new LinearLayout(this);
    root.setOrientation(LinearLayout.VERTICAL);
    int pad = dp(22);
    root.setPadding(pad, dp(26), pad, pad);
    scroll.addView(root);

    TextView title = new TextView(this);
    title.setText("AliOS Cast"); title.setTextSize(30);
    title.setTypeface(android.graphics.Typeface.create("sans-serif-light", 0));
    root.addView(title);
    TextView subtitle = new TextView(this);
    subtitle.setText("Mirror this phone to your TV over the local network.");
    subtitle.setTextSize(14); subtitle.setTextColor(0xFF9FB2C8);
    subtitle.setPadding(0, dp(4), 0, dp(18)); root.addView(subtitle);

    root.addView(label("TV LAN address (private IPv4, optional port 8090–8098)"));
    addressField = new EditText(this); addressField.setSingleLine(true);
    addressField.setText(hostPort); addressField.setTextSize(16);
    root.addView(addressField, new LinearLayout.LayoutParams(-1, dp(52)));
    root.addView(label("Pair code"));
    pinField = new EditText(this); pinField.setSingleLine(true);
    pinField.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
    pinField.setText(pin); pinField.setTextSize(16);
    root.addView(pinField, new LinearLayout.LayoutParams(-1, dp(52)));

    actionButton = new Button(this); actionButton.setText("Start sharing");
    LinearLayout.LayoutParams buttonParams = new LinearLayout.LayoutParams(-1, dp(54));
    buttonParams.topMargin = dp(14); root.addView(actionButton, buttonParams);
    actionButton.setOnClickListener(new View.OnClickListener() {
      @Override public void onClick(View v) { onActionPressed(); }
    });
    stopButton = new Button(this); stopButton.setText("Stop sharing");
    root.addView(stopButton, new LinearLayout.LayoutParams(-1, dp(50)));
    stopButton.setOnClickListener(new View.OnClickListener() {
      @Override public void onClick(View v) { requestStop(); }
    });

    statusView = new TextView(this); statusView.setTextSize(15);
    statusView.setTextColor(0xFFBFE3FF); statusView.setPadding(0, dp(14), 0, dp(4));
    root.addView(statusView);
    logView = new TextView(this); logView.setTextSize(12);
    logView.setTextColor(0xFF7E93AC);
    logView.setTypeface(android.graphics.Typeface.MONOSPACE);
    logView.setPadding(0, dp(8), 0, dp(8)); root.addView(logView);

    TextView foot = new TextView(this);
    foot.setText("Screen capture permission is requested for each new session. Sharing continues in the background with an ongoing notification; screen-off pauses capture and screen-on resumes it.\n\nNo phone audio: Android 6 cannot capture phone audio for this stream. Audio stays on the phone.");
    foot.setTextSize(12); foot.setTextColor(0xFF6F849C);
    foot.setPadding(0, dp(12), 0, dp(20)); root.addView(foot);
    setContentView(scroll);
  }

  private TextView label(String value) {
    TextView t = new TextView(this); t.setText(value); t.setTextSize(12);
    t.setTextColor(0xFF8FA3BD); t.setPadding(0, dp(10), 0, dp(4)); return t;
  }
  private int dp(float value) { return (int)(value * getResources().getDisplayMetrics().density + .5f); }

  private void onActionPressed() {
    if (CastService.STREAMING.equals(state)) { sendServiceAction(CastService.ACTION_PAUSE); return; }
    if (CastService.PAUSED.equals(state)) { sendServiceAction(CastService.ACTION_RESUME); return; }
    if (CastService.CONNECTING.equals(state) || CastService.RECONNECTING.equals(state)
        || CastService.REQUESTING_PERMISSION.equals(state)) { requestStop(); return; }
    begin();
  }

  private void begin() {
    String rawAddress = addressField.getText().toString().trim();
    String parsed;
    try { parsed = requirePrivateTvAddress(rawAddress); }
    catch (Exception e) { setError(e.getMessage()); return; }
    hostPort = parsed;
    pin = pinField.getText().toString().trim();
    if (!pin.matches("[0-9]{4}")) { setError("Enter the four-digit TV pairing code."); return; }
    cookie = ""; cancelled = false; pairing = true;
    state = CastService.CONNECTING;
    renderState("Connecting to the TV over the LAN.");
    log("Pairing with " + hostPort);
    new Thread(new Runnable() {
      @Override public void run() {
        final boolean paired = pairWithTv();
        pairing = false;
        ui.post(new Runnable() {
          @Override public void run() {
            if (cancelled) return;
            if (!paired) { setError("Could not pair. Check the private TV address, Wi-Fi and PIN."); return; }
            state = CastService.REQUESTING_PERMISSION;
            renderState("Requesting Android screen-capture permission.");
            try {
              MediaProjectionManager manager = (MediaProjectionManager)getSystemService(Context.MEDIA_PROJECTION_SERVICE);
              startActivityForResult(manager.createScreenCaptureIntent(), REQ_CAPTURE);
            } catch (Throwable error) { setError("Screen capture is unavailable: " + message(error)); }
          }
        });
      }
    }, "AliOS Cast pair").start();
  }

  private boolean pairWithTv() {
    HttpURLConnection connection = null;
    try {
      URL url = new URL("http://" + hostPort + "/api/pin");
      connection = (HttpURLConnection)url.openConnection(); pairConnection = connection;
      connection.setConnectTimeout(5000); connection.setReadTimeout(5000);
      connection.setRequestMethod("POST"); connection.setDoOutput(true);
      connection.setRequestProperty("Content-Type", "application/x-www-form-urlencoded");
      connection.setRequestProperty("X-AliOS-Cast-State", CastService.CONNECTING);
      byte[] body = ("pin=" + URLEncoder.encode(pin, "UTF-8")).getBytes("UTF-8");
      connection.setFixedLengthStreamingMode(body.length);
      OutputStream output = connection.getOutputStream(); output.write(body); output.flush(); output.close();
      int code = connection.getResponseCode();
      String setCookie = connection.getHeaderField("Set-Cookie");
      String response = readText(code >= 400 ? connection.getErrorStream() : connection.getInputStream());
      if (code == 200 && setCookie != null && setCookie.contains("alios=")) {
        cookie = setCookie.split(";")[0].trim(); log("Paired with the TV."); return true;
      }
      log("Pair rejected: HTTP " + code + " " + response); return false;
    } catch (Throwable error) { log("Pair request failed: " + message(error)); return false; }
    finally { if (connection != null) connection.disconnect(); pairConnection = null; }
  }

  @Override protected void onActivityResult(int request, int result, Intent data) {
    super.onActivityResult(request, result, data);
    if (request != REQ_CAPTURE || cancelled || !CastService.REQUESTING_PERMISSION.equals(state)) return;
    if (result != RESULT_OK || data == null) {
      state = CastService.ERROR;
      renderState("Screen capture permission was denied. Nothing is streaming; tap Start sharing to try again.");
      log("Permission denied by user.");
      return;
    }
    try {
      Intent start = new Intent(this, CastService.class);
      start.setAction(CastService.ACTION_START);
      start.putExtra(CastService.EXTRA_RESULT_CODE, result);
      start.putExtra(CastService.EXTRA_RESULT_DATA, data);
      start.putExtra(CastService.EXTRA_HOST_PORT, hostPort);
      start.putExtra(CastService.EXTRA_PIN, pin);
      start.putExtra(CastService.EXTRA_COOKIE, cookie);
      startService(start); // API 23: service immediately enters foreground in onStartCommand.
      state = CastService.CONNECTING;
      renderState("Starting the foreground Cast service.");
    } catch (Throwable error) { setError("Could not start Cast service: " + message(error)); }
  }

  private void requestStop() {
    if (pairing || CastService.REQUESTING_PERMISSION.equals(state)) {
      cancelled = true; pairing = false;
      HttpURLConnection connection = pairConnection; if (connection != null) connection.disconnect();
      state = CastService.STOPPED; renderState("Sharing cancelled before capture started."); return;
    }
    sendServiceAction(CastService.ACTION_STOP);
  }
  private void sendServiceAction(String action) {
    try { Intent intent = new Intent(this, CastService.class); intent.setAction(action); startService(intent); }
    catch (Throwable error) { setError("Could not control the Cast service: " + message(error)); }
  }

  private void renderState(String message) {
    if (statusView == null) return;
    String detail = message == null ? "" : message;
    statusView.setText(state.toUpperCase(java.util.Locale.US) + (detail.length() == 0 ? "" : " · " + detail));
    boolean active = CastService.CONNECTING.equals(state) || CastService.STREAMING.equals(state)
        || CastService.PAUSED.equals(state) || CastService.RECONNECTING.equals(state)
        || CastService.REQUESTING_PERMISSION.equals(state);
    stopButton.setEnabled(active);
    actionButton.setEnabled(true);
    if (CastService.STREAMING.equals(state)) actionButton.setText("Pause sharing");
    else if (CastService.PAUSED.equals(state)) actionButton.setText("Resume sharing");
    else if (CastService.CONNECTING.equals(state) || CastService.RECONNECTING.equals(state)
        || CastService.REQUESTING_PERMISSION.equals(state)) actionButton.setText("Cancel / stop");
    else actionButton.setText("Start sharing");
  }

  private void setError(String message) {
    state = CastService.ERROR; renderState(message); log(message);
  }
  private String message(Throwable error) { return error.getMessage() == null ? error.getClass().getSimpleName() : error.getMessage(); }

  private String requirePrivateTvAddress(String input) throws Exception {
    String value = input;
    if (value.startsWith("http://")) value = value.substring(7);
    if (value.indexOf('/') >= 0 || value.indexOf('?') >= 0 || value.indexOf('#') >= 0 || value.indexOf('@') >= 0)
      throw new Exception("Use a private TV IPv4 address, optionally followed by :8090–8098.");
    String[] parts = value.split(":", -1);
    if (parts.length > 2 || parts[0].split("\\.", -1).length != 4) throw new Exception("TV address must be a private IPv4 address.");
    String[] octets = parts[0].split("\\."); int[] n = new int[4];
    for (int i = 0; i < 4; i++) { try { n[i] = Integer.parseInt(octets[i]); } catch (Exception e) { throw new Exception("TV address must be a private IPv4 address."); } if (n[i] < 0 || n[i] > 255) throw new Exception("Invalid TV IPv4 address."); }
    boolean local = n[0] == 10 || (n[0] == 172 && n[1] >= 16 && n[1] <= 31)
        || (n[0] == 192 && n[1] == 168) || (n[0] == 169 && n[1] == 254);
    if (!local) throw new Exception("Cast is LAN-only; enter a private IPv4 address.");
    int port = 8090;
    if (parts.length == 2) { try { port = Integer.parseInt(parts[1]); } catch (Exception e) { throw new Exception("TV port must be 8090–8098."); } }
    if (port < 8090 || port > 8098) throw new Exception("TV port must be 8090–8098.");
    return parts[0] + ":" + port;
  }

  private static String readText(InputStream input) {
    if (input == null) return "";
    try { ByteArrayOutputStream out = new ByteArrayOutputStream(); byte[] b = new byte[1024]; int n; while ((n=input.read(b)) > 0) out.write(b,0,n); input.close(); return out.toString("UTF-8").trim(); }
    catch (Throwable ignored) { return ""; }
  }

  private void log(String value) {
    synchronized (logBuffer) { logBuffer.append(value).append('\n'); if (logBuffer.length() > 2400) logBuffer.delete(0, logBuffer.length()-2400); }
    if (logView != null) ui.post(new Runnable() { @Override public void run() { synchronized (logBuffer) { logView.setText(logBuffer.toString()); } } });
  }

  @Override protected void onResume() {
    super.onResume();
    if (!receiverRegistered) {
      IntentFilter filter = new IntentFilter(CastService.ACTION_STATE);
      registerReceiver(serviceEvents, filter);
      receiverRegistered = true;
    }
    try { Intent query = new Intent(this, CastService.class); query.setAction(CastService.ACTION_STATUS); startService(query); }
    catch (Throwable ignored) { }
  }

  @Override protected void onPause() { super.onPause(); }
  @Override protected void onSaveInstanceState(Bundle out) {
    out.putString("hostPort", addressField.getText().toString());
    out.putString("pin", pinField.getText().toString());
    out.putString("state", state); super.onSaveInstanceState(out);
  }
  @Override protected void onDestroy() {
    if (receiverRegistered) { try { unregisterReceiver(serviceEvents); } catch (Throwable ignored) { } receiverRegistered = false; }
    super.onDestroy();
  }
}
