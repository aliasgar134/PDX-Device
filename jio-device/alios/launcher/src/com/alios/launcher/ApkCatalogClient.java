package com.alios.launcher;

import org.json.JSONArray;
import org.json.JSONObject;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;

/** HTTPS-only TV client for the owner-scoped, read-only release catalog. */
final class ApkCatalogClient {
  static final class Download {
    final URL url;
    final ApkRelease release;
    Download(URL value, ApkRelease metadata) { url = value; release = metadata; }
  }

  private final String base;
  private final String token;

  ApkCatalogClient(String address, String deviceToken) throws Exception {
    if (address == null || deviceToken == null || deviceToken.trim().length() < 32)
      throw new Exception("Enter the configured TV device token and HTTPS catalog URL.");
    URL parsed = new URL(address.trim());
    if (!"https".equalsIgnoreCase(parsed.getProtocol()) || parsed.getHost().length() == 0
        || parsed.getUserInfo() != null || parsed.getQuery() != null || parsed.getRef() != null)
      throw new Exception("Catalog URL must be an HTTPS origin or path without credentials, query, or fragment.");
    String value = address.trim();
    while (value.endsWith("/")) value = value.substring(0, value.length() - 1);
    base = value;
    token = deviceToken.trim();
  }

  ArrayList<ApkRelease> listReleases() throws Exception {
    JSONObject response = api("/api/device/releases");
    JSONArray array = response.optJSONArray("releases");
    if (array == null || array.length() > 100) throw new Exception("The catalog response was invalid.");
    ArrayList<ApkRelease> releases = new ArrayList<ApkRelease>();
    for (int i = 0; i < array.length(); i++) releases.add(ApkRelease.fromJson(array.optJSONObject(i)));
    return releases;
  }

  Download download(ApkRelease expected) throws Exception {
    JSONObject response = api("/api/device/download?id=" + java.net.URLEncoder.encode(expected.id, "UTF-8"));
    if (response.optInt("expires_in", -1) != 60) throw new Exception("The signed download link expiry was invalid.");
    ApkRelease release = ApkRelease.fromJson(response.optJSONObject("release"));
    if (!expected.id.equals(release.id) || expected.versionCode != release.versionCode
        || expected.sizeBytes != release.sizeBytes || !expected.sha256.equals(release.sha256))
      throw new Exception("Catalog metadata changed after the release was selected. Refresh and retry.");
    URL target = new URL(response.optString("url", ""));
    if (!"https".equalsIgnoreCase(target.getProtocol()) || target.getHost().length() == 0
        || target.getUserInfo() != null || target.getRef() != null)
      throw new Exception("Storage returned an invalid HTTPS download link.");
    return new Download(target, release);
  }

  private JSONObject api(String path) throws Exception {
    HttpURLConnection connection = null;
    try {
      URL url = new URL(base + path);
      connection = (HttpURLConnection) url.openConnection();
      connection.setInstanceFollowRedirects(false);
      connection.setConnectTimeout(8000);
      connection.setReadTimeout(12000);
      connection.setRequestMethod("GET");
      connection.setRequestProperty("Authorization", "Bearer " + token);
      connection.setRequestProperty("Accept", "application/json");
      int status = connection.getResponseCode();
      InputStream stream = status >= 400 ? connection.getErrorStream() : connection.getInputStream();
      String body = readBounded(stream, 1024 * 1024);
      if (status < 200 || status >= 300) throw new Exception("Catalog request failed (HTTP " + status + ").");
      try { return new JSONObject(body); }
      catch (Exception e) { throw new Exception("The catalog returned invalid JSON."); }
    } finally { if (connection != null) connection.disconnect(); }
  }

  static String readBounded(InputStream input, int maxBytes) throws Exception {
    if (input == null) throw new Exception("The server returned an empty response.");
    ByteArrayOutputStream output = new ByteArrayOutputStream();
    byte[] buffer = new byte[8192];
    int count;
    try {
      while ((count = input.read(buffer)) != -1) {
        if (output.size() + count > maxBytes) throw new Exception("The server response was too large.");
        output.write(buffer, 0, count);
      }
    } finally { try { input.close(); } catch (Throwable ignored) { } }
    return output.toString("UTF-8");
  }
}
