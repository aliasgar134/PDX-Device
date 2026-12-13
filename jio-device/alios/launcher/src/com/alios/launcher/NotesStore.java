package com.alios.launcher;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.AtomicFile;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.util.ArrayList;
import org.json.JSONArray;

/** Small, file-backed note collection. AtomicFile protects the last good copy on a kill. */
final class NotesStore {
  private static final int MAX_NOTES = 40;
  private static final int MAX_NOTE_CHARS = 800;
  private final Context context;
  private final File base;
  private final AtomicFile atomic;

  NotesStore(Context c) {
    context = c.getApplicationContext();
    base = new File(context.getFilesDir(), "alios_notes.json");
    atomic = new AtomicFile(base);
  }

  synchronized ArrayList<String> load() {
    if (!base.exists()) return migrateLegacy();
    ArrayList<String> notes = new ArrayList<String>();
    FileInputStream in = null;
    try {
      in = atomic.openRead();
      ByteArrayOutputStream out = new ByteArrayOutputStream();
      byte[] buf = new byte[4096];
      int n;
      while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
      JSONArray a = new JSONArray(out.toString("UTF-8"));
      for (int i = 0; i < a.length() && notes.size() < MAX_NOTES; i++) {
        String s = a.optString(i, "");
        if (s.length() > 0) notes.add(s.length() > MAX_NOTE_CHARS ? s.substring(0, MAX_NOTE_CHARS) : s);
      }
    } catch (Throwable e) {
      android.util.Log.w("AliOS", "Notes file unavailable; retaining current notes", e);
      return migrateLegacy();
    } finally {
      if (in != null) try { in.close(); } catch (Throwable ignored) { }
    }
    return notes;
  }

  private ArrayList<String> migrateLegacy() {
    ArrayList<String> out = new ArrayList<String>();
    try {
      SharedPreferences p = context.getSharedPreferences("alios_prefs", Context.MODE_PRIVATE);
      String legacy = p.getString("notes", "");
      if (legacy != null && legacy.length() > 0) {
        String[] rows = legacy.split("\u0001", -1);
        for (String row : rows) if (row.length() > 0 && out.size() < MAX_NOTES)
          out.add(row.length() > MAX_NOTE_CHARS ? row.substring(0, MAX_NOTE_CHARS) : row);
        if (!out.isEmpty()) write(out);
      }
    } catch (Throwable e) {
      android.util.Log.w("AliOS", "Legacy notes migration failed", e);
    }
    return out;
  }

  synchronized boolean add(String value) {
    if (value == null) return false;
    String text = value.replace('\u0001', ' ').trim();
    if (text.length() == 0) return false;
    if (text.length() > MAX_NOTE_CHARS) text = text.substring(0, MAX_NOTE_CHARS);
    ArrayList<String> all = load();
    all.add(text);
    while (all.size() > MAX_NOTES) all.remove(0);
    return write(all);
  }

  synchronized boolean removeAt(int index) {
    ArrayList<String> all = load();
    if (index < 0 || index >= all.size()) return false;
    all.remove(index);
    return write(all);
  }

  synchronized boolean replace(ArrayList<String> values) {
    ArrayList<String> safe = new ArrayList<String>();
    if (values != null) {
      int start = Math.max(0, values.size() - MAX_NOTES);
      for (int i = start; i < values.size(); i++) {
        String s = values.get(i);
        if (s == null || s.trim().length() == 0) continue;
        s = s.trim();
        safe.add(s.length() > MAX_NOTE_CHARS ? s.substring(0, MAX_NOTE_CHARS) : s);
      }
    }
    return write(safe);
  }

  synchronized boolean clear() { return write(new ArrayList<String>()); }

  private boolean write(ArrayList<String> notes) {
    FileOutputStream out = null;
    try {
      JSONArray a = new JSONArray();
      for (String s : notes) a.put(s);
      out = atomic.startWrite();
      out.write(a.toString().getBytes("UTF-8"));
      out.getFD().sync();
      atomic.finishWrite(out);
      out = null;
      return true;
    } catch (Throwable e) {
      if (out != null) try { atomic.failWrite(out); } catch (Throwable ignored) { }
      android.util.Log.e("AliOS", "Could not save notes", e);
      return false;
    }
  }

}
