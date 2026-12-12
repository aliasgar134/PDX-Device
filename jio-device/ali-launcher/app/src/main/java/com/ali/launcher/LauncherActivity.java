package com.ali.launcher;

import android.app.Activity;
import android.app.WallpaperManager;
import android.content.ComponentName;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ActivityInfo;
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
import android.util.LruCache;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.OvershootInterpolator;
import android.widget.FrameLayout;
import android.widget.GridLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Ali Launcher v2 — owned Android TV home screen.
 *
 * EDITING GUIDE:
 *  - ROWS below defines custom home rows (title -> packages, in order).
 *  - Long-press (or long mouse-click) a tile to favorite/unfavorite it.
 *  - "Ali Settings" (first tile of the Settings row) opens in-app settings:
 *    animations, All Apps row visibility, favorites, drawer, reset.
 *  - App discovery + artwork (banner/icon) load OFF the UI thread into a
 *    bounded LruCache, so first frame stays fast on the 2GB JMSC200A.
 *  - The All Apps drawer adapts its column count to screen width.
 */
public class LauncherActivity extends Activity {

    // ---- EDIT HERE: custom rows (title -> packages, in display order) ----
    private static final Object[][] ROWS = {
            {"Ali", new String[]{"com.duckduckgo.mobile.android", "org.smarttube.stable"}},
            {"Movies", new String[]{"org.smarttube.stable"}},
            {"Apps", new String[]{"com.termux", "com.swordfish.lemuroid"}},
    };

    private static final String PREFS = "ali_launcher";
    private static final String KEY_ANIM = "animations";
    private static final String KEY_SHOW_ALL = "show_all_row";
    private static final String KEY_FAVS = "favorites";

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ExecutorService bg = Executors.newSingleThreadExecutor();
    private LruCache<String, Drawable> artworkCache;
    private SharedPreferences prefs;
    private boolean animationsEnabled = true;

    private FrameLayout root;
    private LinearLayout content;
    private View headerView;
    private TextView clockView;
    private TextView dateView;
    private TextView heroTitle;
    private TextView heroSub;
    private ImageView heroIcon;
    private ImageView heroBackdrop;
    private FrameLayout drawerOverlay;
    private GridLayout drawerGrid;
    private FrameLayout settingsOverlay;
    private LinearLayout settingsTiles;
    private volatile Map<String, ComponentName> appsMap;
    private View homeFirstTile;

    private final Runnable clockTick = new Runnable() {
        @Override public void run() {
            if (clockView != null) {
                clockView.setText(new SimpleDateFormat("h:mm", Locale.getDefault()).format(new Date()));
            }
            if (dateView != null) {
                dateView.setText(new SimpleDateFormat("EEEE d MMMM", Locale.getDefault()).format(new Date()));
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
        prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        animationsEnabled = prefs.getBoolean(KEY_ANIM, true);
        artworkCache = new LruCache<String, Drawable>(64) {
            @Override protected int sizeOf(String key, Drawable value) { return 1; }
        };
        setContentView(buildRoot());
        handler.post(clockTick);
        // Discovery + artwork off the UI thread: first frame shows hero fast.
        bg.execute(() -> {
            Map<String, ComponentName> found = discoverApps();
            handler.post(() -> {
                appsMap = found;
                buildHomeRows();
            });
        });
    }

    @Override
    protected void onDestroy() {
        handler.removeCallbacks(clockTick);
        bg.shutdownNow();
        super.onDestroy();
    }

    @Override
    public void onBackPressed() {
        if (drawerOverlay != null && drawerOverlay.getVisibility() == View.VISIBLE) {
            hideOverlay(drawerOverlay);
            return;
        }
        if (settingsOverlay != null && settingsOverlay.getVisibility() == View.VISIBLE) {
            hideOverlay(settingsOverlay);
            return;
        }
        // Stay on Home (like other TV launchers).
    }

    // ------------------------------------------------------------------ root

    private View buildRoot() {
        root = new FrameLayout(this);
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
        content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(48);
        content.setPadding(pad, dp(24), pad, dp(48));

        headerView = buildHeader();
        content.addView(headerView);
        TextView loading = new TextView(this);
        loading.setText("Loading apps…");
        loading.setTextColor(Color.parseColor("#B0C4DE"));
        loading.setTextSize(18);
        loading.setPadding(0, dp(32), 0, 0);
        content.addView(loading);

        scroll.addView(content);
        root.addView(scroll);

        drawerOverlay = buildDrawerOverlay();
        drawerOverlay.setVisibility(View.GONE);
        root.addView(drawerOverlay);

        settingsOverlay = buildSettingsOverlay();
        settingsOverlay.setVisibility(View.GONE);
        root.addView(settingsOverlay);
        return root;
    }

    private View buildHeader() {
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(0, 0, 0, dp(8));

        FrameLayout heroBox = new FrameLayout(this);
        LinearLayout.LayoutParams boxLp = new LinearLayout.LayoutParams(dp(132), dp(132));
        boxLp.rightMargin = dp(20);
        heroBox.setLayoutParams(boxLp);
        heroBackdrop = new ImageView(this);
        heroBackdrop.setLayoutParams(new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        heroBackdrop.setScaleType(ImageView.ScaleType.CENTER_CROP);
        heroBackdrop.setAlpha(0.35f);
        heroBox.addView(heroBackdrop);
        heroIcon = new ImageView(this);
        FrameLayout.LayoutParams iconLp = new FrameLayout.LayoutParams(dp(92), dp(92));
        iconLp.gravity = Gravity.CENTER;
        heroIcon.setLayoutParams(iconLp);
        heroIcon.setScaleType(ImageView.ScaleType.FIT_CENTER);
        heroBox.addView(heroIcon);
        header.addView(heroBox);

        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        heroTitle = new TextView(this);
        heroTitle.setText("Ali");
        heroTitle.setTextColor(Color.WHITE);
        heroTitle.setTextSize(30);
        heroTitle.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        heroSub = new TextView(this);
        heroSub.setTextColor(Color.parseColor("#B0C4DE"));
        heroSub.setTextSize(15);
        texts.addView(heroTitle);
        texts.addView(heroSub);
        header.addView(texts);

        LinearLayout clockCol = new LinearLayout(this);
        clockCol.setOrientation(LinearLayout.VERTICAL);
        clockCol.setGravity(Gravity.END);
        clockView = new TextView(this);
        clockView.setTextColor(Color.WHITE);
        clockView.setTextSize(36);
        clockView.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        clockView.setGravity(Gravity.END);
        dateView = new TextView(this);
        dateView.setTextColor(Color.parseColor("#B0C4DE"));
        dateView.setTextSize(16);
        dateView.setGravity(Gravity.END);
        clockCol.addView(clockView);
        clockCol.addView(dateView);
        header.addView(clockCol);
        return header;
    }

    // ------------------------------------------------------------------ home

    private void buildHomeRows() {
        content.removeAllViews();
        content.addView(headerView);
        homeFirstTile = null;
        if (appsMap == null) return;
        Map<String, ComponentName> apps = appsMap;

        for (Object[] row : ROWS) {
            String title = (String) row[0];
            @SuppressWarnings("unchecked")
            String[] pkgs = (String[]) row[1];
            List<View> tiles = new ArrayList<>();
            for (String pkg : pkgs) {
                ComponentName cn = apps.get(pkg);
                if (cn != null) tiles.add(makeTile(cn));
            }
            if (!tiles.isEmpty()) addRow(title, tiles);
        }

        Set<String> favs = favorites();
        if (!favs.isEmpty()) {
            List<View> tiles = new ArrayList<>();
            for (String pkg : favs) {
                ComponentName cn = apps.get(pkg);
                if (cn != null) tiles.add(makeTile(cn));
            }
            if (!tiles.isEmpty()) addRow("Favorites", tiles);
        }

        if (prefs.getBoolean(KEY_SHOW_ALL, true)) {
            List<View> tiles = new ArrayList<>();
            tiles.add(makeActionTile("All Apps", this::showDrawer));
            Set<String> seen = new LinkedHashSet<>();
            for (Map.Entry<String, ComponentName> e : apps.entrySet()) {
                if (seen.add(e.getKey())) tiles.add(makeTile(e.getValue()));
            }
            if (!tiles.isEmpty()) addRow("All Apps", tiles);
        }
        content.addView(makeSettingsRow());

        final View toFocus = homeFirstTile;
        if (toFocus != null) content.post(() -> toFocus.requestFocus());
    }

    private void addRow(String title, List<View> tiles) {
        content.addView(makeRow(title, tiles));
        if (homeFirstTile == null) homeFirstTile = firstFocusableTile(tiles);
    }

    private View firstFocusableTile(List<View> tiles) {
        for (View t : tiles) if (t.isFocusable()) return t;
        return null;
    }

    private View makeRow(String title, List<View> tiles) {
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
        strip.setPadding(0, dp(12), 0, dp(10));
        for (View t : tiles) strip.addView(t);
        hscroll.addView(strip);
        row.addView(hscroll);
        return row;
    }

    // ------------------------------------------------------------------ tiles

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

    private void applyFocusAnim(View v, boolean hasFocus) {
        if (animationsEnabled) {
            v.animate().scaleX(hasFocus ? 1.07f : 1f).scaleY(hasFocus ? 1.07f : 1f)
                    .setDuration(hasFocus ? 180 : 120)
                    .setInterpolator(new OvershootInterpolator(1.4f)).start();
        } else {
            v.setScaleX(hasFocus ? 1.08f : 1f);
            v.setScaleY(hasFocus ? 1.08f : 1f);
        }
    }

    private void wireTileChrome(View tile, String pkg, String label) {
        tile.setFocusable(true);
        tile.setClickable(true);
        final GradientDrawable focused = focusBg();
        final GradientDrawable normal = unfocusBg();
        tile.setBackground(normal);
        tile.setOnFocusChangeListener((v, hasFocus) -> {
            v.setBackground(hasFocus ? focused : normal);
            applyFocusAnim(v, hasFocus);
            if (hasFocus && pkg != null) updateHero(pkg, label);
        });
    }

    private View makeTile(ComponentName cn) {
        final String pkg = cn.getPackageName();
        LinearLayout tile = new LinearLayout(this);
        tile.setOrientation(LinearLayout.VERTICAL);
        tile.setGravity(Gravity.CENTER_HORIZONTAL);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(190), ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.rightMargin = dp(16);
        tile.setLayoutParams(lp);

        ImageView icon = new ImageView(this);
        icon.setLayoutParams(new LinearLayout.LayoutParams(dp(120), dp(120)));
        icon.setTag(pkg);
        tile.addView(icon);

        TextView label = new TextView(this);
        String text = pkg;
        try {
            ApplicationInfo ai = getPackageManager().getApplicationInfo(pkg, 0);
            text = String.valueOf(getPackageManager().getApplicationLabel(ai));
        } catch (Exception ignored) {
        }
        label.setText(text);
        label.setTextColor(Color.WHITE);
        label.setTextSize(16);
        label.setEllipsize(android.text.TextUtils.TruncateAt.END);
        label.setGravity(Gravity.CENTER_HORIZONTAL);
        label.setMaxLines(1);
        LinearLayout.LayoutParams labelLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        labelLp.topMargin = dp(8);
        label.setLayoutParams(labelLp);
        tile.addView(label);

        wireTileChrome(tile, pkg, text);
        loadArtwork(pkg, cn, icon);
        tile.setOnClickListener(v -> launch(cn));
        tile.setOnLongClickListener(v -> {
            toggleFavorite(pkg);
            return true;
        });
        return tile;
    }

    private View makeActionTile(String label, Runnable action) {
        TextView tile = new TextView(this);
        tile.setText(label);
        tile.setTextColor(Color.WHITE);
        tile.setTextSize(17);
        tile.setGravity(Gravity.CENTER);
        tile.setPadding(dp(16), dp(16), dp(16), dp(16));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(190), dp(150));
        lp.rightMargin = dp(16);
        tile.setLayoutParams(lp);
        wireTileChrome(tile, null, label);
        tile.setOnClickListener(v -> action.run());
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

        strip.addView(makeActionTile("Ali Settings", this::showSettings));
        strip.addView(makeActionTile("Android TV\nSettings", () -> startIntent(new Intent().setComponent(
                new ComponentName("com.android.tv.settings", "com.android.tv.settings.MainSettings")))));
        strip.addView(makeActionTile("Developer\nOptions",
                () -> startIntent(new Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS))));
        strip.addView(makeActionTile("Wi-Fi",
                () -> startIntent(new Intent(Settings.ACTION_WIFI_SETTINGS))));
        strip.addView(makeActionTile("Apps\nSettings",
                () -> startIntent(new Intent(Settings.ACTION_MANAGE_ALL_APPLICATIONS_SETTINGS))));

        hscroll.addView(strip);
        row.addView(hscroll);
        return row;
    }

    // --------------------------------------------------------------- artwork

    private void loadArtwork(final String pkg, final ComponentName cn, final ImageView target) {
        Drawable cached = artworkCache.get(pkg);
        if (cached != null) {
            target.setImageDrawable(cached);
            return;
        }
        bg.execute(() -> {
            Drawable d = bannerOrIcon(pkg, cn);
            if (d != null) artworkCache.put(pkg, d);
            handler.post(() -> {
                if (pkg.equals(target.getTag()) && d != null) target.setImageDrawable(d);
            });
        });
    }

    private Drawable bannerOrIcon(String pkg, ComponentName cn) {
        try {
            ActivityInfo ai = getPackageManager().getActivityInfo(cn, 0);
            Drawable banner = ai.loadBanner(getPackageManager());
            if (banner != null) return banner;
        } catch (Exception ignored) {
        }
        try {
            return getPackageManager().getApplicationIcon(pkg);
        } catch (Exception ignored) {
            return null;
        }
    }

    private void updateHero(String pkg, String label) {
        if (heroTitle != null) heroTitle.setText(label);
        if (heroSub != null) heroSub.setText(pkg);
        Drawable d = artworkCache.get(pkg);
        if (d != null && heroIcon != null) {
            heroIcon.setImageDrawable(d);
            heroBackdrop.setImageDrawable(d);
            if (animationsEnabled) {
                heroIcon.setAlpha(0f);
                heroIcon.animate().alpha(1f).setDuration(200).start();
            } else {
                heroIcon.setAlpha(1f);
            }
        }
    }

    // --------------------------------------------------------------- favorites

    private Set<String> favorites() {
        Set<String> stored = prefs.getStringSet(KEY_FAVS, new HashSet<>());
        return stored == null ? new HashSet<>() : new HashSet<>(stored);
    }

    private void toggleFavorite(String pkg) {
        Set<String> favs = favorites();
        boolean added = favs.add(pkg);
        if (!added) favs.remove(pkg);
        prefs.edit().putStringSet(KEY_FAVS, favs).apply();
        Toast.makeText(this, (added ? "Added to Favorites: " : "Removed from Favorites: ") + pkg,
                Toast.LENGTH_SHORT).show();
        cfgRestoreFocusPkg = pkg;
        buildHomeRows();
    }

    private String cfgRestoreFocusPkg;

    // ----------------------------------------------------------------- drawer

    private FrameLayout buildDrawerOverlay() {
        FrameLayout frame = new FrameLayout(this);
        frame.setBackgroundColor(Color.parseColor("#0E2236"));
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(40);
        col.setPadding(pad, dp(28), pad, dp(28));
        frame.addView(col);

        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = new TextView(this);
        title.setText("All Apps");
        title.setTextColor(Color.WHITE);
        title.setTextSize(28);
        title.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        LinearLayout.LayoutParams titleLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        title.setLayoutParams(titleLp);
        head.addView(title);
        head.addView(makeActionTile("Close", () -> hideOverlay(drawerOverlay)));
        col.addView(head);

        ScrollView scroll = new ScrollView(this);
        scroll.setVerticalScrollBarEnabled(false);
        drawerGrid = new GridLayout(this);
        drawerGrid.setPadding(0, dp(16), 0, 0);
        scroll.addView(drawerGrid);
        LinearLayout.LayoutParams scrollLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        scrollLp.topMargin = dp(12);
        scroll.setLayoutParams(scrollLp);
        col.addView(scroll);
        return frame;
    }

    private void showDrawer() {
        if (appsMap == null) return;
        if (settingsOverlay != null) settingsOverlay.setVisibility(View.GONE);
        drawerGrid.removeAllViews();
        int widthDp = (int) (getResources().getDisplayMetrics().widthPixels
                / getResources().getDisplayMetrics().density);
        int cols = Math.max(3, Math.min(8, widthDp / 200));
        drawerGrid.setColumnCount(cols);
        for (ComponentName cn : appsMap.values()) {
            GridLayout.LayoutParams lp = new GridLayout.LayoutParams();
            lp.setMargins(dp(8), dp(8), dp(8), dp(8));
            View tile = makeTile(cn);
            tile.setLayoutParams(lp);
            drawerGrid.addView(tile);
        }
        drawerOverlay.setVisibility(View.VISIBLE);
        drawerOverlay.post(() -> {
            View f = firstFocusableIn(drawerOverlay);
            if (f != null) f.requestFocus();
        });
    }

    // ---------------------------------------------------------------- settings

    private FrameLayout buildSettingsOverlay() {
        FrameLayout frame = new FrameLayout(this);
        frame.setBackgroundColor(Color.parseColor("#0E2236"));
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(40);
        col.setPadding(pad, dp(28), pad, dp(28));
        frame.addView(col);

        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        TextView title = new TextView(this);
        title.setText("Ali Settings");
        title.setTextColor(Color.WHITE);
        title.setTextSize(28);
        title.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        LinearLayout.LayoutParams titleLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        title.setLayoutParams(titleLp);
        head.addView(title);
        head.addView(makeActionTile("Close", () -> hideOverlay(settingsOverlay)));
        col.addView(head);

        ScrollView scroll = new ScrollView(this);
        scroll.setVerticalScrollBarEnabled(false);
        settingsTiles = new LinearLayout(this);
        settingsTiles.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(settingsTiles);
        LinearLayout.LayoutParams scrollLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        scrollLp.topMargin = dp(16);
        scroll.setLayoutParams(scrollLp);
        col.addView(scroll);
        return frame;
    }

    private void showSettings() {
        if (drawerOverlay != null) drawerOverlay.setVisibility(View.GONE);
        rebuildSettingsTiles();
        settingsOverlay.setVisibility(View.VISIBLE);
        settingsOverlay.post(() -> {
            View f = firstFocusableIn(settingsOverlay);
            if (f != null) f.requestFocus();
        });
    }

    private void rebuildSettingsTiles() {
        settingsTiles.removeAllViews();
        settingsTiles.addView(settingTile("Animations: " + (animationsEnabled ? "ON" : "OFF"), () -> {
            animationsEnabled = !animationsEnabled;
            prefs.edit().putBoolean(KEY_ANIM, animationsEnabled).apply();
            rebuildSettingsTiles();
        }));
        boolean showAll = prefs.getBoolean(KEY_SHOW_ALL, true);
        settingsTiles.addView(settingTile("All Apps row: " + (showAll ? "SHOW" : "HIDE"), () -> {
            prefs.edit().putBoolean(KEY_SHOW_ALL, !showAll).apply();
            rebuildSettingsTiles();
            buildHomeRows();
        }));
        settingsTiles.addView(settingTile("App Drawer (" + appsMapSize() + " apps)", this::showDrawer));
        settingsTiles.addView(settingTile("Clear Favorites (" + favorites().size() + ")", () -> {
            prefs.edit().remove(KEY_FAVS).apply();
            rebuildSettingsTiles();
            buildHomeRows();
        }));
        settingsTiles.addView(settingTile("Reset All Ali Settings", () -> {
            prefs.edit().clear().apply();
            animationsEnabled = true;
            rebuildSettingsTiles();
            buildHomeRows();
            Toast.makeText(this, "Ali Settings reset", Toast.LENGTH_SHORT).show();
        }));
        settingsTiles.addView(settingTile("Android TV Settings", () -> startIntent(new Intent().setComponent(
                new ComponentName("com.android.tv.settings", "com.android.tv.settings.MainSettings")))));
        settingsTiles.addView(settingTile("Wi-Fi Settings",
                () -> startIntent(new Intent(Settings.ACTION_WIFI_SETTINGS))));
    }

    private int appsMapSize() {
        return appsMap == null ? 0 : appsMap.size();
    }

    private View settingTile(String label, Runnable action) {
        TextView tile = new TextView(this);
        tile.setText(label);
        tile.setTextColor(Color.WHITE);
        tile.setTextSize(18);
        tile.setGravity(Gravity.CENTER_VERTICAL);
        tile.setPadding(dp(20), dp(18), dp(20), dp(18));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(12);
        tile.setLayoutParams(lp);
        wireTileChrome(tile, null, label);
        tile.setOnClickListener(v -> action.run());
        return tile;
    }

    // ------------------------------------------------------------------- misc

    private void hideOverlay(FrameLayout overlay) {
        overlay.setVisibility(View.GONE);
        content.post(() -> {
            View f = null;
            if (cfgRestoreFocusPkg != null) {
                f = findTileByPkg(content, cfgRestoreFocusPkg);
                cfgRestoreFocusPkg = null;
            }
            if (f == null) f = homeFirstTile;
            if (f != null) f.requestFocus();
        });
    }

    private View findTileByPkg(ViewGroup group, String pkg) {
        for (int i = 0; i < group.getChildCount(); i++) {
            View child = group.getChildAt(i);
            if (child instanceof ViewGroup) {
                // Tile icons carry the package as their tag.
                ViewGroup vg = (ViewGroup) child;
                for (int j = 0; j < vg.getChildCount(); j++) {
                    View gc = vg.getChildAt(j);
                    if (gc.getTag() != null && pkg.equals(gc.getTag())) return child;
                }
                View nested = findTileByPkg(vg, pkg);
                if (nested != null) return nested;
            }
        }
        return null;
    }

    private View firstFocusableIn(ViewGroup group) {
        if (group.isFocusable()) return group;
        for (int i = 0; i < group.getChildCount(); i++) {
            View child = group.getChildAt(i);
            if (child.isFocusable()) return child;
            if (child instanceof ViewGroup) {
                View nested = firstFocusableIn((ViewGroup) child);
                if (nested != null) return nested;
            }
        }
        return null;
    }

    private Map<String, ComponentName> discoverApps() {
        Map<String, ComponentName> map = new LinkedHashMap<>();
        PackageManager pm = getPackageManager();
        Intent lean = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER);
        for (ResolveInfo ri : pm.queryIntentActivities(lean, 0)) {
            if (ri.activityInfo == null) continue;
            String pkg = ri.activityInfo.packageName;
            if (pkg != null && !pkg.equals(getPackageName())) {
                map.putIfAbsent(pkg, new ComponentName(pkg, ri.activityInfo.name));
            }
        }
        Intent main = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        for (ResolveInfo ri : pm.queryIntentActivities(main, 0)) {
            if (ri.activityInfo == null) continue;
            String pkg = ri.activityInfo.packageName;
            if (pkg != null && !pkg.equals(getPackageName())) {
                map.putIfAbsent(pkg, new ComponentName(pkg, ri.activityInfo.name));
            }
        }
        return map;
    }

    private void startIntent(Intent intent) {
        try {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(intent);
        } catch (Exception e) {
            Toast.makeText(this, "Could not open this setting", Toast.LENGTH_SHORT).show();
        }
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
