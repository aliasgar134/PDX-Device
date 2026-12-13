package com.alios.launcher;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;

/** Retains the currently installed verified APK and one previous verified APK. */
final class ApkHistory {
  private final Context context;
  private final SharedPreferences prefs;
  private final File directory;

  ApkHistory(Context value) {
    context = value.getApplicationContext();
    prefs = context.getSharedPreferences("alios_prefs", Context.MODE_PRIVATE);
    directory = new File(context.getFilesDir(), "apk-library");
  }

  File current() { return new File(directory, "current.apk"); }
  File previous() { return new File(directory, "previous.apk"); }
  boolean hasPrevious() { return previous().isFile() && prefs.getString("apk_previous_sha", "").matches("[0-9a-f]{64}"); }
  String previousHash() { return prefs.getString("apk_previous_sha", ""); }
  int previousVersionCode() { return prefs.getInt("apk_previous_version", -1); }
  String previousVersionName() { return prefs.getString("apk_previous_name", ""); }

  File captureInstalled(String jobId) throws Exception {
    if (!directory.exists() && !directory.mkdirs()) throw new Exception("Could not create the private APK history directory.");
    PackageManager pm = context.getPackageManager();
    PackageInfo installed = pm.getPackageInfo(context.getPackageName(), PackageManager.GET_SIGNATURES);
    ApplicationInfo info = installed.applicationInfo;
    if (info == null || info.sourceDir == null) throw new Exception("The installed AliOS APK path is unavailable.");
    File copy = new File(directory, "installed-" + safe(jobId) + ".tmp");
    copy(new File(info.sourceDir), copy);
    ApkVerifier.verifyInstalledCopy(context, copy);
    return copy;
  }

  synchronized void commitInstalled(File downloaded, ApkVerifier.Verified verified, File installedBefore) throws Exception {
    if (!directory.exists() && !directory.mkdirs()) throw new Exception("Could not create the private APK history directory.");
    File currentNext = new File(directory, "current.next");
    File previousNext = new File(directory, "previous.next");
    copy(downloaded, currentNext);
    copy(installedBefore, previousNext);
    ApkVerifier.Verified stagedCurrent = ApkVerifier.verifyInstalledCopy(context, currentNext);
    if (!verified.sha256.equals(stagedCurrent.sha256) || verified.versionCode != stagedCurrent.versionCode)
      throw new Exception("The new APK changed while preparing local history.");
    ApkVerifier.Verified stagedPrevious = ApkVerifier.verifyInstalledCopy(context, previousNext);

    File current = current();
    File previous = previous();
    File currentBackup = new File(directory, "current.rollback");
    File previousBackup = new File(directory, "previous.rollback");
    delete(currentBackup); delete(previousBackup);
    boolean movedCurrent = current.exists() && current.renameTo(currentBackup);
    if (current.exists() && !movedCurrent) throw new Exception("Could not rotate the current APK history.");
    boolean movedPrevious = previous.exists() && previous.renameTo(previousBackup);
    if (previous.exists() && !movedPrevious) {
      if (movedCurrent) currentBackup.renameTo(current);
      throw new Exception("Could not rotate the previous APK history.");
    }
    boolean previousReady = previousNext.renameTo(previous);
    boolean currentReady = previousReady && currentNext.renameTo(current);
    if (!previousReady || !currentReady) {
      delete(current); delete(previous);
      if (movedCurrent) currentBackup.renameTo(current);
      if (movedPrevious) previousBackup.renameTo(previous);
      delete(currentNext); delete(previousNext);
      throw new Exception("Could not commit APK history; prior files were restored where possible.");
    }
    SharedPreferences.Editor edit = prefs.edit()
        .putString("apk_previous_sha", stagedPrevious.sha256)
        .putInt("apk_previous_version", stagedPrevious.versionCode)
        .putString("apk_previous_name", stagedPrevious.versionName)
        .putString("apk_current_sha", stagedCurrent.sha256)
        .putInt("apk_current_version", stagedCurrent.versionCode)
        .putString("apk_current_name", stagedCurrent.versionName);
    if (!edit.commit()) throw new Exception("APK was installed but local history metadata could not be saved.");
    delete(currentBackup); delete(previousBackup); delete(currentNext); delete(previousNext); delete(installedBefore);
    pruneExceptCurrentAndPrevious();
  }

  synchronized void commitRollback(File rollbackApk, ApkVerifier.Verified rollbackVerified, File installedBefore) throws Exception {
    // The rollback APK is the old previous; successful rollback makes it current and
    // preserves the formerly installed current APK as the single previous version.
    File currentNext = new File(directory, "current.next");
    File previousNext = new File(directory, "previous.next");
    copy(rollbackApk, currentNext);
    copy(installedBefore, previousNext);
    ApkVerifier.Verified oldInstalled = ApkVerifier.verifyInstalledCopy(context, previousNext);
    File current = current();
    File previous = previous();
    File currentBackup = new File(directory, "current.rollback");
    File previousBackup = new File(directory, "previous.rollback");
    delete(currentBackup); delete(previousBackup);
    boolean movedCurrent = current.exists() && current.renameTo(currentBackup);
    boolean movedPrevious = previous.exists() && previous.renameTo(previousBackup);
    boolean previousReady = previousNext.renameTo(previous);
    boolean currentReady = previousReady && currentNext.renameTo(current);
    if (!previousReady || !currentReady) {
      delete(current); delete(previous);
      if (movedCurrent) currentBackup.renameTo(current);
      if (movedPrevious) previousBackup.renameTo(previous);
      throw new Exception("Could not commit rollback history; prior files were restored where possible.");
    }
    if (!prefs.edit().putString("apk_current_sha", rollbackVerified.sha256)
        .putInt("apk_current_version", rollbackVerified.versionCode)
        .putString("apk_current_name", rollbackVerified.versionName)
        .putString("apk_previous_sha", oldInstalled.sha256)
        .putInt("apk_previous_version", oldInstalled.versionCode)
        .putString("apk_previous_name", oldInstalled.versionName).commit())
      throw new Exception("Rollback installed but history metadata could not be saved.");
    delete(currentBackup); delete(previousBackup); delete(currentNext); delete(previousNext); delete(installedBefore);
    pruneExceptCurrentAndPrevious();
  }

  void pruneExceptCurrentAndPrevious() {
    File[] files = directory.listFiles();
    if (files == null) return;
    for (File file : files) {
      String name = file.getName();
      if (!"current.apk".equals(name) && !"previous.apk".equals(name)) delete(file);
    }
  }

  static void copy(File source, File target) throws Exception {
    if (source == null || !source.isFile()) throw new Exception("APK history source is unavailable.");
    File parent = target.getParentFile();
    if (parent != null && !parent.exists() && !parent.mkdirs()) throw new Exception("Could not create APK history directory.");
    FileInputStream input = new FileInputStream(source);
    FileOutputStream output = null;
    try {
      output = new FileOutputStream(target, false);
      byte[] buffer = new byte[32768]; int count;
      while ((count = input.read(buffer)) != -1) output.write(buffer, 0, count);
      output.getFD().sync();
    } finally {
      try { input.close(); } catch (Throwable ignored) { }
      if (output != null) try { output.close(); } catch (Throwable ignored) { }
    }
  }

  private static String safe(String value) { return value == null ? "job" : value.replaceAll("[^A-Za-z0-9_-]", ""); }
  private static void delete(File file) { if (file != null && file.exists() && !file.delete()) android.util.Log.w("AliOS", "Could not delete APK history file: " + file.getName()); }
}
