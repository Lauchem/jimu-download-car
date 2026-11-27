package com.uestcit.download;

import android.graphics.drawable.Drawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 搜索本机 APK：递归扫描车机内部/外置存储中的安装包，
 * 列出名称/包名/版本/大小/路径与安装状态，点击直接静默安装（不删源文件）。
 */
public class LocalApkSearchActivity extends ThemeActivity {

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final ExecutorService io = Executors.newSingleThreadExecutor();

    private DownloadInstaller installer;
    private ApkAdapter adapter;
    private TextView textStatus;
    private TextView textLog;
    private View emptyCard;
    private Button btnScan;
    private final List<LocalApkScanner.ApkItem> items = new ArrayList<>();
    private volatile boolean scanning;
    private volatile boolean busy;
    private LocalApkScanner scanner;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_local_apk);

        installer = new DownloadInstaller(this);
        textStatus = findViewById(R.id.text_local_apk_status);
        textLog = findViewById(R.id.text_local_apk_log);
        emptyCard = findViewById(R.id.local_apk_empty);
        btnScan = findViewById(R.id.btn_local_apk_scan);

        RecyclerView list = findViewById(R.id.list_local_apk);
        list.setLayoutManager(new LinearLayoutManager(this));
        adapter = new ApkAdapter();
        list.setAdapter(adapter);

        findViewById(R.id.btn_back).setOnClickListener(v -> finish());
        btnScan.setOnClickListener(v -> scan());

        scan();
    }

    @Override
    protected void onDestroy() {
        if (scanner != null) {
            scanner.cancel();
        }
        io.shutdownNow();
        super.onDestroy();
    }

    private void scan() {
        if (scanning || busy) {
            return;
        }
        scanning = true;
        btnScan.setEnabled(false);
        textStatus.setText(R.string.local_apk_scanning);
        emptyCard.setVisibility(View.GONE);
        setLog(getString(R.string.local_apk_scanning));
        items.clear();
        adapter.notifyDataSetChanged();
        scanner = new LocalApkScanner(this, message ->
                mainHandler.post(() -> setLog(message)));
        io.execute(() -> {
            final List<LocalApkScanner.ApkItem> found = scanner.scan();
            mainHandler.post(() -> {
                scanning = false;
                btnScan.setEnabled(true);
                items.clear();
                items.addAll(found);
                adapter.notifyDataSetChanged();
                textStatus.setText(getString(R.string.local_apk_count_fmt, found.size()));
                emptyCard.setVisibility(found.isEmpty() ? View.VISIBLE : View.GONE);
            });
        });
    }

    private void install(final LocalApkScanner.ApkItem item) {
        if (busy || scanning) {
            setLog(getString(R.string.local_apk_busy));
            return;
        }
        busy = true;
        adapter.notifyDataSetChanged();
        setLog("正在安装 " + item.name + " …");
        io.execute(() -> {
            String result = installer.installApk(item.file,
                    line -> mainHandler.post(() -> setLog(line)), false);
            mainHandler.post(() -> {
                busy = false;
                setLog(result);
                // 安装后刷新安装状态
                scanner = new LocalApkScanner(LocalApkSearchActivity.this, null);
                for (LocalApkScanner.ApkItem apk : items) {
                    scanner.refreshInstalled(apk);
                }
                adapter.notifyDataSetChanged();
                InstallResultUi.showFromInstallResult(LocalApkSearchActivity.this, result);
            });
        });
    }

    /** 删除搜出来的安装包（含重复/多余文件），主题化确认弹窗。 */
    private void confirmDelete(final LocalApkScanner.ApkItem item) {
        if (busy || scanning) {
            setLog(getString(R.string.local_apk_busy));
            return;
        }
        InstallResultUi.confirm(this,
                getString(R.string.local_apk_delete_title),
                getString(R.string.local_apk_delete_msg, item.file.getName()),
                R.string.local_apk_delete,
                () -> {
                    boolean ok = item.file.delete();
                    if (ok) {
                        items.remove(item);
                        adapter.notifyDataSetChanged();
                        textStatus.setText(getString(R.string.local_apk_count_fmt, items.size()));
                        emptyCard.setVisibility(items.isEmpty() ? View.VISIBLE : View.GONE);
                        Toast.makeText(this, "已删除 " + item.file.getName(),
                                Toast.LENGTH_SHORT).show();
                        setLog("已删除 " + item.file.getName());
                    } else {
                        Toast.makeText(this, "删除失败：" + item.file.getName(),
                                Toast.LENGTH_SHORT).show();
                    }
                });
    }

    private void setLog(String text) {
        if (text == null || textLog == null) {
            return;
        }
        String one = text.replace('\n', ' ').trim();
        if (one.length() > 160) {
            one = one.substring(0, 157) + "…";
        }
        textLog.setText(one);
    }

    private final class ApkAdapter extends RecyclerView.Adapter<ApkVH> {
        @NonNull
        @Override
        public ApkVH onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            View v = LayoutInflater.from(parent.getContext())
                    .inflate(R.layout.item_local_apk, parent, false);
            return new ApkVH(v);
        }

        @Override
        public void onBindViewHolder(@NonNull ApkVH h, int position) {
            final LocalApkScanner.ApkItem item = items.get(position);
            h.name.setText(item.name);
            if (item.packageName == null || item.packageName.isEmpty()) {
                h.pkg.setText(getString(R.string.local_apk_unknown)
                        + " · " + formatSize(item.size));
            } else {
                h.pkg.setText(getString(R.string.local_apk_pkg_fmt,
                        item.packageName, item.version, formatSize(item.size)));
            }
            h.path.setText(item.path);
            Drawable icon = apkIcon(item.file);
            if (icon != null) {
                h.icon.setImageDrawable(icon);
            } else {
                h.icon.setImageResource(R.drawable.ic_shortcut_file);
                h.icon.setColorFilter(ThemeColor.get(LocalApkSearchActivity.this, R.attr.cAccent));
            }
            if (item.installed) {
                h.state.setText(R.string.local_apk_installed);
                h.state.setTextColor(ThemeColor.get(LocalApkSearchActivity.this, R.attr.cStatusOk));
            } else {
                h.state.setText(R.string.local_apk_not_installed);
                h.state.setTextColor(ThemeColor.get(LocalApkSearchActivity.this, R.attr.cTextMuted));
            }
            h.install.setEnabled(!busy && !scanning);
            h.install.setOnClickListener(v -> install(item));
            h.delete.setEnabled(!busy && !scanning);
            h.delete.setOnClickListener(v -> confirmDelete(item));
        }

        @Override
        public int getItemCount() {
            return items.size();
        }
    }

    private Drawable apkIcon(java.io.File apk) {
        try {
            android.content.pm.PackageInfo pi = getPackageManager()
                    .getPackageArchiveInfo(apk.getAbsolutePath(), 0);
            if (pi == null || pi.applicationInfo == null) {
                return null;
            }
            android.content.pm.ApplicationInfo app = pi.applicationInfo;
            app.sourceDir = apk.getAbsolutePath();
            app.publicSourceDir = apk.getAbsolutePath();
            return getPackageManager().getApplicationIcon(app);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static String formatSize(long bytes) {
        if (bytes < 1024) {
            return bytes + " B";
        }
        if (bytes < 1048576) {
            return String.format(Locale.getDefault(), "%.1f KB", bytes / 1024.0);
        }
        return String.format(Locale.getDefault(), "%.1f MB", bytes / 1048576.0);
    }

    private static final class ApkVH extends RecyclerView.ViewHolder {
        final ImageView icon;
        final TextView name;
        final TextView pkg;
        final TextView path;
        final TextView state;
        final Button install;
        final Button delete;

        ApkVH(View itemView) {
            super(itemView);
            icon = itemView.findViewById(R.id.local_apk_icon);
            name = itemView.findViewById(R.id.local_apk_name);
            pkg = itemView.findViewById(R.id.local_apk_pkg);
            path = itemView.findViewById(R.id.local_apk_path);
            state = itemView.findViewById(R.id.local_apk_state);
            install = itemView.findViewById(R.id.local_apk_install);
            delete = itemView.findViewById(R.id.local_apk_delete);
        }
    }
}
