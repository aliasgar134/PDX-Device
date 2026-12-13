package com.alios.cast;

import android.app.Notification;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Bitmap;
import android.graphics.PixelFormat;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.media.Image;
import android.media.ImageReader;
import android.media.projection.MediaProjection;
import android.media.projection.MediaProjectionManager;
import android.net.ConnectivityManager;
import android.net.NetworkInfo;
import android.os.Binder;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.PowerManager;
import android.os.SystemClock;
import android.util.DisplayMetrics;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.ByteBuffer;
import java.util.concurrent.atomic.AtomicBoolean;

/** Owns MediaProjection and all LAN capture/stream resources for the whole Cast session. */
public final class CastService extends Service {
  public static final String ACTION_START = "com.alios.cast.action.START";
  public static final String ACTION_STOP = "com.alios.cast.action.STOP";
  public static final String ACTION_PAUSE = "com.alios.cast.action.PAUSE";
  public static final String ACTION_RESUME = "com.alios.cast.action.RESUME";
  public static final String ACTION_STATUS = "com.alios.cast.action.STATUS";
  public static final String ACTION_STATE = "com.alios.cast.event.STATE";
  public static final String EXTRA_STATE = "state", EXTRA_MESSAGE = "message";
  public static final String EXTRA_RESULT_CODE = "result_code", EXTRA_RESULT_DATA = "result_data";
  public static final String EXTRA_HOST_PORT = "host_port", EXTRA_PIN = "pin", EXTRA_COOKIE = "cookie";

  public static final String IDLE = "idle", REQUESTING_PERMISSION = "requesting permission", CONNECTING = "connecting",
      STREAMING = "streaming", PAUSED = "paused", RECONNECTING = "reconnecting", STOPPED = "stopped", ERROR = "error";
  private static final int NOTIFICATION_ID = 5204;
  private static final int MAX_SIDE = 1280;

  private volatile String state = IDLE;
  private volatile String message = "Ready.";
  private String hostPort, pin, cookie;
  private MediaProjection projection;
  private VirtualDisplay virtualDisplay;
  private ImageReader imageReader;
  private HandlerThread captureThread, networkThread;
  private Handler captureHandler, networkHandler;
  private PowerManager.WakeLock wakeLock;
  private BroadcastReceiver deviceEvents;
  private volatile HttpURLConnection activeConnection;
  private final AtomicBoolean sendBusy = new AtomicBoolean(false);
  private volatile boolean sessionLive, pausedByUser, screenOff, networkAvailable, stopping;
  private volatile String networkKey="";
  private volatile long lastFrameMs;
  private long lastEncodedAt, backoffMs = 1000L, lastStateBroadcastAt, lastNotificationAt;
  private volatile long retryAt;
  private volatile int width, height, jpegQuality = 58, frameIntervalMs = 125;
  private int densityDpi;
  private volatile int fastFrames;
  private volatile long droppedFrames, sentFrames, failedFrames;

  @Override public void onCreate() {
    super.onCreate();
    startThreads();
    networkAvailable = hasNetwork();
    networkKey = currentNetworkKey();
    registerDeviceEvents();
  }

  @Override public int onStartCommand(Intent intent, int flags, int startId) {
    String action = intent == null ? ACTION_STATUS : intent.getAction();
    if (ACTION_START.equals(action)) startSession(intent);
    else if (ACTION_STOP.equals(action)) stopSession(STOPPED, "Sharing stopped by user.");
    else if (ACTION_PAUSE.equals(action)) pauseSession("Paused by user.");
    else if (ACTION_RESUME.equals(action)) resumeSession();
    else if (ACTION_STATUS.equals(action)) { broadcastState(); if (!sessionLive) stopSelf(startId); }
    return START_NOT_STICKY;
  }

  @Override public IBinder onBind(Intent intent) { return new Binder(); }

  private void startThreads() {
    captureThread = new HandlerThread("AliOS-Cast-capture"); captureThread.start();
    networkThread = new HandlerThread("AliOS-Cast-LAN"); networkThread.start();
    captureHandler = new Handler(captureThread.getLooper());
    networkHandler = new Handler(networkThread.getLooper());
  }

  private void startSession(Intent intent) {
    try {
      if (sessionLive) { broadcastState(); return; }
      stopping = false;
      hostPort = requirePrivateHostPort(intent.getStringExtra(EXTRA_HOST_PORT));
      pin = intent.getStringExtra(EXTRA_PIN);
      cookie = intent.getStringExtra(EXTRA_COOKIE);
      int resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, 0);
      Intent data = (Intent)intent.getParcelableExtra(EXTRA_RESULT_DATA);
      if (data == null || resultCode != android.app.Activity.RESULT_OK) {
        stopSession(ERROR, "Screen capture permission data is missing."); return;
      }
      startForeground(NOTIFICATION_ID, makeNotification("Starting screen capture…"));
      state = CONNECTING; message = "Starting the foreground stream service."; broadcastState();
      MediaProjectionManager manager = (MediaProjectionManager)getSystemService(Context.MEDIA_PROJECTION_SERVICE);
      projection = manager.getMediaProjection(resultCode, data);
      if (projection == null) { stopSession(ERROR, "Android did not create a MediaProjection."); return; }
      final MediaProjection registeredProjection = projection;
      projection.registerCallback(new MediaProjection.Callback() {
        @Override public void onStop() {
          if (projection == registeredProjection && sessionLive && !stopping)
            stopSession(ERROR, "Android stopped screen capture.");
        }
      }, captureHandler);
      sessionLive = true; pausedByUser = false; screenOff = false;
      sentFrames=0; droppedFrames=0; failedFrames=0; lastFrameMs=0; jpegQuality=58; frameIntervalMs=125; fastFrames=0; backoffMs=1000L; retryAt=0;
      acquireWakeLock(); createVirtualDisplay();
      if (!networkAvailable) pauseSession("No network; waiting for the local network.");
      else { state = CONNECTING; message = "Waiting for the first LAN frame."; broadcastState(); }
    } catch (Throwable error) { stopSession(ERROR, "Could not start Cast: " + safe(error)); }
  }

  private void createVirtualDisplay() {
    if (!sessionLive || projection == null || pausedByUser || screenOff) return;
    releaseDisplay();
    DisplayMetrics metrics = getResources().getDisplayMetrics();
    int sw = Math.max(2, metrics.widthPixels), sh = Math.max(2, metrics.heightPixels);
    float scale = Math.min(1f, MAX_SIDE / (float)Math.max(sw, sh));
    width = Math.max(2, (int)(sw * scale)); height = Math.max(2, (int)(sh * scale));
    if ((width & 1) != 0) width--;
    if ((height & 1) != 0) height--;
    densityDpi = metrics.densityDpi;
    imageReader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 3);
    imageReader.setOnImageAvailableListener(new ImageReader.OnImageAvailableListener() {
      @Override public void onImageAvailable(ImageReader reader) { handleImage(reader); }
    }, captureHandler);
    virtualDisplay = projection.createVirtualDisplay("AliOS Cast", width, height, densityDpi,
        DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, imageReader.getSurface(), null, captureHandler);
    if (virtualDisplay == null) throw new IllegalStateException("Virtual display was not created.");
    lastEncodedAt = 0;
    sendStateToTv(CONNECTING);
    notifyForeground("Connecting to " + hostPort);
  }

  private void handleImage(ImageReader reader) {
    Image image = null;
    Bitmap bitmap = null, cropped = null;
    try {
      if (reader != imageReader) return;
      image = reader.acquireLatestImage();
      if (image == null || !sessionLive || pausedByUser || screenOff || !networkAvailable) return;
      long now = SystemClock.elapsedRealtime();
      if (retryAt > now) { droppedFrames++; return; }
      if (sendBusy.get() || now - lastEncodedAt < frameIntervalMs) { droppedFrames++; return; }
      lastEncodedAt = now;
      Image.Plane plane = image.getPlanes()[0];
      ByteBuffer buffer = plane.getBuffer();
      int pixelStride = plane.getPixelStride(), rowStride = plane.getRowStride();
      int paddedWidth = width + (pixelStride <= 0 ? 0 : (rowStride - pixelStride * width) / pixelStride);
      bitmap = Bitmap.createBitmap(paddedWidth, height, Bitmap.Config.ARGB_8888);
      bitmap.copyPixelsFromBuffer(buffer);
      cropped = paddedWidth == width ? bitmap : Bitmap.createBitmap(bitmap, 0, 0, width, height);
      ByteArrayOutputStream bytes = new ByteArrayOutputStream(Math.min(width * height, 512 * 1024));
      cropped.compress(Bitmap.CompressFormat.JPEG, jpegQuality, bytes);
      final byte[] jpeg = bytes.toByteArray();
      if (jpeg.length > 2800 * 1024) { degradeQuality(); droppedFrames++; return; }
      final int frameWidth = width, frameHeight = height;
      if (!sendBusy.compareAndSet(false, true)) { droppedFrames++; return; }
      if (!networkHandler.post(new Runnable() {
        @Override public void run() { sendFrame(jpeg, frameWidth, frameHeight); }
      })) sendBusy.set(false);
    } catch (Throwable error) {
      failedFrames++;
      if (sessionLive && !pausedByUser && !screenOff && reader == imageReader)
        stopSession(ERROR, "Frame capture failed: " + safe(error));
    } finally {
      if (cropped != null && cropped != bitmap && !cropped.isRecycled()) cropped.recycle();
      if (bitmap != null && !bitmap.isRecycled()) bitmap.recycle();
      if (image != null) try { image.close(); } catch (Throwable ignored) { }
    }
  }

  private void sendFrame(byte[] jpg, int frameWidth, int frameHeight) {
    long started = SystemClock.elapsedRealtime();
    HttpURLConnection connection = null;
    try {
      if (!sessionLive || pausedByUser || screenOff || !networkAvailable) return;
      URL url = new URL("http://" + hostPort + "/api/cast/frame");
      connection = (HttpURLConnection)url.openConnection(); activeConnection = connection;
      connection.setConnectTimeout(3500); connection.setReadTimeout(4500);
      connection.setRequestMethod("POST"); connection.setDoOutput(true);
      connection.setFixedLengthStreamingMode(jpg.length);
      connection.setRequestProperty("Content-Type", "image/jpeg");
      connection.setRequestProperty("X-AliOS-Cast-State", STREAMING);
      connection.setRequestProperty("X-AliOS-Width", String.valueOf(frameWidth));
      connection.setRequestProperty("X-AliOS-Height", String.valueOf(frameHeight));
      connection.setRequestProperty("X-AliOS-Orientation", frameWidth >= frameHeight ? "landscape" : "portrait");
      if (cookie != null && cookie.length() > 0) connection.setRequestProperty("Cookie", cookie);
      OutputStream output = connection.getOutputStream(); output.write(jpg); output.flush(); output.close();
      int code = connection.getResponseCode();
      String response = readText(code >= 400 ? connection.getErrorStream() : connection.getInputStream());
      long elapsed = SystemClock.elapsedRealtime() - started;
      if (code == 410) { stopSession(STOPPED, "The TV stopped this Cast session."); return; }
      if (code == 200) {
        sentFrames++; lastFrameMs = System.currentTimeMillis(); backoffMs = 1000L; retryAt = 0;
        adaptQuality(elapsed); setState(STREAMING, "LAN stream live · " + frameWidth + "×" + frameHeight + " · JPEG keyframes " + jpegQuality + "%");
      } else {
        failedFrames++; degradeQuality();
        scheduleReconnect("TV returned HTTP " + code + " " + response);
      }
    } catch (Throwable error) {
      failedFrames++; degradeQuality();
      scheduleReconnect("TV/network disconnected: " + safe(error));
    } finally {
      if (connection != null) connection.disconnect();
      activeConnection = null; sendBusy.set(false);
    }
  }

  private void adaptQuality(long elapsedMs) {
    if (elapsedMs > 900) { jpegQuality = Math.max(35, jpegQuality - 5); frameIntervalMs = Math.min(500, frameIntervalMs + 25); fastFrames = 0; }
    else if (elapsedMs < 280) {
      if (++fastFrames >= 20) { jpegQuality = Math.min(72, jpegQuality + 2); frameIntervalMs = Math.max(100, frameIntervalMs - 5); fastFrames = 0; }
    } else fastFrames = 0;
  }

  private void degradeQuality() {
    jpegQuality = Math.max(35, jpegQuality - 6);
    frameIntervalMs = Math.min(500, frameIntervalMs + 50);
    fastFrames = 0;
  }

  private void scheduleReconnect(final String reason) {
    if (!sessionLive || pausedByUser || screenOff) return;
    if (!networkAvailable) { pauseSession("Local network unavailable; reconnect will start when it returns."); return; }
    long now = SystemClock.elapsedRealtime();
    if (retryAt > now) return;
    retryAt = now + backoffMs;
    setState(PAUSED, reason + " Waiting " + (backoffMs / 1000) + "s before retry.");
    sendStateToTv(PAUSED);
    final long delay = backoffMs;
    backoffMs = Math.min(30000L, backoffMs * 2L);
    networkHandler.postDelayed(new Runnable() {
      @Override public void run() {
        if (!sessionLive || pausedByUser || screenOff || !networkAvailable) return;
        retryAt = 0;
        setState(RECONNECTING, "Attempting to reconnect to the TV now.");
        sendStateToTv(RECONNECTING);
        boolean paired = pairWithTv(true);
        if (paired) {
          backoffMs = 1000L;
          state = CONNECTING; message = "Reconnected; sending a fresh JPEG keyframe."; broadcastState();
          sendStateToTv(CONNECTING);
        } else scheduleReconnect("TV pairing retry failed.");
      }
    }, delay);
  }

  private boolean pairWithTv(boolean reconnect) {
    HttpURLConnection connection = null;
    try {
      connection = (HttpURLConnection)new URL("http://" + hostPort + "/api/pin").openConnection();
      activeConnection = connection; connection.setConnectTimeout(3500); connection.setReadTimeout(3500);
      connection.setRequestMethod("POST"); connection.setDoOutput(true);
      connection.setRequestProperty("Content-Type", "application/x-www-form-urlencoded");
      connection.setRequestProperty("X-AliOS-Cast-State", reconnect ? RECONNECTING : CONNECTING);
      byte[] body = ("pin=" + URLEncoder.encode(pin, "UTF-8")).getBytes("UTF-8");
      connection.setFixedLengthStreamingMode(body.length);
      OutputStream output = connection.getOutputStream(); output.write(body); output.close();
      int code = connection.getResponseCode();
      String setCookie = connection.getHeaderField("Set-Cookie");
      readText(code >= 400 ? connection.getErrorStream() : connection.getInputStream());
      if (code == 200 && setCookie != null && setCookie.contains("alios=")) { cookie = setCookie.split(";")[0].trim(); return true; }
      return false;
    } catch (Throwable ignored) { return false; }
    finally { if (connection != null) connection.disconnect(); activeConnection = null; }
  }

  private void publishState(String next) {
    if (cookie == null || cookie.length() == 0 || hostPort == null || !networkAvailable) return;
    HttpURLConnection connection = null;
    try {
      connection = (HttpURLConnection)new URL("http://" + hostPort + "/api/cast/state").openConnection();
      activeConnection = connection; connection.setConnectTimeout(1200); connection.setReadTimeout(1200);
      connection.setRequestMethod("POST"); connection.setDoOutput(true);
      connection.setRequestProperty("Content-Type", "application/x-www-form-urlencoded");
      connection.setRequestProperty("Cookie", cookie);
      byte[] body = ("state=" + URLEncoder.encode(next, "UTF-8")).getBytes("UTF-8");
      connection.setFixedLengthStreamingMode(body.length);
      OutputStream output = connection.getOutputStream(); output.write(body); output.close();
      if (connection.getResponseCode() == 410) stopSession(STOPPED, "The TV stopped this Cast session.");
      else readText(connection.getInputStream());
    } catch (Throwable ignored) { }
    finally { if (connection != null) connection.disconnect(); activeConnection = null; }
  }

  private void pauseSession(String reason) {
    if (!sessionLive) { setState(PAUSED, reason); return; }
    pausedByUser = true; retryAt = 0;
    networkHandler.removeCallbacksAndMessages(null);
    HttpURLConnection connection = activeConnection; if (connection != null) connection.disconnect();
    releaseDisplay(); releaseWakeLock();
    setState(PAUSED, reason); sendStateToTv(PAUSED); notifyForeground("Cast paused");
  }

  private void resumeSession() {
    if (!sessionLive) { setState(IDLE, "Start a new Cast session."); return; }
    pausedByUser = false;
    if (screenOff) { setState(PAUSED, "Screen is off; capture will resume when it turns on."); return; }
    if (!networkAvailable) { setState(PAUSED, "Local network unavailable."); return; }
    try { acquireWakeLock(); createVirtualDisplay(); state = CONNECTING; message = "Resumed; sending a fresh JPEG keyframe."; broadcastState(); }
    catch (Throwable error) { stopSession(ERROR, "Could not resume capture: " + safe(error)); }
  }

  private void registerDeviceEvents() {
    deviceEvents = new BroadcastReceiver() {
      @Override public void onReceive(Context context, Intent intent) {
        String action = intent == null ? "" : intent.getAction();
        if (Intent.ACTION_SCREEN_OFF.equals(action)) onScreenOff();
        else if (Intent.ACTION_SCREEN_ON.equals(action) || Intent.ACTION_USER_PRESENT.equals(action)) onScreenOn();
        else if (Intent.ACTION_CONFIGURATION_CHANGED.equals(action)) onOrientationChanged();
        else if (ConnectivityManager.CONNECTIVITY_ACTION.equals(action)) onNetworkChanged();
      }
    };
    IntentFilter filter = new IntentFilter();
    filter.addAction(Intent.ACTION_SCREEN_OFF); filter.addAction(Intent.ACTION_SCREEN_ON);
    filter.addAction(Intent.ACTION_USER_PRESENT); filter.addAction(Intent.ACTION_CONFIGURATION_CHANGED);
    filter.addAction(ConnectivityManager.CONNECTIVITY_ACTION);
    registerReceiver(deviceEvents, filter);
  }

  private void onScreenOff() {
    if (!sessionLive) return;
    screenOff = true; releaseDisplay(); releaseWakeLock();
    setState(PAUSED, "Screen is off; capture paused and resources released."); sendStateToTv(PAUSED);
  }
  private void onScreenOn() {
    if (!sessionLive || !screenOff) return;
    screenOff = false;
    if (pausedByUser) return;
    if (!networkAvailable) { setState(PAUSED, "Waiting for the local network."); return; }
    try { acquireWakeLock(); createVirtualDisplay(); setState(CONNECTING, "Screen on; resuming with a fresh JPEG keyframe."); }
    catch (Throwable error) { stopSession(ERROR, "Could not resume after screen-on: " + safe(error)); }
  }
  private void onOrientationChanged() {
    if (!sessionLive || pausedByUser || screenOff) return;
    try {
      DisplayMetrics dm = getResources().getDisplayMetrics();
      int sw = Math.max(2, dm.widthPixels), sh = Math.max(2, dm.heightPixels);
      float scale = Math.min(1f, MAX_SIDE / (float)Math.max(sw, sh));
      int nw = Math.max(2, (int)(sw * scale)), nh = Math.max(2, (int)(sh * scale));
      if (nw != width || nh != height) { createVirtualDisplay(); setState(CONNECTING, "Orientation changed; sending a fresh keyframe with new dimensions."); }
    } catch (Throwable error) { stopSession(ERROR, "Rotation capture failed: " + safe(error)); }
  }
  private void onNetworkChanged() {
    boolean available = hasNetwork();
    String currentKey = currentNetworkKey();
    boolean changed = available != networkAvailable || !currentKey.equals(networkKey);
    networkAvailable = available; networkKey = currentKey;
    if (!changed || !sessionLive) return;
    if (!available) {
      HttpURLConnection connection = activeConnection; if (connection != null) connection.disconnect();
      retryAt = 0; networkHandler.removeCallbacksAndMessages(null);
      setState(PAUSED, "Network lost; waiting for the local network."); sendStateToTv(PAUSED);
    } else if (!pausedByUser && !screenOff) {
      setState(PAUSED, "Network returned; scheduling a reconnect attempt.");
      backoffMs = 1000L; retryAt = 0; scheduleReconnect("Local network returned.");
    }
  }

  private boolean hasNetwork() {
    try { ConnectivityManager manager = (ConnectivityManager)getSystemService(Context.CONNECTIVITY_SERVICE); NetworkInfo info = manager == null ? null : manager.getActiveNetworkInfo(); return info != null && info.isConnected(); }
    catch (Throwable ignored) { return false; }
  }
  private String currentNetworkKey() {
    try {
      ConnectivityManager manager = (ConnectivityManager)getSystemService(Context.CONNECTIVITY_SERVICE);
      NetworkInfo info = manager == null ? null : manager.getActiveNetworkInfo();
      if (info == null || !info.isConnected()) return "offline";
      return info.getType() + ":" + info.getSubtype() + ":" + String.valueOf(info.getExtraInfo());
    } catch (Throwable ignored) { return "unknown"; }
  }

  private void sendStateToTv(final String next) {
    if (networkHandler != null) networkHandler.post(new Runnable() { @Override public void run() { publishState(next); } });
  }
  private void acquireWakeLock() {
    if (wakeLock == null) { PowerManager manager = (PowerManager)getSystemService(Context.POWER_SERVICE); wakeLock = manager.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "AliOSCast:Streaming"); wakeLock.setReferenceCounted(false); }
    if (!wakeLock.isHeld()) wakeLock.acquire();
  }
  private void releaseWakeLock() { if (wakeLock != null && wakeLock.isHeld()) try { wakeLock.release(); } catch (Throwable ignored) { } }

  private void releaseDisplay() {
    if (imageReader != null) { try { imageReader.setOnImageAvailableListener(null, null); } catch (Throwable ignored) { } try { imageReader.close(); } catch (Throwable ignored) { } imageReader = null; }
    if (virtualDisplay != null) { try { virtualDisplay.release(); } catch (Throwable ignored) { } virtualDisplay = null; }
  }
  private void stopResources(boolean stopProjection) {
    sessionLive = false; pausedByUser = false; retryAt = 0;
    if (networkHandler != null) networkHandler.removeCallbacksAndMessages(null);
    HttpURLConnection connection = activeConnection; if (connection != null) connection.disconnect(); activeConnection = null;
    sendBusy.set(false); releaseDisplay(); releaseWakeLock();
    if (projection != null) {
      try { if (stopProjection) projection.stop(); } catch (Throwable ignored) { }
      projection = null;
    }
  }
  private void stopSession(String finalState, String reason) {
    if (stopping) return;
    stopping = true;
    boolean publishStop = sessionLive && STOPPED.equals(finalState);
    setState(finalState, reason);
    stopResources(true);
    if (publishStop && networkHandler != null) {
      networkHandler.post(new Runnable() { @Override public void run() {
        publishState(STOPPED);
        stopForeground(true);
        stopSelf();
      }});
    } else {
      stopForeground(true);
      stopSelf();
    }
  }

  private void setState(String next, String detail) {
    boolean changed = !next.equals(state);
    state = next; message = detail;
    long now = SystemClock.elapsedRealtime();
    if (changed || now - lastStateBroadcastAt >= 1000L) { lastStateBroadcastAt = now; broadcastState(); }
    if (sessionLive && (changed || now - lastNotificationAt >= 5000L)
        && (STREAMING.equals(next) || PAUSED.equals(next) || RECONNECTING.equals(next) || CONNECTING.equals(next))) {
      lastNotificationAt = now; notifyForeground(detail);
    }
  }
  private void broadcastState() {
    Intent event = new Intent(ACTION_STATE); event.setPackage(getPackageName());
    event.putExtra(EXTRA_STATE, state); event.putExtra(EXTRA_MESSAGE, message);
    event.putExtra("frames", sentFrames); event.putExtra("dropped", droppedFrames); event.putExtra("failed", failedFrames);
    event.putExtra("last_frame_ms", lastFrameMs); event.putExtra("width", width); event.putExtra("height", height);
    event.putExtra("orientation", width >= height ? "landscape" : "portrait"); sendBroadcast(event);
  }

  private Notification makeNotification(String text) {
    Intent stop = new Intent(this, CastService.class); stop.setAction(ACTION_STOP);
    PendingIntent stopIntent = PendingIntent.getService(this, 1, stop, PendingIntent.FLAG_UPDATE_CURRENT);
    Notification.Builder builder = new Notification.Builder(this);
    if (Build.VERSION.SDK_INT >= 26) {
      try {
        Class<?> channelType = Class.forName("android.app.NotificationChannel");
        Object channel = channelType.getConstructor(String.class, CharSequence.class, int.class)
            .newInstance("alios_cast_stream", "AliOS Cast", 2);
        NotificationManager manager = (NotificationManager)getSystemService(Context.NOTIFICATION_SERVICE);
        NotificationManager.class.getMethod("createNotificationChannel", channelType).invoke(manager, channel);
        Notification.Builder.class.getMethod("setChannelId", String.class).invoke(builder, "alios_cast_stream");
      } catch (Throwable ignored) { }
    }
    return builder.setSmallIcon(android.R.drawable.ic_menu_view)
        .setContentTitle("AliOS Cast is active").setContentText(text).setOngoing(true)
        .addAction(android.R.drawable.ic_media_pause, "Stop", stopIntent).build();
  }
  private void notifyForeground(String text) {
    try { NotificationManager manager = (NotificationManager)getSystemService(Context.NOTIFICATION_SERVICE); manager.notify(NOTIFICATION_ID, makeNotification(text)); }
    catch (Throwable ignored) { }
  }
  private String requirePrivateHostPort(String value) throws Exception {
    if (value == null) throw new Exception("TV LAN address is missing.");
    String[] parts = value.split(":", -1); if (parts.length != 2) throw new Exception("Invalid TV LAN address.");
    String[] octets = parts[0].split("\\.", -1); if (octets.length != 4) throw new Exception("Invalid TV IPv4 address.");
    int[] nums = new int[4]; for (int i=0;i<4;i++) { nums[i]=Integer.parseInt(octets[i]); if(nums[i]<0||nums[i]>255)throw new Exception("Invalid TV IPv4 address."); }
    boolean local=nums[0]==10||(nums[0]==172&&nums[1]>=16&&nums[1]<=31)||(nums[0]==192&&nums[1]==168)||(nums[0]==169&&nums[1]==254);
    int port=Integer.parseInt(parts[1]); if(!local||port<8090||port>8098)throw new Exception("Cast is restricted to a private LAN address and TV port 8090–8098.");
    return parts[0]+":"+port;
  }
  private static String readText(InputStream input) {
    if(input==null)return ""; try{ByteArrayOutputStream out=new ByteArrayOutputStream();byte[] b=new byte[1024];int n;while((n=input.read(b))>0)out.write(b,0,n);input.close();return out.toString("UTF-8").trim();}catch(Throwable ignored){return "";}
  }
  private static String safe(Throwable error) { return error.getMessage()==null?error.getClass().getSimpleName():error.getMessage(); }

  @Override public void onDestroy() {
    stopping = true;
    stopResources(true);
    if (deviceEvents != null) { try { unregisterReceiver(deviceEvents); } catch (Throwable ignored) { } deviceEvents = null; }
    if (captureThread != null) { captureThread.quitSafely(); captureThread = null; }
    if (networkThread != null) { networkThread.quitSafely(); networkThread = null; }
    super.onDestroy();
  }
}
