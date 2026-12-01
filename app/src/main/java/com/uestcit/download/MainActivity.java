package com.uestcit.download;

import android.app.AlertDialog;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageInstaller;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.ImageButton;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.ItemTouchHelper;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 横屏主屏：顶部快捷工具卡片（可自定义）+ 应用清单（下拉刷新/分页）+ 单行状态条（可展开日志）。
 * 自更新 / 未知来源等功能既可从首页卡片直达，也保留在 {@link SettingsActivity} 作为兜底。
 */
public class MainActivity extends ThemeActivity implements ShortcutAdapter.Listener {

    private static final int PAGE_SIZE = 15;
    private static final ComponentName DIAGNOSTIC_MAIN = new ComponentName(
            "com.ecarx.diagnostic", "com.ecarx.diagnostic.MainActivity");

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final ExecutorService io = Executors.newSingleThreadExecutor();

    private DownloadInstaller installer;
    private AppCatalogClient catalogClient;
    private UpdateChecker updateChecker;
    private UiLog uiLog;
    private ShortcutPrefs shortcutPrefs;
    private final List<HomeShortcut> shortcuts = new ArrayList<>();

    private RecyclerView listShortcuts;
    private ShortcutAdapter shortcutAdapter;
    private TextView textEmptyShortcuts;
    private TextView textEditHint;
    private Button btnCustomize;
    private TextView textStatusPill;
    private TextView textLastAction;
    private TextView textExpandLog;
    private View statusBar;
    private ScrollView logScroll;

    private SwipeRefreshLayout swipeApps;
    private RecyclerView listApps;
    private TextView textEmptyApps;
    private AppsAdapter appsAdapter;
    private Button btnAppsView;
    private boolean appsGridMode;
    private RecyclerView.ItemDecoration appsSpacing;

    private final List<AppCatalogClient.AppEntry> allApps = new ArrayList<>();
    private int displayedCount;
    private boolean loadingMore;
    private volatile boolean busy;

    private final BroadcastReceiver installStatusReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (intent == null) {
                return;
            }
            String text = intent.getStringExtra(InstallResultReceiver.EXTRA_STATUS_TEXT);
            int status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, -1);
            uiLog.log("安装结果: " + (text != null ? text : ("status=" + status)));
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        installer = new DownloadInstaller(this);
        catalogClient = new AppCatalogClient(this);
        updateChecker = new UpdateChecker(this);
        shortcutPrefs = new ShortcutPrefs(this);

        TextView logView = findViewById(R.id.log_view);
        logScroll = findViewById(R.id.log_scroll);
        uiLog = new UiLog(logView, logScroll);

        textLastAction = findViewById(R.id.text_last_action);
        textExpandLog = findViewById(R.id.text_expand_log);
        statusBar = findViewById(R.id.status_bar);
        textStatusPill = findViewById(R.id.text_status_pill);
        statusBar.setOnClickListener(v -> toggleLog());

        listShortcuts = findViewById(R.id.list_shortcuts);
        textEmptyShortcuts = findViewById(R.id.text_empty_shortcuts);
        textEditHint = findViewById(R.id.text_edit_hint);
        btnCustomize = findViewById(R.id.btn_customize);
        btnCustomize.setOnClickListener(v -> toggleEditMode());

        shortcuts.addAll(shortcutPrefs.load());
        GridLayoutManager glm = new GridLayoutManager(this, 5);
        listShortcuts.setLayoutManager(glm);
        shortcutAdapter = new ShortcutAdapter(shortcuts, this);
        listShortcuts.setAdapter(shortcutAdapter);
        // 卡片之间上下左右留出间距（16dp 均分到相邻两卡片，边缘不额外留白）
        listShortcuts.addItemDecoration(new GridSpacingItemDecoration(5, 16));
        ItemTouchHelper ith = new ItemTouchHelper(new ItemTouchHelper.SimpleCallback(
                ItemTouchHelper.LEFT | ItemTouchHelper.RIGHT
                        | ItemTouchHelper.UP | ItemTouchHelper.DOWN, 0) {
            @Override
            public boolean onMove(@NonNull RecyclerView rv,
                                  @NonNull RecyclerView.ViewHolder from,
                                  @NonNull RecyclerView.ViewHolder to) {
                if (!shortcutAdapter.isEditing()) {
                    return false;
                }
                int f = from.getAdapterPosition();
                int t = to.getAdapterPosition();
                if (f == RecyclerView.NO_POSITION || t == RecyclerView.NO_POSITION
                        || t >= shortcuts.size()) {
                    return false;
                }
                shortcutAdapter.move(f, t);
                return true;
            }

            @Override
            public void onSwiped(@NonNull RecyclerView.ViewHolder viewHolder, int direction) {
            }

            @Override
            public boolean isLongPressDragEnabled() {
                return shortcutAdapter.isEditing();
            }
        });
        ith.attachToRecyclerView(listShortcuts);
        refreshShortcutEmpty();

        swipeApps = findViewById(R.id.swipe_apps);
        listApps = findViewById(R.id.list_apps);
        textEmptyApps = findViewById(R.id.text_empty_apps);

        appsAdapter = new AppsAdapter();
        listApps.setAdapter(appsAdapter);
        // 默认长条列表；按钮可切成与快捷工具同款 5 列卡片，偏好持久化
        appsGridMode = getSharedPreferences("home_apps_view", MODE_PRIVATE)
                .getBoolean("grid", false);
        btnAppsView = findViewById(R.id.btn_apps_view);
        refreshAppsViewButton();
        applyAppsViewMode();
        btnAppsView.setOnClickListener(v -> {
            appsGridMode = !appsGridMode;
            getSharedPreferences("home_apps_view", MODE_PRIVATE).edit()
                    .putBoolean("grid", appsGridMode).apply();
            refreshAppsViewButton();
            applyAppsViewMode();
        });

        swipeApps.setColorSchemeColors(0xFF33C7A5);
        swipeApps.setOnRefreshListener(this::refreshApps);
        findViewById(R.id.btn_refresh).setOnClickListener(v -> refreshApps());

        listApps.addOnScrollListener(new RecyclerView.OnScrollListener() {
            @Override
            public void onScrolled(@NonNull RecyclerView recyclerView, int dx, int dy) {
                if (dy <= 0 || loadingMore || busy) {
                    return;
                }
                LinearLayoutManager lm = (LinearLayoutManager) recyclerView.getLayoutManager();
                if (lm == null) {
                    return;
                }
                int last = lm.findLastVisibleItemPosition();
                if (last >= appsAdapter.getItemCount() - 2) {
                    loadMore();
                }
            }
        });

        ImageButton btnTheme = findViewById(R.id.btn_theme);
        refreshThemeIcon(btnTheme);
        btnTheme.setOnClickListener(v -> {
            boolean night = ThemePrefs.isNight(this);
            Toast.makeText(this, night ? R.string.theme_day_on : R.string.theme_night_on,
                    Toast.LENGTH_SHORT).show();
            ThemePrefs.toggle(this);
            recreate();
        });

        findViewById(R.id.btn_settings).setOnClickListener(v ->
                startActivity(new Intent(this, SettingsActivity.class)));

        uiLog.log(installer.describeInstallPermission());
        io.execute(() -> {
            String grant = installer.ensureInstallPermission();
            mainHandler.post(() -> uiLog.log(grant));
        });
        io.execute(this::checkUpdateSilent);
        refreshApps();
    }

    @Override
    protected void onStart() {
        super.onStart();
        registerReceiver(installStatusReceiver,
                new IntentFilter(InstallResultReceiver.ACTION_INSTALL_UI));
    }

    @Override
    protected void onStop() {
        try {
            unregisterReceiver(installStatusReceiver);
        } catch (Exception ignored) {
            // 未注册时忽略
        }
        super.onStop();
    }

    @Override
    protected void onDestroy() {
        io.shutdownNow();
        super.onDestroy();
    }

    // ------------------------------------------------------------- 主题

    /** 图标显示当前模式：夜间☾、日间☀。 */
    private void refreshThemeIcon(ImageButton btn) {
        btn.setImageResource(ThemePrefs.isNight(this)
                ? R.drawable.ic_theme_moon : R.drawable.ic_theme_sun);
    }

    // ------------------------------------------------------------- 快捷卡片

    private void toggleLog() {
        boolean show = logScroll.getVisibility() == View.GONE;
        logScroll.setVisibility(show ? View.VISIBLE : View.GONE);
        textExpandLog.setText(show ? R.string.home_collapse_log : R.string.home_expand_log);
    }

    private void toggleEditMode() {
        boolean editing = !shortcutAdapter.isEditing();
        shortcutAdapter.setEditing(editing);
        btnCustomize.setText(editing ? R.string.home_done : R.string.home_customize);
        textEditHint.setVisibility(editing ? View.VISIBLE : View.GONE);
        if (!editing) {
            shortcutPrefs.save(shortcuts);
            Toast.makeText(this, R.string.home_done, Toast.LENGTH_SHORT).show();
        }
    }

    private void refreshShortcutEmpty() {
        textEmptyShortcuts.setVisibility(
                shortcuts.isEmpty() && !shortcutAdapter.isEditing() ? View.VISIBLE : View.GONE);
    }

    @Override
    public void onShortcutClick(HomeShortcut shortcut) {
        switch (shortcut.action) {
            case ACTIVITY:
                try {
                    // 用源码 package 而非 getPackageName()：后者返回 applicationId
                    // (com.uestcit.download.car)，与真实类名 com.uestcit.download.* 不一致，换包名后会 ClassNotFound
                    Class<?> cls = Class.forName(
                            HomeShortcut.class.getPackage().getName() + "." + shortcut.target);
                    startActivity(new Intent(this, cls));
                } catch (Exception e) {
                    Toast.makeText(this, "打开失败: " + e.getMessage(), Toast.LENGTH_SHORT).show();
                }
                break;
            case CHECK_UPDATE:
                checkUpdateFromHome();
                break;
            case DIAGNOSTIC:
                openDiagnostic();
                break;
            case REBOOT:
                confirmRebootIhu();
                break;
            case DEBUG_TOGGLE:
                confirmToggleDebug();
                break;
            default:
                break;
        }
    }

    @Override
    public void onRemove(int position) {
        if (position < 0 || position >= shortcuts.size()) {
            return;
        }
        shortcuts.remove(position);
        shortcutAdapter.notifyItemRemoved(position);
        shortcutPrefs.save(shortcuts);
        refreshShortcutEmpty();
    }

    @Override
    public void onRequestAdd() {
        final List<HomeShortcut> available = new ArrayList<>();
        for (HomeShortcut s : HomeShortcut.ALL) {
            boolean present = false;
            for (HomeShortcut cur : shortcuts) {
                if (cur.id.equals(s.id)) {
                    present = true;
                    break;
                }
            }
            if (!present) {
                available.add(s);
            }
        }
        if (available.isEmpty()) {
            Toast.makeText(this, "已添加全部卡片", Toast.LENGTH_SHORT).show();
            return;
        }
        // 小卡片网格：图标 + 文字，与首页风格一致（纯文本列表太丑）
        View pickView = LayoutInflater.from(this).inflate(
                R.layout.dialog_add_shortcut, null);
        RecyclerView pickGrid = pickView.findViewById(R.id.pick_grid);
        final AlertDialog pickDialog = new AlertDialog.Builder(this)
                .setView(pickView)
                .create();
        // 底部长条取消按钮（比系统 negative button 更贴合车机大屏视觉）
        pickView.findViewById(R.id.pick_cancel).setOnClickListener(v -> pickDialog.dismiss());
        ShortcutPickAdapter pickAdapter = new ShortcutPickAdapter(available,
                new ShortcutPickAdapter.Listener() {
                    @Override
                    public void onPick(HomeShortcut s) {
                        shortcuts.add(s);
                        shortcutPrefs.save(shortcuts);
                        shortcutAdapter.notifyItemInserted(shortcuts.size() - 1);
                        refreshShortcutEmpty();
                        pickDialog.dismiss();
                    }

                    @Override
                    public void onReset() {
                        shortcutPrefs.reset();
                        shortcuts.clear();
                        shortcuts.addAll(shortcutPrefs.load());
                        shortcutAdapter.notifyDataSetChanged();
                        shortcutPrefs.save(shortcuts);
                        refreshShortcutEmpty();
                        pickDialog.dismiss();
                    }
                });
        // 分类标题占满整行，卡片 4 列，并保留明显上下左右间隔
        GridLayoutManager pickLayout = new GridLayoutManager(this, 4);
        pickLayout.setSpanSizeLookup(new GridLayoutManager.SpanSizeLookup() {
            @Override
            public int getSpanSize(int position) {
                return pickAdapter.isHeader(position) ? 4 : 1;
            }
        });
        pickGrid.setLayoutManager(pickLayout);
        int gap = Math.round(getResources().getDisplayMetrics().density * 16);
        pickGrid.addItemDecoration(new GridSpacingItemDecoration(4, gap));
        pickGrid.setAdapter(pickAdapter);
        pickDialog.show();
        // 弹窗背景跟随主题，避免日间模式下系统默认深灰底 + 深色提示文字看不清
        if (pickDialog.getWindow() != null) {
            android.graphics.drawable.GradientDrawable bg =
                    new android.graphics.drawable.GradientDrawable();
            bg.setColor(ThemeColor.get(this, R.attr.cPanel));
            bg.setCornerRadius(16 * getResources().getDisplayMetrics().density);
            pickDialog.getWindow().setBackgroundDrawable(bg);
        }
    }

    @Override
    public void onItemMoved(int from, int to) {
        shortcutPrefs.save(shortcuts);
    }

    private void openDiagnostic() {
        Intent intent = new Intent(Intent.ACTION_MAIN);
        intent.addCategory(Intent.CATEGORY_LAUNCHER);
        intent.setComponent(DIAGNOSTIC_MAIN);
        try {
            startActivity(intent);
            uiLog.log("已打开 Diagnostic");
        } catch (Exception e) {
            Toast.makeText(this, "Diagnostic 未安装或无法启动", Toast.LENGTH_SHORT).show();
        }
    }

    private void confirmRebootIhu() {
        new AlertDialog.Builder(this)
                .setTitle(R.string.settings_reboot_title)
                .setMessage(R.string.settings_reboot_msg)
                .setPositiveButton(R.string.app_dlg_ok, (dialog, which) -> {
                    try {
                        PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
                        if (pm != null) {
                            pm.reboot(null);
                        }
                    } catch (Exception e) {
                        Toast.makeText(this, "重启失败: " + e.getMessage(),
                                Toast.LENGTH_SHORT).show();
                    }
                })
                .setNegativeButton(R.string.app_dlg_cancel, null)
                .show();
    }

    /** 快捷卡切换调测模式：关闭直接关，开启弹警告确认。 */
    private void confirmToggleDebug() {
        final boolean enabled = DebugModePrefs.isEnabled(this);
        if (enabled) {
            DebugModePrefs.setEnabled(this, false);
            Toast.makeText(this, R.string.settings_debug_off, Toast.LENGTH_SHORT).show();
            return;
        }
        new AlertDialog.Builder(this)
                .setTitle(R.string.settings_debug_on_title)
                .setMessage(R.string.settings_debug_on_msg)
                .setPositiveButton(R.string.app_dlg_ok, (d, w) -> {
                    DebugModePrefs.setEnabled(this, true);
                    Toast.makeText(this, R.string.settings_debug_on,
                            Toast.LENGTH_SHORT).show();
                })
                .setNegativeButton(R.string.app_dlg_cancel, null)
                .show();
    }

    private void checkUpdateFromHome() {
        if (busy) {
            Toast.makeText(this, "忙，请稍候…", Toast.LENGTH_SHORT).show();
            return;
        }
        busy = true;
        textLastAction.setText("检测更新…");
        io.execute(() -> {
            try {
                UpdateChecker.UpdateInfo info = updateChecker.check(UpdateChecker.DEFAULT_BASE);
                mainHandler.post(() -> {
                    busy = false;
                    String msg = info.message;
                    textLastAction.setText(msg);
                    Toast.makeText(this, msg, Toast.LENGTH_LONG).show();
                    uiLog.log(msg);
                });
            } catch (Exception e) {
                mainHandler.post(() -> {
                    busy = false;
                    String msg = "检测失败: " + e.getMessage();
                    textLastAction.setText(msg);
                    uiLog.log(msg);
                });
            }
        });
    }

    // ------------------------------------------------------------- 应用清单

    /** 按钮文案表示「点下去会切成什么」：当前列表→显示「卡片」，当前卡片→显示「列表」。 */
    private void refreshAppsViewButton() {
        btnAppsView.setText(appsGridMode
                ? R.string.home_apps_list_view : R.string.home_apps_card_view);
    }

    /** 长条列表 / 一行两个细长卡片两种显示方式：宽度减半、高度与长条一致。 */
    private void applyAppsViewMode() {
        if (appsSpacing != null) {
            listApps.removeItemDecoration(appsSpacing);
        }
        if (appsGridMode) {
            GridLayoutManager glm = new GridLayoutManager(this, 2);
            glm.setSpanSizeLookup(new GridLayoutManager.SpanSizeLookup() {
                @Override
                public int getSpanSize(int position) {
                    // 底部「加载中/没有更多」跨整行，不单独占一格
                    return appsAdapter.isFooter(position) ? 2 : 1;
                }
            });
            listApps.setLayoutManager(glm);
            appsSpacing = new GridSpacingItemDecoration(2, 16);
        } else {
            listApps.setLayoutManager(new LinearLayoutManager(this));
            appsSpacing = new CardSpacingDecoration();
        }
        listApps.addItemDecoration(appsSpacing);
        listApps.getRecycledViewPool().clear();
        appsAdapter.notifyDataSetChanged();
    }

    private void refreshApps() {
        if (busy) {
            swipeApps.setRefreshing(false);
            return;
        }
        busy = true;
        swipeApps.setRefreshing(true);
        uiLog.log("拉取应用清单…");
        io.execute(() -> {
            try {
                List<AppCatalogClient.AppEntry> list =
                        catalogClient.fetch(AppCatalogClient.DEFAULT_BASE);
                mainHandler.post(() -> {
                    allApps.clear();
                    allApps.addAll(list);
                    displayedCount = 0;
                    appsAdapter.resetVisible();
                    loadMore();
                    textEmptyApps.setVisibility(
                            allApps.isEmpty() ? View.VISIBLE : View.GONE);
                    uiLog.log("清单条目: " + allApps.size());
                    busy = false;
                    swipeApps.setRefreshing(false);
                });
            } catch (Exception e) {
                mainHandler.post(() -> {
                    uiLog.log("清单失败: " + e.getMessage());
                    busy = false;
                    swipeApps.setRefreshing(false);
                    textEmptyApps.setVisibility(
                            allApps.isEmpty() ? View.VISIBLE : View.GONE);
                });
            }
        });
    }

    private void loadMore() {
        if (displayedCount >= allApps.size()) {
            appsAdapter.setFooter(allApps.isEmpty() ? null : getString(R.string.no_more));
            return;
        }
        loadingMore = true;
        appsAdapter.setFooter(getString(R.string.loading_more));
        int next = Math.min(displayedCount + PAGE_SIZE, allApps.size());
        List<AppCatalogClient.AppEntry> chunk =
                new ArrayList<>(allApps.subList(displayedCount, next));
        appsAdapter.appendItems(chunk);
        displayedCount = next;
        loadingMore = false;
        appsAdapter.setFooter(displayedCount >= allApps.size()
                ? getString(R.string.no_more) : null);
    }

    private void checkUpdateSilent() {
        try {
            UpdateChecker.UpdateInfo info = updateChecker.check(UpdateChecker.DEFAULT_BASE);
            if (info.updateAvailable) {
                mainHandler.post(() -> {
                    textStatusPill.setText("有新版本");
                    textStatusPill.setTextColor(ThemeColor.get(this, R.attr.cStatusWarn));
                    uiLog.log("发现本包新版本: " + info.remoteVersionName
                            + " (" + info.remoteVersionCode + ")，请到设置中更新");
                });
            }
        } catch (Exception ignored) {
            // 官网未部署 download/ 时不刷错误
        }
    }

    private void downloadAndInstall(String apkUrl, String defaultName) {
        if (busy) {
            uiLog.log("忙，请稍候…");
            return;
        }
        busy = true;
        textStatusPill.setText(R.string.home_status_busy);
        textStatusPill.setTextColor(ThemeColor.get(this, R.attr.cStatusWarn));
        uiLog.log("开始下载…");
        io.execute(() -> {
            try {
                File apk = installer.download(apkUrl, defaultName,
                        line -> mainHandler.post(() -> uiLog.log(line)));
                String result = installer.installApk(apk,
                        line -> mainHandler.post(() -> uiLog.log(line)));
                final boolean ok = InstallResultUi.looksSuccessful(result);
                mainHandler.post(() -> {
                    uiLog.log(result);
                    textLastAction.setText(result.replace('\n', ' '));
                    textStatusPill.setText(R.string.home_status_ready);
                    textStatusPill.setTextColor(ThemeColor.get(this, R.attr.cAccent));
                    busy = false;
                    InstallResultUi.showFromInstallResult(MainActivity.this, result);
                    if (ok) {
                        refreshApps();
                    }
                });
            } catch (Exception e) {
                mainHandler.post(() -> {
                    uiLog.log("失败: " + e.getMessage());
                    textLastAction.setText("失败: " + e.getMessage());
                    textStatusPill.setText(R.string.home_status_ready);
                    textStatusPill.setTextColor(ThemeColor.get(this, R.attr.cAccent));
                    busy = false;
                    InstallResultUi.show(MainActivity.this, false,
                            "安装失败：" + e.getMessage());
                });
            }
        });
    }

    // ------------------------------------------------------------------ 应用列表 adapter

    private final class AppsAdapter extends RecyclerView.Adapter<RecyclerView.ViewHolder> {
        // 两种视图用不同 viewType，避免 RecyclerView 复用旧布局的 ViewHolder
        private static final int TYPE_APP_LIST = 0;
        private static final int TYPE_FOOTER = 1;
        private static final int TYPE_APP_GRID = 2;

        private final List<AppCatalogClient.AppEntry> items = new ArrayList<>();
        private String footerText;

        void resetVisible() {
            items.clear();
            footerText = null;
            notifyDataSetChanged();
        }

        void appendItems(List<AppCatalogClient.AppEntry> chunk) {
            int start = items.size();
            items.addAll(chunk);
            notifyItemRangeInserted(start, chunk.size());
        }

        boolean isFooter(int position) {
            return footerText != null && position == items.size();
        }

        void setFooter(String text) {
            boolean had = footerText != null;
            footerText = text;
            if (text == null) {
                if (had) {
                    notifyItemRemoved(items.size());
                }
            } else if (had) {
                notifyItemChanged(items.size());
            } else {
                notifyItemInserted(items.size());
            }
        }

        @Override
        public int getItemViewType(int position) {
            if (isFooter(position)) {
                return TYPE_FOOTER;
            }
            return appsGridMode ? TYPE_APP_GRID : TYPE_APP_LIST;
        }

        @NonNull
        @Override
        public RecyclerView.ViewHolder onCreateViewHolder(
                @NonNull ViewGroup parent, int viewType) {
            LayoutInflater inflater = LayoutInflater.from(parent.getContext());
            if (viewType == TYPE_FOOTER) {
                return new FooterVH(inflater.inflate(
                        R.layout.item_app_footer, parent, false));
            }
            return new AppVH(inflater.inflate(viewType == TYPE_APP_GRID
                    ? R.layout.item_app_grid : R.layout.item_app, parent, false));
        }

        @Override
        public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position) {
            if (holder instanceof FooterVH) {
                ((FooterVH) holder).text.setText(footerText);
                return;
            }
            AppCatalogClient.AppEntry e = items.get(position);
            AppVH h = (AppVH) holder;
            h.name.setText(e.name);
            StringBuilder meta = new StringBuilder(e.packageName);
            if (e.versionName != null && !e.versionName.isEmpty()) {
                meta.append("  v").append(e.versionName);
                if (e.versionCode >= 0) {
                    meta.append(" (").append(e.versionCode).append(')');
                }
            }
            if (e.desc != null && !e.desc.isEmpty()) {
                meta.append(" · ").append(e.desc);
            }
            h.meta.setText(meta.toString());
            bindState(h.state, e.installState);
            h.action.setText(AppCatalogClient.actionLabel(e.installState));
            h.action.setOnClickListener(v ->
                    downloadAndInstall(e.apkUrl, e.packageName + ".apk"));
        }

        @Override
        public int getItemCount() {
            return items.size() + (footerText != null ? 1 : 0);
        }

        private void bindState(TextView tv, AppCatalogClient.InstallState state) {
            switch (state) {
                case NOT_INSTALLED:
                    tv.setText("未安装");
                    tv.setTextColor(ThemeColor.get(tv.getContext(), R.attr.cStatusInfo));
                    break;
                case UPDATE_AVAILABLE:
                    tv.setText("可更新");
                    tv.setTextColor(ThemeColor.get(tv.getContext(), R.attr.cStatusWarn));
                    break;
                case UP_TO_DATE:
                default:
                    tv.setText("已最新");
                    tv.setTextColor(ThemeColor.get(tv.getContext(), R.attr.cStatusOk));
                    break;
            }
        }
    }

    private static final class AppVH extends RecyclerView.ViewHolder {
        final TextView name;
        final TextView meta;
        final TextView state;
        final Button action;

        AppVH(View itemView) {
            super(itemView);
            name = itemView.findViewById(R.id.item_app_name);
            meta = itemView.findViewById(R.id.item_app_meta);
            state = itemView.findViewById(R.id.item_app_state);
            action = itemView.findViewById(R.id.item_app_action);
        }
    }

    private static final class FooterVH extends RecyclerView.ViewHolder {
        final TextView text;

        FooterVH(View itemView) {
            super(itemView);
            text = itemView.findViewById(R.id.item_footer_text);
        }
    }

    /** 快捷卡片网格间距：左右相邻各占一半，行间留白，边缘与父容器对齐。 */
    private static final class GridSpacingItemDecoration extends RecyclerView.ItemDecoration {
        private final int spanCount;
        private final int spacing;

        GridSpacingItemDecoration(int spanCount, int spacing) {
            this.spanCount = spanCount;
            this.spacing = spacing;
        }

        @Override
        public void getItemOffsets(@NonNull Rect outRect, @NonNull View view,
                                   @NonNull RecyclerView parent,
                                   @NonNull RecyclerView.State state) {
            int position = parent.getChildAdapterPosition(view);
            if (position == RecyclerView.NO_POSITION) {
                return;
            }
            int column = position % spanCount;
            // 首列左侧、末列右侧不留白；中间列左右各占 spacing/2
            outRect.left = column == 0 ? 0 : spacing / 2;
            outRect.right = column == spanCount - 1 ? 0 : spacing / 2;
            // 除第一行外，上方留 spacing（整行间距）
            outRect.top = position < spanCount ? 0 : spacing;
            outRect.bottom = 0;
        }
    }

    /** 卡片列表行间距，替代原 1px 分割线。 */
    private final class CardSpacingDecoration extends RecyclerView.ItemDecoration {
        @Override
        public void getItemOffsets(@NonNull Rect outRect, @NonNull View view,
                                   @NonNull RecyclerView parent,
                                   @NonNull RecyclerView.State state) {
            outRect.bottom = Math.round(14 * getResources().getDisplayMetrics().density);
        }
    }
}
