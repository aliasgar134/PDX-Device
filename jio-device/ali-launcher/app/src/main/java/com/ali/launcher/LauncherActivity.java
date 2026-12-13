package com.ali.launcher;

import android.app.Activity;
import android.content.ComponentName;
import android.content.Intent;
import android.net.Uri;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import java.io.InputStream;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.InputType;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.KeyEvent;
import android.util.Log;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.OvershootInterpolator;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.GridLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import org.json.JSONArray;
import org.json.JSONObject;
import org.json.JSONException;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.HashSet;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

/** Pure framework, remote-first home. Edit ROWS to change curated rows. */
public class LauncherActivity extends Activity {
    private static final String TAG = "AliLauncher";
    private boolean firstDrawLogged;
    private boolean safeMode;
    private static final Object[][] ROWS = {
            {"Ali", new String[]{"com.duckduckgo.mobile.android", "org.smarttube.stable"}},
            {"Movies", new String[]{"org.smarttube.stable"}},
            {"Apps", new String[]{"com.termux", "com.swordfish.lemuroid"}},
    };
    private static final int PANEL = 0xFF162235;
    private static final int PICK_WALLPAPER = 71;
    private static final int[][] SCENES = {
            {0xFF0C2B43, 0xFF081320}, {0xFF214657, 0xFF061C28}, {0xFF553A39, 0xFF1D1728}
    };
    private static final int WHITE = 0xFFF2F5FA, MUTED = 0xFF93A3BB, ACCENT = 0xFF86C5FF;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ExecutorService loader = Executors.newSingleThreadExecutor();
    private final Map<String, App> apps = new LinkedHashMap<>();
    private final Map<String, Drawable> art = new LinkedHashMap<>();
    private final Map<String, List<Consumer<Drawable>>> artWaiters = new HashMap<>();
    private SharedPreferences prefs;
    private FrameLayout root;
    private FrameLayout hero;
    private TextView heroTitle, heroDetail, clock, focusStatus, networkView, dateView;
    private EditText drawerSearch;
    private String drawerQuery = "";
    private Runnable drawerPopulate;
    private ImageView heroArt;
    private View focusedTile;
    private FrameLayout settingsOverlay;
    private ScrollView categoryScroll;
    private ScrollView settingsScroll;
    private String lastFocusedPkg;
    private Bitmap wallpaperBitmap;
    private Bitmap bundledLandscape;
    private int wallpaperAccent = ACCENT;
    private View wallpaperShade;
    private View ambientWash;
    private final List<List<View>> landscapeRows = new ArrayList<>();
    private final Map<String, Integer> appColors = new HashMap<>();
    private ImageView wallpaperView;
    private String page = "home";
    private int generation;
    private int artGeneration;
    private boolean initialResumePending = true;
    private boolean catalogCached;
    private boolean scanComplete;
    private boolean scanFailed;
    private final Runnable tick = new Runnable() {
        @Override public void run() {
            if (networkView != null && networkView.getParent() != null)
                networkView.setText(connectionLabel());
            if (dateView != null && dateView.getParent() != null)
                dateView.setText(new SimpleDateFormat("EEEE  ·  d MMMM", Locale.getDefault()).format(new Date()));
            if (clock != null) clock.setText(new SimpleDateFormat(
                    prefs.getBoolean("clock_24", false) ? "HH:mm" : "h:mm a",
                    Locale.getDefault()).format(new Date()));
            ui.postDelayed(this, 20000);
        }
    };

    private static class App {
        final String pkg, label;
        final ComponentName component;
        App(String pkg, String label, ComponentName component) {
            this.pkg = pkg; this.label = label; this.component = component;
        }
    }
    private Comfort comfort;
    private Parental parental;

    @Override public boolean dispatchKeyEvent(KeyEvent event) {
        return (comfort != null && comfort.consume(event)) || super.dispatchKeyEvent(event);
    }
    @Override public boolean dispatchTouchEvent(MotionEvent event) {
        return (comfort != null && comfort.wake()) || super.dispatchTouchEvent(event);
    }
    @Override public boolean dispatchGenericMotionEvent(MotionEvent event) {
        return (comfort != null && comfort.wake()) || super.dispatchGenericMotionEvent(event);
    }
    @Override protected void onPause() {
        super.onPause();
        if (comfort != null) comfort.stop();
    }

    private int dp(float n) { return (int) (n * getResources().getDisplayMetrics().density + .5f); }
    private String connectionLabel() {
        try {
            ConnectivityManager manager = (ConnectivityManager) getSystemService(CONNECTIVITY_SERVICE);
            if (manager == null) return "Network status unavailable";
            Network active = manager.getActiveNetwork();
            NetworkCapabilities capabilities = active == null ? null : manager.getNetworkCapabilities(active);
            if (capabilities == null) return "Offline · check Wi-Fi";
            String link = capabilities.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) ? "Ethernet"
                    : capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ? "Wi-Fi"
                    : "Network";
            return link + (capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
                    ? " · internet available" : " · internet not verified");
        } catch (SecurityException e) { return "Network status unavailable"; }
    }
    private boolean motion() { return prefs.getBoolean("motion", true); }
    // One home composition only: the supplied scenic, two-rail layout.
    private int layoutMode() { return 3; }
    private int scene() { return Math.floorMod(prefs.getInt("scene", 0), SCENES.length); }
    private static final String[] THEME_NAMES = {"Auto", "Lavender", "Mint", "Rose", "Amber"};
    private static final int[] THEME_COLORS = {0, 0xFFB7A6FF, 0xFF7FE3C3, 0xFFFF9DB8, 0xFFFFCB7A};
    private int theme() { return Math.floorMod(prefs.getInt("theme", 0), THEME_NAMES.length); }
    private int accent() {
        if (theme() > 0) return THEME_COLORS[theme()];
        return prefs.getBoolean("adaptive", true) ? wallpaperAccent : ACCENT;
    }

    private void addFolders(LinearLayout body) {
        LinearLayout row = new LinearLayout(this);
        boolean folders = prefs.getBoolean("folders", false);
        if (folders) addFolders(body);
        for (String category : categories()) {
            if (folders) break;
            if (!prefs.getBoolean("category_visible_" + category, true)) continue;
            List<App> members = new ArrayList<>();
            for (String pkg : categoryMembers(category))
                if (apps.containsKey(pkg) && !hidden(pkg)) members.add(apps.get(pkg));
            if (!members.isEmpty())
                row.addView(action("▤  " + category + "  ·  " + members.size(), () -> openFolder(category, members)));
        }
        if (row.getChildCount() == 0) return;
        android.widget.HorizontalScrollView scroller = new android.widget.HorizontalScrollView(this);
        scroller.addView(row);
        body.addView(scroller);
    }

    private void openFolder(String name, List<App> members) {
        CharSequence[] names = new CharSequence[members.size()];
        for (int i = 0; i < names.length; i++) names[i] = displayName(members.get(i));
        new android.app.AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle(name)
                .setItems(names, (dialog, i) -> launch(members.get(i)))
                .show();
    }
    private String displayName(App app) { return prefs.getString("alias_" + app.pkg, app.label); }
    private void applyWallpaperShade() {
        if (wallpaperShade == null) return;
        int level = prefs.getInt("wallpaper_dim", 1);
        int[] top = {0x54081422, 0x90081422, 0xC0081422};
        int[] bottom = {0xC0081422, 0xE0081422, 0xF4081422};
        wallpaperShade.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{top[level], 0x90081422, bottom[level]}));
    }
    private int speed() { return prefs.getInt("speed", 0) == 0 ? 210 : 110; }
    private GradientDrawable shape(int color, int radius, int stroke) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color); d.setCornerRadius(dp(Math.round(radius * 1.2f)));
        if (stroke != 0) d.setStroke(dp(2), stroke);
        else if (Color.alpha(color) > 0x40) {
            // soft top light and hairline edge give panels depth
            int top = Color.argb(Color.alpha(color), Math.min(255, Color.red(color) + 14),
                    Math.min(255, Color.green(color) + 14), Math.min(255, Color.blue(color) + 18));
            d.setOrientation(GradientDrawable.Orientation.TOP_BOTTOM);
            d.setColors(new int[]{top, color});
            d.setStroke(dp(1), 0x1FFFFFFF);
        }
        return d;
    }
    private TextView text(String value, int size, int color) {
        TextView t = new TextView(this); t.setText(value); t.setTextSize(prefs.getBoolean("largeText", false) ? size * 1.2f : size); t.setTextColor(color);
        t.setEllipsize(TextUtils.TruncateAt.END); t.setMaxLines(2);
        if (size >= 16) t.setTypeface(android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL));
        return t;
    }
    private LinearLayout column() { LinearLayout l = new LinearLayout(this); l.setOrientation(1); return l; }
    private void pad(View v, int left, int top, int right, int bottom) { v.setPadding(dp(left), dp(top), dp(right), dp(bottom)); }

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        prefs = getSharedPreferences("ali_ui", MODE_PRIVATE);
        parental = new Parental(this, prefs);
        Motion.setFamily(prefs.getInt("font", 0) % 4);
        safeMode = getIntent() != null && getIntent().getBooleanExtra("ali_safe_mode", false);
        root = new FrameLayout(this) {
            @Override protected void dispatchDraw(Canvas canvas) {
                super.dispatchDraw(canvas);
                if (!firstDrawLogged) {
                    firstDrawLogged = true;
                    Log.i(TAG, "first draw: " + getWidth() + "x" + getHeight()
                            + " safe=" + safeMode + " children=" + getChildCount());
                }
            }
        };
        root.setBackgroundColor(0xFF14263C);
        setContentView(root);
        TextView boot = text(safeMode ? "ALI  /  SAFE HOME" : "ALI  /  LOADING HOME", 30, WHITE);
        boot.setGravity(Gravity.CENTER);
        root.addView(boot, new FrameLayout.LayoutParams(-1, -1));
        Motion.fonts(root);
        int edge = dp(16 * (prefs.getInt("edge", 0) % 3));
        root.setPadding(edge, edge / 2, edge, edge / 2);
        comfort = new Comfort(this, root, prefs);
        Motion.type(boot, boot.getText());
        Log.i(TAG, "onCreate: safe=" + safeMode + ", fallback attached");
        if (safeMode) {
            // Diagnostic escape hatch: --ez ali_safe_mode true. No bitmap, overlay or app scan.
            boot.setOnClickListener(v -> openShortcut("Android TV Settings", new Intent(Settings.ACTION_SETTINGS)));
            boot.setFocusable(true); boot.requestFocus();
            return;
        }
        // Show a known-good framework-only frame before composing backdrop/rails.
        // This separates a window/surface failure from a problem in the rich home tree.
        ui.postDelayed(() -> {
            if (isFinishing() || isDestroyed()) return;
            readCatalogCache();
            showHome();
            Log.i(TAG, "home composed: " + root.getWidth() + "x" + root.getHeight()
                    + " children=" + root.getChildCount());
            ui.post(tick);
            loadBundledLandscape();
            discoverAsync();
            loadWallpaper();
        }, 120);
    }
    @Override protected void onDestroy() {
        if (comfort != null) comfort.destroy();
        generation++; artGeneration++; ui.removeCallbacks(tick); loader.shutdownNow(); super.onDestroy();
    }
    @Override protected void onResume() {
        if (comfort != null) comfort.restartTimer();
        super.onResume();
        if (networkView != null && networkView.getParent() != null) networkView.setText(connectionLabel());
        if (initialResumePending) initialResumePending = false;
        else discoverAsync();
    }
    @Override public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (safeMode) return super.onKeyDown(keyCode, event);
        if ("drawer".equals(page) && drawerSearch != null && root.findFocus() != drawerSearch) {
            int typed = event.getUnicodeChar();
            if (event.getRepeatCount() == 0 && Character.isLetterOrDigit(typed)) {
                drawerSearch.requestFocus(); drawerSearch.append(String.valueOf((char) typed)); return true;
            }
        }
        if ("home".equals(page)) {
            if (keyCode == KeyEvent.KEYCODE_SEARCH) { showDrawer(""); return true; }
            if (keyCode == KeyEvent.KEYCODE_MENU) { showSettings(); return true; }
            int character = event.getUnicodeChar();
            if (event.getRepeatCount() == 0 && !event.isAltPressed() && !event.isCtrlPressed()
                    && Character.isLetterOrDigit(character)) {
                showDrawer(String.valueOf((char) character)); return true;
            }
        }
        return super.onKeyDown(keyCode, event);
    }
    @Override public void onBackPressed() {
        if ("settings".equals(page)) closeSettings();
        else if ("visibility".equals(page) || "category".equals(page)) showSettings();
        else if (!"home".equals(page)) showHome();
    }

    private void readCatalogCache() {
        try {
            JSONArray stored = new JSONArray(prefs.getString("catalog_cache", "[]"));
            for (int i = 0; i < Math.min(stored.length(), 64); i++) {
                JSONObject item = stored.getJSONObject(i);
                String pkg = item.getString("pkg"), activity = item.getString("activity");
                if (!pkg.isEmpty() && !activity.isEmpty())
                    apps.put(pkg, new App(pkg, item.getString("label"), new ComponentName(pkg, activity)));
            }
            catalogCached = !apps.isEmpty();
        } catch (JSONException ignored) { apps.clear(); }
    }
    private void saveCatalogCache() {
        JSONArray stored = new JSONArray(); int count = 0;
        for (App app : apps.values()) {
            if (count++ == 64) break;
            JSONObject item = new JSONObject();
            try {
                item.put("pkg", app.pkg); item.put("label", app.label);
                item.put("activity", app.component.getClassName()); stored.put(item);
            } catch (JSONException ignored) { }
        }
        prefs.edit().putString("catalog_cache", stored.toString()).apply();
    }
    private boolean catalogChanged(Map<String, App> found) {
        if (apps.size() != found.size()) return true;
        for (Map.Entry<String, App> item : found.entrySet()) {
            App old = apps.get(item.getKey()); App now = item.getValue();
            if (old == null || !old.label.equals(now.label) || !old.component.equals(now.component)) return true;
        }
        return false;
    }
    private void discoverAsync() {
        final int request = ++generation;
        loader.execute(() -> {
            PackageManager pm = getPackageManager();
            Map<String, App> found = new LinkedHashMap<>();
            try {
            for (String category : new String[]{Intent.CATEGORY_LEANBACK_LAUNCHER, Intent.CATEGORY_LAUNCHER}) {
                Intent intent = new Intent(Intent.ACTION_MAIN).addCategory(category);
                for (ResolveInfo ri : pm.queryIntentActivities(intent, 0)) {
                    if (ri.activityInfo == null) continue;
                    String pkg = ri.activityInfo.packageName;
                    if (pkg.equals(getPackageName()) || found.containsKey(pkg)) continue;
                    CharSequence label = ri.loadLabel(pm);
                    found.put(pkg, new App(pkg, label == null ? pkg : label.toString(),
                            new ComponentName(pkg, ri.activityInfo.name)));
                }
            }
            } catch (RuntimeException error) {
                ui.post(() -> {
                    if (isDestroyed() || request != generation) return;
                    scanFailed = true;
                    Toast.makeText(this, "App scan failed. Showing saved apps; retry on return.",
                            Toast.LENGTH_LONG).show();
                    if (apps.isEmpty() && "home".equals(page)) showHome();
                });
                return;
            }
            ui.post(() -> {
                if (isFinishing() || isDestroyed() || request != generation) return;
                boolean changed = catalogChanged(found);
                boolean wasCached = catalogCached;
                scanComplete = true; scanFailed = false;
                catalogCached = false;
                if (changed) {
                    artGeneration++; art.clear(); artWaiters.clear(); appColors.clear();
                    apps.clear(); apps.putAll(found); saveCatalogCache();
                }
                if (changed || wasCached) {
                    if ("home".equals(page)) showHome();
                    else if ("drawer".equals(page)) showDrawer(drawerQuery);
                }
            });
        });
    }
    private void openPage(String next) {
        if (drawerPopulate != null) ui.removeCallbacks(drawerPopulate);
        drawerPopulate = null; drawerSearch = null;
        page = next; root.removeAllViews(); settingsOverlay = null; focusedTile = null;
        landscapeRows.clear();
        focusStatus = null;
        wallpaperView = new ImageView(this);
        wallpaperView.setScaleType(ImageView.ScaleType.CENTER_CROP);
        if (wallpaperBitmap != null && !wallpaperBitmap.isRecycled()) wallpaperView.setImageBitmap(wallpaperBitmap);
        else if (layoutMode() == 3 && bundledLandscape != null) wallpaperView.setImageBitmap(bundledLandscape);
        root.addView(wallpaperView, new FrameLayout.LayoutParams(-1, -1));
        ambientWash = new View(this); ambientWash.setAlpha(0f);
        root.addView(ambientWash, new FrameLayout.LayoutParams(-1, -1));
        wallpaperShade = new View(this);
        applyWallpaperShade();
        root.addView(wallpaperShade, new FrameLayout.LayoutParams(-1, -1));
    }
    private void loadBundledLandscape() {
        loader.execute(() -> {
            BitmapFactory.Options options = new BitmapFactory.Options();
            options.inScaled = false; // don't upscale the bundled photo for TV density
            Bitmap decoded = BitmapFactory.decodeResource(getResources(), R.drawable.ali_landscape, options);
            ui.post(() -> {
                if (isDestroyed()) { if (decoded != null) decoded.recycle(); return; }
                bundledLandscape = decoded;
                if (layoutMode() == 3 && wallpaperBitmap == null && wallpaperView != null)
                    wallpaperView.setImageBitmap(decoded);
            });
        });
    }
    private void loadWallpaper() {
        String stored = prefs.getString("wallpaper_uri", "");
        if (stored.isEmpty()) return;
        loader.execute(() -> {
            Bitmap result = null;
            try {
                Uri uri = Uri.parse(stored);
                BitmapFactory.Options bounds = new BitmapFactory.Options(); bounds.inJustDecodeBounds = true;
                try (InputStream stream = getContentResolver().openInputStream(uri)) {
                    BitmapFactory.decodeStream(stream, null, bounds);
                }
                if (bounds.outWidth > 0 && bounds.outHeight > 0) {
                    int sample = 1;
                    while (bounds.outWidth / sample > 1920 || bounds.outHeight / sample > 1080) sample *= 2;
                    BitmapFactory.Options options = new BitmapFactory.Options(); options.inSampleSize = sample;
                    try (InputStream stream = getContentResolver().openInputStream(uri)) {
                        result = BitmapFactory.decodeStream(stream, null, options);
                    }
                }
            } catch (Exception ignored) { }
            Bitmap decoded = result;
            int sampledAccent = decoded == null ? ACCENT : sampleAccent(decoded);
            ui.post(() -> {
                if (isDestroyed() || !stored.equals(prefs.getString("wallpaper_uri", ""))) {
                    if (decoded != null) decoded.recycle(); return;
                }
                if (decoded == null) {
                    Toast.makeText(this, "Wallpaper unavailable. Using built-in scene.", Toast.LENGTH_LONG).show();
                    return;
                }
                wallpaperBitmap = decoded;
                wallpaperAccent = sampledAccent;
                if (wallpaperView != null) wallpaperView.setImageBitmap(decoded);
                if ("home".equals(page)) showHome();
                else if ("settings".equals(page)) showSettings();
            });
        });
    }
    // Sample a tiny grid once on load; never run palette extraction during focus animations.
    private int sampleAccent(Bitmap bitmap) {
        float[] hsv = new float[3]; float hueX = 0, hueY = 0; int count = 0;
        for (int y = 1; y < 8; y++) for (int x = 1; x < 8; x++) {
            int pixel = bitmap.getPixel(x * bitmap.getWidth() / 8, y * bitmap.getHeight() / 8);
            Color.colorToHSV(pixel, hsv);
            if (hsv[1] < .18f || hsv[2] < .15f) continue;
            double angle = Math.toRadians(hsv[0]);
            hueX += Math.cos(angle); hueY += Math.sin(angle); count++;
        }
        if (count == 0) return ACCENT;
        float hue = (float) Math.toDegrees(Math.atan2(hueY, hueX));
        if (hue < 0) hue += 360;
        return Color.HSVToColor(new float[]{hue, .38f, .98f});
    }
    @Override protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != PICK_WALLPAPER || resultCode != RESULT_OK || data == null || data.getData() == null) return;
        Uri uri = data.getData();
        try { getContentResolver().takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION); }
        catch (SecurityException e) {
            Toast.makeText(this, "Cannot keep access to that picture", Toast.LENGTH_LONG).show(); return;
        }
        prefs.edit().putString("wallpaper_uri", uri.toString()).apply();
        loadWallpaper();
    }
    private ScrollView scroll(LinearLayout content) {
        ScrollView s = new ScrollView(this); s.setFillViewport(true); s.setVerticalScrollBarEnabled(false);
        s.setClipToPadding(false); s.setClipChildren(false); s.addView(content); return s;
    }
    private void showHome() {
        openPage("home");
        LinearLayout body = column(); body.setClipChildren(false); pad(body, 56, 0, 56, 64);
        LinearLayout top = new LinearLayout(this); top.setGravity(Gravity.CENTER_VERTICAL);
        TextView brand = text("ALI  /  HOME", 19, accent()); brand.setLetterSpacing(.17f);
        top.addView(brand, new LinearLayout.LayoutParams(0, dp(48), 1));
        top.addView(action("ALL APPS  ›", () -> showDrawer("")));
        top.addView(action("SETTINGS  ⚙", this::showSettings));
        top.addView(action("WI-FI  ◉", () -> parental.guard("Enter PIN for Wi-Fi", () -> openShortcut("Wi-Fi", new Intent(Settings.ACTION_WIFI_SETTINGS)))));
        clock = text("", 28, WHITE); if (motion()) Motion.popOnChange(clock); clock.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        if (prefs.getBoolean("clock", true) && face() == 2) top.addView(clock, new LinearLayout.LayoutParams(dp(290), dp(48)));
        pad(top, 56, 12, 56, 12);
        top.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0xFF0B1A29, 0xF00B1A29}));
        if (layoutMode() == 3) {
            buildLandscape(body);
            attachHome(body, top);
            return;
        }
        if (layoutMode() == 0) {
            buildDeck(body);
            attachHome(body, top);
            return;
        }
        hero = new FrameLayout(this); hero.setBackground(shape(0x4411293B, 24, 0)); hero.setClipToOutline(true);
        LinearLayout.LayoutParams hp = new LinearLayout.LayoutParams(-1, dp(layoutMode() == 2 ? 290 : 230));
        hp.topMargin = dp(20); hp.bottomMargin = dp(20);
        body.addView(hero, hp);
        heroArt = new ImageView(this); heroArt.setScaleType(ImageView.ScaleType.CENTER_CROP);
        heroArt.setAlpha(.72f);
        hero.addView(heroArt, new FrameLayout.LayoutParams(-1, -1));
        View heroShade = new View(this);
        heroShade.setBackground(new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
                new int[]{0xF2091728, 0xE608192B, 0x5008192B}));
        hero.addView(heroShade, new FrameLayout.LayoutParams(-1, -1));
        LinearLayout heroCopy = column(); pad(heroCopy, 36, 25, 24, 16);
        TextView eyebrow = text(new SimpleDateFormat("EEEE  •  d MMMM", Locale.getDefault()).format(new Date()), 16, accent()); eyebrow.setLetterSpacing(.1f);
        heroCopy.addView(eyebrow);
        heroTitle = text("Welcome home", 39, WHITE); heroTitle.setSingleLine(true);
        heroCopy.addView(heroTitle);
        heroDetail = text("Your apps, your screen. No ads, no noise.", 17, MUTED);
        heroCopy.addView(heroDetail);
        hero.addView(heroCopy, new FrameLayout.LayoutParams(-1, -1));
        if (apps.isEmpty()) {
            body.addView(text(scanFailed ? "App scan failed. Return Home to retry."
                    : scanComplete ? "No launchable apps found. Check Android app settings."
                    : "Loading your apps…", 20, MUTED));
        } else {
            List<App> favorites = selected("favorites");
            if (!favorites.isEmpty()) addRow(body, "★  Favorites", favorites);
            List<App> recent = selected("recent");
            if (!recent.isEmpty()) addRow(body, "↺  Recently opened", recent);
            for (Object[] row : orderedRows()) {
                if (prefs.getBoolean("row_" + row[0], true)) {
                    List<App> entries = new ArrayList<>();
                    for (String pkg : (String[]) row[1]) if (apps.containsKey(pkg) && !hidden(pkg)) entries.add(apps.get(pkg));
                    if (!entries.isEmpty()) addRow(body, (String) row[0], entries);
                }
            }
            for (String category : categories()) {
                if (!prefs.getBoolean("category_visible_" + category, true)) continue;
                List<App> entries = new ArrayList<>();
                for (String pkg : categoryMembers(category))
                    if (apps.containsKey(pkg) && !hidden(pkg)) entries.add(apps.get(pkg));
                if (!entries.isEmpty()) addRow(body, category, entries);
            }
            List<App> all = new ArrayList<>();
            for (App app : apps.values()) if (!hidden(app.pkg)) all.add(app);
            all.sort(Comparator.comparing(a -> displayName(a).toLowerCase(Locale.ROOT)));
            if (!all.isEmpty()) addRow(body, "All Apps  ·  Browse the full grid above",
                    all.subList(0, Math.min(12, all.size())));
        }
        attachHome(body, top);
    }
    private void attachHome(LinearLayout body, LinearLayout top) {
        ScrollView homeScroll = scroll(body);
        FrameLayout.LayoutParams contentLp = new FrameLayout.LayoutParams(-1, -1);
        contentLp.topMargin = dp(72);
        root.addView(homeScroll, contentLp);
        root.addView(top, new FrameLayout.LayoutParams(-1, dp(72), Gravity.TOP));
        if (motion()) { Motion.stagger(body); Motion.stagger(top); }
        // Restore the actual card after app return/discovery; never jump to Apps accidentally.
        top.post(() -> {
            View restore = lastFocusedPkg == null ? null : findTagged(root, lastFocusedPkg);
            if (restore != null && restore.isFocusable()) restore.requestFocus();
            else if (focusedTile == null && top.getChildCount() > 1) top.getChildAt(1).requestFocus();
        });
    }
    private View findTagged(View tree, String tag) {
        if (tag.equals(tree.getTag())) return tree;
        if (tree instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) tree;
            for (int i = 0; i < group.getChildCount(); i++) {
                View match = findTagged(group.getChildAt(i), tag);
                if (match != null) return match;
            }
        }
        return null;
    }
    private void buildLandscape(LinearLayout body) {
        // The image gets its own stage; controls stay in the lower half of a 540dp TV.
        FrameLayout stage = new FrameLayout(this);
        LinearLayout.LayoutParams stageLp = new LinearLayout.LayoutParams(-1, dp(176));
        stageLp.height = -2; stageLp.topMargin = dp(8); body.addView(stage, stageLp);
        LinearLayout hero = column(); pad(hero, 8, 14, 8, 14);
        int hour = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY);
        TextView greeting = text(hour < 12 ? "Good morning" : hour < 17 ? "Good afternoon" : "Good evening", 46, WHITE);
        greeting.setShadowLayer(dp(12), 0, dp(3), 0x99000000);
        hero.addView(greeting);
        dateView = text(new SimpleDateFormat("EEEE  ·  d MMMM", Locale.getDefault()).format(new Date()), 20, accent());
        hero.addView(dateView);
        LinearLayout dock = new LinearLayout(this); dock.setClipChildren(false); dock.setGravity(Gravity.CENTER_VERTICAL);
        pad(dock, 10, 8, 16, 8);
        dock.setBackground(shape(0xB3111927, 26, 0));
        for (View button : new View[]{action("✦  Personalize", this::showSettings),
                action(parental.hasPin() ? "🔒  Parental on" : "🔓  Parental", this::openParental)}) {
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, dp(46));
            lp.rightMargin = dp(8); dock.addView(button, lp);
        }
        networkView = text(connectionLabel(), 15, MUTED); dock.addView(networkView);
        LinearLayout.LayoutParams dockLp = new LinearLayout.LayoutParams(-2, -2);
        dockLp.topMargin = dp(16); hero.addView(dock, dockLp);
        stage.addView(hero);
        if (prefs.getBoolean("clock", true) && face() < 2)
            stage.addView(new ClockView(this, face() == 1, prefs.getBoolean("clock_24", false), accent()),
                    new FrameLayout.LayoutParams(dp(156), dp(156), Gravity.RIGHT | Gravity.CENTER_VERTICAL));
        List<App> picks = new ArrayList<>(); Set<String> seen = new HashSet<>();
        for (App app : selected("favorites")) if (seen.add(app.pkg)) picks.add(app);
        for (App app : selected("recent")) if (seen.add(app.pkg)) picks.add(app);
        for (Object[] row : orderedRows()) {
            if (!prefs.getBoolean("row_" + row[0], true)) continue;
            for (String pkg : (String[]) row[1]) {
                App app = apps.get(pkg);
                if (app != null && !hidden(pkg) && seen.add(pkg)) picks.add(app);
            }
        }
        if (picks.isEmpty()) for (App app : apps.values()) if (!hidden(app.pkg)) {
            picks.add(app); if (picks.size() == 8) break;
        }
        if (!picks.isEmpty()) addLandscapeRow(body, "QUICK LAUNCH", picks);
        List<App> all = new ArrayList<>();
        for (App app : apps.values()) if (!hidden(app.pkg)) all.add(app);
        all.sort(Comparator.comparing(a -> displayName(a).toLowerCase(Locale.ROOT)));
        if (!all.isEmpty()) addLandscapeRow(body, "ALL APPS  /  MORE IN THE DRAWER",
                all.subList(0, Math.min(12, all.size())));
        boolean folders = prefs.getBoolean("folders", false);
        if (folders) addFolders(body);
        for (String category : categories()) {
            if (folders) break;
            if (!prefs.getBoolean("category_visible_" + category, true)) continue;
            List<App> members = new ArrayList<>();
            for (String pkg : categoryMembers(category)) {
                App app = apps.get(pkg);
                if (app != null && !hidden(pkg)) members.add(app);
            }
            if (!members.isEmpty()) addLandscapeRow(body, category.toUpperCase(Locale.ROOT), members);
        }
        if (all.isEmpty()) body.addView(text(scanFailed ? "App scan failed. Return Home to retry."
                : scanComplete ? "No launchable apps found." : "Finding your apps…", 18, WHITE));
    }
    private void addLandscapeRow(LinearLayout body, String title, List<App> entries) {
        TextView heading = text(title, 15, WHITE); heading.setLetterSpacing(.12f);
        body.addView(heading);
        HorizontalScrollView rail = new HorizontalScrollView(this);
        rail.setHorizontalScrollBarEnabled(false); rail.setClipChildren(false);
        LinearLayout strip = new LinearLayout(this); strip.setClipChildren(false);
        pad(strip, 8, 8, 12, 12);
        List<View> rowTiles = new ArrayList<>();
        for (App app : entries) {
            View tile = landscapeCard(app);
            tile.setId(View.generateViewId());
            if (!rowTiles.isEmpty()) {
                View previous = rowTiles.get(rowTiles.size() - 1);
                previous.setNextFocusRightId(tile.getId()); tile.setNextFocusLeftId(previous.getId());
            }
            rowTiles.add(tile);
            View.OnFocusChangeListener original = tile.getOnFocusChangeListener();
            tile.setOnFocusChangeListener((view, yes) -> {
                original.onFocusChange(view, yes);
                if (yes) {
                    int target = Math.max(0, view.getLeft() - dp(48));
                    if (motion()) rail.smoothScrollTo(target, 0); else rail.scrollTo(target, 0);
                }
            });
            strip.addView(tile);
        }
        if (!landscapeRows.isEmpty()) {
            List<View> above = landscapeRows.get(landscapeRows.size() - 1);
            for (int i = 0; i < Math.max(above.size(), rowTiles.size()); i++) {
                View up = above.get(Math.min(i, above.size() - 1));
                View down = rowTiles.get(Math.min(i, rowTiles.size() - 1));
                up.setNextFocusDownId(down.getId()); down.setNextFocusUpId(up.getId());
            }
        }
        landscapeRows.add(rowTiles);
        rail.addView(strip);
        LinearLayout.LayoutParams railLp = new LinearLayout.LayoutParams(-1, dp(112));
        body.addView(rail, railLp);
        if ("QUICK LAUNCH".equals(title) && strip.getChildCount() > 0)
            strip.post(() -> strip.getChildAt(0).requestFocus());
    }
    private View landscapeCard(App app) {
        FrameLayout tile = new FrameLayout(this);
        tile.setBackground(shape(0xA827203B, 12, 0)); tile.setFocusable(true); tile.setClickable(true);
        tile.setTag(app.pkg);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(172), dp(97));
        tile.setClipToOutline(true);
        lp.rightMargin = dp(16);
        // each app gets its own poster colour behind the icon
        float hue = Math.floorMod(app.pkg.hashCode(), 360);
        GradientDrawable poster = new GradientDrawable(GradientDrawable.Orientation.TL_BR, new int[]{
                android.graphics.Color.HSVToColor(235, new float[]{hue, .58f, .62f}),
                android.graphics.Color.HSVToColor(235, new float[]{(hue + 40) % 360, .70f, .24f})});
        poster.setCornerRadius(dp(14));
        View art = new View(this); art.setBackground(poster); tile.addView(art, new FrameLayout.LayoutParams(-1, -1)); tile.setLayoutParams(lp);
        ImageView icon = new ImageView(this); icon.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        FrameLayout.LayoutParams imageLp = new FrameLayout.LayoutParams(dp(50), dp(50), Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        imageLp.topMargin = dp(14); tile.addView(icon, imageLp);
        TextView label = text(displayName(app), 13, WHITE); label.setGravity(Gravity.CENTER); label.setSingleLine(true);
        pad(label, 8, 0, 8, 7); label.setShadowLayer(dp(4), 0, dp(1), 0xAA000000);
        tile.addView(label, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));
        requestArtwork(app, d -> {
            if (d == null || icon.getParent() == null) return;
            Drawable copy = d.getConstantState() == null ? d : d.getConstantState().newDrawable();
            if (copy.getIntrinsicWidth() > copy.getIntrinsicHeight() * 1.4f) {
                icon.setLayoutParams(new FrameLayout.LayoutParams(-1, -1));
                icon.setScaleType(ImageView.ScaleType.CENTER_CROP);
                label.setVisibility(View.GONE);
            }
            icon.setImageDrawable(copy);
        });
        tile.setContentDescription(displayName(app) + ". Hold OK for actions");
        focus(tile, app); tile.setOnClickListener(v -> launch(app));
        tile.setOnLongClickListener(v -> { showAppActions(app); return true; });
        tile.setOnContextClickListener(v -> { showAppActions(app); return true; });
        return tile;
    }
    private void buildDeck(LinearLayout body) {
        List<App> order = new ArrayList<>(); Set<String> seen = new HashSet<>();
        boolean hasRecent = !selected("recent").isEmpty();
        for (App app : selected("recent")) if (seen.add(app.pkg)) order.add(app);
        for (App app : selected("favorites")) if (seen.add(app.pkg)) order.add(app);
        for (App app : apps.values()) if (!hidden(app.pkg) && seen.add(app.pkg)) order.add(app);
        int screenDp = (int) (getResources().getDisplayMetrics().widthPixels
                / getResources().getDisplayMetrics().density);
        int available = Math.max(560, screenDp - 112);
        int heroWidth = Math.min(320, available * 35 / 100);
        int cell = Math.max(92, (available - heroWidth - 12 - 48) / 4);
        int deckHeight = Math.max(260, Math.min(328, cell * 2 + 12));
        LinearLayout deck = new LinearLayout(this); deck.setClipChildren(false);
        LinearLayout.LayoutParams deckLp = new LinearLayout.LayoutParams(-1, dp(deckHeight));
        deckLp.topMargin = dp(20); body.addView(deck, deckLp);
        hero = new FrameLayout(this); hero.setClipToOutline(true); hero.setBackground(shape(0xDD1A3548, 24, 0));
        LinearLayout.LayoutParams heroLp = new LinearLayout.LayoutParams(dp(heroWidth), -1);
        heroLp.rightMargin = dp(12); deck.addView(hero, heroLp);
        heroArt = new ImageView(this); heroArt.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        FrameLayout.LayoutParams artLp = new FrameLayout.LayoutParams(dp(132), dp(132), Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        artLp.topMargin = dp(24); hero.addView(heroArt, artLp);
        View shade = new View(this);
        shade.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0x00102235, 0x99102235, 0xE6102235}));
        hero.addView(shade, new FrameLayout.LayoutParams(-1, -1));
        LinearLayout heroCopy = column(); pad(heroCopy, 24, 0, 20, 24);
        TextView overline = text(hasRecent ? "CONTINUE  /  YOUR SPACE" : "YOUR SPACE  /  APPS", 13, accent());
        heroCopy.addView(overline);
        heroTitle = text(order.isEmpty() ? "Your apps" : displayName(order.get(0)), 30, WHITE);
        heroTitle.setTypeface(null, 1); heroCopy.addView(heroTitle);
        heroDetail = text("Press OK to open", 15, MUTED); heroCopy.addView(heroDetail);
        hero.addView(heroCopy, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));
        if (!order.isEmpty()) {
            App featured = order.get(0);
            hero.setFocusable(true); hero.setClickable(true); hero.setTag(featured.pkg);
            focus(hero, featured); hero.setOnClickListener(v -> launch(featured));
            hero.setOnLongClickListener(v -> { showAppActions(featured); return true; });
            requestIcon(featured, d -> {
                if (heroArt.getParent() != null) heroArt.setImageDrawable(d);
            });
        }
        android.widget.GridLayout grid = new android.widget.GridLayout(this); grid.setColumnCount(4);
        grid.setClipChildren(false); grid.setClipToPadding(false); deck.addView(grid);
        for (int i = 0; i < 8; i++) {
            App app = i < 7 && i + 1 < order.size() ? order.get(i + 1) : null;
            View tile = i == 7 ? deckAction("▦", "All apps", () -> showDrawer(""))
                    : app != null ? deckApp(app) : deckEmpty();
            android.widget.GridLayout.LayoutParams params = new android.widget.GridLayout.LayoutParams();
            params.width = dp(cell); params.height = dp((deckHeight - 12) / 2);
            params.setMargins(0, 0, dp(12), dp(12)); grid.addView(tile, params);
        }
        LinearLayout dock = new LinearLayout(this); dock.setClipChildren(false);
        LinearLayout.LayoutParams dockLp = new LinearLayout.LayoutParams(-1, dp(60));
        dockLp.topMargin = dp(16); body.addView(dock, dockLp);
        dock.addView(deckDock("ALL APPS", () -> showDrawer("")));
        dock.addView(deckDock("WI-FI", () -> parental.guard("Enter PIN for Wi-Fi", () -> openShortcut("Wi-Fi", new Intent(Settings.ACTION_WIFI_SETTINGS)))));
        dock.addView(deckDock("ANDROID TV", () -> openShortcut("TV Settings", new Intent(Settings.ACTION_SETTINGS))));
        dock.addView(deckDock("PERSONALIZE", this::showSettings));
        focusStatus = text(catalogCached ? "Checking installed apps…" : "Your apps, your space. No ads.", 17, MUTED);
        LinearLayout.LayoutParams statusLp = new LinearLayout.LayoutParams(-1, dp(32));
        statusLp.topMargin = dp(12); body.addView(focusStatus, statusLp);
        if (order.isEmpty()) body.addView(text(scanFailed ? "App scan failed. Return Home to retry."
                : scanComplete ? "No launchable apps found. Check Android app settings."
                : "Finding installed apps…", 18, MUTED));
        else hero.post(hero::requestFocus);
    }
    private View deckEmpty() {
        View v = new View(this); v.setBackground(shape(0x77233B4D, 20, 0)); return v;
    }
    private View deckDock(String title, Runnable click) {
        TextView v = text(title, 16, WHITE); v.setGravity(Gravity.CENTER);
        v.setBackground(shape(0xDD203747, 20, 0)); v.setFocusable(true); v.setClickable(true);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -1, 1);
        lp.rightMargin = dp(12); v.setLayoutParams(lp);
        focus(v, null); v.setOnClickListener(view -> click.run()); return v;
    }
    private View deckAction(String symbol, String title, Runnable click) {
        LinearLayout tile = column(); tile.setGravity(Gravity.CENTER);
        tile.setBackground(shape(0xDD253849, 20, 0)); tile.setFocusable(true); tile.setClickable(true);
        TextView icon = text(symbol, 42, WHITE); icon.setGravity(Gravity.CENTER); tile.addView(icon);
        TextView label = text(title, 16, WHITE); label.setGravity(Gravity.CENTER); tile.addView(label);
        focus(tile, null); tile.setOnClickListener(v -> click.run()); return tile;
    }
    private View deckApp(App app) {
        FrameLayout tile = new FrameLayout(this); tile.setBackground(shape(0xDD253849, 20, 0));
        tile.setFocusable(true); tile.setClickable(true); tile.setTag(app.pkg);
        ImageView image = new ImageView(this); image.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        FrameLayout.LayoutParams iconLp = new FrameLayout.LayoutParams(dp(64), dp(64), Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        iconLp.topMargin = dp(8); tile.addView(image, iconLp);
        requestIcon(app, d -> { if (image.getParent() != null) image.setImageDrawable(d); });
        TextView label = text(displayName(app), 16, WHITE); label.setGravity(Gravity.CENTER);
        label.setMaxLines(2); pad(label, 8, 0, 8, 8);
        tile.addView(label, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));
        tile.setContentDescription(displayName(app) + ". Hold OK for app actions");
        focus(tile, app); tile.setOnClickListener(v -> launch(app));
        tile.setOnLongClickListener(v -> { showAppActions(app); return true; });
        return tile;
    }
    private TextView action(String label, Runnable run) {
        TextView b = text(label, 16, WHITE); b.setGravity(Gravity.CENTER);
        pad(b, 14, 6, 14, 6); b.setFocusable(true); b.setClickable(true);
        b.setBackground(shape(PANEL, 12, 0));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, dp(44)); lp.rightMargin = dp(12); b.setLayoutParams(lp);
        focus(b, null); b.setOnClickListener(v -> run.run()); return b;
    }
    private void addRow(LinearLayout body, String name, List<App> entries) {
        TextView heading = text(name.toUpperCase(Locale.ROOT), 19, WHITE); heading.setLetterSpacing(.09f);
        LinearLayout.LayoutParams hl = new LinearLayout.LayoutParams(-1, -2); hl.topMargin = dp(13);
        body.addView(heading, hl);
        HorizontalScrollView h = new HorizontalScrollView(this); h.setHorizontalScrollBarEnabled(false);
        h.setSmoothScrollingEnabled(true); h.setClipChildren(false); h.setClipToPadding(false);
        LinearLayout strip = new LinearLayout(this); strip.setClipChildren(false); pad(strip, 10, 14, 22, 18);
        for (App app : entries) {
            View tile = card(app, false);
            View.OnFocusChangeListener original = tile.getOnFocusChangeListener();
            tile.setOnFocusChangeListener((view, selected) -> {
                original.onFocusChange(view, selected);
                if (selected) {
                    // Keep the active card near a stable left pivot rather than the far edge.
                    int target = Math.max(0, view.getLeft() - dp(56));
                    if (motion()) h.smoothScrollTo(target, 0); else h.scrollTo(target, 0);
                }
            });
            strip.addView(tile);
        }
        h.addView(strip); body.addView(h);
    }
    private View card(App app, boolean compact) {
        FrameLayout tile = new FrameLayout(this); tile.setFocusable(true); tile.setClickable(true);
        tile.setBackground(shape(PANEL, 18, 0)); tile.setClipToOutline(true);
        int width = compact ? 175 : layoutMode() == 2 ? 328 : 260;
        int height = compact ? 128 : layoutMode() == 2 ? 195 : 160;
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(width), dp(height)); lp.rightMargin = dp(18);
        tile.setLayoutParams(lp);
        ImageView image = new ImageView(this); image.setScaleType(ImageView.ScaleType.CENTER_CROP);
        tile.addView(image, new FrameLayout.LayoutParams(-1, -1));
        // Package artwork is loaded only after first frame and retained by package.
        requestArtwork(app, d -> {
            if (image.getParent() == null) return;
            image.setScaleType(isPortrait(d) ? ImageView.ScaleType.CENTER_INSIDE : ImageView.ScaleType.CENTER_CROP);
            image.setImageDrawable(d);
        });
        View gradient = new View(this);
        gradient.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0x00000000, 0x55040B13, 0xE8081522}));
        tile.addView(gradient, new FrameLayout.LayoutParams(-1, -1));
        TextView label = text(displayName(app), compact ? 17 : 20, WHITE); label.setTypeface(null, 1);
        pad(label, 16, 0, 12, 12);
        FrameLayout.LayoutParams l = new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM); tile.addView(label, l);
        tile.setContentDescription(displayName(app) + ". Long press for app actions");
        tile.setTag(app.pkg);
        focus(tile, app);
        tile.setOnClickListener(v -> launch(app));
        tile.setOnLongClickListener(v -> { showAppActions(app); return true; });
        return tile;
    }
    private boolean isPortrait(Drawable d) {
        return d != null && d.getIntrinsicWidth() > 0 && d.getIntrinsicHeight() > 0
                && d.getIntrinsicWidth() < d.getIntrinsicHeight() * 1.4f;
    }
    private void requestIcon(App app, Consumer<Drawable> callback) {
        requestArtwork(app, true, callback);
    }
    private void requestArtwork(App app, Consumer<Drawable> callback) {
        requestArtwork(app, false, callback);
    }
    private void requestArtwork(App app, boolean iconOnly, Consumer<Drawable> callback) {
        String key = app.pkg + (iconOnly ? ":icon" : ":banner");
        if (art.containsKey(key)) { callback.accept(art.get(key)); return; }
        List<Consumer<Drawable>> waiting = artWaiters.get(key);
        if (waiting != null) { waiting.add(callback); return; }
        waiting = new ArrayList<>(); waiting.add(callback); artWaiters.put(key, waiting);
        final int request = artGeneration;
        loader.execute(() -> {
            Drawable d = null;
            PackageManager pm = getPackageManager();
            if (!iconOnly) {
                try { d = pm.getActivityBanner(app.component); } catch (Exception ignored) { }
                if (d == null) try { d = pm.getApplicationBanner(app.pkg); } catch (Exception ignored) { }
            }
            if (d == null) try { d = pm.getApplicationIcon(app.pkg); } catch (Exception ignored) { }
            final Drawable result = d;
            final int color = sampleIconColor(d);
            ui.post(() -> {
                if (request != artGeneration || isDestroyed()) return;
                // Limit retained artwork on small-memory boxes. Visible views retain their own drawable.
                if (art.size() >= 24) art.remove(art.keySet().iterator().next());
                art.put(key, result);
                appColors.put(app.pkg, color);
                if (app.pkg.equals(lastFocusedPkg) && "home".equals(page)) tintAmbient(color);
                List<Consumer<Drawable>> callbacks = artWaiters.remove(key);
                if (callbacks != null) for (Consumer<Drawable> consumer : callbacks) consumer.accept(result);
            });
        });
    }
    private int sampleIconColor(Drawable drawable) {
        if (drawable == null) return ACCENT;
        Bitmap tiny = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888);
        try {
            drawable.setBounds(0, 0, 8, 8); drawable.draw(new Canvas(tiny));
            return sampleAccent(tiny);
        } catch (RuntimeException ignored) { return ACCENT; }
        finally { tiny.recycle(); }
    }
    private void tintAmbient(int color) {
        if (ambientWash == null || !prefs.getBoolean("adaptive", true)) return;
        int glow = Color.argb(65, Color.red(color), Color.green(color), Color.blue(color));
        GradientDrawable radial = new GradientDrawable();
        radial.setGradientType(GradientDrawable.RADIAL_GRADIENT);
        radial.setGradientRadius(dp(440)); radial.setGradientCenter(.35f, .45f);
        radial.setColors(new int[]{glow, 0x00000000});
        ambientWash.setBackground(radial);
        ambientWash.animate().cancel();
        if (motion()) ambientWash.animate().alpha(1f).setDuration(180).start();
        else ambientWash.setAlpha(1f);
    }
    private LayerDrawable focusHalo(int radius) {
        // Two inset strokes read as a soft halo at TV distance without bitmap blur.
        int color = accent();
        int aura = Color.argb(105, Color.red(color), Color.green(color), Color.blue(color));
        GradientDrawable outer = shape(0x00000000, radius, aura);
        outer.setStroke(dp(8), aura);
        GradientDrawable inner = shape(0x00000000, radius - 2, WHITE);
        inner.setStroke(dp(2), WHITE);
        LayerDrawable halo = new LayerDrawable(new Drawable[]{outer, inner});
        halo.setLayerInset(1, dp(4), dp(4), dp(4), dp(4));
        return halo;
    }
    private void focus(View tile, App app) {
        tile.setOnHoverListener((v, event) -> {
            if (event.getActionMasked() == MotionEvent.ACTION_HOVER_ENTER) v.requestFocus();
            return false; // keep normal mouse click and pointer events working
        });
        tile.setOnFocusChangeListener((v, yes) -> {
            v.animate().cancel();
            // finish any entrance animation the cancel interrupted
            v.animate().setStartDelay(0); v.setAlpha(1); v.setTranslationY(0);
            int radius = layoutMode() == 3 ? 12 : 18;
            v.setBackground(shape(yes ? (layoutMode() == 3 ? 0xC02F3054 : 0xFF2B4A72)
                    : (layoutMode() == 3 ? 0xA827203B : PANEL), radius, 0));
            // Foreground sits above the banner and scrim; a background border is obscured by artwork.
            v.setForeground(yes && prefs.getBoolean("outline", true) ? focusHalo(radius) : null);
            v.setElevation(yes ? dp(14) : 0);
            if (yes && motion()) Motion.sheen(v);
            if (motion()) v.animate().scaleX(yes ? 1.055f : 1f).scaleY(yes ? 1.055f : 1f)
                    .setDuration(yes ? speed() : speed() * 2 / 3).setInterpolator(yes ? new OvershootInterpolator(.6f) : new DecelerateInterpolator()).start();
            else { v.setScaleX(1); v.setScaleY(1); }
            if (yes && app != null && "home".equals(page)) {
                focusedTile = v;
                lastFocusedPkg = app.pkg;
                if (appColors.containsKey(app.pkg)) tintAmbient(appColors.get(app.pkg));
                if (layoutMode() == 3) return;
                if (layoutMode() == 0) {
                    if (focusStatus != null)
                        focusStatus.setText(displayName(app) + "  ·  OK to open  ·  Hold OK for app actions");
                    return; // The lead tile must always describe the app it actually launches.
                }
                if (motion()) Motion.type(heroTitle, displayName(app));
                else heroTitle.setText(displayName(app));
                heroDetail.setText("Press OK to open  ·  Hold OK for app actions");
                requestArtwork(app, image -> {
                    if (focusedTile != v || !"home".equals(page)) return;
                    heroArt.setScaleType(isPortrait(image) ? ImageView.ScaleType.CENTER_INSIDE
                            : ImageView.ScaleType.CENTER_CROP);
                    if (motion()) {
                        heroArt.animate().cancel(); heroArt.animate().alpha(0f).setDuration(100).withEndAction(() -> {
                            if (focusedTile != v || !"home".equals(page)) return;
                            heroArt.setImageDrawable(image); heroArt.animate().alpha(.72f).setDuration(220).start();
                        }).start();
                    } else { heroArt.setAlpha(.72f); heroArt.setImageDrawable(image); }
                });
            }
        });
    }
    private boolean hidden(String pkg) { return prefs.getStringSet("hidden", Collections.emptySet()).contains(pkg); }
    private List<App> selected(String key) {
        String value = prefs.getString(key, ""); List<App> result = new ArrayList<>();
        for (String pkg : value.split(",")) if (apps.containsKey(pkg) && !hidden(pkg)) result.add(apps.get(pkg));
        return result;
    }
    private void showAppActions(App app) {
        parental.guard("Enter PIN for app actions", () -> appActions(app));
    }
    private void appActions(App app) {
        boolean favorite = java.util.Arrays.asList(prefs.getString("favorites", "").split(",")).contains(app.pkg);
        String[] choices = {"Open", favorite ? "Remove from Favorites" : "Add to Favorites",
                "Rename shortcut", "Hide from Home and All Apps", "Android app info"};
        new android.app.AlertDialog.Builder(this).setTitle(displayName(app))
                .setItems(choices, (dialog, which) -> {
                    if (which == 0) launch(app);
                    else if (which == 1) toggleFavorite(app.pkg);
                    else if (which == 2) renameApp(app);
                    else if (which == 3) {
                        Set<String> changed = new HashSet<>(prefs.getStringSet("hidden", Collections.emptySet()));
                        changed.add(app.pkg); prefs.edit().putStringSet("hidden", changed).apply();
                        Toast.makeText(this, app.label + " hidden. Restore it in Settings.", Toast.LENGTH_LONG).show();
                        if ("home".equals(page)) showHome(); else showDrawer(drawerQuery);
                    } else openShortcut("app info", new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                            Uri.parse("package:" + app.pkg)));
                }).show();
    }
    private void renameApp(App app) {
        EditText input = new EditText(this); input.setSingleLine(true);
        input.setText(displayName(app)); input.selectAll();
        new android.app.AlertDialog.Builder(this).setTitle("Rename shortcut")
                .setView(input).setNegativeButton("Cancel", null)
                .setNeutralButton("Restore name", (d, which) -> {
                    prefs.edit().remove("alias_" + app.pkg).apply();
                    if ("home".equals(page)) showHome(); else showDrawer(drawerQuery);
                })
                .setPositiveButton("Save", (d, which) -> {
                    String value = input.getText().toString().trim();
                    if (value.isEmpty() || value.length() > 36) {
                        Toast.makeText(this, "Use 1–36 characters", Toast.LENGTH_LONG).show(); return;
                    }
                    prefs.edit().putString("alias_" + app.pkg, value).apply();
                    if ("home".equals(page)) showHome(); else showDrawer(drawerQuery);
                }).show();
    }
    private void toggleFavorite(String pkg) {
        String previous = prefs.getString("favorites", "");
        List<String> names = new ArrayList<>();
        for (String name : previous.split(",")) if (!name.isEmpty() && !name.equals(pkg)) names.add(name);
        boolean adding = !java.util.Arrays.asList(previous.split(",")).contains(pkg);
        if (adding) names.add(0, pkg);
        prefs.edit().putString("favorites", TextUtils.join(",", names)).apply();
        Toast.makeText(this, adding ? "Added to favorites" : "Removed from favorites", Toast.LENGTH_SHORT).show();
        if ("home".equals(page)) showHome(); else showDrawer(drawerQuery);
    }
    private void launch(App app) {
        if (parental.isLocked(app.pkg)) parental.guard("Enter PIN to open " + displayName(app), () -> start(app));
        else start(app);
    }
    private int face() { return Math.floorMod(prefs.getInt("face", 0), 3); }
    private String boxStatus() {
        android.app.ActivityManager.MemoryInfo memory = new android.app.ActivityManager.MemoryInfo();
        ((android.app.ActivityManager) getSystemService(ACTIVITY_SERVICE)).getMemoryInfo(memory);
        long free = new android.os.StatFs(android.os.Environment.getDataDirectory().getPath()).getAvailableBytes();
        return android.text.format.Formatter.formatShortFileSize(this, free) + " storage  ·  "
                + android.text.format.Formatter.formatShortFileSize(this, memory.availMem) + " RAM free  ·  Android "
                + android.os.Build.VERSION.RELEASE;
    }
    private void openParental() {
        Map<String, String> names = new LinkedHashMap<>();
        for (App app : apps.values()) names.put(app.pkg, displayName(app));
        parental.menu(names);
    }
    private void start(App app) {
        try {
            Intent i = new Intent(Intent.ACTION_MAIN); i.setComponent(app.component);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK); startActivity(i);
            List<String> recent = new ArrayList<>(); recent.add(app.pkg);
            for (App old : selected("recent")) if (!old.pkg.equals(app.pkg) && recent.size() < 8) recent.add(old.pkg);
            prefs.edit().putString("recent", TextUtils.join(",", recent)).apply();
        } catch (Exception e) { Toast.makeText(this, "Could not open " + app.label, Toast.LENGTH_SHORT).show(); }
    }
    private void showDrawer(String query) {
        openPage("drawer"); drawerQuery = query;
        LinearLayout body = column(); pad(body, 56, 28, 56, 48);
        body.addView(action("‹  HOME", this::showHome));
        TextView title = text("All Apps", 38, WHITE); body.addView(title);
        TextView hint = text("Search with the keyboard  ·  Hold OK for app actions  ·  Hidden apps in Settings", 16, MUTED);
        body.addView(hint);
        EditText search = new EditText(this); search.setSingleLine(true); search.setTextColor(WHITE);
        search.setHintTextColor(MUTED); search.setHint("Search installed apps"); search.setText(query);
        search.setInputType(InputType.TYPE_CLASS_TEXT);
        search.setSelection(search.length()); drawerSearch = search;
        body.addView(search, new LinearLayout.LayoutParams(-1, dp(58)));
        int usableDp = (int) (getResources().getDisplayMetrics().widthPixels
                / getResources().getDisplayMetrics().density) - 112;
        int columns = Math.max(2, Math.min(5, usableDp / 204));
        int cardWidth = Math.max(128, usableDp / columns - 16);
        GridLayout grid = new GridLayout(this); grid.setColumnCount(columns); pad(grid, 8, 20, 0, 10);
        body.addView(grid);
        TextView empty = text("", 19, MUTED);
        body.addView(empty);
        View showHidden = action("MANAGE HIDDEN APPS  ›", this::showVisibility);
        body.addView(showHidden); showHidden.setVisibility(View.GONE);
        root.addView(scroll(body));
        Runnable populate = () -> {
            if (!"drawer".equals(page) || grid.getParent() == null) return;
            grid.removeAllViews(); String filter = search.getText().toString().toLowerCase(Locale.ROOT);
            List<App> sorted = new ArrayList<>(apps.values());
            sorted.sort(Comparator.comparing(a -> displayName(a).toLowerCase(Locale.ROOT)));
            for (App app : sorted) if (!hidden(app.pkg) && displayName(app).toLowerCase(Locale.ROOT).contains(filter)) {
                View tile = card(app, true); GridLayout.LayoutParams lp = new GridLayout.LayoutParams();
                lp.width = dp(cardWidth); lp.height = dp(144); lp.setMargins(0, 0, dp(14), dp(16)); grid.addView(tile, lp);
            }
            if (grid.getChildCount() == 0) {
                int visible = 0;
                for (App app : apps.values()) if (!hidden(app.pkg)) visible++;
                empty.setText(!filter.isEmpty() ? "No apps match “" + search.getText() + "”. Try another name."
                        : apps.isEmpty() ? (scanFailed ? "App scan failed. Return Home to retry."
                            : scanComplete ? "No launchable apps found." : "Finding installed apps…")
                        : "All apps are hidden. Restore one in Settings.");
                empty.setVisibility(View.VISIBLE);
                showHidden.setVisibility(!apps.isEmpty() && visible == 0 ? View.VISIBLE : View.GONE);
            } else { empty.setVisibility(View.GONE); showHidden.setVisibility(View.GONE); }
        };
        drawerPopulate = populate;
        search.addTextChangedListener(new android.text.TextWatcher() {
            public void beforeTextChanged(CharSequence s, int start, int count, int after) { }
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                drawerQuery = s.toString();
                ui.removeCallbacks(populate); ui.postDelayed(populate, 110);
            }
            public void afterTextChanged(android.text.Editable e) { }
        });
        populate.run();
        if (!query.isEmpty()) search.post(search::requestFocus);
        else if (grid.getChildCount() > 0) grid.post(() -> grid.getChildAt(0).requestFocus());
    }
    private void closeSettings() {
        if (settingsOverlay != null) root.removeView(settingsOverlay);
        settingsOverlay = null; page = "home";
        if (focusedTile != null && focusedTile.getParent() != null) focusedTile.requestFocus();
        else showHome();
    }
    private void showSettings() {
        boolean inside = "settings".equals(page) || "visibility".equals(page) || "category".equals(page);
        if (inside) openSettings();
        else parental.guard("Enter PIN for settings", this::openSettings);
    }
    private void openSettings() {
        int previousY = "settings".equals(page) && settingsScroll != null ? settingsScroll.getScrollY() : 0;
        String previousOption = null;
        View oldFocus = root.findFocus();
        if ("settings".equals(page) && oldFocus instanceof TextView) {
            String oldLabel = ((TextView) oldFocus).getText().toString();
            previousOption = oldLabel.split("     ·     ", 2)[0];
        }
        if (!"home".equals(page) && !"settings".equals(page)) showHome();
        final boolean firstOpen = settingsOverlay == null;
        if (settingsOverlay != null) root.removeView(settingsOverlay);
        page = "settings";
        settingsOverlay = new FrameLayout(this);
        settingsOverlay.setBackgroundColor(0xB5000000);
        settingsOverlay.setOnClickListener(v -> closeSettings());
        LinearLayout body = column(); pad(body, 32, 24, 32, 48);
        View back = action("‹  HOME", this::closeSettings); body.addView(back);
        body.addView(text("Make it yours", 38, WHITE));
        body.addView(text("Ali Launcher  /  personal controls", 17, MUTED));
        section(body, "ACCESSIBILITY");
        body.addView(option("Larger text", prefs.getBoolean("largeText", false) ? "On" : "Off", () -> {
            prefs.edit().putBoolean("largeText", !prefs.getBoolean("largeText", false)).apply(); recreate();
        }));
        body.addView(option("Speak selected item", prefs.getBoolean("speak", false) ? "On" : "Off", () -> {
            prefs.edit().putBoolean("speak", !prefs.getBoolean("speak", false)).apply(); comfort.apply(); showSettings();
        }));
        body.addView(option("Night light", prefs.getBoolean("night", false) ? "On" : "Off", () -> {
            prefs.edit().putBoolean("night", !prefs.getBoolean("night", false)).apply(); comfort.apply(); showSettings();
        }));
        body.addView(option("Idle clock screen", comfort.idleMinutes() == 0 ? "Off" : comfort.idleMinutes() + " min", () -> {
            comfort.nextIdle(); showSettings();
        }));
        body.addView(option("System accessibility", "Captions, TalkBack", () -> {
            try { startActivity(new Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS)); }
            catch (Exception e) { Toast.makeText(this, "Not available on this box", Toast.LENGTH_LONG).show(); }
        }));
        section(body, "APPEARANCE");
        body.addView(option("Accent theme", THEME_NAMES[theme()], () -> {
            prefs.edit().putInt("theme", (theme() + 1) % THEME_NAMES.length).apply(); recreate();
        }));
        body.addView(option("Font", new String[]{"Inter", "System", "Serif", "Mono"}[prefs.getInt("font", 0) % 4], () -> {
            prefs.edit().putInt("font", (prefs.getInt("font", 0) + 1) % 4).apply(); recreate();
        }));
        body.addView(option("Categories as folders", prefs.getBoolean("folders", false) ? "On" : "Off", () -> {
            prefs.edit().putBoolean("folders", !prefs.getBoolean("folders", false)).apply(); recreate();
        }));
        body.addView(option("Motion", motion() ? "On" : "Off", () -> { prefs.edit().putBoolean("motion", !motion()).apply(); showSettings(); }));
        body.addView(option("Choose wallpaper", "Local picture", () -> {
            try {
                Intent pick = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                pick.addCategory(Intent.CATEGORY_OPENABLE); pick.setType("image/*");
                pick.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
                startActivityForResult(pick, PICK_WALLPAPER);
            } catch (Exception e) {
                Toast.makeText(this, "No picture picker installed. Use built-in scenes.", Toast.LENGTH_LONG).show();
            }
        }));
        body.addView(option("Clear wallpaper", "Built-in scene", () -> {
            prefs.edit().remove("wallpaper_uri").apply(); wallpaperBitmap = null; wallpaperAccent = ACCENT;
            if (wallpaperView != null) wallpaperView.setImageBitmap(layoutMode() == 3 ? bundledLandscape : null);
            showSettings();
        }));
        body.addView(option("Wallpaper brightness", new String[]{"Bright", "Balanced", "Dim"}[
                prefs.getInt("wallpaper_dim", 1)], () -> {
            prefs.edit().putInt("wallpaper_dim", (prefs.getInt("wallpaper_dim", 1) + 1) % 3).apply();
            applyWallpaperShade(); showSettings();
        }));
        body.addView(option("Adaptive accent", prefs.getBoolean("adaptive", true) ? "On" : "Off", () -> {
            prefs.edit().putBoolean("adaptive", !prefs.getBoolean("adaptive", true)).apply();
            showSettings();
        }));
        body.addView(option("Scene", new String[]{"Midnight", "Ocean", "Dusk"}[scene()], () -> {
            prefs.edit().putInt("scene", (scene() + 1) % SCENES.length).apply();
            root.setBackground(new GradientDrawable(GradientDrawable.Orientation.TL_BR, SCENES[scene()]));
            showSettings();
        }));
        body.addView(option("Animation speed", prefs.getInt("speed", 0) == 0 ? "Relaxed" : "Quick", () -> {
            prefs.edit().putInt("speed", 1 - prefs.getInt("speed", 0)).apply(); showSettings();
        }));
        body.addView(option("Focus outline", prefs.getBoolean("outline", true) ? "On" : "Off", () -> {
            prefs.edit().putBoolean("outline", !prefs.getBoolean("outline", true)).apply(); showSettings();
        }));
        body.addView(option("Clock face", new String[]{"Ring", "Analog", "Small top bar"}[face()], () -> {
            prefs.edit().putInt("face", (face() + 1) % 3).apply(); recreate();
        }));
        body.addView(option("Clock", prefs.getBoolean("clock", true) ? "Shown" : "Hidden", () -> {
            prefs.edit().putBoolean("clock", !prefs.getBoolean("clock", true)).apply(); showSettings();
        }));
        body.addView(option("Clock style", prefs.getBoolean("clock_24", false) ? "24-hour" : "12-hour", () -> {
            prefs.edit().putBoolean("clock_24", !prefs.getBoolean("clock_24", false)).apply(); showSettings();
        }));
        section(body, "HOME ROWS");
        for (Object[] row : orderedRows()) {
            String name = (String) row[0]; boolean visible = prefs.getBoolean("row_" + name, true);
            body.addView(option(name, visible ? "Shown" : "Hidden", () -> {
                prefs.edit().putBoolean("row_" + name, !visible).apply(); showSettings();
            }));
            body.addView(option("Move " + name, "Up", () -> { moveRow(name, -1); showSettings(); }));
            body.addView(option("Move " + name, "Down", () -> { moveRow(name, 1); showSettings(); }));
        }
        section(body, "YOUR CATEGORIES");
        body.addView(option("Create category", "Name and choose apps", this::createCategory));
        for (String category : categories()) {
            body.addView(option(category, "Edit apps", () -> showCategoryEditor(category)));
            body.addView(option("Show " + category,
                    prefs.getBoolean("category_visible_" + category, true) ? "Shown" : "Hidden", () -> {
                prefs.edit().putBoolean("category_visible_" + category,
                        !prefs.getBoolean("category_visible_" + category, true)).apply(); showSettings();
            }));
            body.addView(option("Move " + category, "Up", () -> { moveCategory(category, -1); showSettings(); }));
            body.addView(option("Move " + category, "Down", () -> { moveCategory(category, 1); showSettings(); }));
        }
        section(body, "APP VISIBILITY");
        body.addView(option("Manage hidden apps", "Choose apps", this::showVisibility));
        section(body, "SET-TOP BOX");
        body.addView(option("Box status", boxStatus(), this::openSettings));
        body.addView(option("Screen edge fit", new String[]{"Full", "Small margin", "Large margin"}[prefs.getInt("edge", 0) % 3], () -> {
            prefs.edit().putInt("edge", (prefs.getInt("edge", 0) + 1) % 3).apply(); recreate();
        }));
        shortcut(body, "Display and HDMI", new Intent(Settings.ACTION_DISPLAY_SETTINGS));
        shortcut(body, "Sound output", new Intent(Settings.ACTION_SOUND_SETTINGS));
        shortcut(body, "Bluetooth remote and devices", new Intent(Settings.ACTION_BLUETOOTH_SETTINGS));
        shortcut(body, "Storage", new Intent(Settings.ACTION_INTERNAL_STORAGE_SETTINGS));
        shortcut(body, "Date and time", new Intent(Settings.ACTION_DATE_SETTINGS));
        shortcut(body, "Language", new Intent(Settings.ACTION_LOCALE_SETTINGS));
        shortcut(body, "Keyboard", new Intent(Settings.ACTION_INPUT_METHOD_SETTINGS));
        shortcut(body, "About this box", new Intent(Settings.ACTION_DEVICE_INFO_SETTINGS));
        section(body, "ANDROID TV");
        shortcut(body, "TV Settings", new Intent().setComponent(new ComponentName("com.android.tv.settings", "com.android.tv.settings.MainSettings")));
        shortcut(body, "Wi-Fi", new Intent(Settings.ACTION_WIFI_SETTINGS));
        shortcut(body, "Apps Settings", new Intent(Settings.ACTION_MANAGE_ALL_APPLICATIONS_SETTINGS));
        shortcut(body, "Developer Options", new Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS));
        section(body, "MAINTENANCE");
        body.addView(option("Reset launcher preferences", "Reset", () -> new android.app.AlertDialog.Builder(this)
                .setMessage("Reset favorites, recents, hidden apps and appearance?")
                .setNegativeButton("Cancel", null).setPositiveButton("Reset", (d, which) -> {
                    prefs.edit().clear().apply(); wallpaperBitmap = null; wallpaperAccent = ACCENT;
                    applyWallpaperShade();
                    if (wallpaperView != null) wallpaperView.setImageBitmap(layoutMode() == 3 ? bundledLandscape : null);
                    showSettings();
                }).show()));
        settingsScroll = scroll(body);
        settingsScroll.setBackground(shape(0xFF112638, 24, accent()));
        settingsScroll.setOnClickListener(v -> { });
        int width = Math.min(dp(620), (int) (getResources().getDisplayMetrics().widthPixels * .7f));
        FrameLayout.LayoutParams panelLp = new FrameLayout.LayoutParams(width, -1, Gravity.END);
        settingsOverlay.addView(settingsScroll, panelLp);
        root.addView(settingsOverlay, new FrameLayout.LayoutParams(-1, -1));
        if (firstOpen && motion()) {
            settingsOverlay.setAlpha(0); settingsOverlay.animate().alpha(1).setDuration(220).start();
            settingsScroll.setTranslationX(width);
            settingsScroll.animate().translationX(0).setDuration(420)
                    .setInterpolator(new DecelerateInterpolator(2.2f)).start();
        }
        final String optionToRestore = previousOption;
        settingsScroll.post(() -> {
            settingsScroll.scrollTo(0, previousY);
            View restore = optionToRestore == null ? null : findOption(settingsScroll, optionToRestore);
            if (restore != null) restore.requestFocus(); else back.requestFocus();
        });
    }
    private View findOption(View tree, String label) {
        if (tree instanceof TextView && ((TextView) tree).getText().toString().startsWith(label + "     ·     "))
            return tree;
        if (tree instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) tree;
            for (int i = 0; i < group.getChildCount(); i++) {
                View found = findOption(group.getChildAt(i), label);
                if (found != null) return found;
            }
        }
        return null;
    }
    private void section(LinearLayout body, String name) {
        TextView t = text(name, 16, accent()); t.setLetterSpacing(.12f);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2); lp.topMargin = dp(28); lp.bottomMargin = dp(8);
        body.addView(t, lp);
    }
    private View option(String name, String value, Runnable run) {
        TextView t = text(name + "     ·     " + value + "     ›", 21, WHITE);
        pad(t, 22, 17, 20, 17); t.setFocusable(true); t.setClickable(true);
        t.setBackground(shape(PANEL, 16, 0));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2); lp.bottomMargin = dp(8); t.setLayoutParams(lp);
        focus(t, null); t.setOnClickListener(v -> run.run()); return t;
    }
    private void openShortcut(String label, Intent intent) {
        try { startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); }
        catch (Exception e) { Toast.makeText(this, "Could not open " + label, Toast.LENGTH_SHORT).show(); }
    }
    private void shortcut(LinearLayout body, String label, Intent intent) {
        body.addView(option(label, "Open", () -> openShortcut(label, intent)));
    }
    private List<Object[]> orderedRows() {
        List<Object[]> rows = new ArrayList<>(java.util.Arrays.asList(ROWS));
        String saved = prefs.getString("row_order", "");
        if (!saved.isEmpty()) {
            Map<String, Integer> rank = new HashMap<>();
            String[] names = saved.split(",");
            for (int i = 0; i < names.length; i++) rank.put(names[i], i);
            rows.sort(Comparator.comparingInt(r -> rank.getOrDefault((String) r[0], ROWS.length)));
        }
        return rows;
    }
    private void moveRow(String name, int direction) {
        List<Object[]> rows = orderedRows();
        for (int i = 0; i < rows.size(); i++) if (rows.get(i)[0].equals(name)) {
            int other = i + direction;
            if (other >= 0 && other < rows.size()) Collections.swap(rows, i, other);
            break;
        }
        List<String> names = new ArrayList<>();
        for (Object[] row : rows) names.add((String) row[0]);
        prefs.edit().putString("row_order", TextUtils.join(",", names)).apply();
    }
    private List<String> fromJson(String json) {
        List<String> result = new ArrayList<>();
        try {
            JSONArray array = new JSONArray(json);
            for (int i = 0; i < array.length(); i++) result.add(array.getString(i));
        } catch (JSONException ignored) { }
        return result;
    }
    private String toJson(List<String> values) { return new JSONArray(values).toString(); }
    private List<String> categories() { return fromJson(prefs.getString("categories", "[]")); }
    private List<String> categoryMembers(String name) {
        return fromJson(prefs.getString("members_" + name, "[]"));
    }
    private void moveCategory(String name, int step) {
        List<String> names = categories(); int index = names.indexOf(name);
        if (index >= 0 && index + step >= 0 && index + step < names.size()) {
            Collections.swap(names, index, index + step);
            prefs.edit().putString("categories", toJson(names)).apply();
        }
    }
    private void createCategory() {
        EditText input = new EditText(this); input.setSingleLine(true); input.setTextColor(0xFF111111);
        input.setHint("e.g. Games");
        new android.app.AlertDialog.Builder(this).setTitle("New category")
                .setView(input).setNegativeButton("Cancel", null)
                .setPositiveButton("Create", (dialog, which) -> {
                    String name = input.getText().toString().trim();
                    boolean taken = false;
                    for (String existing : categories()) if (existing.equalsIgnoreCase(name)) taken = true;
                    for (Object[] row : ROWS) if (((String) row[0]).equalsIgnoreCase(name)) taken = true;
                    if (name.isEmpty() || name.length() > 24 || taken || name.equalsIgnoreCase("All Apps")) {
                        Toast.makeText(this, "Use a unique name of 1–24 characters", Toast.LENGTH_LONG).show();
                        return;
                    }
                    List<String> names = categories(); names.add(name);
                    prefs.edit().putString("categories", toJson(names)).apply();
                    showCategoryEditor(name);
                }).show();
    }
    private void moveMember(String name, String pkg, int step) {
        List<String> members = categoryMembers(name); int at = members.indexOf(pkg);
        if (at >= 0 && at + step >= 0 && at + step < members.size()) {
            Collections.swap(members, at, at + step);
            prefs.edit().putString("members_" + name, toJson(members)).apply();
        }
        showCategoryEditor(name);
    }
    private void showCategoryEditor(String name) {
        int previousY = "category".equals(page) && categoryScroll != null ? categoryScroll.getScrollY() : 0;
        openPage("category");
        LinearLayout body = column(); pad(body, 56, 28, 56, 48);
        body.addView(action("‹  SETTINGS", this::showSettings));
        body.addView(text(name, 36, WHITE));
        body.addView(text("Select installed apps. The order below is the order on Home.", 17, MUTED));
        List<String> members = categoryMembers(name);
        section(body, "IN THIS ROW");
        if (members.isEmpty()) body.addView(text("No apps yet. Choose an app below.", 19, MUTED));
        for (String pkg : members) {
            App app = apps.get(pkg);
            if (app == null) continue;
            body.addView(option(app.label, "Remove", () -> {
                List<String> changed = categoryMembers(name); changed.remove(pkg);
                prefs.edit().putString("members_" + name, toJson(changed)).apply();
                showCategoryEditor(name);
            }));
            body.addView(option("Move " + app.label, "Up", () -> moveMember(name, pkg, -1)));
            body.addView(option("Move " + app.label, "Down", () -> moveMember(name, pkg, 1)));
        }
        section(body, "ADD INSTALLED APPS");
        List<App> sorted = new ArrayList<>(apps.values());
        sorted.sort(Comparator.comparing(a -> displayName(a).toLowerCase(Locale.ROOT)));
        for (App app : sorted) if (!members.contains(app.pkg)) body.addView(option(app.label, "Add", () -> {
            List<String> changed = categoryMembers(name); changed.add(app.pkg);
            prefs.edit().putString("members_" + name, toJson(changed)).apply();
            showCategoryEditor(name);
        }));
        section(body, "CATEGORY ACTIONS");
        body.addView(option("Delete " + name, "Remove category only", () ->
                new android.app.AlertDialog.Builder(this).setMessage("Delete category " + name + "? Apps stay installed.")
                        .setNegativeButton("Cancel", null).setPositiveButton("Delete", (d, which) -> {
                            List<String> changed = categories(); changed.remove(name);
                            prefs.edit().putString("categories", toJson(changed))
                                    .remove("members_" + name).remove("category_visible_" + name).apply();
                            showSettings();
                        }).show()));
        categoryScroll = scroll(body);
        root.addView(categoryScroll);
        if (previousY > 0) categoryScroll.post(() -> categoryScroll.scrollTo(0, previousY));
    }
    private void showVisibility() {
        openPage("visibility");
        LinearLayout body = column(); pad(body, 56, 28, 56, 48);
        body.addView(action("‹  SETTINGS", this::showSettings));
        body.addView(text("Show or hide apps", 36, WHITE));
        body.addView(text("Hidden apps stay installed. Tap again to show them.", 17, MUTED));
        List<App> sorted = new ArrayList<>(apps.values());
        sorted.sort(Comparator.comparing(a -> displayName(a).toLowerCase(Locale.ROOT)));
        for (App app : sorted) body.addView(option(app.label, hidden(app.pkg) ? "Hidden" : "Visible", () -> {
            Set<String> changed = new HashSet<>(prefs.getStringSet("hidden", Collections.emptySet()));
            if (!changed.add(app.pkg)) changed.remove(app.pkg);
            prefs.edit().putStringSet("hidden", changed).apply(); showVisibility();
        }));
        root.addView(scroll(body));
    }
}
