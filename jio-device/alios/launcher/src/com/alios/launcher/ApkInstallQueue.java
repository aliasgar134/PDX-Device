package com.alios.launcher;

import android.content.Context;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.os.Handler;
import android.os.Looper;
import java.io.BufferedReader;
import java.io.File;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.FileOutputStream;
import java.net.HttpURLConnection;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/** Serial, background APK download/verify/root-install queue. */
final class ApkInstallQueue {
  static final String QUEUED = "queued", DOWNLOADING = "downloading", VERIFYING = "verifying",
      INSTALLING = "installing", SUCCESS = "success", FAILED = "failed", CANCELLED = "cancelled";
  private static final long MAX_APK_BYTES = 300L * 1024L * 1024L;

  interface Listener { void onQueueChanged(List<Job> jobs); }
  static final class Job {
    final String id;
    final ApkRelease release;
    final boolean rollback;
    final File localFile;
    final ApkVerifier.Verified localExpected;
    volatile String state = QUEUED;
    volatile int progress;
    volatile String detail = "Waiting in install queue.";
    volatile boolean cancelRequested;
    volatile HttpURLConnection connection;
    volatile Process process;
    Job(String key, ApkRelease value, boolean isRollback) { this(key, value, isRollback, null, null); }
    Job(String key, ApkRelease value, boolean isRollback, File local, ApkVerifier.Verified expected) {
      id = key; release = value; rollback = isRollback; localFile = local; localExpected = expected;
    }
    String title() { return rollback ? "Rollback" : localFile != null ? (localExpected.packageName + " " + localExpected.versionName + " (" + localExpected.versionCode + ")") : (release.versionName + " (" + release.versionCode + ")"); }
  }

  private final Context context;
  private final ThreadPoolExecutor worker = new ThreadPoolExecutor(0, 1, 30, TimeUnit.SECONDS, new LinkedBlockingQueue<Runnable>());
  private final Handler main = new Handler(Looper.getMainLooper());
  private final ArrayList<Job> jobs = new ArrayList<Job>();
  private final ApkHistory history;
  private volatile Listener listener;
  private volatile ApkCatalogClient catalog;

  ApkInstallQueue(Context value) {
    context = value.getApplicationContext();
    history = new ApkHistory(context);
  }

  void setListener(Listener value) { listener = value; notifyChanged(); }
  void setCatalog(ApkCatalogClient value) { catalog = value; }
  synchronized List<Job> snapshot() { return Collections.unmodifiableList(new ArrayList<Job>(jobs)); }

  Job enqueue(ApkRelease release) {
    Job job = new Job(UUID.randomUUID().toString(), release, false);
    add(job);
    return job;
  }

  Job enqueueRollback() {
    Job job = new Job(UUID.randomUUID().toString(), null, true);
    add(job);
    return job;
  }

  Job enqueueLocal(File apk, ApkVerifier.Verified confirmed) {
    if (apk == null || confirmed == null || confirmed.ownerTrustRequired) return null;
    Job job = new Job(UUID.randomUUID().toString(), null, false, apk, confirmed);
    add(job);
    return job;
  }

  private void add(final Job job) {
    synchronized (this) { jobs.add(job); }
    notifyChanged();
    worker.execute(new Runnable() { @Override public void run() { runJob(job); } });
  }

  boolean cancel(String id) {
    Job found = find(id);
    if (found == null || terminal(found.state)) return false;
    if (INSTALLING.equals(found.state)) return false;
    else {
      found.cancelRequested = true;
      HttpURLConnection connection = found.connection;
      if (connection != null) connection.disconnect();
    }
    return true;
  }

  Job retry(String id) {
    Job prior = find(id);
    if (prior == null || !(FAILED.equals(prior.state) || CANCELLED.equals(prior.state))) return null;
    if (prior.rollback) return enqueueRollback();
    if (prior.localFile != null) return enqueueLocal(prior.localFile, prior.localExpected);
    return enqueue(prior.release);
  }

  private synchronized Job find(String id) {
    for (Job job : jobs) if (job.id.equals(id)) return job;
    return null;
  }

  private void runJob(Job job) {
    File incoming = null;
    File installedBefore = null;
    try {
      if (job.cancelRequested) { set(job, CANCELLED, 0, "Cancelled before starting."); return; }
      if (job.rollback) runRollback(job);
      else if (job.localFile != null) runLocalJob(job);
      else {
        ApkCatalogClient client = catalog;
        if (client == null) throw new Exception("Configure the HTTPS device catalog before installing.");
        incoming = new File(context.getFilesDir(), "apk-library/download-" + job.id + ".apk");
        set(job, DOWNLOADING, 0, "Requesting a short-lived catalog download link.");
        ApkCatalogClient.Download download = client.download(job.release);
        downloadToFile(job, download, incoming);
        checkCancelled(job);
        set(job, VERIFYING, 0, "Checking downloaded bytes, package, version and signing certificate.");
        ApkVerifier.Verified verified = ApkVerifier.verify(context, incoming, download.release, false);
        checkCancelled(job);
        installedBefore = history.captureInstalled(job.id);
        checkCancelled(job);
        install(job, incoming, false, verified);
        ApkVerifier.Verified actual = ApkVerifier.verifyInstalledCopy(context, incoming);
        if (actual.versionCode != verified.versionCode || !actual.sha256.equals(verified.sha256))
          throw new Exception("Installed APK verification did not match the verified download.");
        history.commitInstalled(incoming, verified, installedBefore);
        SelfUpdateRecovery.clear(context);
        incoming = null; installedBefore = null;
        set(job, SUCCESS, 100, "Install succeeded. " + job.detail);
      }
    } catch (CancelledException e) {
      set(job, CANCELLED, job.progress, "Cancelled. " + e.getMessage());
    } catch (Exception e) {
      if (job.cancelRequested) set(job, CANCELLED, job.progress, "Cancelled. " + safeMessage(e));
      else set(job, FAILED, job.progress, safeMessage(e));
    } finally {
      if (incoming != null && incoming.exists()) incoming.delete();
      if (installedBefore != null && installedBefore.exists()) installedBefore.delete();
      job.connection = null; job.process = null;
      notifyChanged();
    }
  }

  private void runLocalJob(Job job) throws Exception {
    File staged = new File(context.getFilesDir(), "apk-library/local-" + job.id + ".apk");
    File installedBefore = null;
    try {
      set(job, DOWNLOADING, 0, "Copying the selected APK into AliOS private storage.");
      copyLocalBounded(job, job.localFile, staged);
      checkCancelled(job);
      set(job, VERIFYING, 0, "Rechecking package, version, manifest API, permissions, APK SHA-256 and signer.");
      ApkVerifier.Verified verified = ApkVerifier.inspectLocal(context, staged);
      ApkVerifier.Verified expected = job.localExpected;
      if (verified.ownerTrustRequired || !verified.sha256.equals(expected.sha256)
          || !verified.packageName.equals(expected.packageName) || verified.versionCode != expected.versionCode
          || !verified.signerSha256.equals(expected.signerSha256) || verified.minSdk != expected.minSdk)
        throw new Exception("APK identity changed after its owner confirmation; review it again before installing.");
      checkCancelled(job);
      boolean selfUpdate = context.getPackageName().equals(verified.packageName);
      if (selfUpdate) installedBefore = history.captureInstalled(job.id);
      checkCancelled(job);
      install(job, staged, false, verified);
      if (selfUpdate) {
        ApkVerifier.Verified actual = ApkVerifier.verifyInstalledCopy(context, staged);
        if (actual.versionCode != verified.versionCode || !actual.sha256.equals(verified.sha256))
          throw new Exception("Installed AliOS did not match the verified local APK.");
        history.commitInstalled(staged, verified, installedBefore);
        installedBefore = null;
        SelfUpdateRecovery.clear(context);
      } else {
        PackageInfo installed = context.getPackageManager().getPackageInfo(verified.packageName, PackageManager.GET_SIGNATURES);
        String installedSigner = installed.signatures != null && installed.signatures.length == 1
            ? ApkVerifier.certificateFingerprint(installed.signatures[0]) : "";
        if (installed.versionCode != verified.versionCode || !ApkTrustRules.sameSigner(installedSigner, verified.signerSha256))
          throw new Exception("Installed third-party package did not match the confirmed version and signer.");
      }
      set(job, SUCCESS, 100, "Install succeeded. " + job.detail);
    } finally {
      if (staged.exists()) staged.delete();
      if (installedBefore != null && installedBefore.exists()) installedBefore.delete();
    }
  }

  private static void copyLocalBounded(Job job, File source, File target) throws Exception {
    if (source == null || !source.isFile() || source.length() < 1024 || source.length() > MAX_APK_BYTES)
      throw new Exception("Selected APK is missing or outside the supported 300 MiB limit.");
    File parent = target.getParentFile();
    if (!parent.exists() && !parent.mkdirs()) throw new Exception("Could not create private APK staging directory.");
    java.io.FileInputStream input = new java.io.FileInputStream(source);
    FileOutputStream output = null;
    long total = 0;
    try {
      output = new FileOutputStream(target, false); byte[] buffer = new byte[32768]; int count;
      while ((count = input.read(buffer)) != -1) {
        if (job.cancelRequested) throw new CancelledException("Operation stopped by user.");
        total += count; if (total > MAX_APK_BYTES) throw new Exception("Selected APK exceeded the 300 MiB safe limit.");
        output.write(buffer, 0, count);
      }
      output.getFD().sync();
    } finally { try { input.close(); } catch (Throwable ignored) { } if (output != null) try { output.close(); } catch (Throwable ignored) { } }
    if (total != source.length()) throw new Exception("Selected APK changed while being copied.");
  }

  private void runRollback(Job job) throws Exception {
    File installedBefore = null;
    try {
      set(job, VERIFYING, 0, "Verifying the previously retained APK and its stored SHA-256.");
      if (!history.hasPrevious()) throw new Exception("No verified previous APK is available for rollback.");
      File previous = history.previous();
      ApkVerifier.Verified verified = ApkVerifier.verifyLocal(context, previous, history.previousHash(), history.previousVersionCode(), true);
      checkCancelled(job);
      installedBefore = history.captureInstalled(job.id);
      checkCancelled(job);
      set(job, INSTALLING, 0, "Installing the explicitly confirmed rollback with root pm install -r -d.");
      if (!SelfUpdateRecovery.arm(context, verified, installedVersionCode())) throw new Exception("Could not persist the rollback recovery marker.");
      RootResult result = rootInstall(job, previous, true);
      job.detail = result.report;
      if (result.exitCode != 0 || !result.output.contains("Success")) { SelfUpdateRecovery.clear(context); throw new Exception("Rollback install failed. " + result.report); }
      ApkVerifier.Verified installed = ApkVerifier.verifyInstalledCopy(context, previous);
      if (installed.versionCode != verified.versionCode || !installed.sha256.equals(verified.sha256))
        throw new Exception("Rollback APK failed post-install identity verification. " + result.report);
      history.commitRollback(previous, verified, installedBefore);
      SelfUpdateRecovery.clear(context);
      installedBefore = null;
      set(job, SUCCESS, 100, "Rollback succeeded. " + result.report);
    } finally { if (installedBefore != null && installedBefore.exists()) installedBefore.delete(); }
  }

  private void downloadToFile(final Job job, ApkCatalogClient.Download download, File target) throws Exception {
    if (download.release.sizeBytes < 1024 || download.release.sizeBytes > MAX_APK_BYTES)
      throw new Exception("Catalog APK size is outside the supported safe limit.");
    HttpURLConnection connection = (HttpURLConnection) download.url.openConnection();
    job.connection = connection;
    connection.setInstanceFollowRedirects(false);
    connection.setConnectTimeout(12000);
    connection.setReadTimeout(20000);
    connection.setRequestMethod("GET");
    connection.setRequestProperty("Accept", "application/vnd.android.package-archive, application/octet-stream");
    int status = connection.getResponseCode();
    if (status != HttpURLConnection.HTTP_OK) throw new Exception("APK download failed (HTTP " + status + ").");
    long contentLength = connection.getContentLength();
    if (contentLength >= 0 && contentLength != download.release.sizeBytes) throw new Exception("Download length does not match catalog metadata.");
    File parent = target.getParentFile();
    if (!parent.exists() && !parent.mkdirs()) throw new Exception("Could not create private APK download directory.");
    InputStream input = connection.getInputStream();
    FileOutputStream output = null;
    long total = 0;
    try {
      output = new FileOutputStream(target, false);
      byte[] buffer = new byte[32768]; int count; int lastPercent = -1;
      while ((count = input.read(buffer)) != -1) {
        checkCancelled(job);
        total += count;
        if (total > download.release.sizeBytes || total > MAX_APK_BYTES) throw new Exception("APK download exceeded the catalog size.");
        output.write(buffer, 0, count);
        int percent = (int) Math.min(100, (total * 100L) / download.release.sizeBytes);
        if (percent != lastPercent) { lastPercent = percent; set(job, DOWNLOADING, percent, "Downloading " + percent + "%."); }
      }
      output.getFD().sync();
    } finally {
      try { input.close(); } catch (Throwable ignored) { }
      if (output != null) try { output.close(); } catch (Throwable ignored) { }
      connection.disconnect(); job.connection = null;
    }
    if (total != download.release.sizeBytes) throw new Exception("Downloaded APK length does not match catalog metadata.");
  }

  private void install(Job job, File apk, boolean downgrade, ApkVerifier.Verified verified) throws Exception {
    checkCancelled(job);
    boolean selfUpdate = verified != null && context.getPackageName().equals(verified.packageName);
    if (selfUpdate && !SelfUpdateRecovery.arm(context, verified, installedVersionCode()))
      throw new Exception("Could not persist the self-update recovery marker; installation was not started.");
    set(job, INSTALLING, 0, selfUpdate ? "Installing AliOS; a durable result marker is armed for launcher restart." : "Running root pm install -r.");
    RootResult result = rootInstall(job, apk, downgrade);
    job.detail = result.report;
    if (result.exitCode != 0 || !result.output.contains("Success")) {
      if (selfUpdate) SelfUpdateRecovery.clear(context);
      throw new Exception("Root APK install failed. " + result.report);
    }
  }

  private int installedVersionCode() {
    try { return context.getPackageManager().getPackageInfo(context.getPackageName(), 0).versionCode; }
    catch (Exception ignored) { return -1; }
  }

  private RootResult rootInstall(Job job, File apk, boolean downgrade) throws Exception {
    String safeId = job.id.replaceAll("[^A-Za-z0-9_-]", "");
    String stage = "/data/local/tmp/alios-install-" + safeId + ".apk";
    String command = "cp " + quote(apk.getAbsolutePath()) + " " + quote(stage)
        + " && chmod 644 " + quote(stage) + " && pm install -r " + (downgrade ? "-d " : "") + quote(stage)
        + "; code=$?; rm -f " + quote(stage) + "; exit $code";
    Process process = new ProcessBuilder("su", "-c", command).redirectErrorStream(true).start();
    job.process = process;
    StringBuilder output = new StringBuilder();
    BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream(), "UTF-8"));
    String line;
    while ((line = reader.readLine()) != null) {
      if (output.length() < 8192) output.append(line).append('\n');
    }
    int exit = process.waitFor();
    job.process = null;
    String text = output.toString().trim();
    if (text.length() > 1200) text = text.substring(text.length() - 1200);
    return new RootResult(exit, output.toString(), "pm stdout=" + (text.length() == 0 ? "<empty>" : text) + "; exit code=" + exit + ".");
  }

  private static String quote(String value) { return "'" + value.replace("'", "'\\''") + "'"; }
  private void checkCancelled(Job job) throws CancelledException { if (job.cancelRequested) throw new CancelledException("Operation stopped by user."); }
  private static boolean terminal(String state) { return SUCCESS.equals(state) || FAILED.equals(state) || CANCELLED.equals(state); }
  private static String safeMessage(Exception e) { String value = e.getMessage(); return value == null || value.length() == 0 ? e.getClass().getSimpleName() : value; }

  private void set(Job job, String state, int progress, String detail) {
    job.state = state; job.progress = progress; job.detail = detail; notifyChanged();
  }

  private void notifyChanged() {
    final Listener target = listener;
    if (target == null) return;
    final List<Job> copy = snapshot();
    main.post(new Runnable() { @Override public void run() { Listener current = listener; if (current != null) current.onQueueChanged(copy); } });
  }

  private static final class RootResult {
    final int exitCode; final String output; final String report;
    RootResult(int code, String text, String description) { exitCode = code; output = text; report = description; }
  }
  private static final class CancelledException extends Exception { CancelledException(String message) { super(message); } }
}
