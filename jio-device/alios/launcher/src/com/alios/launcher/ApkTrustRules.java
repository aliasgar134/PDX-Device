package com.alios.launcher;

import java.util.Map;

/** Pure policy functions for APK trust decisions; no Android or catalog dependency. */
final class ApkTrustRules {
  static final String ALLOW = "allow";
  static final String OWNER_TRUST_REQUIRED = "owner_trust_required";
  static final String BLOCK = "block";

  private ApkTrustRules() { }

  static boolean sameSigner(String candidate, String trusted) {
    return candidate != null && trusted != null && candidate.matches("[0-9a-fA-F]{64}")
        && trusted.matches("[0-9a-fA-F]{64}") && candidate.equalsIgnoreCase(trusted);
  }

  static String decision(String packageName, String aliosPackage, boolean installed,
      String installedSigner, String candidateSigner, String ownerTrustedSigner) {
    if (packageName == null || candidateSigner == null || !candidateSigner.matches("[0-9a-fA-F]{64}")) return BLOCK;
    if (packageName.equals(aliosPackage))
      return installed && sameSigner(candidateSigner, installedSigner) ? ALLOW : BLOCK;
    if (installed)
      return sameSigner(candidateSigner, installedSigner) ? ALLOW : BLOCK;
    return sameSigner(candidateSigner, ownerTrustedSigner) ? ALLOW : OWNER_TRUST_REQUIRED;
  }

  /** Reads only this APK package's fingerprint; another app's trust can never authorize it. */
  static String decisionFromTrustStore(String packageName, String aliosPackage, boolean installed,
      String installedSigner, String candidateSigner, Map<String, String> packageSigners) {
    String trusted = packageSigners == null || packageName == null ? null : packageSigners.get(packageName);
    return decision(packageName, aliosPackage, installed, installedSigner, candidateSigner, trusted);
  }

  static boolean versionAllowed(int installedVersionCode, int candidateVersionCode, boolean explicitDowngrade) {
    return installedVersionCode > 0 && candidateVersionCode > 0
        && (candidateVersionCode >= installedVersionCode || explicitDowngrade);
  }

  static boolean rollbackAllowed(String packageName, String aliosPackage, String currentSigner,
      String rollbackSigner, boolean targetIsLowerVersion, boolean ownerConfirmed) {
    return packageName != null && packageName.equals(aliosPackage) && ownerConfirmed
        && sameSigner(currentSigner, rollbackSigner) && targetIsLowerVersion;
  }
}
