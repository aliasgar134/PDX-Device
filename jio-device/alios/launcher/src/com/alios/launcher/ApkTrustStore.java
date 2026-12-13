package com.alios.launcher;

import android.content.Context;
import android.content.SharedPreferences;

/** Per-package local owner trust store. Fingerprints are certificate SHA-256 values. */
final class ApkTrustStore {
  private static final String PREFS = "alios_prefs";
  private static final String PREFIX = "apk_trusted_signer_";
  private final SharedPreferences preferences;

  ApkTrustStore(Context context) { preferences = context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE); }

  synchronized String get(String packageName) {
    if (!validPackage(packageName)) return "";
    String value = preferences.getString(PREFIX + packageName, "");
    return value != null && value.matches("[0-9a-fA-F]{64}") ? value.toLowerCase(java.util.Locale.US) : "";
  }

  synchronized boolean trust(String packageName, String signerSha256) {
    if (!validPackage(packageName) || signerSha256 == null || !signerSha256.matches("[0-9a-fA-F]{64}")) return false;
    return preferences.edit().putString(PREFIX + packageName, signerSha256.toLowerCase(java.util.Locale.US)).commit();
  }

  synchronized boolean forget(String packageName) {
    if (!validPackage(packageName)) return false;
    return preferences.edit().remove(PREFIX + packageName).commit();
  }

  static boolean validPackage(String value) {
    return value != null && value.length() <= 255 && value.matches("[A-Za-z_][A-Za-z0-9_]*(\\.[A-Za-z_][A-Za-z0-9_]*)+");
  }
}
