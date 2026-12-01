package com.uestcit.download;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
import android.text.TextUtils;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.Button;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.LinkedHashSet;
import java.util.Set;

/**
 * 应用详情居中悬浮窗：主题化卡片，信息丰富，管理操作齐全。
 * 由应用管理列表（列表/网格两种视图）点击应用弹出，替代右侧栏浮层。
 */
final class AppInfoDialog {

    interface OnChangedListener {
        void onChanged();
    }

    private final Activity activity;
    private final AlertDialog dialog;
    private final PackageAdminController admin;
    private final OnChangedListener changed;
    private String packageName;
    private PackageAdminController.AppEntry entry;
    private volatile boolean busy;

    private TextView textStorage;
    private Button btnToggle;
    private Button btnUninstall;

    AppInfoDialog(Activity activity, PackageAdminController.AppEntry entry,
                  OnChangedListener changed) {
        this.activity = activity;
        this.admin = new PackageAdminController(activity);
        this.changed = changed;
        this.entry = entry;
        this.packageName = entry != null ? entry.packageName : null;

        View v = LayoutInflater.from(activity).inflate(R.layout.dialog_app_info, null);
        ImageView icon = v.findViewById(R.id.app_info_icon);
        TextView label = v.findViewById(R.id.app_info_label);
        TextView pkg = v.findViewById(R.id.app_info_pkg);
        TextView kind = v.findViewById(R.id.app_info_kind);
        TextView state = v.findViewById(R.id.app_info_state);
        TextView version = v.findViewById(R.id.app_info_version);
        textStorage = v.findViewById(R.id.app_info_storage);
        LinearLayout basic = v.findViewById(R.id.app_info_basic);
        LinearLayout more = v.findViewById(R.id.app_info_more);
        ImageButton close = v.findViewById(R.id.app_info_close);
        btnToggle = v.findViewById(R.id.app_info_toggle);
        btnUninstall = v.findViewById(R.id.app_info_uninstall);

        dialog = new AlertDialog.Builder(activity)
                .setView(v)
                .create();
        // 主题卡片背景，去原生灰框
        if (dialog.getWindow() != null) {
            android.graphics.drawable.GradientDrawable bg =
                    new android.graphics.drawable.GradientDrawable();
            bg.setColor(ThemeColor.get(activity, R.attr.cPanel));
            bg.setCornerRadius(18f * activity.getResources().getDisplayMetrics().density);
            dialog.getWindow().setBackgroundDrawable(bg);
        }
        close.setOnClickListener(x -> dialog.dismiss());

        bindHeader(entry, icon, label, pkg, kind, state, version);
        AppInfoRows.fillBasic(activity, basic, entry);
        AppInfoRows.fillMore(activity, more, entry);
        bindButtons(v);
        loadStorage();
    }

    void show() {
        dialog.show();
    }

    private void bindHeader(PackageAdminController.AppEntry e, ImageView icon,
                            TextView label, TextView pkg, TextView kind,
                            TextView state, TextView version) {
        if (e == null) {
            return;
        }
        if (e.icon != null) {
            icon.setImageDrawable(e.icon);
        } else {
            icon.setImageDrawable(activity.getPackageManager().getDefaultActivityIcon());
        }
        label.setText(e.label);
        pkg.setText(e.packageName);
        kind.setText(e.systemApp
                ? activity.getString(R.string.app_badge_system)
                : activity.getString(R.string.app_badge_user));
        kind.setTextColor(ThemeColor.get(activity,
                e.systemApp ? R.attr.cStatusInfo : R.attr.cStatusOk));
        state.setText(e.enabled
                ? activity.getString(R.string.app_state_enabled)
                : activity.getString(R.string.app_state_disabled));
        state.setTextColor(ThemeColor.get(activity,
                e.enabled ? R.attr.cStatusOk : R.attr.cStatusWarn));
        version.setText("v" + e.versionName + " (" + e.versionCode + ")");
    }

    private void bindButtons(View v) {
        boolean self = admin.isSelf(packageName);
        ((Button) v.findViewById(R.id.app_info_open)).setOnClickListener(x -> openApp());
        v.findViewById(R.id.app_info_full).setOnClickListener(x -> {
            if (!TextUtils.isEmpty(packageName)) {
                dialog.dismiss();
                AppDetailFullActivity.open(activity, packageName);
            }
        });
        v.findViewById(R.id.app_info_settings).setOnClickListener(x -> openSettings());
        v.findViewById(R.id.app_info_backup).setOnClickListener(x -> backupApp());
        v.findViewById(R.id.app_info_perm).setOnClickListener(x -> openPermissions());
        v.findViewById(R.id.app_info_clear_cache).setOnClickListener(x -> {
            if (beginBusy()) {
                runOp(() -> admin.clearCache(packageName));
            }
        });
        v.findViewById(R.id.app_info_clear_data).setOnClickListener(x -> {
            if (beginBusy()) {
                confirm(R.string.app_clear_data_title, R.string.app_clear_data_msg,
                        R.string.app_action_clear_data,
                        () -> runOp(() -> admin.clearData(packageName)), this::endBusy);
            }
        });
        v.findViewById(R.id.app_info_force_stop).setOnClickListener(x -> {
            if (beginBusy()) {
                confirm(R.string.app_force_stop_title, R.string.app_force_stop_msg,
                        R.string.app_dlg_ok,
                        () -> runOp(() -> admin.forceStop(packageName)), this::endBusy);
            }
        });
        btnToggle.setEnabled(!self);
        btnToggle.setText(entry != null && entry.enabled
                ? R.string.app_action_disable : R.string.app_action_enable);
        btnToggle.setOnClickListener(x -> onToggleEnable());
        btnUninstall.setEnabled(!self);
        if (entry != null && entry.updatedSystemApp) {
            btnUninstall.setText(R.string.app_action_uninstall_updates);
        } else {
            btnUninstall.setText(R.string.app_action_uninstall);
        }
        btnUninstall.setOnClickListener(x -> confirmUninstall());
    }

    private void loadStorage() {
        final String pkg = packageName;
        textStorage.setText(activity.getString(R.string.app_storage_loading));
        PackageAdminController.runAsync(
                () -> {
                    final PackageAdminController.StorageInfo info = admin.queryStorage(pkg);
                    final String summary = admin.formatStorageSummary(info);
                    activity.runOnUiThread(() ->
                            textStorage.setText(summary != null
                                    ? summary
                                    : activity.getString(R.string.app_storage_unavailable)));
                }, null);
    }

    private void openApp() {
        if (TextUtils.isEmpty(packageName)) {
            return;
        }
        try {
            Intent intent = activity.getPackageManager()
                    .getLaunchIntentForPackage(packageName);
            if (intent == null) {
                Toast.makeText(activity, "该应用没有可启动的入口", Toast.LENGTH_SHORT).show();
                return;
            }
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            activity.startActivity(intent);
        } catch (Exception e) {
            Toast.makeText(activity, "打开失败: " + e.getMessage(), Toast.LENGTH_SHORT).show();
        }
    }

    private void openSettings() {
        if (TextUtils.isEmpty(packageName)) {
            return;
        }
        try {
            Intent intent = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS);
            intent.setData(Uri.parse("package:" + packageName));
            activity.startActivity(intent);
        } catch (Exception e) {
            Toast.makeText(activity, "设置页打开失败: " + e.getMessage(),
                    Toast.LENGTH_SHORT).show();
        }
    }

    private void openPermissions() {
        if (TextUtils.isEmpty(packageName)) {
            return;
        }
        Intent intent = new Intent(activity, AppPermissionsActivity.class);
        intent.putExtra(AppPermissionsActivity.EXTRA_PACKAGE, packageName);
        activity.startActivity(intent);
    }

    private void backupApp() {
        if (TextUtils.isEmpty(packageName) || !beginBusy()) {
            return;
        }
        final String pkg = packageName;
        final String[] result = new String[1];
        PackageAdminController.runAsync(
                () -> result[0] = backupApkFiles(pkg),
                () -> {
                    String msg = result[0] != null ? result[0] : "备份失败";
                    Toast.makeText(activity, msg, Toast.LENGTH_LONG).show();
                    endBusy();
                });
    }

    private String backupApkFiles(String pkg) {
        try {
            ApplicationInfo app = activity.getPackageManager().getApplicationInfo(pkg, 0);
            Set<String> paths = new LinkedHashSet<>();
            if (app.sourceDir != null) {
                paths.add(app.sourceDir);
            }
            if (app.publicSourceDir != null) {
                paths.add(app.publicSourceDir);
            }
            if (app.splitSourceDirs != null) {
                for (String s : app.splitSourceDirs) {
                    paths.add(s);
                }
            }
            if (paths.isEmpty()) {
                return "未找到可备份的安装包";
            }
            File dir = new File(TransferPaths.backupDir(activity),
                    pkg.replaceAll("[^A-Za-z0-9._-]", "_"));
            //noinspection ResultOfMethodCallIgnored
            dir.mkdirs();
            int count = 0;
            for (String path : paths) {
                File src = new File(path);
                if (!src.isFile()) {
                    continue;
                }
                copyFile(src, new File(dir, src.getName()));
                count++;
            }
            return count > 0
                    ? "已备份 " + count + " 个 APK（backups/" + dir.getName() + "）"
                    : "备份失败：没有可复制的文件";
        } catch (PackageManager.NameNotFoundException e) {
            return "包未安装";
        } catch (IOException e) {
            return "备份失败：" + e.getMessage();
        }
    }

    private static void copyFile(File src, File dst) throws IOException {
        try (FileInputStream in = new FileInputStream(src);
             FileOutputStream out = new FileOutputStream(dst)) {
            byte[] buf = new byte[65536];
            int n;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
            }
        }
    }

    private void onToggleEnable() {
        PackageAdminController.AppEntry e = admin.getApp(packageName);
        if (e == null || !beginBusy()) {
            return;
        }
        if (e.enabled) {
            confirm(R.string.app_disable_title, R.string.app_disable_msg,
                    R.string.app_action_disable,
                    () -> runOp(() -> admin.disable(packageName)), this::endBusy);
        } else {
            runOp(() -> admin.enable(packageName));
        }
    }

    private void confirmUninstall() {
        if (!beginBusy()) {
            return;
        }
        final boolean updates = entry != null && entry.updatedSystemApp;
        confirm(updates ? R.string.app_uninstall_updates_title : R.string.app_uninstall_title,
                updates ? R.string.app_uninstall_updates_msg : R.string.app_uninstall_msg,
                updates ? R.string.app_action_uninstall_updates : R.string.app_action_uninstall,
                () -> {
                    final String[] result = new String[1];
                    PackageAdminController.runAsync(
                            () -> result[0] = updates
                                    ? admin.uninstallUpdates(packageName)
                                    : admin.uninstall(packageName),
                            () -> {
                                Toast.makeText(activity,
                                        result[0] != null ? result[0] : "完成",
                                        Toast.LENGTH_SHORT).show();
                                endBusy();
                                if (changed != null) {
                                    changed.onChanged();
                                }
                                if (!updates && admin.getApp(packageName) == null) {
                                    dialog.dismiss();
                                } else {
                                    entry = admin.getApp(packageName);
                                    if (entry != null) {
                                        btnToggle.setText(entry.enabled
                                                ? R.string.app_action_disable
                                                : R.string.app_action_enable);
                                    }
                                }
                            });
                }, this::endBusy);
    }

    private void confirm(int titleRes, int msgRes, int positiveRes,
                         Runnable onPositive, Runnable onNegative) {
        new AlertDialog.Builder(activity)
                .setTitle(titleRes)
                .setMessage(msgRes)
                .setPositiveButton(positiveRes, (d, w) -> onPositive.run())
                .setNegativeButton(R.string.app_dlg_cancel, (d, w) -> onNegative.run())
                .setOnCancelListener(d -> onNegative.run())
                .show();
    }

    /** 后台执行包操作，回主线程 Toast + 刷新状态。 */
    private void runOp(Op op) {
        final String[] result = new String[1];
        PackageAdminController.runAsync(
                () -> result[0] = op.run(),
                () -> {
                    Toast.makeText(activity, result[0] != null ? result[0] : "完成",
                            Toast.LENGTH_SHORT).show();
                    endBusy();
                    if (admin.isSelf(packageName)) {
                        // 自身操作后重建数据
                        activity.recreate();
                        return;
                    }
                    entry = admin.getApp(packageName);
                    if (entry != null) {
                        btnToggle.setText(entry.enabled
                                ? R.string.app_action_disable
                                : R.string.app_action_enable);
                    }
                    if (changed != null) {
                        changed.onChanged();
                    }
                    loadStorage();
                });
    }

    private boolean beginBusy() {
        if (busy) {
            Toast.makeText(activity, "忙，请稍候…", Toast.LENGTH_SHORT).show();
            return false;
        }
        if (TextUtils.isEmpty(packageName)) {
            Toast.makeText(activity, "未指定包名", Toast.LENGTH_SHORT).show();
            return false;
        }
        busy = true;
        return true;
    }

    private void endBusy() {
        busy = false;
    }

    private interface Op {
        String run();
    }
}
