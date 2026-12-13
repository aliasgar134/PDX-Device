package com.alios.launcher;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import java.io.File;
import java.util.Locale;

/** Explicit device-owner confirmation for a locally selected APK. */
final class LocalApkTrustPrompt {
  interface Installer { void enqueue(File apk, ApkVerifier.Verified verified); }
  interface Reporter { void report(String message); }
  private LocalApkTrustPrompt() { }

  static void show(final Activity activity, final File apk, final ApkVerifier.Verified candidate,
      final Installer installer, final Reporter reporter) {
    final boolean trustRequired = candidate.ownerTrustRequired;
    StringBuilder message = new StringBuilder();
    message.append("Package: ").append(candidate.packageName)
        .append("\nVersion: ").append(candidate.versionName.length() == 0 ? "(unnamed)" : candidate.versionName)
        .append(" (versionCode ").append(candidate.versionCode).append(')')
        .append("\nMinimum Android API (manifest): ").append(candidate.minSdk)
        .append("\nPermissions requested: ").append(candidate.permissions.length);
    if (candidate.permissions.length == 0) message.append("\n  None");
    else for (String permission : candidate.permissions) message.append("\n  ").append(permission);
    message.append("\nAPK size: ").append(String.format(Locale.US, "%,d bytes (%.2f MiB)", candidate.sizeBytes, candidate.sizeBytes / (1024.0 * 1024.0)))
        .append("\nAPK SHA-256: ").append(candidate.sha256)
        .append("\nSigner certificate SHA-256: ").append(candidate.signerSha256);
    if (trustRequired) {
      message.append("\n\nThis package is not installed. Trust this signer for this package only? Future updates must match this exact certificate fingerprint. This does not trust the AliOS signer or authorize any other package.");
    } else if (candidate.installed && !candidate.packageName.equals(activity.getPackageName())) {
      message.append("\n\nInstalled package signer matches. The update must retain this signer.");
    } else if (candidate.packageName.equals(activity.getPackageName())) {
      message.append("\n\nAliOS update: the APK signer matches the installed AliOS signer. Downgrades are blocked here; use the separately confirmed verified rollback action.");
    }
    String title = trustRequired ? "Trust this signer?" : candidate.packageName.equals(activity.getPackageName()) ? "Update AliOS?" : "Install APK?";
    AlertDialog dialog = new AlertDialog.Builder(activity).setTitle(title).setMessage(message.toString())
        .setNegativeButton("Cancel", null).setPositiveButton(trustRequired ? "Trust this signer & install" : "Install", null).create();
    dialog.setOnShowListener(new DialogInterface.OnShowListener() {
      @Override public void onShow(DialogInterface ignored) {
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
          if (trustRequired && !ApkVerifier.trustNewPackage(activity, candidate)) {
            dialog.dismiss(); reporter.report("Could not save package-specific signer trust; no installation was queued."); return;
          }
          dialog.dismiss();
          new Thread(new Runnable() { @Override public void run() {
            try {
              ApkVerifier.Verified confirmed = ApkVerifier.inspectLocal(activity, apk);
              if (confirmed.ownerTrustRequired) throw new Exception("Signer trust was not retained; review the APK and confirm again.");
              if (!confirmed.sha256.equals(candidate.sha256) || !confirmed.packageName.equals(candidate.packageName)
                  || confirmed.versionCode != candidate.versionCode || !confirmed.signerSha256.equals(candidate.signerSha256)
                  || confirmed.minSdk != candidate.minSdk || confirmed.sizeBytes != candidate.sizeBytes)
                throw new Exception("APK changed after confirmation; review the new file details before installing.");
              activity.runOnUiThread(new Runnable() { @Override public void run() { installer.enqueue(apk, confirmed); } });
            } catch (final Exception error) {
              activity.runOnUiThread(new Runnable() { @Override public void run() { reporter.report(error.getMessage() == null ? "APK verification failed." : error.getMessage()); } });
            }
          }}).start();
        });
      }
    });
    dialog.show();
  }
}
