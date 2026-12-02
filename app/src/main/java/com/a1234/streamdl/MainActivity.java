package com.a1234.streamdl;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipboardManager;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Intent;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.text.InputType;
import android.text.TextUtils;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class MainActivity extends Activity {

    private static final String TAG = "STREAMDL";

    // 视觉规范（v2 第二章）
    private static final int BG       = 0xFF16161A;
    private static final int CARD     = 0xFF1F1F23;
    private static final int ACCENT   = 0xFF4DD0C4;
    private static final int TXT      = 0xFFF2F2F5;
    private static final int TXT_DIM  = 0xFF9A9AA4;
    private static final int OK_GREEN = 0xFF4CAF7D;
    private static final int ERR_RED  = 0xFFE5646B;
    private static final int BLUE     = 0xFF5AA9FF;
    private static final int INK      = 0xFF101014;

    private static final Pattern PROGRESS = Pattern.compile("([\\d.]+)\\s*%");
    // 引擎的 tqdm 行形如 " 7.59%  268/3531 [00:00:35<07:05:27, 6.55it/s]"。
    // 某些合并模式下不带百分比，只靠分片计数兜底。
    private static final Pattern SEGPROG = Pattern.compile("(\\d+)/(\\d+)\\s*\\[");
    private static final String UA = "Mozilla/5.0 (Linux; Android 16) "
            + "AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0 Mobile Safari/537.36";
    private static final Pattern DURATION = Pattern.compile(
            "~(?:([0-9]+)h)?(?:([0-9]+)m)?([0-9]+)s");
    // 引擎对单码率播放列表会输出 "Vid Kbps" / "Vid*UNKNOWN Kbps"（无分辨率无码率），
    // 对多码率则输出 "Vid 1920x1080 | 5000 Kbps"。两种都要认。
    private static final Pattern TRACK    = Pattern.compile(
            "Vid(\\s*\\*)?\\s*(?:(\\d+)x(\\d+)\\s*\\|\\s*(\\d+)\\s*Kbps|UNKNOWN\\s*Kbps|Kbps)");

    private final ExecutorService pool = Executors.newSingleThreadExecutor();
    private final Handler ui = new Handler(Looper.getMainLooper());

    // 导航
    private View pageTasks, pageNew, pageSettings;
    private TextView tabTasks, tabNew, tabSettings;

    // 任务页
    private LinearLayout taskListBox;
    private TextView taskEmpty;
    private final List<TaskItem> tasks = new ArrayList<>();

    // 新建页
    private EditText urlInput, nameInput, refererInput, threadInput;
    private LinearLayout formatBox, qualityBox, advBox;
    private TextView advToggle, parseHint;
    private Button parseBtn, startBtn;
    private String format = "mp4";
    private String chosenRes = "best";
    private final List<int[]> parsedTracks = new ArrayList<>();
    private boolean parsedOnce = false;
    private boolean parsedForceNone = false;

    // 设置页
    private LinearLayout rowFormat, rowPath, rowThread;
    private TextView valFormat, valPath, valThread;
    private android.content.SharedPreferences prefs;
    private String cfgFormat = "mp4";
    private int cfgThreads = 16;
    private String cfgPath = "Download/STREAM-DL";

    static class TaskItem {
        String url;
        String name;
        String format;
        String res;
        volatile int progress = 0;
        volatile String status = "排队中";
        volatile int statusColor = TXT_DIM;
        volatile long bytes = 0;
        volatile long expectBytes = 0;
        volatile boolean finished = false;
        volatile boolean pollStop = false;
        volatile String logBuf = "";
        LinearLayout card;
        ProgressBar bar;
        TextView statusView, subView;
        LinearLayout outRow;
        Uri mediaUri;
        volatile boolean cancelled = false;
        volatile Process proc = null;
        TextView cancelBtn;
        boolean forceNone = false;
        int dur = 0;
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = getSharedPreferences("streamdl_cfg", MODE_PRIVATE);
        cfgFormat = prefs.getString("format", "mp4");
        cfgThreads = prefs.getInt("threads", 16);
        cfgPath = prefs.getString("path", "Download/STREAM-DL");
        format = cfgFormat;
        buildUi();

        Intent it = getIntent();
        if (it != null && it.getBooleanExtra("autorun", false)) {
            String u = it.getStringExtra("url");
            if (u != null && !u.isEmpty()) {
                urlInput.setText(u);
                switchPage(1);
                doParse();
            }
        }
    }

    // ---------------- 基础 ----------------

    private GradientDrawable round(int color, float radiusDp) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(dp(radiusDp));
        return d;
    }

    private GradientDrawable roundStroke(int color, int stroke, float radiusDp) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setStroke(dp(1), stroke);
        d.setCornerRadius(dp(radiusDp));
        return d;
    }

    private int dp(float v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }

    private LinearLayout.LayoutParams lp(int w, int h, int topMarginDp) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(w, h);
        p.topMargin = dp(topMarginDp);
        return p;
    }

    private TextView text(String s, int sizeSp, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(sizeSp);
        t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        return t;
    }

    // ---------------- 骨架 ----------------

    private void buildUi() {
        FrameLayout shell = new FrameLayout(this);
        shell.setBackgroundColor(BG);

        FrameLayout contentArea = new FrameLayout(this);
        shell.addView(contentArea, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        pageTasks = buildTasksPage();
        pageNew = buildNewPage();
        pageSettings = buildSettingsPage();

        contentArea.addView(pageTasks);
        contentArea.addView(pageNew);
        contentArea.addView(pageSettings);

        // 底部导航留白：内容区底部加 padding（在每页里做）
        LinearLayout nav = buildNav();
        FrameLayout.LayoutParams navLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        navLp.gravity = Gravity.BOTTOM;
        shell.addView(nav, navLp);

        setContentView(shell);
        switchPage(0);
    }

    private LinearLayout buildNav() {
        LinearLayout nav = new LinearLayout(this);
        nav.setOrientation(LinearLayout.HORIZONTAL);
        nav.setBackgroundColor(0xFF101014);
        nav.setPadding(dp(10), dp(8), dp(10), dp(14));
        nav.setGravity(Gravity.CENTER);

        tabTasks = navTab("任务");
        tabNew = navTab("新建");
        tabSettings = navTab("设置");

        nav.addView(tabTasks, navLp());
        nav.addView(tabNew, navLp());
        nav.addView(tabSettings, navLp());

        tabTasks.setOnClickListener(v -> switchPage(0));
        tabNew.setOnClickListener(v -> switchPage(1));
        tabSettings.setOnClickListener(v -> switchPage(2));
        return nav;
    }

    private LinearLayout.LayoutParams navLp() {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        p.leftMargin = dp(4);
        p.rightMargin = dp(4);
        return p;
    }

    private TextView navTab(String label) {
        TextView t = new TextView(this);
        t.setText(label);
        t.setTextSize(14);
        t.setGravity(Gravity.CENTER);
        t.setPadding(dp(8), dp(13), dp(8), dp(13));
        t.setTextColor(TXT_DIM);
        t.setBackground(round(0x00000000, 20));
        return t;
    }

    private void switchPage(int idx) {
        pageTasks.setVisibility(idx == 0 ? View.VISIBLE : View.GONE);
        pageNew.setVisibility(idx == 1 ? View.VISIBLE : View.GONE);
        pageSettings.setVisibility(idx == 2 ? View.VISIBLE : View.GONE);

        styleTab(tabTasks, idx == 0);
        styleTab(tabNew, idx == 1);
        styleTab(tabSettings, idx == 2);
    }

    private void styleTab(TextView t, boolean on) {
        t.setTextColor(on ? INK : TXT_DIM);
        t.setBackground(round(on ? ACCENT : 0x00000000, 20));
        t.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
    }

    // ---------------- 任务页 ----------------

    private LinearLayout buildTasksPage() {
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setBackgroundColor(BG);
        page.setPadding(dp(20), dp(28), dp(20), dp(96));

        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);

        TextView title = text("任务", 22, TXT, true);
        head.addView(title, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView newBtn = text("＋ 新建", 13, ACCENT, true);
        newBtn.setPadding(dp(14), dp(10), dp(14), dp(10));
        newBtn.setBackground(roundStroke(0x00000000, 0x554DD0C4, 18));
        newBtn.setOnClickListener(v -> switchPage(1));
        head.addView(newBtn);

        page.addView(head);

        taskEmpty = text("还没有下载任务\n点右上角「新建」开始", 13, TXT_DIM, false);
        taskEmpty.setGravity(Gravity.CENTER);
        taskEmpty.setPadding(0, dp(60), 0, dp(60));
        page.addView(taskEmpty);

        ScrollView sv = new ScrollView(this);
        taskListBox = new LinearLayout(this);
        taskListBox.setOrientation(LinearLayout.VERTICAL);
        sv.addView(taskListBox);
        page.addView(sv, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        return page;
    }

    private TaskItem newTask(String url, String name, String fmt, String res) {
        TaskItem t = new TaskItem();
        t.url = url;
        t.name = name;
        t.format = fmt;
        t.res = res;

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(round(CARD, 20));
        card.setPadding(dp(16), dp(16), dp(16), dp(14));

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);

        TextView nameView = text(name + "." + fmt, 15, TXT, true);
        nameView.setMaxLines(1);
        nameView.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
        row.addView(nameView, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView st = text("排队中", 12, TXT_DIM, false);
        row.addView(st);
        t.statusView = st;

        card.addView(row);

        ProgressBar bar = new ProgressBar(this, null,
                android.R.attr.progressBarStyleHorizontal);
        bar.setMax(100);
        bar.setProgress(0);
        card.addView(bar, lp(ViewGroup.LayoutParams.MATCH_PARENT, dp(6), 12));
        t.bar = bar;

        TextView sub = text("0%", 12, TXT_DIM, false);
        card.addView(sub, lp(ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, 8));
        t.subView = sub;

        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setGravity(Gravity.END);

        TextView cancelBtn = text("取消", 13, ERR_RED, true);
        cancelBtn.setPadding(dp(16), dp(10), dp(16), dp(10));
        cancelBtn.setOnClickListener(v -> cancelTask(t));
        actions.addView(cancelBtn);
        t.cancelBtn = cancelBtn;

        TextView logBtn = text("日志", 13, TXT_DIM, true);
        logBtn.setPadding(dp(16), dp(10), dp(16), dp(10));
        logBtn.setOnClickListener(v -> showLog(t));
        actions.addView(logBtn);

        LinearLayout outRow = new LinearLayout(this);
        outRow.setOrientation(LinearLayout.HORIZONTAL);
        outRow.setVisibility(View.GONE);

        TextView playBtn = text("播放", 13, TXT, true);
        playBtn.setPadding(dp(18), dp(10), dp(18), dp(10));
        playBtn.setBackground(round(0xFF2A2A31, 16));
        playBtn.setOnClickListener(v -> playFile(t));
        outRow.addView(playBtn);

        TextView shareBtn = text("分享", 13, TXT, true);
        shareBtn.setPadding(dp(18), dp(10), dp(18), dp(10));
        shareBtn.setBackground(round(0xFF2A2A31, 16));
        shareBtn.setOnClickListener(v -> shareFile(t));
        LinearLayout.LayoutParams sLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sLp.leftMargin = dp(8);
        outRow.addView(shareBtn, sLp);

        TextView openBtn = text("打开目录", 13, OK_GREEN, true);
        openBtn.setPadding(dp(18), dp(10), dp(18), dp(10));
        openBtn.setOnClickListener(v -> openFolder());
        LinearLayout.LayoutParams oLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        oLp.leftMargin = dp(8);
        outRow.addView(openBtn, oLp);

        actions.addView(outRow);
        t.outRow = outRow;

        card.addView(actions, lp(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, 6));

        t.card = card;

        taskListBox.addView(card, lp(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, 12));

        tasks.add(t);
        taskEmpty.setVisibility(View.GONE);
        return t;
    }

    private void updateTaskCard(TaskItem t) {
        ui.post(() -> {
            t.bar.setProgress(t.progress);
            t.statusView.setText(t.status);
            t.statusView.setTextColor(t.statusColor);
            String sizeTxt = t.bytes > 0 ? " · " + humanSize(t.bytes) : "";
            if (t.finished || t.progress > 0) {
                t.subView.setText(t.progress + "%" + sizeTxt);
            } else {
                t.subView.setText("下载中" + sizeTxt);
            }
            if (t.cancelBtn != null) {
                t.cancelBtn.setVisibility(t.finished ? View.GONE : View.VISIBLE);
            }
        });
    }

    private void cancelTask(TaskItem t) {
        if (t.finished) return;
        t.cancelled = true;
        Process p = t.proc;
        if (p != null) {
            try { p.destroyForcibly(); } catch (Throwable ignored) {}
        }
        t.status = "已取消";
        t.statusColor = TXT_DIM;
        t.finished = true;
        updateTaskCard(t);
        toast("已取消");
    }

    private void showLog(TaskItem t) {
        ScrollView sv = new ScrollView(this);
        TextView tv = new TextView(this);
        tv.setText(t.logBuf.isEmpty() ? "（暂无日志）" : t.logBuf);
        tv.setTextSize(10);
        tv.setTextColor(0xFF9A9AA4);
        tv.setTypeface(Typeface.MONOSPACE);
        tv.setTextIsSelectable(true);
        tv.setPadding(dp(14), dp(14), dp(14), dp(14));
        sv.addView(tv);

        new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_NoActionBar)
                .setTitle("运行日志")
                .setView(sv)
                .setPositiveButton("关闭", null)
                .show();
    }

    // ---------------- 新建页 ----------------

    private View buildNewPage() {
        ScrollView sv = new ScrollView(this);
        sv.setBackgroundColor(BG);
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(dp(20), dp(28), dp(20), dp(96));
        sv.addView(page);

        page.addView(text("新建下载", 22, TXT, true));

        // 链接
        TextView l1 = text("链接", 12, TXT_DIM, false);
        page.addView(l1, lp(ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, 18));

        LinearLayout urlRow = new LinearLayout(this);
        urlRow.setOrientation(LinearLayout.HORIZONTAL);
        urlRow.setGravity(Gravity.CENTER_VERTICAL);
        urlRow.setBackground(round(CARD, 16));
        urlRow.setPadding(dp(14), dp(4), dp(6), dp(4));

        urlInput = new EditText(this);
        urlInput.setHint("粘贴 m3u8 / mpd / 直链");
        urlInput.setHintTextColor(0xFF5A5A64);
        urlInput.setTextColor(TXT);
        urlInput.setTextSize(14);
        urlInput.setBackground(null);
        urlInput.setSingleLine(false);
        urlInput.setMaxLines(3);
        urlInput.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        urlRow.addView(urlInput, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView pasteBtn = text("粘贴", 13, ACCENT, true);
        pasteBtn.setPadding(dp(14), dp(12), dp(14), dp(12));
        pasteBtn.setOnClickListener(v -> doPaste());
        urlRow.addView(pasteBtn);

        page.addView(urlRow, lp(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, 8));

        // 文件名
        TextView l2 = text("文件名（自动推断，可改）", 12, TXT_DIM, false);
        page.addView(l2, lp(ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, 16));

        nameInput = new EditText(this);
        nameInput.setHint("自动从链接推断");
        nameInput.setHintTextColor(0xFF5A5A64);
        nameInput.setTextColor(TXT);
        nameInput.setTextSize(14);
        nameInput.setSingleLine(true);
        nameInput.setBackground(round(CARD, 16));
        nameInput.setPadding(dp(16), dp(14), dp(16), dp(14));
        page.addView(nameInput, lp(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, 8));

        // 输出格式
        TextView l3 = text("输出格式", 12, TXT_DIM, false);
        page.addView(l3, lp(ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, 16));

        formatBox = new LinearLayout(this);
        formatBox.setOrientation(LinearLayout.HORIZONTAL);
        HorizontalScrollView fsv = new HorizontalScrollView(this);
        fsv.setHorizontalScrollBarEnabled(false);
        fsv.addView(formatBox);
        page.addView(fsv, lp(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, 8));
        renderFormat();

        // 解析
        parseBtn = new Button(this);
        parseBtn.setText("解析画质");
        parseBtn.setAllCaps(false);
        parseBtn.setTextSize(14);
        parseBtn.setTextColor(ACCENT);
        parseBtn.setBackground(roundStroke(0x00000000, 0x554DD0C4, 24));
        page.addView(parseBtn, lp(ViewGroup.LayoutParams.MATCH_PARENT, dp(48), 20));

        parseHint = text("", 12, TXT_DIM, false);
        page.addView(parseHint, lp(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, 10));

        HorizontalScrollView qsv = new HorizontalScrollView(this);
        qsv.setHorizontalScrollBarEnabled(false);
        qualityBox = new LinearLayout(this);
        qualityBox.setOrientation(LinearLayout.HORIZONTAL);
        qsv.addView(qualityBox);
        page.addView(qsv, lp(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, 10));

        // 高级选项
        advToggle = text("▸ 高级选项", 13, TXT_DIM, true);
        advToggle.setPadding(0, dp(14), 0, dp(14));
        page.addView(advToggle);

        advBox = new LinearLayout(this);
        advBox.setOrientation(LinearLayout.VERTICAL);
        advBox.setVisibility(View.GONE);

        advBox.addView(text("并发线程（默认 16，太高容易被 CDN 限流）", 12, TXT_DIM, false));
        threadInput = new EditText(this);
        threadInput.setText("16");
        threadInput.setInputType(InputType.TYPE_CLASS_NUMBER);
        threadInput.setTextColor(TXT);
        threadInput.setTextSize(14);
        threadInput.setBackground(round(CARD, 16));
        threadInput.setPadding(dp(16), dp(14), dp(16), dp(14));
        advBox.addView(threadInput, lp(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, 8));

        advBox.addView(text("Referer（部分站点防盗链需要，留空则不发送）", 12, TXT_DIM, false),
                lp(ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT, 14));
        refererInput = new EditText(this);
        refererInput.setHint("https://example.com/");
        refererInput.setHintTextColor(0xFF5A5A64);
        refererInput.setTextColor(TXT);
        refererInput.setTextSize(14);
        refererInput.setSingleLine(true);
        refererInput.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        refererInput.setBackground(round(CARD, 16));
        refererInput.setPadding(dp(16), dp(14), dp(16), dp(14));
        advBox.addView(refererInput, lp(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, 8));

        page.addView(advBox);
        advToggle.setOnClickListener(v -> {
            boolean on = advBox.getVisibility() != View.VISIBLE;
            advBox.setVisibility(on ? View.VISIBLE : View.GONE);
            advToggle.setText(on ? "▾ 高级选项" : "▸ 高级选项");
        });

        // 开始
        startBtn = new Button(this);
        startBtn.setText("开始下载");
        startBtn.setAllCaps(false);
        startBtn.setTextSize(16);
        startBtn.setTextColor(INK);
        startBtn.setBackground(round(ACCENT, 24));
        page.addView(startBtn, lp(ViewGroup.LayoutParams.MATCH_PARENT, dp(52), 22));

        parseBtn.setOnClickListener(v -> doParse());
        startBtn.setOnClickListener(v -> doStartDownload());

        return sv;
    }

    private static final String[] FORMATS = {"mp4", "mkv", "ts", "mov", "flv", "m4a"};

    private void renderFormat() {
        formatBox.removeAllViews();
        for (String f : FORMATS) {
            boolean on = f.equals(format);
            TextView chip = text(f.toUpperCase(), 13, on ? INK : TXT, true);
            chip.setGravity(Gravity.CENTER);
            chip.setPadding(dp(20), dp(12), dp(20), dp(12));
            chip.setBackground(round(on ? ACCENT : CARD, 20));
            chip.setOnClickListener(v -> {
                format = f;
                renderFormat();
            });
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
            p.rightMargin = dp(10);
            formatBox.addView(chip, p);
        }
    }

    // ---------------- 设置页 ----------------

    private View buildSettingsPage() {
        ScrollView sv = new ScrollView(this);
        sv.setBackgroundColor(BG);
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(dp(20), dp(28), dp(20), dp(96));
        sv.addView(page);

        page.addView(text("设置", 22, TXT, true));

        rowFormat = settingRow("默认输出格式", fmtLabel(cfgFormat), this::pickFormat);
        valFormat = (TextView) rowFormat.getTag();
        page.addView(rowFormat, lp(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, 20));

        rowPath = settingRow("保存位置", cfgPath, this::pickPath);
        valPath = (TextView) rowPath.getTag();
        page.addView(rowPath, lp(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, 12));

        rowThread = settingRow("并发线程", String.valueOf(cfgThreads), this::pickThreads);
        valThread = (TextView) rowThread.getTag();
        page.addView(rowThread, lp(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, 12));

        TextView about = text("关于", 12, TXT_DIM, true);
        page.addView(about, lp(ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, 28));

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(round(CARD, 20));
        card.setPadding(dp(16), dp(16), dp(16), dp(16));
        card.addView(text("流影解析", 16, TXT, true));
        card.addView(text("STREAM-DL · 版本 0.6.4", 13, TXT_DIM, false),
                lp(ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT, 6));
        card.addView(text("引擎 N_m3u8DL-RE 0.6.0 · ffmpeg 9.1 · OpenSSL 1.1.1w",
                12, TXT_DIM, false), lp(ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, 4));
        card.addView(text("全部引擎内置，不依赖 Termux / GMS",
                12, TXT_DIM, false), lp(ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, 4));
        page.addView(card, lp(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, 8));

        return sv;
    }

    private String fmtLabel(String f) {
        if ("mkv".equals(f)) return "MKV";
        if ("ts".equals(f)) return "TS";
        if ("mov".equals(f)) return "MOV";
        if ("flv".equals(f)) return "FLV";
        if ("m4a".equals(f)) return "M4A（仅音频）";
        return "MP4";
    }

    private LinearLayout settingRow(String k, String v, Runnable onClick) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setBackground(round(CARD, 16));
        row.setPadding(dp(16), dp(16), dp(16), dp(16));

        row.addView(text(k, 14, TXT, false), new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView valView = text(v, 13, TXT_DIM, false);
        valView.setMaxLines(1);
        valView.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        row.addView(valView);

        TextView arrow = text("›", 18, 0xFF5A5A64, false);
        LinearLayout.LayoutParams aLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        aLp.leftMargin = dp(8);
        row.addView(arrow, aLp);

        row.setTag(valView);
        row.setOnClickListener(v1 -> onClick.run());
        return row;
    }

    private void pickFormat() {
        final String[] vals = FORMATS;
        final String[] labels = new String[vals.length];
        for (int i = 0; i < vals.length; i++) {
            labels[i] = "m4a".equals(vals[i]) ? "M4A（仅音频）" : vals[i].toUpperCase(Locale.ROOT);
        }
        int cur = 0;
        for (int i = 0; i < vals.length; i++) if (vals[i].equals(cfgFormat)) cur = i;
        new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_NoActionBar)
                .setTitle("默认输出格式")
                .setSingleChoiceItems(labels, cur, (d, which) -> {
                    cfgFormat = vals[which];
                    prefs.edit().putString("format", cfgFormat).apply();
                    format = cfgFormat;
                    if (valFormat != null) valFormat.setText(fmtLabel(cfgFormat));
                    renderFormat();
                    d.dismiss();
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void pickThreads() {
        final int[] vals = {4, 8, 16, 32};
        final String[] labels = {"4", "8", "16", "32"};
        int cur = 2;
        for (int i = 0; i < vals.length; i++) if (vals[i] == cfgThreads) cur = i;
        new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_NoActionBar)
                .setTitle("并发线程")
                .setSingleChoiceItems(labels, cur, (d, which) -> {
                    cfgThreads = vals[which];
                    prefs.edit().putInt("threads", cfgThreads).apply();
                    if (valThread != null) valThread.setText(String.valueOf(cfgThreads));
                    d.dismiss();
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void pickPath() {
        final String[] vals = {"Download/STREAM-DL", "Download",
                "Movies/STREAM-DL", "Movies"};
        final String[] labels = {"下载 / STREAM-DL（默认）", "下载（根目录）",
                "电影 / STREAM-DL", "电影（根目录）"};
        int cur = -1;
        for (int i = 0; i < vals.length; i++) if (vals[i].equals(cfgPath)) cur = i;
        new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_NoActionBar)
                .setTitle("保存位置")
                .setSingleChoiceItems(labels, cur, (d, which) -> {
                    cfgPath = vals[which];
                    prefs.edit().putString("path", cfgPath).apply();
                    if (valPath != null) valPath.setText(cfgPath);
                    d.dismiss();
                })
                .setNeutralButton("自定义", (d, w) -> showPathInput())
                .setNegativeButton("取消", null)
                .show();
    }

    private void showPathInput() {
        final EditText et = new EditText(this);
        et.setHint("Download/STREAM-DL");
        et.setText(cfgPath);
        et.setSingleLine(true);
        et.setInputType(InputType.TYPE_CLASS_TEXT);
        new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_NoActionBar)
                .setTitle("自定义保存位置")
                .setMessage("相对内部存储根目录，须以 Download / Movies / Music / Pictures / DCIM / Documents 开头")
                .setView(et)
                .setPositiveButton("保存", (d, w) -> {
                    String s = et.getText().toString().trim();
                    if (s.isEmpty()) return;
                    s = s.replaceAll("^/+", "").replaceAll("/+$", "");
                    cfgPath = s;
                    prefs.edit().putString("path", cfgPath).apply();
                    if (valPath != null) valPath.setText(cfgPath);
                })
                .setNegativeButton("取消", null)
                .show();
    }

    // ---------------- 逻辑 ----------------

    private void doPaste() {
        try {
            ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            if (cm != null && cm.hasPrimaryClip() && cm.getPrimaryClip().getItemCount() > 0) {
                CharSequence cs = cm.getPrimaryClip().getItemAt(0).coerceToText(this);
                if (cs != null && cs.length() > 0) {
                    urlInput.setText(cs.toString().trim());
                    if (TextUtils.isEmpty(nameInput.getText())) {
                        nameInput.setText(guessName(cs.toString().trim()));
                    }
                    toast("已粘贴");
                    return;
                }
            }
            toast("剪贴板是空的");
        } catch (Throwable t) {
            toast("粘贴失败: " + t.getMessage());
        }
    }

    private String guessName(String url) {
        try {
            String path = url;
            int q = path.indexOf('?');
            if (q > 0) path = path.substring(0, q);
            int hash = path.indexOf('#');
            if (hash > 0) path = path.substring(0, hash);
            String last = path.substring(path.lastIndexOf('/') + 1);
            int dot = last.lastIndexOf('.');
            if (dot > 0) last = last.substring(0, dot);
            if (last.length() < 2) return "";
            if (last.length() > 60) last = last.substring(0, 60);
            return last.replaceAll("[\\\\/:*?\"<>|]", "_");
        } catch (Throwable t) {
            return "";
        }
    }

    private String enginePath() {
        return getApplicationInfo().nativeLibraryDir + "/libnm3u8dlre.so";
    }

    private String ffmpegPath() {
        return getApplicationInfo().nativeLibraryDir + "/libffmpeg.so";
    }

    private ProcessBuilder baseBuilder(List<String> args) {
        ProcessBuilder pb = new ProcessBuilder(args);
        pb.redirectErrorStream(true);
        Map<String, String> env = pb.environment();
        env.put("HOME", getFilesDir().getAbsolutePath());
        File tmp = new File(getCacheDir(), "tmp");
        if (!tmp.exists()) tmp.mkdirs();
        env.put("TMPDIR", tmp.getAbsolutePath());
        env.put("LD_LIBRARY_PATH", getApplicationInfo().nativeLibraryDir);
        return pb;
    }

    private void doParse() {
        String url = urlInput.getText().toString().trim();
        if (TextUtils.isEmpty(url)) {
            toast("先贴个链接");
            return;
        }
        if (!url.startsWith("http://") && !url.startsWith("https://")) {
            toast("链接要以 http 开头");
            return;
        }

        parsedTracks.clear();
        qualityBox.removeAllViews();
        parseHint.setText("正在解析…");
        parseHint.setTextColor(TXT_DIM);
        parseBtn.setEnabled(false);
        parsedOnce = false;
        parsedForceNone = false;

        if (TextUtils.isEmpty(nameInput.getText())) {
            String g = guessName(url);
            if (!g.isEmpty()) nameInput.setText(g);
        }

        pool.execute(() -> {
            try {
                ParseOutcome po = runParseOnce(false);
                // 引擎碰到 #EXT-X-KEY:METHOD=NONE 会报 "Failed to get KEY" 并进入
                // binary merge 慢路径。此时即便已经解析出流，也用强制 NONE 重跑一次，
                // 拿到干净的解析结果 + 正确的下载参数。
                if (po.log.contains("nrecognized encryption")
                        || po.log.contains("Failed to get KEY")) {
                    Log.i(TAG, "retry parse with --custom-hls-method NONE");
                    ParseOutcome po2 = runParseOnce(true);
                    if (!po2.tracks.isEmpty() || po.tracks.isEmpty()) po = po2;
                }
                final List<int[]> result = po.tracks;
                final boolean forceNone = po.forceNone;
                ui.post(() -> {
                    parseBtn.setEnabled(true);
                    if (result.isEmpty()) {
                        parseHint.setText("没解析出视频流。这个链接可能不是播放列表（m3u8/mpd），"
                                + "而是单个分片或直链文件");
                        parseHint.setTextColor(ERR_RED);
                        return;
                    }
                    parsedTracks.addAll(result);
                    parsedOnce = true;
                    parsedForceNone = forceNone;
                    renderTracks();
                    parseHint.setText("解析到 " + result.size() + " 档，已默认选最高");
                    parseHint.setTextColor(OK_GREEN);
                });
            } catch (Throwable t) {
                Log.e(TAG, "parse fail", t);
                ui.post(() -> {
                    parseBtn.setEnabled(true);
                    parseHint.setText("解析失败: " + t.getMessage());
                    parseHint.setTextColor(ERR_RED);
                });
            }
        });
    }

    private static class ParseOutcome {
        final List<int[]> tracks = new ArrayList<>();
        String log = "";
        int dur = 0;
        boolean forceNone = false;
    }

    /** 跑一次 --skip-download。forceNone=true 时强制按不加密解析，
     *  绕开引擎对 #EXT-X-KEY:METHOD=NONE 的 null 引用 bug。 */
    private ParseOutcome runParseOnce(boolean forceNone) throws Exception {
        String url = urlInput.getText().toString().trim();
        ParseOutcome out = new ParseOutcome();

        List<String> args = new ArrayList<>();
        args.add(enginePath());
        args.add(url);
        args.add("--skip-download");
        args.add("--auto-select");
        args.add("--no-log");
        File probeDir = new File(getCacheDir(), "probe");
        probeDir.mkdirs();
        args.add("--save-dir"); args.add(probeDir.getAbsolutePath());
        args.add("--save-name"); args.add("probe");
        args.add("--ffmpeg-binary-path"); args.add(ffmpegPath());
        if (forceNone) {
            args.add("--custom-hls-method"); args.add("NONE");
        }

        String ref = refererInput.getText() == null
                ? "" : refererInput.getText().toString().trim();
        if (!ref.isEmpty()) {
            args.add("--header"); args.add("Referer: " + ref);
        }

        ProcessBuilder pb = baseBuilder(args);
        pb.directory(probeDir);
        Process p = pb.start();

        StringBuilder all = new StringBuilder();
        BufferedReader r = new BufferedReader(
                new InputStreamReader(p.getInputStream(), "UTF-8"), 65536);
        StringBuilder seg = new StringBuilder();
        int ch;
        while ((ch = r.read()) != -1) {
            if (ch == '\n' || ch == '\r') {
                if (seg.length() > 0) {
                    all.append(seg).append('\n');
                    seg.setLength(0);
                }
            } else if (seg.length() < 8192) {
                seg.append((char) ch);
            }
        }
        if (seg.length() > 0) all.append(seg).append('\n');

        int code = p.waitFor();
        out.log = all.toString();

        Matcher gd = DURATION.matcher(out.log);
        if (gd.find()) {
            int h = gd.group(1) == null ? 0 : Integer.parseInt(gd.group(1));
            int mi = gd.group(2) == null ? 0 : Integer.parseInt(gd.group(2));
            int s = Integer.parseInt(gd.group(3));
            out.dur = h * 3600 + mi * 60 + s;
        }
        Log.i(TAG, "parse exit=" + code + " dur=" + out.dur + " forceNone=" + forceNone);

        Matcher m = TRACK.matcher(out.log);
        while (m.find()) {
            int w = m.group(2) == null ? 0 : Integer.parseInt(m.group(2));
            int h = m.group(3) == null ? 0 : Integer.parseInt(m.group(3));
            int kbps = m.group(4) == null ? 0 : Integer.parseInt(m.group(4));
            boolean dup = false;
            for (int[] t : out.tracks) if (t[0] == w && t[1] == h) dup = true;
            if (!dup) {
                out.tracks.add(new int[]{w, h, kbps, out.dur});
                Log.i(TAG, "track " + w + "x" + h + " kbps=" + kbps + " dur=" + out.dur);
            }
        }
        Log.i(TAG, "tracks=" + out.tracks.size());
        out.forceNone = forceNone;
        return out;
    }

    /** 码率未知时，用 m3u8 首个分片的实际大小反推总量，给进度条一个基准。 */
    private long estimateBytes(String url, int totalDur) {
        if (totalDur <= 0) return 0;
        HttpURLConnection c = null, sc = null;
        try {
            c = (HttpURLConnection) new URL(url).openConnection();
            c.setConnectTimeout(8000);
            c.setReadTimeout(8000);
            c.setRequestProperty("User-Agent", UA);
            BufferedReader r = new BufferedReader(
                    new InputStreamReader(c.getInputStream(), "UTF-8"));
            String firstSeg = null;
            double segDur = 0;
            String line;
            int n = 0;
            while ((line = r.readLine()) != null && n++ < 400) {
                line = line.trim();
                if (line.startsWith("#EXTINF:")) {
                    try {
                        segDur = Double.parseDouble(line.substring(8).split(",")[0]);
                    } catch (Throwable ignored) {}
                } else if (!line.isEmpty() && !line.startsWith("#")) {
                    firstSeg = line;
                    break;
                }
            }
            r.close();
            if (firstSeg == null || segDur <= 0) return 0;

            URL base = new URL(url);
            URL segUrl = firstSeg.startsWith("http") ? new URL(firstSeg)
                    : new URL(base.getProtocol(), base.getHost(), base.getPort(), firstSeg);
            sc = (HttpURLConnection) segUrl.openConnection();
            sc.setRequestMethod("HEAD");
            sc.setConnectTimeout(8000);
            sc.setReadTimeout(8000);
            sc.setRequestProperty("User-Agent", UA);
            long len = sc.getContentLengthLong();
            if (len <= 0) return 0;
            long est = (long) (len / segDur * totalDur);
            Log.i(TAG, "estimate segLen=" + len + " segDur=" + segDur
                    + " totalDur=" + totalDur + " -> " + est);
            return est;
        } catch (Throwable t) {
            Log.w(TAG, "estimate fail", t);
            return 0;
        } finally {
            if (c != null) c.disconnect();
            if (sc != null) sc.disconnect();
        }
    }

    private void renderTracks() {
        qualityBox.removeAllViews();
        parsedTracks.sort((a, b) -> Integer.compare(b[1], a[1]));
        for (int i = 0; i < parsedTracks.size(); i++) {
            int[] t = parsedTracks.get(i);
            int w = t[0], h = t[1], kbps = t[2];
            boolean known = w > 0 && h > 0;

            String tag = !known ? "未知画质"
                    : h >= 2160 ? "4K" : h >= 1440 ? "2K" : h + "p";
            String label = known
                    ? tag + "  " + String.format("%.1f", kbps / 1000.0) + " Mbps"
                    : tag + (kbps > 0 ? "  " + String.format("%.1f", kbps / 1000.0) + " Mbps" : "");

            TextView chip = text(label, 13, i == 0 ? INK : TXT, true);
            chip.setGravity(Gravity.CENTER);
            chip.setPadding(dp(18), dp(12), dp(18), dp(12));
            chip.setBackground(round(i == 0 ? ACCENT : CARD, 20));

            final int[] track = t;
            final TextView self = chip;
            final String thisLabel = label;
            chip.setOnClickListener(v -> {
                chosenRes = track[0] > 0 && track[1] > 0
                        ? track[0] + "x" + track[1] : "best";
                for (int j = 0; j < qualityBox.getChildCount(); j++) {
                    TextView c = (TextView) qualityBox.getChildAt(j);
                    boolean on = c == self;
                    c.setTextColor(on ? INK : TXT);
                    c.setBackground(round(on ? ACCENT : CARD, 20));
                }
                parseHint.setText("已选 " + thisLabel);
                parseHint.setTextColor(TXT);
            });

            if (i == 0) chosenRes = known ? w + "x" + h : "best";

            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
            p.rightMargin = dp(10);
            qualityBox.addView(chip, p);
        }
    }

    private void doStartDownload() {
        String url = urlInput.getText().toString().trim();
        if (TextUtils.isEmpty(url)) {
            toast("先贴个链接");
            return;
        }
        if (!url.startsWith("http")) {
            toast("链接要以 http 开头");
            return;
        }
        String name = nameInput.getText().toString().trim();
        if (TextUtils.isEmpty(name)) name = guessName(url);
        if (TextUtils.isEmpty(name)) name = "STREAM-DL-" + System.currentTimeMillis();

        TaskItem t = newTask(url, name, format,
                parsedOnce ? chosenRes : "best");
        t.forceNone = parsedForceNone;
        if (parsedOnce && !parsedTracks.isEmpty()) {
            int[] pick = parsedTracks.get(0);
            for (int[] pt : parsedTracks) {
                if ((pt[0] + "x" + pt[1]).equals(chosenRes)) { pick = pt; break; }
            }
            if (pick.length > 3 && pick[3] > 0) {
                t.dur = pick[3];
                if (pick[2] > 0) {
                    t.expectBytes = (long) pick[2] * 1000L / 8L * pick[3];
                    Log.i(TAG, "expect=" + t.expectBytes + " for " + chosenRes);
                }
            }
        }
        switchPage(0);

        final TaskItem task = t;
        pool.execute(() -> runDownload(task));
    }

    private void runDownload(TaskItem t) {
        ui.post(() -> {
            t.status = "下载中";
            t.statusColor = BLUE;
            updateTaskCard(t);
        });

        File outDir = outDir();
        String outName = t.name.replaceAll("[\\\\/:*?\"<>|]", "_");
        if (outName.length() > 80) outName = outName.substring(0, 80);

        if (t.expectBytes <= 0 && t.dur > 0) {
            long est = estimateBytes(t.url, t.dur);
            if (est > 0) t.expectBytes = est;
        }

        try {
            List<String> args = new ArrayList<>();
            args.add(enginePath());
            args.add(t.url);
            if ("best".equals(t.res)) {
                args.add("--auto-select");
            } else {
                args.add("-sv"); args.add("res=" + t.res + ":for=best");
                args.add("-sa"); args.add("best");
            }
            args.add("--ffmpeg-binary-path"); args.add(ffmpegPath());
            // 引擎只认 mp4 / mkv / ts。mov / flv / m4a 先按 mp4 下，落地后再用 ffmpeg 转容器。
            String engineFmt = ("mov".equals(t.format) || "flv".equals(t.format)
                    || "m4a".equals(t.format)) ? "mp4" : t.format;
            args.add("-M"); args.add("format=" + engineFmt);
            args.add("--save-dir"); args.add(outDir.getAbsolutePath());
            args.add("--save-name"); args.add(outName);
            args.add("--tmp-dir"); args.add(tmpDir().getAbsolutePath());
            args.add("--thread-count"); args.add(threadArg());
            args.add("--download-retry-count"); args.add("3");
            args.add("--no-log");
            if (t.forceNone) {
                args.add("--custom-hls-method"); args.add("NONE");
            }

            String ref = refererInput.getText() == null
                    ? "" : refererInput.getText().toString().trim();
            if (!ref.isEmpty()) {
                args.add("--header"); args.add("Referer: " + ref);
            }

            ProcessBuilder pb = baseBuilder(args);
            pb.directory(outDir);
            clearDir(tmpDir());
            Process p = pb.start();
            t.proc = p;
            startSizePoller(t, outDir, outName);

            StringBuilder logAll = new StringBuilder();
            BufferedReader r = new BufferedReader(
                    new InputStreamReader(p.getInputStream(), "UTF-8"), 65536);
            int lastPct = -1;
            String lastName = outName;
            StringBuilder seg = new StringBuilder();
            int ch;
            while (!t.cancelled && (ch = r.read()) != -1) {
                if (ch != '\n' && ch != '\r') {
                    if (seg.length() < 8192) seg.append((char) ch);
                    continue;
                }
                if (seg.length() == 0) continue;
                String clean = stripAnsi(seg.toString());
                seg.setLength(0);
                Matcher pm = clean.length() < 240 ? PROGRESS.matcher(clean) : null;
                if (pm != null && pm.find()) {
                    try {
                        int ip = (int) Math.min(100, Math.max(0, Double.parseDouble(pm.group(1))));
                        t.progress = ip;
                        if (ip != lastPct) {
                            lastPct = ip;
                            updateTaskCard(t);
                        }
                    } catch (Throwable ignored) {}
                } else if (clean.length() < 240
                        && (pm = SEGPROG.matcher(clean)).find()) {
                    try {
                        int done = Integer.parseInt(pm.group(1));
                        int total = Integer.parseInt(pm.group(2));
                        if (total > 0) {
                            int ip = (int) Math.min(99, done * 100L / total);
                            t.progress = ip;
                            if (ip != lastPct) {
                                lastPct = ip;
                                updateTaskCard(t);
                            }
                        }
                    } catch (Throwable ignored) {}
                } else if (!clean.trim().isEmpty()) {
                    appendLog(logAll, clean);
                    t.logBuf = logAll.toString();
                    Matcher sm = Pattern.compile("Save Name:\\s*(\\S+)").matcher(clean);
                    if (sm.find()) lastName = sm.group(1);
                }
            }
            if (seg.length() > 0) appendLog(logAll, stripAnsi(seg.toString()));
            int code;
            try {
                code = p.waitFor();
            } catch (Throwable e) {
                code = -1;
            }
            logAll.append("退出码: ").append(code).append("\n");
            t.logBuf = logAll.toString();

            if (t.cancelled) {
                t.status = "已取消";
                t.statusColor = TXT_DIM;
                t.finished = true;
                updateTaskCard(t);
                return;
            }

            File produced = findOutput(outDir, lastName, outName);
            if (code == 0 && produced != null && produced.length() > 0) {
                t.status = "封装中";
                t.statusColor = TXT_DIM;
                updateTaskCard(t);

                // 引擎输出的 fMP4 既不带音轨也不写时长，这里用 ffmpeg 重新封装一次
                File muxed = remuxIfNeeded(outDir, lastName, produced, logAll);
                File converted = convertTo(outDir, muxed, t.format, logAll);
                t.logBuf = logAll.toString();

                Uri exported = exportToDownloads(converted, outName + "." + t.format);
                t.mediaUri = exported;

                t.progress = 100;
                t.bytes = converted.length();
                t.status = "已完成";
                t.statusColor = OK_GREEN;
                t.finished = true;
                ui.post(() -> {
                    t.bar.setProgress(100);
                    t.statusView.setText(t.status);
                    t.statusView.setTextColor(t.statusColor);
                    t.subView.setText("100% · " + humanSize(t.bytes)
                            + (exported != null ? " · 已保存到 " + cfgPath : ""));
                    t.outRow.setVisibility(View.VISIBLE);
                    if (t.cancelBtn != null) t.cancelBtn.setVisibility(View.GONE);
                });
            } else {
                t.status = "失败(" + code + ")";
                t.statusColor = ERR_RED;
                t.finished = true;
                updateTaskCard(t);
            }
        } catch (Throwable e) {
            if (t.cancelled) {
                t.status = "已取消";
                t.statusColor = TXT_DIM;
                t.finished = true;
                updateTaskCard(t);
                return;
            }
            Log.e(TAG, "download fail", e);
            t.status = "异常";
            t.statusColor = ERR_RED;
            t.finished = true;
            updateTaskCard(t);
        }
    }

    private String threadArg() {
        try {
            String s = threadInput == null ? "" : threadInput.getText().toString().trim();
            if (!s.isEmpty()) {
                int n = Integer.parseInt(s);
                if (n >= 1 && n <= 64) return String.valueOf(n);
            }
        } catch (Throwable ignored) {}
        return String.valueOf(cfgThreads);
    }

    private void startSizePoller(TaskItem t, File outDir, String baseName) {
        final long total = t.expectBytes;
        Thread th = new Thread(() -> {
            long lastShown = -1;
            while (!t.pollStop && !t.finished && !t.cancelled) {
                long sz = progressBytes(outDir, baseName);
                if (sz > 0) {
                    t.bytes = sz;
                    int oldP = t.progress;
                    int p = total > 0 ? (int) Math.min(97, sz * 100 / total) : oldP;
                    if (p > oldP) t.progress = p;
                    if (t.progress != oldP || sz - lastShown > 1024 * 1024 || lastShown < 0) {
                        lastShown = sz;
                        updateTaskCard(t);
                    }
                }
                try {
                    Thread.sleep(700);
                } catch (Throwable ignored) {
                    return;
                }
            }
        }, "size-poll");
        th.setDaemon(true);
        th.start();
    }

    private long progressBytes(File outDir, String baseName) {
        long sum = dirSize(tmpDir());
        File[] fs = outDir == null ? null : outDir.listFiles();
        if (fs != null) {
            for (File f : fs) {
                if (f.isFile() && f.getName().startsWith(baseName)) sum += f.length();
            }
        }
        return sum;
    }

    private long dirSize(File d) {
        long sum = 0;
        File[] fs = d == null ? null : d.listFiles();
        if (fs == null) return 0;
        for (File f : fs) sum += f.isDirectory() ? dirSize(f) : f.length();
        return sum;
    }

    private void clearDir(File d) {
        File[] fs = d == null ? null : d.listFiles();
        if (fs == null) return;
        for (File f : fs) {
            if (f.isDirectory()) clearDir(f);
            try { f.delete(); } catch (Throwable ignored) {}
        }
    }

    private File tmpDir() {
        File d = new File(getCacheDir(), "tmp");
        if (!d.exists()) d.mkdirs();
        return d;
    }

    private File outDir() {
        File d = getExternalFilesDir("dl");
        if (d == null) d = new File(getFilesDir(), "dl");
        if (!d.exists()) d.mkdirs();
        return d;
    }

    private File findOutput(File dir, String... names) {
        for (String n : names) {
            if (n == null) continue;
            for (String ext : new String[]{".mp4", ".mkv", ".ts"}) {
                File f = new File(dir, n + ext);
                if (f.exists() && f.length() > 0) return f;
            }
        }
        File[] all = dir.listFiles();
        if (all != null) {
            File best = null;
            for (File f : all) {
                String fn = f.getName().toLowerCase();
                if (!(fn.endsWith(".mp4") || fn.endsWith(".mkv") || fn.endsWith(".ts"))) continue;
                if (best == null || f.lastModified() > best.lastModified()) best = f;
            }
            return best;
        }
        return null;
    }

    /** 引擎把音视频分开下（xxx.mp4 + xxx.en-US.m4a），且输出是 fMP4 无时长。
     *  这里用 ffmpeg 重新封装：合并音轨、写正确时长、moov 前置。 */
    private File remuxIfNeeded(File dir, String base, File video, StringBuilder logAll) {
        File audio = null;
        File[] all = dir.listFiles();
        if (all != null) {
            for (File f : all) {
                String n = f.getName();
                if (n.equals(video.getName()) || !n.startsWith(base)) continue;
                String l = n.toLowerCase();
                if (l.endsWith(".m4a") || l.endsWith(".aac") || l.endsWith(".mp3")) {
                    if (audio == null || f.length() > audio.length()) audio = f;
                }
            }
        }
        if (audio == null) {
            appendLog(logAll, "[mux] 未发现独立音频，保持原封装");
            return video;
        }
        appendLog(logAll, "[mux] 检测到分离音频: " + audio.getName()
                + " (" + humanSize(audio.length()) + ")，开始重新封装");

        File out = new File(dir, base + ".final." + (video.getName().endsWith(".mkv") ? "mkv"
                : video.getName().endsWith(".ts") ? "ts" : "mp4"));
        if (out.exists()) out.delete();

        List<String> args = new ArrayList<>();
        args.add(ffmpegPath());
        args.add("-hide_banner");
        args.add("-y");
        args.add("-i"); args.add(video.getAbsolutePath());
        args.add("-i"); args.add(audio.getAbsolutePath());
        args.add("-c"); args.add("copy");
        args.add("-map"); args.add("0:v:0");
        args.add("-map"); args.add("1:a:0");
        args.add("-strict"); args.add("unofficial");
        // faststart 只对 mp4/mov 有意义，mkv/ts 加了会失败
        String lower = out.getName().toLowerCase();
        if (lower.endsWith(".mp4") || lower.endsWith(".m4v")) {
            args.add("-movflags"); args.add("+faststart");
        }
        args.add(out.getAbsolutePath());

        try {
            ProcessBuilder pb = baseBuilder(args);
            pb.directory(dir);
            Process p = pb.start();
            BufferedReader r = new BufferedReader(
                    new InputStreamReader(p.getInputStream(), "UTF-8"), 8192);
            StringBuilder tail = new StringBuilder();
            int ch;
            while ((ch = r.read()) != -1) {
                if (tail.length() > 4000) tail.setLength(0);
                tail.append((char) ch);
            }
            int c = p.waitFor();
            if (c == 0 && out.exists() && out.length() > 0) {
                appendLog(logAll, "[mux] 成功: " + out.getName() + " " + humanSize(out.length()));
                try { video.delete(); } catch (Throwable ignored) {}
                try { audio.delete(); } catch (Throwable ignored) {}
                return out;
            }
            appendLog(logAll, "[mux] 失败，退出码 " + c + "\n" + tail);
        } catch (Throwable e) {
            appendLog(logAll, "[mux] 异常: " + e);
        }
        return video;
    }

    /** 把 mp4 容器换成目标容器。全程 -c copy，不重新编码，所以只换壳不损画质。
     *  mov / flv 直接换封装；m4a 只抽音频轨。 */
    private File convertTo(File dir, File src, String target, StringBuilder logAll) {
        String want = target == null ? "mp4" : target.toLowerCase(Locale.ROOT);
        String name = src.getName().toLowerCase(Locale.ROOT);
        boolean already;
        if ("m4a".equals(want)) already = name.endsWith(".m4a") || name.endsWith(".aac");
        else already = name.endsWith("." + want);
        if (already) return src;

        File out = new File(dir, src.getName().replaceAll("\\.[^.]+$", "") + ".conv." + want);
        if (out.exists()) out.delete();

        List<String> args = new ArrayList<>();
        args.add(ffmpegPath());
        args.add("-hide_banner");
        args.add("-y");
        args.add("-i"); args.add(src.getAbsolutePath());
        args.add("-c"); args.add("copy");
        if ("m4a".equals(want)) {
            args.add("-vn");
            args.add("-map"); args.add("0:a:0");
        } else {
            args.add("-map"); args.add("0");
            if ("mp4".equals(want) || "mov".equals(want)) {
                args.add("-movflags"); args.add("+faststart");
            }
            if ("flv".equals(want)) {
                args.add("-flvflags"); args.add("no_duration_filesize");
            }
        }
        args.add(out.getAbsolutePath());

        appendLog(logAll, "[conv] " + src.getName() + " -> " + out.getName());
        try {
            ProcessBuilder pb = baseBuilder(args);
            pb.directory(dir);
            Process p = pb.start();
            BufferedReader r = new BufferedReader(
                    new InputStreamReader(p.getInputStream(), "UTF-8"), 8192);
            StringBuilder tail = new StringBuilder();
            int ch;
            while ((ch = r.read()) != -1) {
                if (tail.length() > 4000) tail.setLength(0);
                tail.append((char) ch);
            }
            int c = p.waitFor();
            if (c == 0 && out.exists() && out.length() > 0) {
                appendLog(logAll, "[conv] 成功 " + humanSize(out.length()));
                try { src.delete(); } catch (Throwable ignored) {}
                return out;
            }
            appendLog(logAll, "[conv] 失败，退出码 " + c + "\n" + tail);
        } catch (Throwable e) {
            appendLog(logAll, "[conv] 异常: " + e);
        }
        return src;
    }

    private Uri exportToDownloads(File src, String displayName) {
        try {
            ContentResolver cr = getContentResolver();
            ContentValues cv = new ContentValues();
            String mime = src.getName().endsWith(".mkv") ? "video/x-matroska"
                    : src.getName().endsWith(".ts") ? "video/mp2t"
                    : src.getName().endsWith(".mov") ? "video/quicktime"
                    : src.getName().endsWith(".flv") ? "video/x-flv"
                    : src.getName().endsWith(".m4a") ? "audio/mp4"
                    : "video/mp4";
            cv.put(MediaStore.MediaColumns.DISPLAY_NAME, displayName);
            cv.put(MediaStore.MediaColumns.MIME_TYPE, mime);
            cv.put(MediaStore.MediaColumns.RELATIVE_PATH, cfgPath);
            Uri uri = cr.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv);
            if (uri == null) return null;
            try (OutputStream os = cr.openOutputStream(uri);
                 InputStream is = new FileInputStream(src)) {
                if (os == null) return null;
                byte[] buf = new byte[1 << 16];
                int n;
                while ((n = is.read(buf)) > 0) os.write(buf, 0, n);
            }
            prefs.edit().putString("last_uri", uri.toString())
                    .putString("last_mime", mime).apply();
            return uri;
        } catch (Throwable t) {
            Log.e(TAG, "export fail", t);
            return null;
        }
    }

    private String mimeOf(TaskItem t) {
        if (t.mediaUri != null) {
            String s = t.mediaUri.toString();
            // MediaStore 里存的 MIME 由 content resolver 决定，这里按格式兜底
            if ("mkv".equals(t.format)) return "video/x-matroska";
            if ("ts".equals(t.format)) return "video/mp2t";
        }
        return "video/mp4";
    }

    /** 播放：交给系统挑播放器 */
    private void playFile(TaskItem t) {
        try {
            Intent i = new Intent(Intent.ACTION_VIEW);
            if (t.mediaUri != null) i.setDataAndType(t.mediaUri, mimeOf(t));
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(Intent.createChooser(i, "选择播放器"));
        } catch (Throwable e) {
            toast("没有可用的播放器");
        }
    }

    /** 分享：LocalSend / QQ / 微信 / 网盘都会出现在这里 */
    private void shareFile(TaskItem t) {
        try {
            Intent i = new Intent(Intent.ACTION_SEND);
            i.setType(mimeOf(t));
            if (t.mediaUri != null) i.putExtra(Intent.EXTRA_STREAM, t.mediaUri);
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(Intent.createChooser(i, "分享到"));
        } catch (Throwable e) {
            toast("没有可用的分享目标");
        }
    }

    private void openFolder() {
        // 关键：用「文件」而不是「目录」去触发系统原生打开方式。
        // 目录 MIME 只有系统文件管理器注册，MT 管理器这类只声明 */*，
        // 换成具体文件类型后系统 chooser 才能把 MT、播放器、文件管理器都列出来。
        Uri target = null;
        String mime = null;
        for (int i = tasks.size() - 1; i >= 0; i--) {
            TaskItem t = tasks.get(i);
            if (t.mediaUri != null) {
                target = t.mediaUri;
                mime = mimeOf(t);
                break;
            }
        }
        if (target == null && prefs != null) {
            String s = prefs.getString("last_uri", "");
            if (!TextUtils.isEmpty(s)) {
                target = Uri.parse(s);
                mime = prefs.getString("last_mime", "video/mp4");
            }
        }

        if (target != null) {
            try {
                // 用 */* 交给系统：MT 管理器、各类网盘、压缩软件都只声明 */*，
                // 指定具体 mime 会把它们过滤掉，列表里就只剩系统文件管理器
                Intent i = new Intent(Intent.ACTION_VIEW);
                i.setDataAndType(target, "*/*");
                i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                        | Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(Intent.createChooser(i, "用其他应用打开"));
                return;
            } catch (Throwable ignored) {}
        }

        // 还没有下载记录：退化成打开文件夹
        try {
            Uri dir = Uri.parse(
                    "content://com.android.externalstorage.documents/document/primary%3A"
                            + Uri.encode(cfgPath));
            Intent i = new Intent(Intent.ACTION_VIEW);
            i.setDataAndType(dir, "vnd.android.document/directory");
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                    | Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(Intent.createChooser(i, "打开文件夹"));
        } catch (Throwable e) {
            try {
                android.content.ClipboardManager cm =
                        (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                cm.setPrimaryClip(android.content.ClipData.newPlainText(
                        "path", "/storage/emulated/0/" + cfgPath));
                toast("已复制路径：" + cfgPath);
            } catch (Throwable ignored) {
                toast("路径：" + cfgPath);
            }
        }
    }

    private static final int LOG_MAX = 30000;

    private void appendLog(StringBuilder sb, String line) {
        sb.append(line).append('\n');
        if (sb.length() > LOG_MAX) {
            sb.delete(0, sb.length() - LOG_MAX);
            sb.insert(0, "...(前段日志已截断)...\n");
        }
    }

    private String humanSize(long b) {
        if (b < 1024) return b + " B";
        if (b < 1024 * 1024) return String.format("%.1f KB", b / 1024.0);
        if (b < 1024L * 1024 * 1024) return String.format("%.1f MB", b / 1048576.0);
        return String.format("%.2f GB", b / 1073741824.0);
    }

    private void toast(String s) {
        ui.post(() -> Toast.makeText(this, s, Toast.LENGTH_SHORT).show());
    }

    private String stripAnsi(String s) {
        return s.replaceAll("\u001B\\[[;\\d]*m", "");
    }
}
