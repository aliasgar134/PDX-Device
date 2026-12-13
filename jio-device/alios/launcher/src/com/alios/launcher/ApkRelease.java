package com.alios.launcher;

import org.json.JSONObject;

/** Minimal, owner-catalog APK metadata returned to a paired TV device. */
final class ApkRelease {
  final String id;
  final String versionName;
  final String sha256;
  final int versionCode;
  final int minApi;
  final long sizeBytes;

  ApkRelease(String releaseId, String name, int code, String hash, long size, int api) {
    id = releaseId;
    versionName = name;
    versionCode = code;
    sha256 = hash;
    sizeBytes = size;
    minApi = api;
  }

  static ApkRelease fromJson(JSONObject value) throws Exception {
    if (value == null) throw new Exception("The catalog returned an invalid release.");
    String id = value.optString("id", "");
    String name = value.optString("version_name", "");
    String hash = value.optString("sha256", "").toLowerCase(java.util.Locale.US);
    int code = value.optInt("version_code", -1);
    int api = value.optInt("min_api", -1);
    long size = value.optLong("size_bytes", -1);
    if (!id.matches("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[1-8][0-9a-fA-F]{3}-[89aAbB][0-9a-fA-F]{3}-[0-9a-fA-F]{12}") || code < 1 || code > 1000000 || api < 23 || api > 100 || size < 1024 || size > 262144000
        || !name.matches("[0-9][A-Za-z0-9.+_-]{0,31}") || !hash.matches("[0-9a-f]{64}"))
      throw new Exception("The catalog returned invalid release metadata.");
    return new ApkRelease(id, name, code, hash, size, api);
  }
}
