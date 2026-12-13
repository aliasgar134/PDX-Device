package com.alios.launcher;

import android.util.Base64;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.Locale;

/** Narrow OpenCode chat client. It never calls shell, terminal, file, or attachment endpoints. */
final class OpenCodeClient {
  private static final int CONNECT_TIMEOUT_MS = 7000;
  private static final int READ_TIMEOUT_MS = 6000;
  private static final long REPLY_TIMEOUT_MS = 45000L;
  private static final int MAX_PROMPT_CHARS = 2000;
  private String endpoint, username, password, sessionId;

  synchronized boolean connected() { return sessionId != null && endpoint != null && password != null; }

  synchronized String connect(String address, String user, String secret, boolean livePolicyVerified) throws Exception {
    if (!livePolicyVerified) throw new Exception("First verify on this exact PC/server that a wildcard-deny session blocks tool calls. AliOS has not live-tested your server.");
    String base = validateEndpoint(address);
    if (user == null || user.trim().length() == 0 || user.length() > 80) throw new Exception("Enter the OpenCode server username.");
    if (secret == null || secret.length() == 0 || secret.length() > 256) throw new Exception("Enter the OpenCode server password.");
    JSONObject body = new JSONObject();
    body.put("title", "AliOS Code · no tools");
    JSONArray permissions = new JSONArray();
    permissions.put(new JSONObject().put("action", "*").put("resource", "*").put("effect", "deny"));
    body.put("permissions", permissions);

    JSONObject result = request(base, user.trim(), secret, "POST", "/api/session", body);
    JSONObject data = result.optJSONObject("data");
    String id = data == null ? "" : data.optString("id", "");
    if (!safeSessionId(id) || !safePermissions(data.optJSONArray("permissions"))) {
      if (safeSessionId(id)) try { request(base, user.trim(), secret, "DELETE", "/api/session/" + id, null); } catch (Throwable ignored) { }
      throw new Exception("This OpenCode server did not confirm the required no-tools policy. No prompt was sent; AliOS attempted to delete the session.");
    }
    disconnect();
    endpoint = base;
    username = user.trim();
    password = secret;
    sessionId = id;
    return "Connected. The server echoed the wildcard-deny rule; real-server enforcement is owner-attested.";
  }

  synchronized String send(String prompt) throws Exception {
    if (!connected()) throw new Exception("Connect OpenCode on the TV first.");
    if (prompt == null) throw new Exception("Enter a question first.");
    String text = prompt.trim();
    if (text.length() == 0) throw new Exception("Enter a question first.");
    if (text.length() > MAX_PROMPT_CHARS) throw new Exception("Keep the question under 2,000 characters.");
    verifySessionPolicy();

    JSONObject body = new JSONObject();
    body.put("text", text);
    JSONObject accepted = request(endpoint, username, password, "POST", "/api/session/" + sessionId + "/prompt", body);
    JSONObject queued = accepted.optJSONObject("data");
    if (queued == null || !safeSessionId(sessionId)) throw new Exception("OpenCode did not accept the question.");
    long since = jsonTime(queued.optJSONObject("time"), "created", System.currentTimeMillis());
    long deadline = System.currentTimeMillis() + REPLY_TIMEOUT_MS;
    while (System.currentTimeMillis() < deadline) {
      JSONObject response = request(endpoint, username, password, "GET", "/api/session/" + sessionId + "/message?limit=20&order=desc", null);
      JSONArray messages = response.optJSONArray("data");
      Reply answer = completedAnswer(messages, since);
      if (answer != null) {
        if (answer.hasTool) {
          disconnect();
          throw new Exception("OpenCode returned a tool record. The session was disconnected; re-check server policy before reconnecting.");
        }
        return answer.text;
      }
      try { Thread.sleep(700L); }
      catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new Exception("OpenCode request was interrupted."); }
    }
    throw new Exception("OpenCode did not finish within 45 seconds. Try again after checking the PC/server.");
  }

  synchronized void disconnect() {
    String oldEndpoint = endpoint, oldUser = username, oldPassword = password, oldSession = sessionId;
    endpoint = null; username = null; password = null; sessionId = null;
    if (oldEndpoint != null && oldUser != null && oldPassword != null && safeSessionId(oldSession)) {
      try { request(oldEndpoint, oldUser, oldPassword, "DELETE", "/api/session/" + oldSession, null); }
      catch (Throwable ignored) { }
    }
  }

  synchronized String safeStatusJson() {
    return "{\"connected\":" + connected() + ",\"tool_access\":\"owner-attested\"}";
  }

  private void verifySessionPolicy() throws Exception {
    JSONObject response = request(endpoint, username, password, "GET", "/api/session/" + sessionId, null);
    JSONObject data = response.optJSONObject("data");
    if (data == null || !safePermissions(data.optJSONArray("permissions"))) {
      disconnect();
      throw new Exception("OpenCode no longer reports the no-tools policy. AliOS disconnected locally; server-side deletion is best-effort.");
    }
  }

  private static final class Reply {
    final String text; final boolean hasTool;
    Reply(String value, boolean tool) { text=value; hasTool=tool; }
  }

  private static Reply completedAnswer(JSONArray messages, long since) {
    if (messages == null) return null;
    JSONObject chosen = null;
    double newest = -1;
    for (int i = 0; i < messages.length(); i++) {
      JSONObject message = messages.optJSONObject(i);
      if (message == null || !"assistant".equals(message.optString("type", ""))) continue;
      JSONObject time = message.optJSONObject("time");
      double created = normalizedTime(time, "created");
      if (created < since) continue;
      JSONArray parts = message.optJSONArray("content");
      if (parts != null) for (int j = 0; j < parts.length(); j++) {
        JSONObject part = parts.optJSONObject(j);
        if (part != null && "tool".equals(part.optString("type", ""))) return new Reply("", true);
      }
      double completed = normalizedTime(time, "completed");
      if (completed > 0 && created > newest) { chosen = message; newest = created; }
    }
    if (chosen == null) return null;
    JSONArray content = chosen.optJSONArray("content");
    StringBuilder out = new StringBuilder();
    if (content != null) for (int i = 0; i < content.length(); i++) {
      JSONObject part = content.optJSONObject(i);
      if (part != null && "text".equals(part.optString("type", ""))) {
        String text = part.optString("text", "");
        if (text.length() > 0) { if (out.length() > 0) out.append('\n'); out.append(text); }
      }
    }
    String answer = out.toString().trim();
    if (answer.length() > 4000) answer = answer.substring(0, 4000) + "…";
    return new Reply(answer.length() == 0 ? "OpenCode returned no text. The client policy check is still active." : answer, false);
  }

  private static double normalizedTime(JSONObject time, String key) {
    if (time == null || !time.has(key) || time.isNull(key)) return 0;
    double value = time.optDouble(key, 0);
    return value > 0 && value < 1000000000000d ? value * 1000d : value;
  }

  private static long jsonTime(JSONObject time, String key, long fallback) {
    double value = normalizedTime(time, key);
    return value > 0 ? (long) value : fallback;
  }

  private static boolean safePermissions(JSONArray rules) {
    if (rules == null || rules.length() != 1) return false;
    JSONObject rule = rules.optJSONObject(0);
    return rule != null && "*".equals(rule.optString("action", ""))
        && "*".equals(rule.optString("resource", ""))
        && "deny".equals(rule.optString("effect", ""));
  }

  private static boolean safeSessionId(String id) {
    return id != null && id.length() >= 4 && id.length() <= 128 && id.startsWith("ses")
        && id.matches("[A-Za-z0-9_-]+");
  }

  private static String validateEndpoint(String input) throws Exception {
    if (input == null || input.trim().length() == 0 || input.length() > 250) throw new Exception("Enter the PC/server OpenCode URL.");
    URL url;
    try { url = new URL(input.trim()); } catch (Exception e) { throw new Exception("OpenCode URL is invalid."); }
    String scheme = url.getProtocol().toLowerCase(Locale.US);
    String host = url.getHost();
    if (!("http".equals(scheme) || "https".equals(scheme)) || host.length() == 0 || url.getUserInfo() != null
        || url.getQuery() != null || url.getRef() != null || !(url.getPath().length() == 0 || "/".equals(url.getPath()))) {
      throw new Exception("Use an HTTP(S) server origin only; do not include a path or credentials.");
    }
    if ("http".equals(scheme) && !privateHttpHost(host)) throw new Exception("Use HTTPS for public hosts; plain HTTP is allowed only for a private LAN server.");
    int port = url.getPort();
    if (port == 0 || port > 65535) throw new Exception("OpenCode port is invalid.");
    return scheme + "://" + host + (port < 0 ? "" : ":" + port);
  }

  private static boolean privateHttpHost(String host) {
    if (host.toLowerCase(Locale.US).endsWith(".local")) return true;
    String[] p = host.split("\\.");
    if (p.length != 4) return false;
    try {
      int a = Integer.parseInt(p[0]), b = Integer.parseInt(p[1]), c = Integer.parseInt(p[2]), d = Integer.parseInt(p[3]);
      if (a < 0 || a > 255 || b < 0 || b > 255 || c < 0 || c > 255 || d < 0 || d > 255) return false;
      return a == 10 || a == 192 && b == 168 || a == 172 && b >= 16 && b <= 31;
    } catch (NumberFormatException e) { return false; }
  }

  private static JSONObject request(String base, String user, String secret, String method, String path, JSONObject body) throws Exception {
    HttpURLConnection connection = null;
    try {
      connection = (HttpURLConnection) new URL(base + path).openConnection();
      connection.setRequestMethod(method);
      connection.setInstanceFollowRedirects(false);
      connection.setConnectTimeout(CONNECT_TIMEOUT_MS);
      connection.setReadTimeout(READ_TIMEOUT_MS);
      connection.setUseCaches(false);
      connection.setRequestProperty("Accept", "application/json");
      connection.setRequestProperty("Authorization", "Basic " + Base64.encodeToString((user + ":" + secret).getBytes("UTF-8"), Base64.NO_WRAP));
      if (body != null) {
        byte[] bytes = body.toString().getBytes("UTF-8");
        connection.setDoOutput(true);
        connection.setRequestProperty("Content-Type", "application/json; charset=utf-8");
        connection.setFixedLengthStreamingMode(bytes.length);
        OutputStream out = connection.getOutputStream();
        try { out.write(bytes); out.flush(); } finally { out.close(); }
      }
      int code = connection.getResponseCode();
      if (code < 200 || code >= 300) throw new Exception("OpenCode server returned HTTP " + code + ".");
      InputStream in = connection.getInputStream();
      ByteArrayOutputStream out = new ByteArrayOutputStream();
      byte[] buffer = new byte[4096]; int n;
      while ((n = in.read(buffer)) > 0) {
        if (out.size() + n > 512 * 1024) throw new Exception("OpenCode response was too large.");
        out.write(buffer, 0, n);
      }
      in.close();
      return new JSONObject(out.toString("UTF-8"));
    } catch (java.net.SocketTimeoutException e) { throw new Exception("OpenCode server timed out."); }
    catch (java.io.IOException e) { throw new Exception("Could not reach the OpenCode PC/server."); }
    catch (org.json.JSONException e) { throw new Exception("OpenCode returned an invalid response."); }
    finally { if (connection != null) connection.disconnect(); }
  }
}
