package com.ali.launcher;

import android.app.Activity;
import android.app.WallpaperManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Color;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Ali Launcher — a small, fully-owned Android TV home screen.
 *
 * EDITING GUIDE (this is the "fully codeable" part):
 *  - ROWS below defines the home rows: title + package names per row.
 *    Add/remove packages or rows here, rebuild, reinstall. That's it.
 *  - "All Apps" row is auto-discovered from PackageManager.
 *  - Settings row tiles are plain Intents; add more the same way.
 */
public class LauncherActivity extends Activity {

    // ---- EDIT HERE: custom rows (title -> packages, in display order) ----
    private static final Object[][] ROWS = {
            {"Ali", new String[]{"com.duckduckgo.mobile.android", "org.smarttube.stable"}},
            {"Movies", new String[]{"org.smarttube.stable"}},
            {"Apps", new String[]{"com.termux", "com.swordfish.lemuroid"}},
    };

    private final Handler handler = new Handler(Looper.getMainLooper());
    private TextView clockView;
    private final Runnable clockTick = new Runnable() {
        @Override public void run() {
            if (clockView != null) {
                clockView.setText(new SimpleDateFormat("h:mm", Locale.getDefault()).format(new Date()));
            }
            handler.postDelayed(this, 20000);
        }
    };

    private int dp(float v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(buildRoot());
        handler.post(clockTick);
    }

    @Override
    protected void onDestroy() {
        handler.removeCallbacks(clockTick);
        super.onDestroy();
    }

    @Override
    public void onBackPressed() {
        // Stay on Home (like other TV launchers).
    }

    private View buildRoot() {
        FrameLayout root = new FrameLayout(this);

        ImageView wallpaper = new ImageView(this);
        wallpaper.setLayoutParams(new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        wallpaper.setScaleType(ImageView.ScaleType.CENTER_CROP);
        try {
            Drawable wp = WallpaperManager.getInstance(this).getDrawable();
            if (wp != null) wallpaper.setImageDrawable(wp);
        } catch (Exception ignored) {
        }
        wallpaper.setBackgroundColor(Color.parseColor("#14304A"));
        root.addView(wallpaper);

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setVerticalScrollBarEnabled(false);

        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(48);
        content.setPadding(pad, dp(24), pad, dp(48));

        clockView = new TextView(this);
        clockView.setTextColor(Color.WHITE);
        clockView.setTextSize(28);
        clockView.setGravity(Gravity.END);
        clockView.getPaint().setShadowLayer(6, 0, 2, Color.BLACK);
        LinearLayout.LayoutParams clockLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        clockLp.bottomMargin = dp(24);
        clockView.setLayoutParams(clockLp);
        content.addView(clockView);

        Map<String, ComponentName> apps = discoverApps();

        View firstTile = null;
        for (Object[] row : ROWS) {
            String title = (String) row[0];
            @SuppressWarnings("unchecked")
            String[] pkgs = (String[]) row[1];
            List<ComponentName[]> tiles = new ArrayList<>();
            for (String pkg : pkgs) {
                ComponentName cn = apps.get(pkg);
                if (cn != null) tiles.add(new ComponentName[]{cn});
            }
            if (!tiles.isEmpty()) {
                content.addView(makeRow(title, tiles, apps));
                if (firstTile == null) firstTile = firstFocusable(content);
            }
        }

        // All Apps (auto-discovered, leanback first then mobile launchers)
        {
            Set<String> seen = new LinkedHashSet<>();
            List<ComponentName[]> tiles = new ArrayList<>();
            for (Map.Entry<String, ComponentName> e : apps.entrySet()) {
                if (seen.add(e.getKey())) tiles.add(new ComponentName[]{e.getValue()});
            }
            if (!tiles.isEmpty()) content.addView(makeRow("All Apps", tiles, apps));
        }

        // Settings shortcuts
        content.addView(makeSettingsRow());

        scroll.addView(content);
        root.addView(scroll);

        final View toFocus = firstTile;
        if (toFocus != null) {
            scroll.post(() -> toFocus.requestFocus());
        }
        return root;
    }

    private View firstFocusable(ViewGroup group) {
        for (int i = 0; i < group.getChildCount(); i++) {
            View c = group.getChildAt(i);
            if (c.isFocusable()) return c;
            if (c instanceof ViewGroup) {
                View r = firstFocusable((ViewGroup) c);
                if (r != null) return r;
            }
        }
        return null;
    }

    /** Discover launchable apps: leanback activities preferred, then regular launchers. */
    private Map<String, ComponentName> discoverApps() {
        Map<String, ComponentName> map = new LinkedHashMap<>();
        PackageManager pm = getPackageManager();
        Intent lean = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER);
        for (ResolveInfo ri : pm.queryIntentActivities(lean, 0)) {
            ActivityInfoHolder h = new ActivityInfoHolder(ri);
            if (h.pkg != null && !h.pkg.equals(getPackageName())) map.putIfAbsent(h.pkg, h.cn);
        }
        Intent main = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        for (ResolveInfo ri : pm.queryIntentActivities(main, 0)) {
            ActivityInfoHolder h = new ActivityInfoHolder(ri);
            if (h.pkg != null && !h.pkg.equals(getPackageName())) map.putIfAbsent(h.pkg, h.cn);
        }
        return map;
    }

    private static class ActivityInfoHolder {
        final String pkg;
        final ComponentName cn;
        ActivityInfoHolder(ResolveInfo ri) {
            if (ri.activityInfo == null) { pkg = null; cn = null; }
            else {
                pkg = ri.activityInfo.packageName;
                cn = new ComponentName(pkg, ri.activityInfo.name);
            }
        }
    }

    private GradientDrawable focusBg() {
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.RECTANGLE);
        d.setCornerRadius(dp(24));
        d.setColor(Color.parseColor("#33000000"));
        d.setStroke(dp(4), Color.parseColor("#FF5C8A"));
        return d;
    }

    private GradientDrawable unfocusBg() {
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.RECTANGLE);
        d.setCornerRadius(dp(24));
        d.setColor(Color.TRANSPARENT);
        d.setStroke(0, Color.TRANSPARENT);
        return d;
    }

    private View makeRow(String title, List<ComponentName[]> tiles, Map<String, ComponentName> apps) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rowLp.topMargin = dp(20);
        row.setLayoutParams(rowLp);

        TextView header = new TextView(this);
        header.setText(title);
        header.setTextColor(Color.WHITE);
        header.setTextSize(20);
        header.getPaint().setShadowLayer(6, 0, 2, Color.BLACK);
        row.addView(header);

        HorizontalScrollView hscroll = new HorizontalScrollView(this);
        hscroll.setHorizontalScrollBarEnabled(false);
        LinearLayout strip = new LinearLayout(this);
        strip.setOrientation(LinearLayout.HORIZONTAL);
        strip.setPadding(0, dp(12), 0, dp(4));
        for (ComponentName[] t : tiles) {
            strip.addView(makeTile(t[0], apps));
        }
        hscroll.addView(strip);
        row.addView(hscroll);
        return row;
    }

    private View makeTile(ComponentName cn, Map<String, ComponentName> apps) {
        PackageManager pm = getPackageManager();
        String pkg = cn.getPackageName();
        LinearLayout tile = new LinearLayout(this);
        tile.setOrientation(LinearLayout.VERTICAL);
        tile.setGravity(Gravity.CENTER_HORIZONTAL);
        tile.setFocusable(true);
        tile.setClickable(true);
        tile.setPadding(dp(16), dp(16), dp(16), dp(12));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(190), ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.rightMargin = dp(16);
        tile.setLayoutParams(lp);
        final GradientDrawable focused = focusBg();
        final GradientDrawable normal = unfocusBg();
        tile.setBackground(normal);
        tile.setOnFocusChangeListener((v, hasFocus) -> v.setBackground(hasFocus ? focused : normal));

        ImageView icon = new ImageView(this);
        icon.setLayoutParams(new LinearLayout.LayoutParams(dp(120), dp(120)));
        try {
            icon.setImageDrawable(pm.getApplicationIcon(pkg));
        } catch (Exception ignored) {
            icon.setVisibility(View.GONE);
        }
        tile.addView(icon);

        TextView label = new TextView(this);
        String text = pkg;
        try {
            ApplicationInfo ai = pm.getApplicationInfo(pkg, 0);
            text = String.valueOf(pm.getApplicationLabel(ai));
        } catch (Exception ignored) {
        }
        label.setText(text);
        label.setTextColor(Color.WHITE);
        label.setTextSize(16);
        label.setMaxLines(2);
        label.setEllipsize(android.text.TextUtils.TruncateAt.END);
        label.setGravity(Gravity.CENTER_HORIZONTAL);
        label.getPaint().setShadowLayer(6, 0, 2, Color.BLACK);
        LinearLayout.LayoutParams labelLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        labelLp.topMargin = dp(8);
        label.setLayoutParams(labelLp);
        tile.addView(label);

        tile.setOnClickListener(v -> launch(cn));
        return tile;
    }

    private View makeSettingsRow() {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rowLp.topMargin = dp(20);
        row.setLayoutParams(rowLp);

        TextView header = new TextView(this);
        header.setText("Settings");
        header.setTextColor(Color.WHITE);
        header.setTextSize(20);
        header.getPaint().setShadowLayer(6, 0, 2, Color.BLACK);
        row.addView(header);

        HorizontalScrollView hscroll = new HorizontalScrollView(this);
        hscroll.setHorizontalScrollBarEnabled(false);
        LinearLayout strip = new LinearLayout(this);
        strip.setOrientation(LinearLayout.HORIZONTAL);
        strip.setPadding(0, dp(12), 0, dp(4));

        strip.addView(makeIntentTile("Android TV Settings",
                new Intent().setComponent(new ComponentName(
                        "com.android.tv.settings", "com.android.tv.settings.MainSettings"))));
        strip.addView(makeIntentTile("Developer Options",
                new Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)));
        strip.addView(makeIntentTile("Wi-Fi",
                new Intent(Settings.ACTION_WIFI_SETTINGS)));
        strip.addView(makeIntentTile("Apps Settings",
                new Intent(Settings.ACTION_MANAGE_ALL_APPLICATIONS_SETTINGS)));

        hscroll.addView(strip);
        row.addView(hscroll);
        return row;
    }

    private View makeIntentTile(String label, Intent intent) {
        LinearLayout tile = new LinearLayout(this);
        tile.setOrientation(LinearLayout.VERTICAL);
        tile.setGravity(Gravity.CENTER);
        tile.setFocusable(true);
        tile.setClickable(true);
        tile.setPadding(dp(16), dp(16), dp(16), dp(12));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(190), dp(190));
        lp.rightMargin = dp(16);
        tile.setLayoutParams(lp);
        final GradientDrawable focused = focusBg();
        final GradientDrawable normal = unfocusBg();
        tile.setBackground(normal);
        tile.setOnFocusChangeListener((v, hasFocus) -> v.setBackground(hasFocus ? focused : normal));

        TextView text = new TextView(this);
        text.setText(label);
        text.setTextColor(Color.WHITE);
        text.setTextSize(18);
        text.setGravity(Gravity.CENTER);
        text.getPaint().setShadowLayer(6, 0, 2, Color.BLACK);
        tile.addView(text);

        tile.setOnClickListener(v -> {
            try {
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(intent);
            } catch (Exception e) {
                Toast.makeText(this, "Could not open " + label, Toast.LENGTH_SHORT).show();
            }
        });
        return tile;
    }

    private void launch(ComponentName cn) {
        try {
            Intent i = new Intent(Intent.ACTION_MAIN);
            i.setComponent(cn);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(i);
        } catch (Exception e) {
            Toast.makeText(this, "Could not open " + cn.getPackageName(), Toast.LENGTH_SHORT).show();
        }
    }
}
