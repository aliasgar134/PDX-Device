package com.alios.launcher;

import android.content.SharedPreferences;
import android.util.AtomicFile;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import org.json.JSONArray;
import org.json.JSONObject;

/** Versioned settings + Notes backup. Exported copies are plain text on shared storage. */
final class BackupManager {
  private static final int SCHEMA = 1;
  private static final int MAX_BACKUP_BYTES = 512 * 1024;
  private static final String PUBLIC_DIR = "/sdcard/AliOS/backup";
  private final MainActivity activity;

  BackupManager(MainActivity a) { activity = a; }

  File create() throws Exception {
    JSONObject root = new JSONObject();
    root.put("schema", SCHEMA);
    root.put("created", System.currentTimeMillis());
    JSONObject values = new JSONObject();
    for (Map.Entry<String, ?> e : activity.prefs.p.getAll().entrySet()) {
      String key = e.getKey();
      if (isTransient(key)) continue;
      Object v = e.getValue();
      JSONObject item = new JSONObject();
      if (v instanceof Boolean) { item.put("type", "boolean"); item.put("value", v); }
      else if (v instanceof Integer) { item.put("type", "int"); item.put("value", v); }
      else if (v instanceof Long) { item.put("type", "long"); item.put("value", v); }
      else if (v instanceof Float) { item.put("type", "float"); item.put("value", v); }
      else if (v instanceof String) { item.put("type", "string"); item.put("value", v); }
      else if (v instanceof Set) {
        JSONArray a = new JSONArray();
        for (Object s : (Set<?>) v) if (s instanceof String) a.put(s);
        item.put("type", "set"); item.put("value", a);
      } else continue;
      values.put(key, item);
    }
    root.put("preferences", values);
    JSONArray notes = new JSONArray();
    for (String note : activity.notesStore.load()) notes.put(note);
    root.put("notes", notes);
    byte[] bytes = root.toString().getBytes("UTF-8");
    if (bytes.length > MAX_BACKUP_BYTES) throw new Exception("Backup exceeds the supported size.");
    File f = new File(activity.getFilesDir(), "alios-backup.json");
    AtomicFile atomic = new AtomicFile(f);
    FileOutputStream out = null;
    try {
      out = atomic.startWrite();
      out.write(bytes);
      out.getFD().sync();
      atomic.finishWrite(out);
      out = null;
    } catch (Exception e) {
      if (out != null) atomic.failWrite(out);
      throw e;
    }
    return f;
  }

  void restore(File file) throws Exception {
    if (file == null || !file.isFile()) throw new Exception("Backup file is unavailable.");
    long size = file.length();
    if (size <= 0 || size > MAX_BACKUP_BYTES) throw new Exception("Backup size is invalid.");
    byte[] bytes = new byte[(int) size];
    FileInputStream in = new FileInputStream(file);
    try {
      int off = 0;
      while (off < bytes.length) {
        int n = in.read(bytes, off, bytes.length - off);
        if (n < 0) break;
        off += n;
      }
      if (off != bytes.length) throw new Exception("Backup file could not be read completely.");
    } finally { in.close(); }

    JSONObject root = new JSONObject(new String(bytes, "UTF-8"));
    if (root.optInt("schema", -1) != SCHEMA) throw new Exception("This backup version is not supported.");
    JSONObject values = root.optJSONObject("preferences");
    JSONArray arr = root.optJSONArray("notes");
    if (values == null || arr == null) throw new Exception("This backup is missing settings or Notes.");
    if (arr.length() > 40) throw new Exception("This backup contains too many Notes.");

    ArrayList<String> notes = new ArrayList<String>();
    for (int i = 0; i < arr.length(); i++) {
      String s = arr.optString(i, null);
      if (s == null || s.length() > 800) throw new Exception("A Note in this backup is invalid.");
      if (s.trim().length() > 0) notes.add(s);
    }

    SharedPreferences.Editor edit = activity.prefs.p.edit().clear();
    java.util.Iterator<String> keys = values.keys();
    while (keys.hasNext()) {
      String key = keys.next();
      if (key == null || key.length() > 120 || isTransient(key)) continue;
      JSONObject item = values.optJSONObject(key);
      if (item == null) continue;
      String type = item.optString("type", "");
      Object v = item.opt("value");
      if ("boolean".equals(type) && v instanceof Boolean) edit.putBoolean(key, ((Boolean) v).booleanValue());
      else if ("int".equals(type) && v instanceof Number) edit.putInt(key, ((Number) v).intValue());
      else if ("long".equals(type) && v instanceof Number) edit.putLong(key, ((Number) v).longValue());
      else if ("float".equals(type) && v instanceof Number) edit.putFloat(key, ((Number) v).floatValue());
      else if ("string".equals(type) && v instanceof String && ((String) v).length() <= 4096) edit.putString(key, (String) v);
      else if ("set".equals(type) && v instanceof JSONArray) {
        HashSet<String> set = new HashSet<String>(); JSONArray setValues = (JSONArray) v;
        for (int i = 0; i < setValues.length() && set.size() < 100; i++) {
          String s = setValues.optString(i, null);
          if (s != null && s.length() <= 4096) set.add(s);
        }
        edit.putStringSet(key, set);
      }
    }

    Map<String, ?> previousPreferences = activity.prefs.p.getAll();
    ArrayList<String> previousNotes = activity.notesStore.load();
    if (!activity.notesStore.replace(notes)) throw new Exception("Notes could not be written; settings were not changed.");
    if (!edit.commit()) {
      boolean prefsRestored = replacePreferences(activity.prefs.p, previousPreferences);
      boolean notesRestored = activity.notesStore.replace(previousNotes);
      throw new Exception(prefsRestored && notesRestored
          ? "Restore failed; the previous settings and Notes were restored."
          : "Restore failed and rollback was incomplete. Check device storage before continuing.");
    }
  }

  static boolean replacePreferences(SharedPreferences preferences, Map<String, ?> values) {
    SharedPreferences.Editor edit = preferences.edit().clear();
    for (Map.Entry<String, ?> entry : values.entrySet()) {
      String key = entry.getKey(); Object value = entry.getValue();
      if (value instanceof Boolean) edit.putBoolean(key, ((Boolean) value).booleanValue());
      else if (value instanceof Integer) edit.putInt(key, ((Integer) value).intValue());
      else if (value instanceof Long) edit.putLong(key, ((Long) value).longValue());
      else if (value instanceof Float) edit.putFloat(key, ((Float) value).floatValue());
      else if (value instanceof String) edit.putString(key, (String) value);
      else if (value instanceof Set) {
        HashSet<String> set = new HashSet<String>();
        for (Object item : (Set<?>) value) if (item instanceof String) set.add((String) item);
        edit.putStringSet(key, set);
      }
    }
    return edit.commit();
  }

  private static boolean isTransient(String key) {
    return "last_error".equals(key) || "crashes".equals(key) || "first_crash".equals(key)
        || "crash_time".equals(key) || "patched_07".equals(key) || "notes".equals(key)
        || "apk_catalog_url".equals(key) || "apk_catalog_token".equals(key);
  }

  static String publicDirectory() { return PUBLIC_DIR; }
}
