package com.ali.launcher;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.SharedPreferences;
import android.view.Gravity;
import android.view.KeyEvent;
import android.widget.*;
import java.security.MessageDigest;
import java.util.*;

/** PIN lock for chosen apps, launcher settings and app actions (inside this launcher only). */
final class Parental {
    private final Activity activity;
    private final SharedPreferences prefs;

    Parental(Activity activity, SharedPreferences prefs) {
        this.activity = activity;
        this.prefs = prefs;
    }

    boolean hasPin() { return prefs.contains("pin"); }

    boolean isLocked(String pkg) {
        return hasPin() && prefs.getStringSet("locked", Collections.emptySet()).contains(pkg);
    }

    /** Runs the action at once without a PIN, otherwise only after the right one. */
    void guard(String title, Runnable action) {
        if (!hasPin()) action.run();
        else keypad(title, pin -> {
            if (!hash(pin).equals(prefs.getString("pin", ""))) return false;
            prefs.edit().remove("pinFails").apply();
            action.run();
            return true;
        });
    }

    void menu(Map<String, String> apps) {
        if (!hasPin()) { create(() -> chooseApps(apps)); return; }
        guard("Parental controls", () -> new AlertDialog.Builder(activity).setTitle("Parental controls")
                .setItems(new String[]{"Choose locked apps", "Change PIN", "Turn off"}, (d, i) -> {
                    if (i == 0) chooseApps(apps);
                    else if (i == 1) create(() -> toast("PIN changed"));
                    else {
                        prefs.edit().remove("pin").remove("locked").apply();
                        toast("Parental controls off");
                    }
                }).show());
    }

    private void create(Runnable done) {
        keypad("Choose a 4-digit PIN", first -> {
            keypad("Enter it again", second -> {
                if (!first.equals(second)) { toast("PINs did not match"); return true; }
                prefs.edit().putString("pin", hash(first)).apply();
                done.run();
                return true;
            });
            return true;
        });
    }

    private void chooseApps(Map<String, String> apps) {
        String[] packages = apps.keySet().toArray(new String[0]);
        CharSequence[] names = apps.values().toArray(new CharSequence[0]);
        Set<String> locked = new HashSet<>(prefs.getStringSet("locked", Collections.emptySet()));
        boolean[] checked = new boolean[packages.length];
        for (int i = 0; i < packages.length; i++) checked[i] = locked.contains(packages[i]);
        new AlertDialog.Builder(activity).setTitle("Apps that need the PIN")
                .setMultiChoiceItems(names, checked, (d, i, on) -> {
                    if (on) locked.add(packages[i]); else locked.remove(packages[i]);
                })
                .setPositiveButton("Save", (d, w) -> prefs.edit().putStringSet("locked", locked).apply())
                .setNegativeButton("Cancel", null).show();
    }

    private interface Entry { boolean accept(String pin); }

    private void keypad(String title, Entry entry) {
        long wait = prefs.getLong("pinBlockedUntil", 0) - System.currentTimeMillis();
        if (wait > 0 && wait <= 30000) { toast("Too many tries. Wait " + (wait / 1000 + 1) + " s"); return; }
        StringBuilder pin = new StringBuilder();
        LinearLayout pad = new LinearLayout(activity);
        pad.setOrientation(LinearLayout.VERTICAL);
        pad.setGravity(Gravity.CENTER_HORIZONTAL);
        TextView dots = new TextView(activity);
        dots.setTextSize(34);
        dots.setGravity(Gravity.CENTER);
        dots.setText("○ ○ ○ ○");
        pad.addView(dots);
        AlertDialog dialog = new AlertDialog.Builder(activity, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle(title).setView(pad).setNegativeButton("Cancel", null).create();
        java.util.function.Consumer<String> type = key -> {
            if (key.equals("⌫")) { if (pin.length() > 0) pin.setLength(pin.length() - 1); }
            else if (pin.length() < 4) pin.append(key);
            StringBuilder shown = new StringBuilder();
            for (int i = 0; i < 4; i++) shown.append(i < pin.length() ? "● " : "○ ");
            dots.setText(shown.toString().trim());
            if (pin.length() < 4) return;
            dialog.dismiss();
            if (!entry.accept(pin.toString())) {
                int fails = prefs.getInt("pinFails", 0) + 1;
                SharedPreferences.Editor edit = prefs.edit().putInt("pinFails", fails % 5);
                if (fails >= 5) edit.putLong("pinBlockedUntil", System.currentTimeMillis() + 30000);
                edit.apply();
                toast("Wrong PIN");
            }
        };
        for (String line : new String[]{"123", "456", "789", "0⌫"}) {
            LinearLayout row = new LinearLayout(activity);
            row.setGravity(Gravity.CENTER);
            for (char ch : line.toCharArray()) {
                Button b = new Button(activity);
                b.setText(String.valueOf(ch));
                b.setTextSize(22);
                b.setOnClickListener(v -> type.accept(String.valueOf(ch)));
                row.addView(b);
            }
            pad.addView(row);
        }
        dialog.setOnKeyListener((d, code, e) -> {
            if (code < KeyEvent.KEYCODE_0 || code > KeyEvent.KEYCODE_9) return false;
            if (e.getAction() == KeyEvent.ACTION_UP) type.accept(String.valueOf(code - KeyEvent.KEYCODE_0));
            return true;
        });
        dialog.show();
    }

    private String hash(String pin) {
        try {
            byte[] out = MessageDigest.getInstance("SHA-256").digest(("ali:" + pin).getBytes("UTF-8"));
            return android.util.Base64.encodeToString(out, android.util.Base64.NO_WRAP);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private void toast(String text) { Toast.makeText(activity, text, Toast.LENGTH_SHORT).show(); }
}
