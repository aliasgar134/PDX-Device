package com.alios.launcher;

import java.util.HashMap;
import java.util.Map;

/** Dependency-free policy checks; run with java after compiling ApkTrustRules.java. */
public final class ApkTrustRulesTest {
  private static int checks;
  private ApkTrustRulesTest() { }
  public static void main(String[] args) {
    String a = repeat('a'), b = repeat('b');
    check(ApkTrustRules.sameSigner(a, a.toUpperCase()), "case-insensitive certificate fingerprint match");
    check(!ApkTrustRules.sameSigner(a, b), "different signer must not match");
    check(!ApkTrustRules.sameSigner("bad", a), "malformed signer must not match");

    check(ApkTrustRules.decision("com.alios.launcher", "com.alios.launcher", true, a, a, b).equals(ApkTrustRules.ALLOW), "AliOS self-update uses installed AliOS signer, not owner trust map");
    check(ApkTrustRules.decision("com.alios.launcher", "com.alios.launcher", true, a, b, b).equals(ApkTrustRules.BLOCK), "AliOS signer mismatch remains blocked");
    check(ApkTrustRules.decision("com.example.player", "com.alios.launcher", true, a, a, b).equals(ApkTrustRules.ALLOW), "installed third-party update uses that app's signer");
    check(ApkTrustRules.decision("com.example.player", "com.alios.launcher", true, a, b, b).equals(ApkTrustRules.BLOCK), "installed third-party signer rotation is blocked");
    check(ApkTrustRules.decision("com.example.player", "com.alios.launcher", false, "", a, "").equals(ApkTrustRules.OWNER_TRUST_REQUIRED), "new package requires an explicit owner trust action");
    check(ApkTrustRules.decision("com.example.player", "com.alios.launcher", false, "", a, a).equals(ApkTrustRules.ALLOW), "new package can update only after package-scoped signer trust exists");
    Map<String, String> trustStore = new HashMap<String, String>();
    trustStore.put("com.example.player", a);
    trustStore.put("com.example.other", b);
    check(ApkTrustRules.decisionFromTrustStore("com.example.player", "com.alios.launcher", false, "", a, trustStore).equals(ApkTrustRules.ALLOW), "trust-store fingerprint applies to matching package");
    check(ApkTrustRules.decisionFromTrustStore("com.example.untrusted", "com.alios.launcher", false, "", a, trustStore).equals(ApkTrustRules.OWNER_TRUST_REQUIRED), "another package's stored signer never authorizes an install");
    check(ApkTrustRules.decisionFromTrustStore("com.example.player", "com.alios.launcher", false, "", b, trustStore).equals(ApkTrustRules.OWNER_TRUST_REQUIRED), "package-scoped signer rotation requires a new owner decision");

    check(ApkTrustRules.versionAllowed(5, 5, false), "same version is allowed");
    check(ApkTrustRules.versionAllowed(5, 6, false), "higher version is allowed");
    check(!ApkTrustRules.versionAllowed(5, 4, false), "lower version is rejected by default");
    check(ApkTrustRules.versionAllowed(5, 4, true), "explicit rollback may use a lower version");
    check(!ApkTrustRules.versionAllowed(5, 0, true), "invalid version remains blocked even with downgrade confirmation");

    check(ApkTrustRules.rollbackAllowed("com.alios.launcher", "com.alios.launcher", a, a, true, true), "AliOS rollback requires current signer and owner confirmation");
    check(!ApkTrustRules.rollbackAllowed("com.alios.launcher", "com.alios.launcher", a, b, true, true), "rollback signer mismatch is blocked");
    check(!ApkTrustRules.rollbackAllowed("com.example.player", "com.alios.launcher", a, a, true, true), "third-party rollback is not granted by AliOS policy");
    check(!ApkTrustRules.rollbackAllowed("com.alios.launcher", "com.alios.launcher", a, a, true, false), "rollback without confirmation is blocked");
    System.out.println("ApkTrustRulesTest: " + checks + " checks passed");
  }
  private static String repeat(char c) { StringBuilder b = new StringBuilder(); for(int i=0;i<64;i++) b.append(c); return b.toString(); }
  private static void check(boolean ok, String message) { checks++; if(!ok) throw new AssertionError(message); }
}
