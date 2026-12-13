package com.alios.launcher;

import android.content.Context;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.os.Build;
import java.io.File;
import java.io.FileInputStream;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.Locale;

/** Device-side verifier for AliOS and owner-trusted third-party APKs. */
final class ApkVerifier {
  static final class Verified {
    final String sha256, versionName, packageName, signerSha256;
    final int versionCode, minSdk;
    final long sizeBytes;
    final String[] permissions;
    final boolean installed, ownerTrustRequired;
    Verified(String hash, int code, String name, String pkg, String signer, int min,
        long size, String[] requested, boolean isInstalled, boolean needsTrust) {
      sha256=hash; versionCode=code; versionName=name; packageName=pkg; signerSha256=signer;
      minSdk=min; sizeBytes=size; permissions=requested; installed=isInstalled; ownerTrustRequired=needsTrust;
    }
  }

  private ApkVerifier() { }

  /** Catalog releases remain AliOS-only and keep the existing release/hash/size checks. */
  static Verified verify(Context context, File apk, ApkRelease release, boolean allowDowngrade) throws Exception {
    if (release == null) throw new Exception("Selected catalog release is missing.");
    if (apk == null || !apk.isFile() || apk.length() < 1024 || apk.length() != release.sizeBytes)
      throw new Exception("Downloaded APK size does not match the catalog.");
    if (release.minApi > Build.VERSION.SDK_INT) throw new Exception("This release requires a newer Android version.");
    String actualHash = sha256(apk);
    if (!actualHash.equalsIgnoreCase(release.sha256)) throw new Exception("Downloaded APK SHA-256 does not match the catalog.");
    Verified result = inspect(context, apk, context.getPackageName(), release.versionCode, actualHash, release.sizeBytes, allowDowngrade);
    if (result.minSdk != release.minApi)
      throw new Exception("APK manifest minSdkVersion does not match the catalog metadata.");
    if (result.ownerTrustRequired) throw new Exception("AliOS self-update cannot use third-party owner trust.");
    return result;
  }

  /** Inspect a local APK before any owner confirmation; new packages return ownerTrustRequired. */
  static Verified inspectLocal(Context context, File apk) throws Exception {
    return inspect(context, apk, null, -1, null, -1, false);
  }

  private static Verified inspect(Context context, File apk, String expectedPackage, int expectedVersion,
      String expectedHash, long expectedSize, boolean allowDowngrade) throws Exception {
    if (apk == null || !apk.isFile() || apk.length() < 1024) throw new Exception("APK is missing or too small to be valid.");
    if (expectedSize >= 0 && apk.length() != expectedSize) throw new Exception("APK size does not match the selected release.");
    String actualHash = sha256(apk);
    if (expectedHash != null && !actualHash.equalsIgnoreCase(expectedHash)) throw new Exception("APK SHA-256 does not match the selected release.");
    PackageManager pm = context.getPackageManager();
    PackageInfo archive = pm.getPackageArchiveInfo(apk.getAbsolutePath(), PackageManager.GET_SIGNATURES | PackageManager.GET_PERMISSIONS);
    if (archive == null || !ApkTrustStore.validPackage(archive.packageName)) throw new Exception("APK manifest package name could not be verified.");
    if (expectedPackage != null && !expectedPackage.equals(archive.packageName))
      throw new Exception("APK package name does not match the selected AliOS release.");
    if (expectedVersion > 0 && archive.versionCode != expectedVersion)
      throw new Exception("APK versionCode does not match the selected catalog release.");
    if (archive.versionCode < 1) throw new Exception("APK versionCode is invalid.");
    if (archive.signatures == null || archive.signatures.length != 1)
      throw new Exception("APK must have exactly one verifiable signing certificate.");
    String candidateSigner = certificateSha256(archive.signatures[0]);
    int minSdk = ApkManifestReader.minSdkVersion(apk);
    if (minSdk > Build.VERSION.SDK_INT) throw new Exception("This APK requires Android API " + minSdk + ", newer than this device.");

    PackageInfo installedInfo = null;
    try { installedInfo = pm.getPackageInfo(archive.packageName, PackageManager.GET_SIGNATURES); }
    catch (PackageManager.NameNotFoundException ignored) { }
    boolean installed = installedInfo != null;
    String installedSigner = installed ? onlySigner(installedInfo.signatures) : "";
    ApkTrustStore trustStore = new ApkTrustStore(context);
    String decision = ApkTrustRules.decision(archive.packageName, context.getPackageName(), installed,
        installedSigner, candidateSigner, trustStore.get(archive.packageName));
    if (ApkTrustRules.BLOCK.equals(decision)) {
      if (installed && !archive.packageName.equals(context.getPackageName()))
        throw new Exception("Signer mismatch for " + archive.packageName + ". Uninstall the installed app first; AliOS will not replace it with a different signer.");
      throw new Exception("APK signer does not match the installed AliOS signing certificate.");
    }
    if (installed && !ApkTrustRules.versionAllowed(installedInfo.versionCode, archive.versionCode,
        allowDowngrade && archive.packageName.equals(context.getPackageName()))) {
      throw new Exception("Lower versionCode rejected. Only an explicitly confirmed AliOS rollback may downgrade.");
    }
    String[] permissions = archive.requestedPermissions == null ? new String[0] : archive.requestedPermissions.clone();
    return new Verified(actualHash, archive.versionCode, archive.versionName == null ? "" : archive.versionName,
        archive.packageName, candidateSigner, minSdk, apk.length(), permissions, installed,
        ApkTrustRules.OWNER_TRUST_REQUIRED.equals(decision));
  }

  /** Called only after a visible, explicit owner confirmation for a new package. */
  static boolean trustNewPackage(Context context, Verified verified) {
    if (verified == null || verified.installed || !verified.ownerTrustRequired
        || verified.packageName.equals(context.getPackageName())) return false;
    return new ApkTrustStore(context).trust(verified.packageName, verified.signerSha256);
  }

  static Verified verifyLocal(Context context, File apk, String expectedHash, int expectedVersion, boolean allowDowngrade) throws Exception {
    if (expectedHash == null || !expectedHash.matches("[0-9a-f]{64}")) throw new Exception("Stored rollback hash is missing or invalid.");
    if (apk == null || !apk.isFile() || !expectedHash.equals(sha256(apk))) throw new Exception("Rollback APK SHA-256 does not match its verified history record.");
    PackageInfo installed = context.getPackageManager().getPackageInfo(context.getPackageName(), PackageManager.GET_SIGNATURES);
    PackageInfo archive = context.getPackageManager().getPackageArchiveInfo(apk.getAbsolutePath(), PackageManager.GET_SIGNATURES | PackageManager.GET_PERMISSIONS);
    if (archive == null || !context.getPackageName().equals(archive.packageName) || archive.versionCode != expectedVersion)
      throw new Exception("Rollback APK package or version does not match verified history.");
    String currentSigner = onlySigner(installed.signatures), rollbackSigner = onlySigner(archive.signatures);
    boolean lower = archive.versionCode < installed.versionCode;
    if (lower && !ApkTrustRules.rollbackAllowed(archive.packageName, context.getPackageName(), currentSigner, rollbackSigner, true, allowDowngrade))
      throw new Exception("Rollback requires the installed AliOS signer and explicit owner confirmation.");
    if (!lower && !ApkTrustRules.sameSigner(currentSigner, rollbackSigner))
      throw new Exception("Rollback APK signer does not match the installed AliOS signing certificate.");
    if (!ApkTrustRules.versionAllowed(installed.versionCode, archive.versionCode, lower && allowDowngrade))
      throw new Exception("Rollback target version is invalid.");
    return fromArchive(apk, archive, rollbackSigner);
  }

  static Verified verifyInstalledCopy(Context context, File apk) throws Exception {
    if (apk == null || !apk.isFile() || apk.length() < 1024) throw new Exception("Installed APK backup is missing or invalid.");
    PackageManager pm = context.getPackageManager();
    PackageInfo archive = pm.getPackageArchiveInfo(apk.getAbsolutePath(), PackageManager.GET_SIGNATURES | PackageManager.GET_PERMISSIONS);
    if (archive == null || !context.getPackageName().equals(archive.packageName) || archive.signatures == null || archive.signatures.length != 1)
      throw new Exception("Installed APK backup has the wrong package or no single signer.");
    PackageInfo installed = pm.getPackageInfo(context.getPackageName(), PackageManager.GET_SIGNATURES);
    String signer = onlySigner(archive.signatures);
    if (!ApkTrustRules.sameSigner(onlySigner(installed.signatures), signer))
      throw new Exception("Installed APK backup signer does not match the running package.");
    return fromArchive(apk, archive, signer);
  }

  private static Verified fromArchive(File apk, PackageInfo archive, String signer) throws Exception {
    int minSdk = ApkManifestReader.minSdkVersion(apk);
    String[] permissions = archive.requestedPermissions == null ? new String[0] : archive.requestedPermissions.clone();
    return new Verified(sha256(apk), archive.versionCode, archive.versionName == null ? "" : archive.versionName,
        archive.packageName, signer, minSdk, apk.length(), permissions, true, false);
  }

  private static String onlySigner(Signature[] signatures) throws Exception {
    if (signatures == null || signatures.length != 1) throw new Exception("Package must have exactly one signing certificate.");
    return certificateSha256(signatures[0]);
  }

  static String certificateFingerprint(Signature signature) throws Exception { return certificateSha256(signature); }

  private static String certificateSha256(Signature signature) throws Exception {
    MessageDigest digest = MessageDigest.getInstance("SHA-256");
    byte[] bytes = digest.digest(signature.toByteArray());
    StringBuilder result = new StringBuilder(64);
    for (byte value : bytes) result.append(String.format(Locale.US, "%02x", value & 255));
    return result.toString();
  }

  static String sha256(File file) throws Exception {
    MessageDigest digest = MessageDigest.getInstance("SHA-256");
    FileInputStream input = new FileInputStream(file);
    try {
      byte[] buffer = new byte[32768]; int count;
      while ((count = input.read(buffer)) != -1) digest.update(buffer, 0, count);
    } finally { input.close(); }
    byte[] bytes = digest.digest();
    StringBuilder result = new StringBuilder(bytes.length * 2);
    for (byte value : bytes) result.append(String.format(Locale.US, "%02x", value & 255));
    return result.toString();
  }
}
