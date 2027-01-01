package com.bingcx.localai;

import android.app.Activity;
import android.app.ActivityManager;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.res.Configuration;
import android.database.Cursor;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.provider.OpenableColumns;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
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
    private static final String SYSTEM_PROMPT = "你是一个乐于助人的中文 AI 助手，回答简洁准确。";

    // Material 3 color tokens (baseline purple scheme), light / dark.
    private boolean dark;
    private int cPrimary, cOnPrimary, cPrimaryContainer, cOnPrimaryContainer,
            cSecondaryContainer, cOnSecondaryContainer, cSurface, cSurfaceContainer,
            cSurfaceContainerLow, cSurfaceContainerHigh, cOnSurface, cOnSurfaceVariant,
            cOutline, cOutlineVariant;

    private File modelsDir;
    private LinearLayout modelsContainer, chatContainer, navModels, navChat;
    private ScrollView chatScroll;
    private TextView deviceInfoText, chatStatusText;
    private EditText inputEdit;
    private Button sendBtn, stopBtn;
    private View modelsPage, chatPage;
    private boolean onModelsTab = true;

    private final ExecutorService engineExecutor = Executors.newSingleThreadExecutor();
    private final ExecutorService downloadExecutor = Executors.newCachedThreadPool();
    private final Map<String, Downloader> downloaders = new HashMap<>();
    private final Set<String> downloading = new HashSet<>();
    private final Map<String, ModelViews> modelViews = new HashMap<>();
    private final List<String[]> history = new ArrayList<>();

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
        dark = (getResources().getConfiguration().uiMode
                & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
        initColors();
        File base = getExternalFilesDir(null);
        modelsDir = new File(base != null ? base : getFilesDir(), "models");
        //noinspection ResultOfMethodCallIgnored
        modelsDir.mkdirs();
        buildUi();
        refreshModels();
        updateChatStatus();
        // APK 不带模型：没有本地模型时，进来就给下载提示。
        if (localModelFiles().isEmpty()) showDownloadPrompt();
    }

    @Override protected void onDestroy() {
        try { LlamaEngine.nativeStop(); } catch (Throwable ignored) {}
        engineExecutor.shutdownNow();
        downloadExecutor.shutdownNow();
        super.onDestroy();
    }

    private void initColors() {
        if (!dark) {
            cPrimary = 0xFF6750A4; cOnPrimary = 0xFFFFFFFF;
            cPrimaryContainer = 0xFFEADDFF; cOnPrimaryContainer = 0xFF21005D;
            cSecondaryContainer = 0xFFE8DEF8; cOnSecondaryContainer = 0xFF1D192B;
            cSurface = 0xFFFEF7FF; cSurfaceContainer = 0xFFF3EDF7;
            cSurfaceContainerLow = 0xFFF7F2FA; cSurfaceContainerHigh = 0xFFECE6F0;
            cOnSurface = 0xFF1D1B20; cOnSurfaceVariant = 0xFF49454F;
            cOutline = 0xFF79747E; cOutlineVariant = 0xFFCAC4D0;
        } else {
            cPrimary = 0xFFD0BCFF; cOnPrimary = 0xFF381E72;
            cPrimaryContainer = 0xFF4F378B; cOnPrimaryContainer = 0xFFEADDFF;
            cSecondaryContainer = 0xFF4A4458; cOnSecondaryContainer = 0xFFE8DEF8;
            cSurface = 0xFF141218; cSurfaceContainer = 0xFF211F26;
            cSurfaceContainerLow = 0xFF1D1B20; cSurfaceContainerHigh = 0xFF2B2930;
            cOnSurface = 0xFFE6E0E9; cOnSurfaceVariant = 0xFFCAC4D0;
            cOutline = 0xFF938F99; cOutlineVariant = 0xFF49454F;
        }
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
        b.setBackground(shape(cPrimary, 20, 0));
        b.setPadding(dp(20), dp(10), dp(20), dp(10));
        b.setMinHeight(dp(40));
        b.setStateListAnimator(null);
        return b;
    }

    private Button outlinedBtn(String label) {
        Button b = filledBtn(label);
        b.setTextColor(cPrimary);
        b.setBackground(shape(Color.TRANSPARENT, 20, cOutline));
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

    private void buildUi() {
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
        chatPage.setVisibility(View.GONE);
        pages.addView(modelsPage);
        pages.addView(chatPage);
        root.addView(pages);

        root.addView(buildBottomNav());
        setContentView(root);
    }

    private View buildBottomNav() {
        LinearLayout nav = new LinearLayout(this);
        nav.setOrientation(LinearLayout.HORIZONTAL);
        nav.setBackgroundColor(cSurfaceContainer);
        nav.setPadding(dp(8), dp(8), dp(8), dp(12));
        navModels = navItem(R.drawable.ic_models, "模型", true);
        navChat = navItem(R.drawable.ic_chat, "对话", false);
        navModels.setOnClickListener(v -> switchTab(true));
        navChat.setOnClickListener(v -> switchTab(false));
        nav.addView(navModels);
        nav.addView(navChat);
        return nav;
    }

    private LinearLayout navItem(int iconRes, String label, boolean selected) {
        LinearLayout item = new LinearLayout(this);
        item.setOrientation(LinearLayout.VERTICAL);
        item.setGravity(Gravity.CENTER);
        item.setLayoutParams(new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        // Selected indicator pill (M3 navigation bar)
        LinearLayout pill = new LinearLayout(this);
        pill.setGravity(Gravity.CENTER);
        pill.setPadding(dp(20), dp(4), dp(20), dp(4));
        pill.setBackground(selected ? shape(cSecondaryContainer, 16, 0) : null);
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

    private void switchTab(boolean models) {
        onModelsTab = models;
        modelsPage.setVisibility(models ? View.VISIBLE : View.GONE);
        chatPage.setVisibility(models ? View.GONE : View.VISIBLE);
        updateNavItem(navModels, models);
        updateNavItem(navChat, !models);
    }

    private void updateNavItem(LinearLayout item, boolean selected) {
        View pill = item.findViewWithTag("pill");
        ImageView icon = item.findViewWithTag("icon");
        TextView label = item.findViewWithTag("label");
        pill.setBackground(selected ? shape(cSecondaryContainer, 16, 0) : null);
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

        LinearLayout settingsCard = card();
        settingsCard.addView(text("推理设置", 16, cOnSurface, true));
        TextView tempLabel = text("温度 0.7（越高越发散）", 14, cOnSurfaceVariant, false);
        tempLabel.setPadding(0, dp(12), 0, dp(4));
        settingsCard.addView(tempLabel);
        SeekBar slider = new SeekBar(this);
        slider.setMax(11); // 0.1 .. 1.2 step 0.1
        slider.setProgress(6);
        slider.getProgressDrawable().setTint(cPrimary);
        slider.getThumb().setTint(cPrimary);
        slider.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar s, int p, boolean fromUser) {
                temperature = 0.1f + p * 0.1f;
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
                styleChips(chipBtns, sizes);
            });
            chips.addView(chip);
        }
        styleChips(chipBtns, sizes);
        settingsCard.addView(chips);
        col.addView(settingsCard);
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
            views.primary.setOnClickListener(v -> switchTab(false));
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
            if (isLoaded) switchTab(false); else loadModel(file);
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
        new AlertDialog.Builder(this)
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
                            new AlertDialog.Builder(MainActivity.this)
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
                    chatContainer.removeAllViews();
                    addBubble("assistant", "模型已加载，我现在完全在你手机上运行。问我点什么吧。");
                    refreshModels();
                    updateChatStatus();
                    switchTab(false);
                } else {
                    loadedFileName = null;
                    refreshModels();
                    updateChatStatus();
                    new AlertDialog.Builder(this)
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
        new AlertDialog.Builder(this)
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

    private TextView addBubble(String role, String content) {
        boolean user = "user".equals(role);
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(user ? Gravity.END : Gravity.START);
        LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rowLp.bottomMargin = dp(10);
        row.setLayoutParams(rowLp);

        TextView tv = text(content, 16,
                user ? cOnPrimaryContainer : cOnSurface, false);
        tv.setBackground(shape(user ? cPrimaryContainer : cSurfaceContainerHigh, 18, 0));
        tv.setPadding(dp(14), dp(10), dp(14), dp(10));
        tv.setMaxWidth((int) (getResources().getDisplayMetrics().widthPixels * 0.8));
        tv.setTextIsSelectable(true);
        row.addView(tv);
        chatContainer.addView(row);
        scrollChatToBottom();
        return tv;
    }

    private void scrollChatToBottom() {
        chatScroll.post(() -> chatScroll.fullScroll(View.FOCUS_DOWN));
    }

    private void sendMessage() {
        String input = inputEdit.getText() != null
                ? inputEdit.getText().toString().trim() : "";
        if (input.isEmpty() || generating) return;
        if (loadedFileName == null) {
            toast("先下载并加载一个模型");
            switchTab(true);
            if (localModelFiles().isEmpty()) showDownloadPrompt();
            return;
        }
        inputEdit.setText("");
        addBubble("user", input);
        history.add(new String[]{"user", input});
        TextView answerView = addBubble("assistant", "思考中…");

        generating = true;
        sendBtn.setEnabled(false);
        stopBtn.setVisibility(View.VISIBLE);

        List<String> roles = new ArrayList<>(), contents = new ArrayList<>();
        roles.add("system"); contents.add(SYSTEM_PROMPT);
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
            long start = System.currentTimeMillis();
            int result;
            try {
                result = LlamaEngine.nativeGenerate(prompt, 512, temperature, 0.9f, piece -> {
                    String text = decoder.decode(piece);
                    if (!text.isEmpty()) {
                        answer.append(text);
                        String snapshot = answer.toString();
                        runOnUiThread(() -> {
                            answerView.setText(snapshot);
                            scrollChatToBottom();
                        });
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
                    answerView.setText(tokens == -4
                            ? "（上下文满了。回模型页把上下文改大并重新加载，或重新加载模型清空对话。）"
                            : "（生成出错，代码 " + tokens + "）");
                    if (!history.isEmpty()) history.remove(history.size() - 1);
                } else {
                    if (finalText.isEmpty()) finalText = "（没有生成内容）";
                    answerView.setText(finalText);
                    history.add(new String[]{"assistant", finalText});
                    chatStatusText.setText(String.format(Locale.CHINA,
                            "● %s · 本次 %d tokens · %.1f tok/s",
                            loadedFileName, tokens, tokens * 1000.0 / elapsedMs));
                }
                scrollChatToBottom();
            });
        });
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

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_SHORT).show();
    }
}
