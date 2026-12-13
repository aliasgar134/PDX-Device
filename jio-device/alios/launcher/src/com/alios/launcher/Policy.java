package com.alios.launcher;

final class Policy {
  private Policy() {}

  static boolean canStop(String pkg, String ime, String keep, boolean persistent) {
    if (pkg == null || !pkg.matches("[a-zA-Z0-9_.]{1,180}") || persistent) return false;
    if (pkg.equals("com.alios.launcher") || pkg.equals("android") || pkg.startsWith("com.android.")) return false;
    if (pkg.startsWith("com.google.android.providers.") || pkg.startsWith("com.google.android.inputmethod.")) return false;
    if (ime != null && ime.startsWith(pkg + "/")) return false;
    return keep == null || !keep.contains("," + pkg + ",");
  }

  static String ring(String old, String pkg, int limit) {
    StringBuilder b = new StringBuilder("," + pkg);
    int count = 1;
    for (String item : old.split(",")) {
      if (item.length() == 0 || item.equals(pkg) || count >= limit) continue;
      b.append(',').append(item);
      count++;
    }
    return b.toString();
  }
}