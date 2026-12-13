package com.alios.launcher;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;

/** Durable result marker for installs that may terminate the launcher process. */
final class SelfUpdateRecovery {
  private static final String PREFIX = "apk_self_update_";
  private SelfUpdateRecovery() { }

  static boolean arm(Context context, ApkVerifier.Verified target, int priorVersion) {
    if (target == null || !context.getPackageName().equals(target.packageName)
        || !target.signerSha256.matches("[0-9a-f]{64}")) return false;
    SharedPreferences p = prefs(context);
    return p.edit().putBoolean(PREFIX + "pending", true)
        .putInt(PREFIX + "version", target.versionCode)
        .putInt(PREFIX + "prior", priorVersion)
        .putString(PREFIX + "signer", target.signerSha256)
        .putString(PREFIX + "sha", target.sha256)
        .commit();
  }

  static void clear(Context context) { prefs(context).edit().remove(PREFIX + "pending").remove(PREFIX + "version")
      .remove(PREFIX + "prior").remove(PREFIX + "signer").remove(PREFIX + "sha").commit(); }

  /** Returns a one-time honest report; empty means there was no interrupted self-update. */
  static String recover(Context context) {
    SharedPreferences p = prefs(context);
    if (!p.getBoolean(PREFIX + "pending", false)) return "";
    int expected = p.getInt(PREFIX + "version", -1), prior = p.getInt(PREFIX + "prior", -1);
    String expectedSigner = p.getString(PREFIX + "signer", "");
    String expectedHash = p.getString(PREFIX + "sha", "");
    String result;
    try {
      PackageInfo installed = context.getPackageManager().getPackageInfo(context.getPackageName(), PackageManager.GET_SIGNATURES);
      String actualSigner = installed.signatures != null && installed.signatures.length == 1
          ? ApkVerifier.certificateFingerprint(installed.signatures[0]) : "";
      String installedHash = installed.applicationInfo == null || installed.applicationInfo.sourceDir == null
          ? "" : ApkVerifier.sha256(new java.io.File(installed.applicationInfo.sourceDir));
      if (installed.versionCode == expected && ApkTrustRules.sameSigner(expectedSigner, actualSigner)
          && expectedHash.equals(installedHash)) {
        result = "AliOS self-update succeeded after launcher restart: versionCode " + expected
            + "; installed APK SHA-256 verified as " + installedHash + ".";
      } else {
        result = "AliOS self-update did not complete: expected versionCode " + expected
            + " with the existing signer; installed versionCode is " + installed.versionCode
            + (prior > 0 && installed.versionCode == prior ? " (previous version remains installed)." : ".");
      }
    } catch (Exception e) {
      result = "AliOS self-update result could not be verified; inspect the installed package before retrying.";
    }
    clear(context);
    return result;
  }

  private static SharedPreferences prefs(Context context) {
    return context.getApplicationContext().getSharedPreferences("alios_prefs", Context.MODE_PRIVATE);
  }
}
