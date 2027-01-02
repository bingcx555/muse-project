package com.bingcx.localai;

import android.app.Activity;
import android.app.ActivityManager;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.database.Cursor;
import android.graphics.Color;
import android.graphics.Typeface;
import android.content.res.ColorStateList;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.provider.OpenableColumns;
import android.provider.Settings;
import android.text.method.LinkMovementMethod;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 本地 AI 管理器。
 * 界面遵循 Google Material Design 3：M3 配色令牌、字阶、16dp 卡片圆角、
 * 20dp 全圆角按钮、底部导航选中药丸、深浅色双主题。
 * APK 内不带任何模型；首次打开引导下载，之后推理完全离线（llama.cpp + GGUF）。
 */
public class MainActivity extends Activity {
    private static final int REQ_IMPORT = 1001;
    private static final String DEFAULT_SYSTEM_PROMPT = "你是一个乐于助人的中文 AI 助手，回答简洁准确。";
    private String systemPrompt = DEFAULT_SYSTEM_PROMPT;
    private SharedPreferences prefs;
    private int colorScheme = 0;   // index into SCHEMES
    private int themeMode = 0;     // 0 跟随系统, 1 浅色, 2 深色

    // Material 3 color tokens (baseline purple scheme), light / dark.
    private boolean dark;
    private int cPrimary, cOnPrimary, cPrimaryContainer, cOnPrimaryContainer,
            cSecondaryContainer, cOnSecondaryContainer, cSurface, cSurfaceContainer,
            cSurfaceContainerLow, cSurfaceContainerHigh, cOnSurface, cOnSurfaceVariant,
            cOutline, cOutlineVariant;

    private File modelsDir;
    private LinearLayout modelsContainer, chatContainer, navModels, navChat, navSettings;
    private ScrollView chatScroll;
    private TextView deviceInfoText, chatStatusText;
    private EditText inputEdit;
    private Button sendBtn, stopBtn;
    private View modelsPage, chatPage, settingsPage;
    private int currentTab = 0; // 0 模型, 1 对话, 2 设置

    private final ExecutorService engineExecutor = Executors.newSingleThreadExecutor();
    private final ExecutorService downloadExecutor = Executors.newCachedThreadPool();
    private final Map<String, Downloader> downloaders = new HashMap<>();
    private final Set<String> downloading = new HashSet<>();
    private final Map<String, ModelViews> modelViews = new HashMap<>();
    private final List<String[]> history = new ArrayList<>();
    private final List<String[]> displayedMessages = new ArrayList<>();

    private String loadedFileName = null;
    private boolean generating = false;
    private int ctxSize = 2048;
    private float temperature = 0.7f;

    private static final class ModelViews {
        TextView status;
        ProgressBar progress;
        Button primary, secondary;
    }

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = getSharedPreferences("settings", MODE_PRIVATE);
        colorScheme = prefs.getInt("colorScheme", 0);
        themeMode = prefs.getInt("themeMode", 0);
        temperature = prefs.getFloat("temperature", 0.7f);
        ctxSize = prefs.getInt("ctxSize", 2048);
        systemPrompt = prefs.getString("systemPrompt", DEFAULT_SYSTEM_PROMPT);
        initColors();
        modelsDir = resolveModelsDir();
        buildUi();
        refreshModels();
        updateChatStatus();
        // APK 不带模型：没有本地模型时，进来就给下载提示。
        if (localModelFiles().isEmpty()) showDownloadPrompt();
    }


    // ---------- model storage ----------
    // Models live in the public Download/LocalAI/models folder so uninstalling
    // the app does not delete them and a fresh install recognises them again.
    // That needs the "all files access" grant (llama.cpp mmaps a real path);
    // without it we fall back to the app-specific folder, which Android
    // deletes on uninstall.

    private File appModelsDir() {
        File base = getExternalFilesDir(null);
        return new File(base != null ? base : getFilesDir(), "models");
    }

    private File publicModelsDir() {
        File downloads = Environment.getExternalStoragePublicDirectory(
                Environment.DIRECTORY_DOWNLOADS);
        return new File(new File(downloads, "LocalAI"), "models");
    }

    private boolean hasAllFilesAccess() {
        return Build.VERSION.SDK_INT < 30 || Environment.isExternalStorageManager();
    }

    private File resolveModelsDir() {
        if (hasAllFilesAccess()) {
            File pub = publicModelsDir();
            //noinspection ResultOfMethodCallIgnored
            pub.mkdirs();
            if (pub.isDirectory() && pub.canWrite()) {
                migrateModels(appModelsDir(), pub);
                return pub;
            }
        }
        File app = appModelsDir();
        //noinspection ResultOfMethodCallIgnored
        app.mkdirs();
        return app;
    }

    private boolean modelsInPublicDir() {
        return modelsDir != null
                && modelsDir.getAbsolutePath().equals(publicModelsDir().getAbsolutePath());
    }

    /** Move model files from the app folder to the public folder (same volume). */
    private void migrateModels(File from, File to) {
        if (from == null || from.equals(to) || !from.isDirectory()) return;
        File[] files = from.listFiles((d, n) -> n.endsWith(".gguf") || n.endsWith(".part"));
        if (files == null) return;
        for (File f : files) {
            File dest = new File(to, f.getName());
            if (dest.exists() && dest.length() >= f.length()) continue;
            if (!f.renameTo(dest)) {
                try (InputStream in = new java.io.FileInputStream(f);
                     FileOutputStream out = new FileOutputStream(dest)) {
                    byte[] buf = new byte[1024 * 1024];
                    int n;
                    while ((n = in.read(buf)) != -1) out.write(buf, 0, n);
                    //noinspection ResultOfMethodCallIgnored
                    f.delete();
                } catch (Exception ignored) {}
            }
        }
    }

    private void requestAllFilesAccess() {
        if (Build.VERSION.SDK_INT >= 30) {
            try {
                Intent intent = new Intent(
                        Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                        Uri.parse("package:" + getPackageName()));
                startActivity(intent);
                return;
            } catch (Exception ignored) {}
            try {
                startActivity(new Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION));
                return;
            } catch (Exception ignored) {}
        }
        toast("请在系统设置里给本应用开启「所有文件访问」");
    }

    @Override protected void onResume() {
        super.onResume();
        if (modelsDir == null) return;
        File resolved = resolveModelsDir();
        if (!resolved.getAbsolutePath().equals(modelsDir.getAbsolutePath())) {
            modelsDir = resolved;
            applyAppearance();
            toast(modelsInPublicDir()
                    ? "模型已迁移到 Download/LocalAI/models，卸载应用不会删除"
                    : "模型目录已切换");
        }
    }

    @Override protected void onDestroy() {
        try { LlamaEngine.nativeStop(); } catch (Throwable ignored) {}
        engineExecutor.shutdownNow();
        downloadExecutor.shutdownNow();
        super.onDestroy();
    }

    // Material 3 color schemes: {name, light tokens, dark tokens}
    // token order: primary, onPrimary, primaryContainer, onPrimaryContainer,
    // secondaryContainer, onSecondaryContainer, surface, surfaceContainer,
    // surfaceContainerLow, surfaceContainerHigh, onSurface, onSurfaceVariant,
    // outline, outlineVariant
    private static final Object[][] SCHEMES = {
        {"紫 · 基线", new int[]{0xFF6750A4,0xFFFFFFFF,0xFFEADDFF,0xFF21005D,0xFFE8DEF8,0xFF1D192B,0xFFFEF7FF,0xFFF3EDF7,0xFFF7F2FA,0xFFECE6F0,0xFF1D1B20,0xFF49454F,0xFF79747E,0xFFCAC4D0},
                      new int[]{0xFFD0BCFF,0xFF381E72,0xFF4F378B,0xFFEADDFF,0xFF4A4458,0xFFE8DEF8,0xFF141218,0xFF211F26,0xFF1D1B20,0xFF2B2930,0xFFE6E0E9,0xFFCAC4D0,0xFF938F99,0xFF49454F}},
        {"蓝 · 海洋", new int[]{0xFF0061A4,0xFFFFFFFF,0xFFD1E4FF,0xFF001D36,0xFFD7E3F8,0xFF101C2B,0xFFF8F9FF,0xFFECEEF4,0xFFF2F3FA,0xFFE1E2E8,0xFF191C20,0xFF43474E,0xFF73777F,0xFFC3C7CF},
                      new int[]{0xFF9ECAFF,0xFF003258,0xFF00497D,0xFFD1E4FF,0xFF3B4858,0xFFD7E3F8,0xFF101418,0xFF1C2024,0xFF191C20,0xFF262A2F,0xFFE1E2E8,0xFFC3C7CF,0xFF8D9199,0xFF43474E}},
        {"绿 · 森林", new int[]{0xFF386A20,0xFFFFFFFF,0xFFB8F397,0xFF042100,0xFFD8E7CB,0xFF131E0D,0xFFF8FAF0,0xFFECEFE3,0xFFF2F5E9,0xFFE1E4D8,0xFF191D16,0xFF44483E,0xFF75796C,0xFFC5C8BB},
                      new int[]{0xFF9CD67D,0xFF0C3900,0xFF205106,0xFFB8F397,0xFF3E4A35,0xFFD8E7CB,0xFF11140E,0xFF1E211A,0xFF191D16,0xFF292D25,0xFFE1E4D8,0xFFC5C8BB,0xFF8F9285,0xFF44483E}},
        {"橙 · 暖阳", new int[]{0xFF8B5000,0xFFFFFFFF,0xFFFFDCBE,0xFF2C1600,0xFFF8DEC8,0xFF271904,0xFFFFF8F4,0xFFF6ECE4,0xFFFCF1E9,0xFFF0E0D4,0xFF201A15,0xFF51443A,0xFF837468,0xFFD5C3B5},
                      new int[]{0xFFFFB868,0xFF4A2800,0xFF6A3B00,0xFFFFDCBE,0xFF5B4130,0xFFF8DEC8,0xFF18120C,0xFF261E17,0xFF201A15,0xFF322820,0xFFEEE0D5,0xFFD5C3B5,0xFF9C8E82,0xFF51443A}},
        {"粉 · 樱花", new int[]{0xFF9C4146,0xFFFFFFFF,0xFFFFDADA,0xFF40000B,0xFFF8DDDC,0xFF2C1516,0xFFFFF8F7,0xFFF6ECEB,0xFFFCF1F0,0xFFF0E0DF,0xFF201A1A,0xFF534343,0xFF857373,0xFFD8C2C2},
                      new int[]{0xFFFFB3B3,0xFF5F131C,0xFF7E2A30,0xFFFFDADA,0xFF5B3F40,0xFFF8DDDC,0xFF1A1111,0xFF271D1D,0xFF201A1A,0xFF332828,0xFFF0DFDF,0xFFD8C2C2,0xFFA08C8C,0xFF534343}},
        {"青 · 湖水", new int[]{0xFF00696D,0xFFFFFFFF,0xFF6FF6FC,0xFF002022,0xFFCDE8E9,0xFF051F21,0xFFF4FBFB,0xFFE6F0F0,0xFFEDF5F5,0xFFDBE6E6,0xFF161D1D,0xFF3F4848,0xFF6F7979,0xFFBFC9C9},
                      new int[]{0xFF82D3D8,0xFF00373A,0xFF004F52,0xFF6FF6FC,0xFF324B4C,0xFFCDE8E9,0xFF0E1515,0xFF1B2222,0xFF161D1D,0xFF252D2D,0xFFDBE6E6,0xFFBFC9C9,0xFF899393,0xFF3F4848}},
    };

    private void initColors() {
        boolean systemDark = (getResources().getConfiguration().uiMode
                & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
        dark = themeMode == 2 || (themeMode == 0 && systemDark);
        // Material You dynamic color (Android 12+): tokens from the wallpaper.
        if (colorScheme == SCHEMES.length && Build.VERSION.SDK_INT >= 31) {
            if (!dark) {
                cPrimary = getColor(android.R.color.system_accent1_600);
                cOnPrimary = 0xFFFFFFFF;
                cPrimaryContainer = getColor(android.R.color.system_accent1_100);
                cOnPrimaryContainer = getColor(android.R.color.system_accent1_900);
                cSecondaryContainer = getColor(android.R.color.system_accent2_100);
                cOnSecondaryContainer = getColor(android.R.color.system_accent2_900);
                cSurface = getColor(android.R.color.system_neutral1_50);
                cSurfaceContainer = getColor(android.R.color.system_neutral2_100);
                cSurfaceContainerLow = getColor(android.R.color.system_neutral2_50);
                cSurfaceContainerHigh = getColor(android.R.color.system_neutral2_200);
                cOnSurface = getColor(android.R.color.system_neutral1_900);
                cOnSurfaceVariant = getColor(android.R.color.system_neutral2_700);
                cOutline = getColor(android.R.color.system_neutral2_500);
                cOutlineVariant = getColor(android.R.color.system_neutral2_200);
            } else {
                cPrimary = getColor(android.R.color.system_accent1_200);
                cOnPrimary = getColor(android.R.color.system_accent1_800);
                cPrimaryContainer = getColor(android.R.color.system_accent1_700);
                cOnPrimaryContainer = getColor(android.R.color.system_accent1_100);
                cSecondaryContainer = getColor(android.R.color.system_accent2_700);
                cOnSecondaryContainer = getColor(android.R.color.system_accent2_100);
                cSurface = getColor(android.R.color.system_neutral1_900);
                cSurfaceContainer = getColor(android.R.color.system_neutral2_800);
                cSurfaceContainerLow = getColor(android.R.color.system_neutral2_900);
                cSurfaceContainerHigh = getColor(android.R.color.system_neutral2_700);
                cOnSurface = getColor(android.R.color.system_neutral1_100);
                cOnSurfaceVariant = getColor(android.R.color.system_neutral2_200);
                cOutline = getColor(android.R.color.system_neutral2_400);
                cOutlineVariant = getColor(android.R.color.system_neutral2_700);
            }
            return;
        }
        int idx = Math.max(0, Math.min(colorScheme, SCHEMES.length - 1));
        int[] t = (int[]) SCHEMES[idx][dark ? 2 : 1];
        cPrimary = t[0]; cOnPrimary = t[1]; cPrimaryContainer = t[2];
        cOnPrimaryContainer = t[3]; cSecondaryContainer = t[4];
        cOnSecondaryContainer = t[5]; cSurface = t[6]; cSurfaceContainer = t[7];
        cSurfaceContainerLow = t[8]; cSurfaceContainerHigh = t[9];
        cOnSurface = t[10]; cOnSurfaceVariant = t[11]; cOutline = t[12];
        cOutlineVariant = t[13];
    }

    /** Rebuild the whole UI with the new colors, preserving chat + loaded model. */
    private void applyAppearance() {
        initColors();
        buildUi();
        refreshModels();
        for (String[] msg : displayedMessages) addBubbleInternal(msg[0], msg[1]);
        updateChatStatus();
        switchTab(currentTab);
    }

    // ---------- Material 3 component helpers ----------

    private int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }

    private GradientDrawable shape(int fill, int radiusDp, int strokeColor) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fill);
        d.setCornerRadius(dp(radiusDp));
        if (strokeColor != 0) d.setStroke(dp(1), strokeColor);
        return d;
    }

    /** M3 state layer: ripple feedback clipped to the component shape. */
    private RippleDrawable rippleBg(int fill, int radiusDp, int strokeColor) {
        int ripple = Color.argb(48, Color.red(cOnSurface),
                Color.green(cOnSurface), Color.blue(cOnSurface));
        return new RippleDrawable(ColorStateList.valueOf(ripple),
                shape(fill, radiusDp, strokeColor), shape(Color.WHITE, radiusDp, 0));
    }

    /** M3 type scale: size in sp, medium weight for titles/labels. */
    private TextView text(String s, float sp, int color, boolean medium) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTextColor(color);
        if (medium) t.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        t.setLineSpacing(0, 1.25f);
        return t;
    }

    private LinearLayout card() {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setBackground(shape(cSurfaceContainerLow, 16, cOutlineVariant));
        c.setPadding(dp(16), dp(16), dp(16), dp(16));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(12);
        c.setLayoutParams(lp);
        return c;
    }

    private Button filledBtn(String label) {
        Button b = new Button(this);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        b.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        b.setTextColor(cOnPrimary);
        b.setBackground(rippleBg(cPrimary, 20, 0));
        b.setPadding(dp(20), dp(10), dp(20), dp(10));
        b.setMinHeight(dp(40));
        b.setStateListAnimator(null);
        return b;
    }

    private Button outlinedBtn(String label) {
        Button b = filledBtn(label);
        b.setTextColor(cPrimary);
        b.setBackground(rippleBg(Color.TRANSPARENT, 20, cOutline));
        return b;
    }

    private LinearLayout buttonRow(Button... buttons) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(12);
        row.setLayoutParams(lp);
        for (Button b : buttons) {
            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            blp.leftMargin = dp(8);
            b.setLayoutParams(blp);
            row.addView(b);
        }
        return row;
    }

    // ---------- layout ----------

    private FrameLayout rootWrap;

    private void buildUi() {
        getWindow().setStatusBarColor(cSurface);
        getWindow().setNavigationBarColor(cSurfaceContainer);
        int flags = getWindow().getDecorView().getSystemUiVisibility();
        if (dark) flags &= ~View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
        else flags |= View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
        getWindow().getDecorView().setSystemUiVisibility(flags);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(cSurface);

        // M3 top app bar
        LinearLayout appBar = new LinearLayout(this);
        appBar.setOrientation(LinearLayout.VERTICAL);
        appBar.setPadding(dp(16), dp(16), dp(16), dp(12));
        appBar.setBackgroundColor(cSurface);
        appBar.addView(text("本地 AI 管理器", 22, cOnSurface, false));
        appBar.addView(text("模型在手机上运行 · 完全离线推理", 12, cOnSurfaceVariant, false));
        root.addView(appBar);

        FrameLayout pages = new FrameLayout(this);
        pages.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        modelsPage = buildModelsPage();
        chatPage = buildChatPage();
        settingsPage = buildSettingsPage();
        chatPage.setVisibility(View.GONE);
        settingsPage.setVisibility(View.GONE);
        pages.addView(modelsPage);
        pages.addView(chatPage);
        pages.addView(settingsPage);
        root.addView(pages);

        root.addView(buildBottomNav());
        rootWrap = new FrameLayout(this);
        rootWrap.addView(root);
        setContentView(rootWrap);
    }

    private View buildBottomNav() {
        LinearLayout nav = new LinearLayout(this);
        nav.setOrientation(LinearLayout.HORIZONTAL);
        nav.setBackgroundColor(cSurfaceContainer);
        nav.setPadding(dp(8), dp(8), dp(8), dp(12));
        navModels = navItem(R.drawable.ic_models, "模型", currentTab == 0);
        navChat = navItem(R.drawable.ic_chat, "对话", currentTab == 1);
        navSettings = navItem(R.drawable.ic_settings, "设置", currentTab == 2);
        navModels.setOnClickListener(v -> switchTab(0));
        navChat.setOnClickListener(v -> switchTab(1));
        navSettings.setOnClickListener(v -> switchTab(2));
        nav.addView(navModels);
        nav.addView(navChat);
        nav.addView(navSettings);
        return nav;
    }

    private LinearLayout navItem(int iconRes, String label, boolean selected) {
        LinearLayout item = new LinearLayout(this);
        item.setOrientation(LinearLayout.VERTICAL);
        item.setGravity(Gravity.CENTER);
        item.setLayoutParams(new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        item.setBackground(rippleBg(Color.TRANSPARENT, 16, 0));
        // Selected indicator pill (M3 navigation bar)
        LinearLayout pill = new LinearLayout(this);
        pill.setGravity(Gravity.CENTER);
        pill.setPadding(dp(20), dp(4), dp(20), dp(4));
        pill.setBackground(selected ? rippleBg(cSecondaryContainer, 16, 0) : null);
        pill.setTag("pill");
        ImageView icon = new ImageView(this);
        icon.setImageResource(iconRes);
        icon.setColorFilter(selected ? cOnSecondaryContainer : cOnSurfaceVariant);
        icon.setLayoutParams(new LinearLayout.LayoutParams(dp(24), dp(24)));
        icon.setTag("icon");
        pill.addView(icon);
        item.addView(pill);
        TextView tv = text(label, 12, selected ? cOnSurface : cOnSurfaceVariant, selected);
        tv.setTag("label");
        tv.setPadding(0, dp(4), 0, 0);
        item.addView(tv);
        return item;
    }

    private void switchTab(int tab) {
        currentTab = tab;
        modelsPage.setVisibility(tab == 0 ? View.VISIBLE : View.GONE);
        chatPage.setVisibility(tab == 1 ? View.VISIBLE : View.GONE);
        settingsPage.setVisibility(tab == 2 ? View.VISIBLE : View.GONE);
        updateNavItem(navModels, tab == 0);
        updateNavItem(navChat, tab == 1);
        updateNavItem(navSettings, tab == 2);
    }

    private void updateNavItem(LinearLayout item, boolean selected) {
        View pill = item.findViewWithTag("pill");
        ImageView icon = item.findViewWithTag("icon");
        TextView label = item.findViewWithTag("label");
        pill.setBackground(selected ? rippleBg(cSecondaryContainer, 16, 0) : null);
        icon.setColorFilter(selected ? cOnSecondaryContainer : cOnSurfaceVariant);
        label.setTextColor(selected ? cOnSurface : cOnSurfaceVariant);
        label.setTypeface(Typeface.create(
                selected ? "sans-serif-medium" : "sans-serif", Typeface.NORMAL));
    }

    private View buildModelsPage() {
        ScrollView scroll = new ScrollView(this);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(16), dp(8), dp(16), dp(24));
        scroll.addView(col);

        if (!modelsInPublicDir()) {
            LinearLayout storageCard = card();
            storageCard.addView(text("模型存放位置", 16, cOnSurface, true));
            TextView storageDesc = text("现在模型存在应用专属目录，卸载应用会被系统一起删除。"
                    + "授权「所有文件访问」后，模型改存到 Download/LocalAI/models："
                    + "卸载不删除，装新版本后授权一次就能自动识别继续用，已下载的模型会自动迁移。",
                    14, cOnSurfaceVariant, false);
            storageDesc.setPadding(0, dp(6), 0, dp(4));
            storageCard.addView(storageDesc);
            Button grant = filledBtn("授权并迁移模型");
            grant.setOnClickListener(v -> requestAllFilesAccess());
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.END);
            row.addView(grant);
            storageCard.addView(row);
            col.addView(storageCard);
        }

        LinearLayout deviceCard = card();
        deviceCard.addView(text("这台手机", 16, cOnSurface, true));
        deviceInfoText = text("", 14, cOnSurfaceVariant, false);
        deviceInfoText.setPadding(0, dp(6), 0, 0);
        deviceCard.addView(deviceInfoText);
        col.addView(deviceCard);

        TextView section = text("模型库（下载后离线运行）", 16, cOnSurface, true);
        section.setPadding(dp(4), dp(4), 0, dp(12));
        col.addView(section);

        modelsContainer = new LinearLayout(this);
        modelsContainer.setOrientation(LinearLayout.VERTICAL);
        col.addView(modelsContainer);

        LinearLayout importCard = card();
        importCard.addView(text("导入本地模型", 16, cOnSurface, true));
        TextView importDesc = text("已经有 .gguf 文件？从手机存储导入，复制到应用目录后即可加载。",
                14, cOnSurfaceVariant, false);
        importDesc.setPadding(0, dp(6), 0, 0);
        importCard.addView(importDesc);
        Button importBtn = outlinedBtn("选择 GGUF 文件");
        importBtn.setOnClickListener(v -> {
            Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            intent.addCategory(Intent.CATEGORY_OPENABLE);
            intent.setType("*/*");
            startActivityForResult(intent, REQ_IMPORT);
        });
        importCard.addView(buttonRow(importBtn));
        col.addView(importCard);

        return scroll;
    }

    private void styleChips(Button[] chips, int[] sizes) {
        for (int i = 0; i < chips.length; i++) {
            boolean selected = sizes[i] == ctxSize;
            chips[i].setBackground(selected
                    ? shape(cSecondaryContainer, 8, 0)
                    : shape(Color.TRANSPARENT, 8, cOutline));
            chips[i].setTextColor(selected ? cOnSecondaryContainer : cOnSurfaceVariant);
        }
    }


    private View buildSettingsPage() {
        ScrollView scroll = new ScrollView(this);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(16), dp(8), dp(16), dp(24));
        scroll.addView(col);

        // 外观：配色方案
        LinearLayout appearanceCard = card();
        appearanceCard.addView(text("外观", 16, cOnSurface, true));
        TextView schemeLabel = text("配色方案（Material 3）", 14, cOnSurfaceVariant, false);
        schemeLabel.setPadding(0, dp(12), 0, dp(10));
        appearanceCard.addView(schemeLabel);
        LinearLayout schemeRow = new LinearLayout(this);
        schemeRow.setOrientation(LinearLayout.HORIZONTAL);
        for (int i = 0; i < SCHEMES.length; i++) {
            int idx = i;
            int[] light = (int[]) SCHEMES[i][1];
            LinearLayout item = new LinearLayout(this);
            item.setOrientation(LinearLayout.VERTICAL);
            item.setGravity(Gravity.CENTER);
            item.setLayoutParams(new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            item.setBackground(rippleBg(Color.TRANSPARENT, 12, 0));
            item.setPadding(0, dp(6), 0, dp(6));
            View dot = new View(this);
            GradientDrawable circle = new GradientDrawable();
            circle.setShape(GradientDrawable.OVAL);
            circle.setColor(light[0]);
            if (idx == colorScheme) circle.setStroke(dp(3), cOnSurface);
            dot.setBackground(circle);
            dot.setLayoutParams(new LinearLayout.LayoutParams(dp(40), dp(40)));
            item.addView(dot);
            TextView name = text(((String) SCHEMES[i][0]).split(" ")[0], 12,
                    idx == colorScheme ? cOnSurface : cOnSurfaceVariant, idx == colorScheme);
            name.setPadding(0, dp(6), 0, 0);
            item.addView(name);
            item.setOnClickListener(v -> {
                if (colorScheme == idx) return;
                colorScheme = idx;
                prefs.edit().putInt("colorScheme", idx).apply();
                applyAppearance();
                toast("已切换配色：" + SCHEMES[idx][0]);
            });
            schemeRow.addView(item);
        }
        if (Build.VERSION.SDK_INT >= 31) {
            LinearLayout item = new LinearLayout(this);
            item.setOrientation(LinearLayout.VERTICAL);
            item.setGravity(Gravity.CENTER);
            item.setLayoutParams(new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            item.setBackground(rippleBg(Color.TRANSPARENT, 12, 0));
            item.setPadding(0, dp(6), 0, dp(6));
            View dot = new View(this);
            GradientDrawable circle = new GradientDrawable(
                    GradientDrawable.Orientation.TL_BR,
                    new int[]{getColor(android.R.color.system_accent1_400),
                            getColor(android.R.color.system_accent3_400)});
            circle.setShape(GradientDrawable.OVAL);
            if (colorScheme == SCHEMES.length) circle.setStroke(dp(3), cOnSurface);
            dot.setBackground(circle);
            dot.setLayoutParams(new LinearLayout.LayoutParams(dp(40), dp(40)));
            item.addView(dot);
            TextView name = text("壁纸", 12,
                    colorScheme == SCHEMES.length ? cOnSurface : cOnSurfaceVariant,
                    colorScheme == SCHEMES.length);
            name.setPadding(0, dp(6), 0, 0);
            item.addView(name);
            item.setOnClickListener(v -> {
                if (colorScheme == SCHEMES.length) return;
                colorScheme = SCHEMES.length;
                prefs.edit().putInt("colorScheme", colorScheme).apply();
                applyAppearance();
                toast("已切换配色：跟随壁纸（Material You）");
            });
            schemeRow.addView(item);
        }
        appearanceCard.addView(schemeRow);

        TextView modeLabel = text("深浅模式", 14, cOnSurfaceVariant, false);
        modeLabel.setPadding(0, dp(16), 0, dp(8));
        appearanceCard.addView(modeLabel);
        LinearLayout modeRow = new LinearLayout(this);
        modeRow.setOrientation(LinearLayout.HORIZONTAL);
        String[] modes = {"跟随系统", "浅色", "深色"};
        Button[] modeBtns = new Button[3];
        for (int i = 0; i < modes.length; i++) {
            int mode = i;
            Button b = outlinedBtn(modes[i]);
            modeBtns[i] = b;
            LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            mlp.rightMargin = dp(8);
            b.setLayoutParams(mlp);
            b.setOnClickListener(v -> {
                if (themeMode == mode) return;
                themeMode = mode;
                prefs.edit().putInt("themeMode", mode).apply();
                applyAppearance();
            });
            modeRow.addView(b);
        }
        for (int i = 0; i < modeBtns.length; i++) {
            boolean selected = i == themeMode;
            modeBtns[i].setBackground(selected
                    ? rippleBg(cSecondaryContainer, 8, 0)
                    : rippleBg(Color.TRANSPARENT, 8, cOutline));
            modeBtns[i].setTextColor(selected ? cOnSecondaryContainer : cOnSurfaceVariant);
        }
        appearanceCard.addView(modeRow);
        col.addView(appearanceCard);

        LinearLayout settingsCard = card();
        settingsCard.addView(text("推理设置", 16, cOnSurface, true));
        TextView tempLabel = text(String.format(Locale.CHINA, "温度 %.1f（越高越发散）", temperature), 14, cOnSurfaceVariant, false);
        tempLabel.setPadding(0, dp(12), 0, dp(4));
        settingsCard.addView(tempLabel);
        SeekBar slider = new SeekBar(this);
        slider.setProgressTintList(ColorStateList.valueOf(cPrimary));
        slider.setThumbTintList(ColorStateList.valueOf(cPrimary));
        slider.setProgressBackgroundTintList(ColorStateList.valueOf(cSurfaceContainerHigh));
        slider.setMax(11); // 0.1 .. 1.2 step 0.1
        slider.setProgress(Math.max(0, Math.min(11, Math.round((temperature - 0.1f) / 0.1f))));
        slider.getProgressDrawable().setTint(cPrimary);
        slider.getThumb().setTint(cPrimary);
        slider.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar s, int p, boolean fromUser) {
                temperature = 0.1f + p * 0.1f;
                prefs.edit().putFloat("temperature", temperature).apply();
                tempLabel.setText(String.format(Locale.CHINA, "温度 %.1f（越高越发散）", temperature));
            }
            @Override public void onStartTrackingTouch(SeekBar s) {}
            @Override public void onStopTrackingTouch(SeekBar s) {}
        });
        settingsCard.addView(slider);
        TextView ctxLabel = text("上下文长度（改完需重新加载模型）", 14, cOnSurfaceVariant, false);
        ctxLabel.setPadding(0, dp(12), 0, dp(8));
        settingsCard.addView(ctxLabel);
        LinearLayout chips = new LinearLayout(this);
        chips.setOrientation(LinearLayout.HORIZONTAL);
        Button[] chipBtns = new Button[2];
        int[] sizes = {2048, 4096};
        for (int i = 0; i < sizes.length; i++) {
            int size = sizes[i];
            Button chip = outlinedBtn(String.valueOf(size));
            chipBtns[i] = chip;
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            clp.rightMargin = dp(8);
            chip.setLayoutParams(clp);
            chip.setOnClickListener(v -> {
                ctxSize = size;
                prefs.edit().putInt("ctxSize", ctxSize).apply();
                styleChips(chipBtns, sizes);
            });
            chips.addView(chip);
        }
        styleChips(chipBtns, sizes);
        settingsCard.addView(chips);
        col.addView(settingsCard);

        // 系统提示词
        LinearLayout promptCard = card();
        promptCard.addView(text("系统提示词", 16, cOnSurface, true));
        TextView promptDesc = text("每次对话开头给模型的角色设定，改完对下一条消息生效。",
                14, cOnSurfaceVariant, false);
        promptDesc.setPadding(0, dp(6), 0, dp(10));
        promptCard.addView(promptDesc);
        EditText promptEdit = new EditText(this);
        promptEdit.setText(systemPrompt);
        promptEdit.setTextColor(cOnSurface);
        promptEdit.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        promptEdit.setBackground(shape(cSurface, 12, cOutline));
        promptEdit.setPadding(dp(14), dp(12), dp(14), dp(12));
        promptEdit.setMinLines(2);
        promptCard.addView(promptEdit);
        Button savePrompt = filledBtn("保存");
        savePrompt.setOnClickListener(v -> {
            String value = promptEdit.getText().toString().trim();
            if (value.isEmpty()) value = DEFAULT_SYSTEM_PROMPT;
            systemPrompt = value;
            prefs.edit().putString("systemPrompt", value).apply();
            toast("系统提示词已保存");
        });
        Button resetPrompt = outlinedBtn("恢复默认");
        resetPrompt.setOnClickListener(v -> {
            systemPrompt = DEFAULT_SYSTEM_PROMPT;
            promptEdit.setText(DEFAULT_SYSTEM_PROMPT);
            prefs.edit().putString("systemPrompt", DEFAULT_SYSTEM_PROMPT).apply();
            toast("已恢复默认");
        });
        promptCard.addView(buttonRow(resetPrompt, savePrompt));
        col.addView(promptCard);

        // 模型存储
        LinearLayout storageCard = card();
        storageCard.addView(text("模型存储", 16, cOnSurface, true));
        TextView storageInfo = text(modelsInPublicDir()
                ? "当前目录：Download/LocalAI/models\n卸载应用不会删除模型；重装新版本后，"
                        + "重新授权「所有文件访问」即可自动识别。"
                : "当前目录：应用专属目录（卸载应用会被删除）\n建议授权「所有文件访问」，"
                        + "把模型迁移到 Download/LocalAI/models，卸载不删、新版自动识别。",
                14, cOnSurfaceVariant, false);
        storageInfo.setPadding(0, dp(6), 0, dp(4));
        storageCard.addView(storageInfo);
        if (!modelsInPublicDir()) {
            Button grant = filledBtn("授权并迁移模型");
            grant.setOnClickListener(v -> requestAllFilesAccess());
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.END);
            row.addView(grant);
            storageCard.addView(row);
        }
        col.addView(storageCard);

        // 关于
        LinearLayout aboutCard = card();
        aboutCard.addView(text("关于", 16, cOnSurface, true));
        TextView about = text("本地 AI 管理器 v1.3\n基于 llama.cpp 的安卓本地大模型运行器，"
                + "模型下载后完全离线推理，对话不离开手机。\n源码：github.com/bingcx555/muse-project",
                14, cOnSurfaceVariant, false);
        about.setPadding(0, dp(6), 0, 0);
        aboutCard.addView(about);
        col.addView(aboutCard);
        return scroll;
    }

    private View buildChatPage() {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);

        chatStatusText = text("", 14, cOnSurfaceVariant, false);
        chatStatusText.setPadding(dp(16), dp(10), dp(16), dp(6));
        col.addView(chatStatusText);

        chatScroll = new ScrollView(this);
        chatScroll.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        chatContainer = new LinearLayout(this);
        chatContainer.setOrientation(LinearLayout.VERTICAL);
        chatContainer.setPadding(dp(16), dp(8), dp(16), dp(16));
        chatScroll.addView(chatContainer);
        col.addView(chatScroll);

        LinearLayout inputRow = new LinearLayout(this);
        inputRow.setOrientation(LinearLayout.HORIZONTAL);
        inputRow.setGravity(Gravity.BOTTOM);
        inputRow.setPadding(dp(12), dp(6), dp(12), dp(12));

        inputEdit = new EditText(this);
        inputEdit.setHint("输入消息，本地模型回答");
        inputEdit.setHintTextColor(cOnSurfaceVariant);
        inputEdit.setTextColor(cOnSurface);
        inputEdit.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        inputEdit.setMaxLines(4);
        inputEdit.setBackground(shape(cSurface, 16, cOutline));
        inputEdit.setPadding(dp(16), dp(12), dp(16), dp(12));
        inputEdit.setLayoutParams(new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        inputRow.addView(inputEdit);

        stopBtn = outlinedBtn("停止");
        stopBtn.setVisibility(View.GONE);
        LinearLayout.LayoutParams stopLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        stopLp.leftMargin = dp(8);
        stopBtn.setLayoutParams(stopLp);
        stopBtn.setOnClickListener(v -> LlamaEngine.nativeStop());
        inputRow.addView(stopBtn);

        sendBtn = filledBtn("发送");
        LinearLayout.LayoutParams sendLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sendLp.leftMargin = dp(8);
        sendBtn.setLayoutParams(sendLp);
        sendBtn.setOnClickListener(v -> sendMessage());
        inputRow.addView(sendBtn);

        col.addView(inputRow);
        return col;
    }

    // ---------- model management ----------

    private List<File> localModelFiles() {
        List<File> out = new ArrayList<>();
        File[] files = modelsDir.listFiles((d, name) ->
                name.toLowerCase(Locale.ROOT).endsWith(".gguf"));
        if (files != null) for (File f : files) if (f.length() > 0) out.add(f);
        return out;
    }

    private static String fmtSize(long bytes) {
        if (bytes >= 1_000_000_000L) return String.format(Locale.CHINA, "%.2f GB", bytes / 1e9);
        if (bytes >= 1_000_000L) return String.format(Locale.CHINA, "%.0f MB", bytes / 1e6);
        return String.format(Locale.CHINA, "%.0f KB", bytes / 1e3);
    }

    private void refreshDeviceInfo() {
        ActivityManager am = (ActivityManager) getSystemService(ACTIVITY_SERVICE);
        ActivityManager.MemoryInfo mi = new ActivityManager.MemoryInfo();
        if (am != null) am.getMemoryInfo(mi);
        long usedByModels = 0;
        for (File f : localModelFiles()) usedByModels += f.length();
        File[] parts = modelsDir.listFiles((d, n) -> n.endsWith(".part"));
        if (parts != null) for (File f : parts) usedByModels += f.length();
        deviceInfoText.setText(String.format(Locale.CHINA,
                "内存 %.1f GB · CPU %d 核\n已下载模型占用 %s · 当前加载：%s",
                mi.totalMem / 1e9, Runtime.getRuntime().availableProcessors(),
                fmtSize(usedByModels), loadedFileName == null ? "未加载" : loadedFileName));
    }

    private void refreshModels() {
        modelsContainer.removeAllViews();
        modelViews.clear();
        Set<String> catalogFiles = new HashSet<>();
        for (ModelCatalog.Model m : ModelCatalog.MODELS) {
            catalogFiles.add(m.fileName);
            modelsContainer.addView(modelCard(m));
        }
        for (File f : localModelFiles()) {
            if (!catalogFiles.contains(f.getName())) {
                modelsContainer.addView(importedCard(f));
            }
        }
        refreshDeviceInfo();
    }

    private View modelCard(ModelCatalog.Model m) {
        File file = new File(modelsDir, m.fileName);
        File part = new File(modelsDir, m.fileName + ".part");
        boolean downloaded = file.exists() && file.length() > 0;
        boolean isLoaded = m.fileName.equals(loadedFileName);
        boolean isDownloading = downloading.contains(m.id);

        LinearLayout body = card();
        body.addView(text(m.name + (m.recommended ? "  ★推荐" : ""), 16, cOnSurface, true));
        TextView desc = text(m.desc, 14, cOnSurfaceVariant, false);
        desc.setPadding(0, dp(6), 0, 0);
        body.addView(desc);
        TextView meta = text(fmtSize(m.sizeBytes) + " · " + m.ramHint, 12, cOnSurfaceVariant, false);
        meta.setPadding(0, dp(6), 0, 0);
        body.addView(meta);

        ModelViews views = new ModelViews();
        views.progress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        views.progress.setProgressTintList(ColorStateList.valueOf(cPrimary));
        views.progress.setProgressBackgroundTintList(
                ColorStateList.valueOf(cSurfaceContainerHigh));
        views.progress.setMax(1000);
        views.progress.getProgressDrawable().setTint(cPrimary);
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        plp.topMargin = dp(12);
        views.progress.setLayoutParams(plp);
        views.progress.setVisibility(isDownloading ? View.VISIBLE : View.GONE);
        body.addView(views.progress);

        views.status = text("", 12, cOnSurfaceVariant, false);
        views.status.setPadding(0, dp(6), 0, 0);
        if (isLoaded) views.status.setText("● 已加载，正在对话页待命");
        else if (downloaded) views.status.setText("已下载 · " + fmtSize(file.length()));
        else if (part.exists() && part.length() > 0)
            views.status.setText("已下载 " + fmtSize(part.length()) + " / "
                    + fmtSize(m.sizeBytes) + "，可断点续传");
        else views.status.setText("未下载");
        body.addView(views.status);

        views.primary = filledBtn("");
        views.secondary = outlinedBtn("");
        if (isDownloading) {
            views.primary.setText("暂停下载");
            views.primary.setOnClickListener(v -> {
                Downloader d = downloaders.get(m.id);
                if (d != null) d.cancel();
            });
            views.secondary.setVisibility(View.GONE);
        } else if (!downloaded) {
            views.primary.setText(part.exists() && part.length() > 0 ? "继续下载" : "下载");
            views.primary.setOnClickListener(v -> startDownload(m));
            views.secondary.setVisibility(View.GONE);
        } else if (isLoaded) {
            views.primary.setText("去对话");
            views.primary.setOnClickListener(v -> switchTab(1));
            views.secondary.setText("卸载");
            views.secondary.setOnClickListener(v -> unloadModel());
        } else {
            views.primary.setText("加载并对话");
            views.primary.setOnClickListener(v -> loadModel(file));
            views.secondary.setText("删除");
            views.secondary.setOnClickListener(v -> confirmDelete(file));
        }
        body.addView(buttonRow(views.secondary, views.primary));
        modelViews.put(m.id, views);
        return body;
    }

    private View importedCard(File file) {
        boolean isLoaded = file.getName().equals(loadedFileName);
        LinearLayout body = card();
        body.addView(text(file.getName(), 16, cOnSurface, true));
        TextView meta = text("本地导入 · " + fmtSize(file.length()) + (isLoaded ? " · ● 已加载" : ""),
                12, cOnSurfaceVariant, false);
        meta.setPadding(0, dp(6), 0, 0);
        body.addView(meta);
        Button primary = filledBtn(isLoaded ? "去对话" : "加载并对话");
        primary.setOnClickListener(v -> {
            if (isLoaded) switchTab(1); else loadModel(file);
        });
        Button secondary = outlinedBtn(isLoaded ? "卸载" : "删除");
        secondary.setOnClickListener(v -> {
            if (isLoaded) unloadModel(); else confirmDelete(file);
        });
        body.addView(buttonRow(secondary, primary));
        return body;
    }

    /** 首次进入且没有模型时的下载引导。 */
    private void showDownloadPrompt() {
        ModelCatalog.Model big = ModelCatalog.MODELS.get(0);   // Qwen2.5-3B
        ModelCatalog.Model small = ModelCatalog.MODELS.get(1); // Qwen2.5-1.5B
        new AlertDialog.Builder(this, R.style.Theme_LocalAI_Dialog)
                .setTitle("先下载一个模型")
                .setMessage("这个 App 本身不带模型（所以安装包很小），推理在手机本地完成，"
                        + "下载一次之后完全离线、不联网。\n\n"
                        + "· Qwen2.5-3B（" + fmtSize(big.sizeBytes) + "）：效果最好，建议 8GB 以上内存\n"
                        + "· Qwen2.5-1.5B（" + fmtSize(small.sizeBytes) + "）：更快更省内存，6GB 内存也能跑\n\n"
                        + "建议连 Wi-Fi 下载，支持断点续传。")
                .setPositiveButton("下载 3B", (d, w) -> startDownload(big))
                .setNegativeButton("下载 1.5B", (d, w) -> startDownload(small))
                .setNeutralButton("稍后自己选", null)
                .show();
    }

    private void startDownload(ModelCatalog.Model m) {
        if (downloading.contains(m.id)) return;
        downloading.add(m.id);
        Downloader downloader = new Downloader();
        downloaders.put(m.id, downloader);
        refreshModels();
        File dest = new File(modelsDir, m.fileName);
        downloadExecutor.execute(() -> downloader.download(m.url, dest, m.sizeBytes,
                new Downloader.Listener() {
                    @Override public void onProgress(long done, long total) {
                        runOnUiThread(() -> {
                            ModelViews v = modelViews.get(m.id);
                            if (v == null) return;
                            v.progress.setVisibility(View.VISIBLE);
                            if (total > 0) v.progress.setProgress((int) (done * 1000 / total));
                            v.status.setText("下载中 " + fmtSize(done) + " / " + fmtSize(total)
                                    + (total > 0 ? "（" + (done * 100 / total) + "%）" : ""));
                        });
                    }
                    @Override public void onDone(File file) {
                        runOnUiThread(() -> {
                            downloading.remove(m.id);
                            downloaders.remove(m.id);
                            refreshModels();
                            toast(m.name + " 下载完成，点「加载并对话」");
                        });
                    }
                    @Override public void onError(String message) {
                        runOnUiThread(() -> {
                            downloading.remove(m.id);
                            downloaders.remove(m.id);
                            refreshModels();
                            new AlertDialog.Builder(MainActivity.this, R.style.Theme_LocalAI_Dialog)
                                    .setTitle("下载失败")
                                    .setMessage(message + "\n\n已下载的部分保留着，点「继续下载」可断点续传。")
                                    .setPositiveButton("知道了", null).show();
                        });
                    }
                    @Override public void onCancelled(long bytes) {
                        runOnUiThread(() -> {
                            downloading.remove(m.id);
                            downloaders.remove(m.id);
                            refreshModels();
                            toast("已暂停，已下载 " + fmtSize(bytes));
                        });
                    }
                }));
    }

    private void loadModel(File file) {
        if (generating) { toast("正在生成，先停止再换模型"); return; }
        toast("加载中：" + file.getName());
        int threads = Math.max(2, Math.min(6, Runtime.getRuntime().availableProcessors() / 2));
        engineExecutor.execute(() -> {
            String error;
            try {
                LlamaEngine.init(this);
                error = LlamaEngine.nativeLoad(file.getAbsolutePath(), ctxSize, threads);
            } catch (Throwable t) {
                error = "原生库加载失败：" + t.getMessage();
            }
            String err = error;
            runOnUiThread(() -> {
                if (err == null) {
                    loadedFileName = file.getName();
                    history.clear();
                    displayedMessages.clear();
                    chatContainer.removeAllViews();
                    addBubble("assistant", "模型已加载，我现在完全在你手机上运行。问我点什么吧。");
                    refreshModels();
                    updateChatStatus();
                    switchTab(1);
                } else {
                    loadedFileName = null;
                    refreshModels();
                    updateChatStatus();
                    new AlertDialog.Builder(this, R.style.Theme_LocalAI_Dialog)
                            .setTitle("加载失败").setMessage(err)
                            .setPositiveButton("知道了", null).show();
                }
            });
        });
    }

    private void unloadModel() {
        if (generating) { toast("正在生成，先停止"); return; }
        engineExecutor.execute(() -> {
            try { LlamaEngine.nativeUnload(); } catch (Throwable ignored) {}
            runOnUiThread(() -> {
                loadedFileName = null;
                refreshModels();
                updateChatStatus();
                toast("已卸载，内存已释放");
            });
        });
    }

    private void confirmDelete(File file) {
        new AlertDialog.Builder(this, R.style.Theme_LocalAI_Dialog)
                .setTitle("删除模型？")
                .setMessage(file.getName() + "（" + fmtSize(file.length())
                        + "）将被删除，之后可重新下载。")
                .setPositiveButton("删除", (d, w) -> {
                    //noinspection ResultOfMethodCallIgnored
                    file.delete();
                    refreshModels();
                })
                .setNegativeButton("取消", null)
                .show();
    }

    @Override protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQ_IMPORT || resultCode != RESULT_OK || data == null) return;
        Uri uri = data.getData();
        if (uri == null) return;
        String name = "imported-model.gguf";
        try (Cursor cursor = getContentResolver().query(uri, null, null, null, null)) {
            if (cursor != null && cursor.moveToFirst()) {
                int idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (idx >= 0 && cursor.getString(idx) != null) name = cursor.getString(idx);
            }
        } catch (Exception ignored) {}
        if (!name.toLowerCase(Locale.ROOT).endsWith(".gguf")) name += ".gguf";
        File dest = new File(modelsDir, name.replaceAll("[^A-Za-z0-9._-]", "_"));
        toast("导入中…");
        downloadExecutor.execute(() -> {
            String error = null;
            try (InputStream in = getContentResolver().openInputStream(uri);
                 FileOutputStream out = new FileOutputStream(dest)) {
                if (in == null) throw new IllegalStateException("打不开这个文件");
                byte[] buf = new byte[256 * 1024];
                int n;
                while ((n = in.read(buf)) != -1) out.write(buf, 0, n);
            } catch (Exception e) {
                error = e.getMessage();
            }
            if (error == null && !Downloader.isGguf(dest)) {
                //noinspection ResultOfMethodCallIgnored
                dest.delete();
                error = "这不是 GGUF 模型文件";
            }
            String err = error;
            runOnUiThread(() -> {
                refreshModels();
                toast(err == null ? "导入完成：" + dest.getName() : "导入失败：" + err);
            });
        });
    }

    // ---------- chat ----------

    private void updateChatStatus() {
        if (loadedFileName == null) {
            chatStatusText.setText("还没加载模型 — 去「模型」页下载并加载一个，之后这里完全离线对话。");
        } else {
            String info = "";
            try { info = LlamaEngine.nativeInfo(); } catch (Throwable ignored) {}
            chatStatusText.setText("● " + loadedFileName + (info.isEmpty() ? "" : "\n" + info));
        }
    }

    /** Assistant bubble: collapsible <think> + Markdown blocks incl. code. */
    private final class Bubble {
        final LinearLayout root;
        private final TextView thinkHeader;
        private final LinearLayout thinkContainer;
        private final LinearLayout answerContainer;
        private boolean thinkCollapsed = true;
        private boolean userToggledThink = false;
        private String lastThinkRaw = null;
        private String lastAnswerRaw = null;

        Bubble() {
            root = new LinearLayout(MainActivity.this);
            root.setOrientation(LinearLayout.VERTICAL);
            root.setBackground(shape(cSurfaceContainerHigh, 18, 0));
            root.setPadding(dp(14), dp(10), dp(14), dp(10));

            thinkHeader = text("", 14, cOnSurfaceVariant, true);
            thinkHeader.setVisibility(View.GONE);
            thinkHeader.setPadding(0, dp(8), 0, dp(8));  // 48dp touch target
            thinkHeader.setOnClickListener(v -> {
                userToggledThink = true;
                thinkCollapsed = !thinkCollapsed;
                updateThinkVisibility();
            });
            root.addView(thinkHeader);

            thinkContainer = new LinearLayout(MainActivity.this);
            thinkContainer.setOrientation(LinearLayout.VERTICAL);
            thinkContainer.setVisibility(View.GONE);
            thinkContainer.setPadding(dp(10), dp(2), dp(2), dp(8));
            root.addView(thinkContainer);

            answerContainer = new LinearLayout(MainActivity.this);
            answerContainer.setOrientation(LinearLayout.VERTICAL);
            root.addView(answerContainer);
        }

        private void updateThinkVisibility() {
            thinkContainer.setVisibility(thinkCollapsed ? View.GONE : View.VISIBLE);
            thinkHeader.setText((thinkCollapsed ? "▶ " : "▼ ") + thinkHeader.getTag());
        }

        void setContent(String raw, boolean streaming) {
            Markdown.ThinkSplit split = Markdown.splitThink(raw);
            if (split.think != null && !split.think.isEmpty()) {
                thinkHeader.setVisibility(View.VISIBLE);
                thinkHeader.setTag(split.thinkOpen ? "思考中…" : "思考过程");
                if (!userToggledThink) thinkCollapsed = !split.thinkOpen;
                if (!split.think.equals(lastThinkRaw)) {
                    lastThinkRaw = split.think;
                    fillBlocks(thinkContainer, split.think, true);
                }
                updateThinkVisibility();
            } else {
                thinkHeader.setVisibility(View.GONE);
                thinkContainer.setVisibility(View.GONE);
                lastThinkRaw = null;
            }
            String answer = split.answer == null ? "" : split.answer;
            if (answer.isEmpty() && streaming && split.think == null) answer = "思考中…";
            if (!answer.equals(lastAnswerRaw)) {
                lastAnswerRaw = answer;
                fillBlocks(answerContainer, answer, false);
            }
            answerContainer.setVisibility(answer.isEmpty() ? View.GONE : View.VISIBLE);
        }
    }

    /** Render Markdown into a container: text blocks + code block cards. */
    private void fillBlocks(LinearLayout container, String md, boolean muted) {
        container.removeAllViews();
        Markdown renderer = new Markdown(cSurfaceContainer, cPrimary, cOutline);
        List<Markdown.Block> blocks = Markdown.parseBlocks(md);
        for (int i = 0; i < blocks.size(); i++) {
            Markdown.Block block = blocks.get(i);
            View view = block.code
                    ? codeBlockView(block)
                    : textBlockView(renderer, block.content, muted);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            if (i > 0) lp.topMargin = dp(8);
            view.setLayoutParams(lp);
            container.addView(view);
        }
    }

    private TextView textBlockView(Markdown renderer, String content, boolean muted) {
        TextView tv = text("", muted ? 14 : 16,
                muted ? cOnSurfaceVariant : cOnSurface, false);
        tv.setText(renderer.render(content));
        tv.setTextIsSelectable(true);
        tv.setMovementMethod(LinkMovementMethod.getInstance());
        return tv;
    }

    /** Code block card: header with language name + copy, highlighted body. */
    private View codeBlockView(Markdown.Block block) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(shape(cSurface, 12, cOutlineVariant));

        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(dp(12), dp(4), dp(4), dp(4));
        header.setBackground(shape(cSurfaceContainer, 12, 0));
        TextView lang = text(Markdown.displayLang(block.lang), 12, cOnSurfaceVariant, true);
        lang.setLayoutParams(new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        header.addView(lang);
        Button copy = new Button(this);
        copy.setText("复制");
        copy.setAllCaps(false);
        copy.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        copy.setTextColor(cPrimary);
        copy.setBackground(rippleBg(Color.TRANSPARENT, 16, 0));
        copy.setMinHeight(dp(36));
        copy.setPadding(dp(12), 0, dp(12), 0);
        copy.setStateListAnimator(null);
        String code = block.content;
        copy.setOnClickListener(v -> {
            ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("code", code));
            copy.setText("已复制");
            copy.postDelayed(() -> copy.setText("复制"), 1500);
        });
        header.addView(copy);
        card.addView(header);

        HorizontalScrollView hscroll = new HorizontalScrollView(this);
        hscroll.setHorizontalScrollBarEnabled(false);
        TextView body = new TextView(this);
        body.setTypeface(Typeface.MONOSPACE);
        body.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        body.setTextColor(cOnSurface);
        body.setLineSpacing(0, 1.3f);
        body.setPadding(dp(12), dp(10), dp(12), dp(12));
        body.setText(Markdown.highlight(code.replaceAll("\n+$", ""), dark));
        body.setTextIsSelectable(true);
        hscroll.addView(body);
        card.addView(hscroll);
        return card;
    }

    private Bubble addBubble(String role, String content) {
        displayedMessages.add(new String[]{role, content});
        return addBubbleInternal(role, content);
    }

    private Bubble addBubbleInternal(String role, String content) {
        boolean user = "user".equals(role);
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(user ? Gravity.END : Gravity.START);
        LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rowLp.bottomMargin = dp(10);
        row.setLayoutParams(rowLp);
        if (user) {
            TextView tv = text(content, 16, cOnPrimaryContainer, false);
            tv.setBackground(shape(cPrimaryContainer, 18, 0));
            tv.setPadding(dp(14), dp(10), dp(14), dp(10));
            tv.setMaxWidth((int) (getResources().getDisplayMetrics().widthPixels * 0.8));
            tv.setTextIsSelectable(true);
            row.addView(tv);
            chatContainer.addView(row);
            scrollChatToBottom(true);
            return null;
        }
        // Assistant bubbles are full width with a fixed layout so streaming
        // text only grows downward instead of jittering sideways.
        Bubble bubble = new Bubble();
        bubble.root.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        bubble.setContent(content, false);
        row.addView(bubble.root);
        chatContainer.addView(row);
        scrollChatToBottom(false);
        return bubble;
    }

    private boolean chatNearBottom() {
        View child = chatScroll.getChildAt(0);
        if (child == null) return true;
        int distance = child.getHeight() - (chatScroll.getScrollY() + chatScroll.getHeight());
        return distance < dp(240);
    }

    private void scrollChatToBottom(boolean force) {
        if (!force && !chatNearBottom()) return;
        chatScroll.post(() -> chatScroll.fullScroll(View.FOCUS_DOWN));
    }

    private void sendMessage() {
        String input = inputEdit.getText() != null
                ? inputEdit.getText().toString().trim() : "";
        if (input.isEmpty() || generating) return;
        if (loadedFileName == null) {
            toast("先下载并加载一个模型");
            switchTab(0);
            if (localModelFiles().isEmpty()) showDownloadPrompt();
            return;
        }
        inputEdit.setText("");
        addBubble("user", input);
        history.add(new String[]{"user", input});
        Bubble answerBubble = addBubble("assistant", "");

        generating = true;
        sendBtn.setEnabled(false);
        stopBtn.setVisibility(View.VISIBLE);

        List<String> roles = new ArrayList<>(), contents = new ArrayList<>();
        roles.add("system"); contents.add(systemPrompt);
        for (String[] turn : history) { roles.add(turn[0]); contents.add(turn[1]); }

        engineExecutor.execute(() -> {
            String prompt = null;
            try {
                prompt = LlamaEngine.nativeApplyTemplate(
                        roles.toArray(new String[0]), contents.toArray(new String[0]));
            } catch (Throwable ignored) {}
            if (prompt == null) prompt = chatMlFallback(roles, contents);

            Utf8StreamDecoder decoder = new Utf8StreamDecoder();
            StringBuilder answer = new StringBuilder();
            long[] lastUiUpdate = {0};
            long start = System.currentTimeMillis();
            int result;
            try {
                result = LlamaEngine.nativeGenerate(prompt, 512, temperature, 0.9f, piece -> {
                    String text = decoder.decode(piece);
                    if (!text.isEmpty()) {
                        answer.append(text);
                        // Throttle UI updates: re-rendering Markdown and
                        // re-laying out on every token makes long output jitter.
                        long now = System.currentTimeMillis();
                        if (now - lastUiUpdate[0] >= 60) {
                            lastUiUpdate[0] = now;
                            String snapshot = answer.toString();
                            runOnUiThread(() -> {
                                answerBubble.setContent(snapshot, true);
                                scrollChatToBottom(false);
                            });
                        }
                    }
                });
            } catch (Throwable t) {
                result = -99;
            }
            long elapsedMs = Math.max(1, System.currentTimeMillis() - start);
            int tokens = result;
            runOnUiThread(() -> {
                generating = false;
                sendBtn.setEnabled(true);
                stopBtn.setVisibility(View.GONE);
                String finalText = answer.toString().trim();
                if (tokens < 0) {
                    String errorText = tokens == -4
                            ? "（上下文满了。去设置页把上下文改大并重新加载，或重新加载模型清空对话。）"
                            : "（生成出错，代码 " + tokens + "）";
                    answerBubble.setContent(errorText, false);
                    replaceLastDisplayed(errorText);
                    if (!history.isEmpty()) history.remove(history.size() - 1);
                } else {
                    if (finalText.isEmpty()) finalText = "（没有生成内容）";
                    answerBubble.setContent(finalText, false);
                    replaceLastDisplayed(finalText);
                    history.add(new String[]{"assistant", Markdown.splitThink(finalText).answer});
                    chatStatusText.setText(String.format(Locale.CHINA,
                            "● %s · 本次 %d tokens · %.1f tok/s",
                            loadedFileName, tokens, tokens * 1000.0 / elapsedMs));
                }
                scrollChatToBottom(false);
            });
        });
    }

    private void replaceLastDisplayed(String content) {
        for (int i = displayedMessages.size() - 1; i >= 0; i--) {
            if ("assistant".equals(displayedMessages.get(i)[0])) {
                displayedMessages.get(i)[1] = content;
                return;
            }
        }
    }

    private String chatMlFallback(List<String> roles, List<String> contents) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < roles.size(); i++) {
            sb.append("<|im_start|>").append(roles.get(i)).append('\n')
              .append(contents.get(i)).append("<|im_end|>\n");
        }
        sb.append("<|im_start|>assistant\n");
        return sb.toString();
    }

    /** Incremental UTF-8 decoding so characters split across tokens render cleanly. */
    private static final class Utf8StreamDecoder {
        private final CharsetDecoder decoder = StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPLACE)
                .onUnmappableCharacter(CodingErrorAction.REPLACE);
        private byte[] pending = new byte[0];

        synchronized String decode(byte[] piece) {
            ByteArrayOutputStream all = new ByteArrayOutputStream();
            all.write(pending, 0, pending.length);
            all.write(piece, 0, piece.length);
            ByteBuffer in = ByteBuffer.wrap(all.toByteArray());
            CharBuffer out = CharBuffer.allocate(in.remaining() + 8);
            decoder.decode(in, out, false);
            pending = new byte[in.remaining()];
            in.get(pending);
            out.flip();
            return out.toString();
        }
    }

    private TextView snackbarView;

    /** M3 snackbar: inverse surface bar above the navigation bar. */
    private void toast(String message) {
        if (rootWrap == null) {
            Toast.makeText(this, message, Toast.LENGTH_SHORT).show();
            return;
        }
        if (snackbarView != null) rootWrap.removeView(snackbarView);
        snackbarView = text(message, 14, dark ? 0xFF1D1B20 : 0xFFF4EFF4, false);
        snackbarView.setBackground(shape(dark ? 0xFFE6E0E9 : 0xFF322F35, 8, 0));
        snackbarView.setPadding(dp(16), dp(14), dp(16), dp(14));
        snackbarView.setElevation(dp(6));
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM);
        lp.setMargins(dp(16), 0, dp(16), dp(96));
        snackbarView.setLayoutParams(lp);
        rootWrap.addView(snackbarView);
        TextView shown = snackbarView;
        shown.postDelayed(() -> {
            if (snackbarView == shown) {
                rootWrap.removeView(shown);
                snackbarView = null;
            }
        }, 2600);
    }
}
