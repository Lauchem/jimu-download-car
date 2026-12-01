package com.uestcit.download;

import android.content.ActivityNotFoundException;
import android.content.ComponentName;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.view.View;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;

import java.io.File;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 设置：本包自更新、应用管理、内存分析、未知来源、二维码传 APK、U盘安装、厂内 XCDiagnostic，以及重启车机。
 */
public class SettingsActivity extends ThemeActivity {

    /** 厂内诊断入口，与 vendor XCDiagnostic 主 Activity 一致。 */
    private static final ComponentName DIAGNOSTIC_MAIN = new ComponentName(
            "com.ecarx.diagnostic",
            "com.ecarx.diagnostic.MainActivity");

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final ExecutorService io = Executors.newSingleThreadExecutor();

    private DownloadInstaller installer;
    private UpdateChecker updateChecker;

    private TextView textLocalVersion;
    private TextView textUpdateStatus;
    private TextView textSettingsLog;
    private Button btnDownloadUpdate;

    private UpdateChecker.UpdateInfo lastUpdateInfo;
    private volatile boolean busy;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_settings);

        installer = new DownloadInstaller(this);
        updateChecker = new UpdateChecker(this);

        textLocalVersion = findViewById(R.id.text_local_version);
        textUpdateStatus = findViewById(R.id.text_update_status);
        textSettingsLog = findViewById(R.id.text_settings_log);
        btnDownloadUpdate = findViewById(R.id.btn_download_update);

        bindRow(R.id.row_app_manage, R.string.settings_app_manage_entry,
                R.string.settings_app_manage_hint, R.drawable.ic_shortcut_apps, R.color.short_apps);
        bindRow(R.id.row_device_info, R.string.settings_device_info_entry,
                R.string.settings_device_info_hint, R.drawable.ic_shortcut_device, R.color.short_device);
        bindRow(R.id.row_mem_stats, R.string.settings_mem_stats_entry,
                R.string.settings_mem_stats_hint, R.drawable.ic_shortcut_mem, R.color.short_mem);
        bindRow(R.id.row_unknown_sources, R.string.settings_unknown_entry,
                R.string.settings_unknown_hint, R.drawable.ic_shortcut_unknown, R.color.short_unknown);
        bindRow(R.id.row_local_apk, R.string.settings_local_apk_entry,
                R.string.settings_local_apk_hint, R.drawable.ic_shortcut_local_apk,
                R.color.short_local_apk);
        bindRow(R.id.row_qr_apk_transfer, R.string.settings_qr_apk_entry,
                R.string.settings_qr_apk_hint, R.drawable.ic_shortcut_qr, R.color.short_qr);
        bindRow(R.id.row_usb_apk_install, R.string.settings_usb_apk_entry,
                R.string.settings_usb_apk_hint, R.drawable.ic_shortcut_usb, R.color.short_usb);
        bindRow(R.id.row_file_xfer, R.string.settings_file_xfer_entry,
                R.string.settings_file_xfer_hint, R.drawable.ic_shortcut_file, R.color.short_file);
        bindRow(R.id.row_auto_start, R.string.settings_auto_start_entry,
                R.string.settings_auto_start_hint, R.drawable.ic_shortcut_auto_start,
                R.color.short_auto_start);
        bindRow(R.id.row_junk, R.string.settings_junk_entry,
                R.string.settings_junk_hint, R.drawable.ic_shortcut_junk,
                R.color.short_junk);
        bindRow(R.id.row_open_diagnostic, R.string.settings_diagnostic_entry,
                R.string.settings_diagnostic_hint, R.drawable.ic_shortcut_diag, R.color.short_diag);
        bindRow(R.id.row_reboot_ihu, R.string.settings_reboot_entry,
                R.string.settings_reboot_hint, R.drawable.ic_shortcut_reboot, R.color.short_reboot);
        bindDebugSwitch();

        findViewById(R.id.btn_back).setOnClickListener(v -> finish());
        findViewById(R.id.btn_check_update).setOnClickListener(v -> checkUpdate());
        btnDownloadUpdate.setOnClickListener(v -> downloadAndInstallUpdate());
        findViewById(R.id.row_app_manage).setOnClickListener(v ->
                startActivity(new Intent(this, AppListActivity.class)));
        findViewById(R.id.row_device_info).setOnClickListener(v ->
                startActivity(new Intent(this, DeviceInfoActivity.class)));
        findViewById(R.id.row_mem_stats).setOnClickListener(v ->
                startActivity(new Intent(this, ProcessMemStatsActivity.class)));
        findViewById(R.id.row_unknown_sources).setOnClickListener(v ->
                startActivity(new Intent(this, UnknownSourcesActivity.class)));
        findViewById(R.id.row_local_apk).setOnClickListener(v ->
                startActivity(new Intent(this, LocalApkSearchActivity.class)));
        findViewById(R.id.row_qr_apk_transfer).setOnClickListener(v ->
                startActivity(new Intent(this, QrApkTransferActivity.class)));
        findViewById(R.id.row_usb_apk_install).setOnClickListener(v ->
                startActivity(new Intent(this, UsbApkInstallActivity.class)));
        findViewById(R.id.row_file_xfer).setOnClickListener(v ->
                startActivity(new Intent(this, FileTransferActivity.class)));
        findViewById(R.id.row_auto_start).setOnClickListener(v ->
                startActivity(new Intent(this, BootAutoStartActivity.class)));
        findViewById(R.id.row_junk).setOnClickListener(v ->
                startActivity(new Intent(this, JunkCleanActivity.class)));
        findViewById(R.id.row_open_diagnostic).setOnClickListener(v -> openDiagnostic());
        findViewById(R.id.row_reboot_ihu).setOnClickListener(v -> confirmRebootIhu());

        try {
            PackageInfo pi = getPackageManager().getPackageInfo(getPackageName(), 0);
            textLocalVersion.setText(getString(R.string.local_version_fmt,
                    pi.versionName, pi.versionCode));
        } catch (Exception e) {
            textLocalVersion.setText("本机版本读取失败");
        }
    }

    private void bindRow(int rowId, int titleRes, int descRes, int iconRes, int colorRes) {
        View row = findViewById(rowId);
        if (row == null) {
            return;
        }
        ((TextView) row.findViewById(R.id.row_title)).setText(titleRes);
        ((TextView) row.findViewById(R.id.row_desc)).setText(descRes);
        ((ImageView) row.findViewById(R.id.row_icon)).setImageResource(iconRes);
        android.graphics.drawable.GradientDrawable tile =
                new android.graphics.drawable.GradientDrawable();
        tile.setColor(androidx.core.content.ContextCompat.getColor(this, colorRes));
        tile.setCornerRadius(11 * getResources().getDisplayMetrics().density);
        ((View) row.findViewById(R.id.row_icon).getParent()).setBackground(tile);
    }

    /**
     * 调测模式开关：默认关闭；开启时弹警告确认。
     * 仅控制二维码/文件管理页是否显示调试地址，不影响热点扫码主流程。
     */
    private void bindDebugSwitch() {
        View row = findViewById(R.id.row_debug_mode);
        if (row == null) {
            return;
        }
        final android.widget.Switch sw = row.findViewById(R.id.debug_switch);
        sw.setChecked(DebugModePrefs.isEnabled(this));
        sw.setOnCheckedChangeListener((button, checked) -> {
            if (checked) {
                // 开启需二次确认警告
                sw.setOnCheckedChangeListener(null);
                sw.setChecked(false);
                new AlertDialog.Builder(this)
                        .setTitle(R.string.settings_debug_on_title)
                        .setMessage(R.string.settings_debug_on_msg)
                        .setPositiveButton(R.string.app_dlg_ok, (d, w) -> {
                            DebugModePrefs.setEnabled(this, true);
                            sw.setChecked(true);
                            setLog(getString(R.string.settings_debug_on));
                            Toast.makeText(this, R.string.settings_debug_on,
                                    Toast.LENGTH_SHORT).show();
                            attachDebugListener(sw);
                        })
                        .setNegativeButton(R.string.app_dlg_cancel,
                                (d, w) -> attachDebugListener(sw))
                        .setOnCancelListener(d -> attachDebugListener(sw))
                        .show();
            } else {
                DebugModePrefs.setEnabled(this, false);
                setLog(getString(R.string.settings_debug_off));
                Toast.makeText(this, R.string.settings_debug_off,
                        Toast.LENGTH_SHORT).show();
            }
        });
    }

    private void attachDebugListener(android.widget.Switch sw) {
        sw.setOnCheckedChangeListener((button, checked) -> {
            if (checked) {
                new AlertDialog.Builder(this)
                        .setTitle(R.string.settings_debug_on_title)
                        .setMessage(R.string.settings_debug_on_msg)
                        .setPositiveButton(R.string.app_dlg_ok, (d, w) -> {
                            DebugModePrefs.setEnabled(this, true);
                            sw.setChecked(true);
                        })
                        .setNegativeButton(R.string.app_dlg_cancel,
                                (d, w) -> sw.setChecked(false))
                        .setOnCancelListener(d -> sw.setChecked(false))
                        .show();
            } else {
                DebugModePrefs.setEnabled(this, false);
            }
        });
    }

    /**
     * 显式拉起 XCDiagnostic；未安装或组件不可用时写入底栏 log。
     */
    private void openDiagnostic() {
        Intent intent = new Intent(Intent.ACTION_MAIN);
        intent.addCategory(Intent.CATEGORY_LAUNCHER);
        intent.setComponent(DIAGNOSTIC_MAIN);
        try {
            startActivity(intent);
            setLog("已打开 Diagnostic");
        } catch (ActivityNotFoundException e) {
            setLog("Diagnostic 未安装或无法启动");
        } catch (Exception e) {
            String msg = e.getMessage();
            setLog("打开 Diagnostic 失败: " + (msg != null ? msg : e.getClass().getSimpleName()));
        }
    }

    /**
     * 二次确认后调用 {@link PowerManager#reboot(String)} 重启本机。
     * 需 Manifest REBOOT + system UID；失败时写底栏，不吞异常细节。
     */
    private void confirmRebootIhu() {
        new AlertDialog.Builder(this)
                .setTitle(R.string.settings_reboot_title)
                .setMessage(R.string.settings_reboot_msg)
                .setPositiveButton(R.string.app_dlg_ok, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        rebootIhu();
                    }
                })
                .setNegativeButton(R.string.app_dlg_cancel, null)
                .show();
    }

    /** 立即请求系统重启；正常路径进程会被干掉，走到 catch 才是失败。 */
    private void rebootIhu() {
        setLog("正在重启车机…");
        try {
            PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
            if (pm == null) {
                setLog("重启失败: PowerManager 不可用");
                return;
            }
            pm.reboot(null);
        } catch (Exception e) {
            String msg = e.getMessage();
            setLog("重启失败: " + (msg != null ? msg : e.getClass().getSimpleName()));
        }
    }

    @Override
    protected void onDestroy() {
        io.shutdownNow();
        super.onDestroy();
    }

    private void checkUpdate() {
        if (!tryBeginBusy()) {
            return;
        }
        setLog("检测自更新…");
        io.execute(() -> {
            try {
                UpdateChecker.UpdateInfo info =
                        updateChecker.check(UpdateChecker.DEFAULT_BASE);
                mainHandler.post(() -> {
                    lastUpdateInfo = info;
                    textUpdateStatus.setText(info.message);
                    btnDownloadUpdate.setEnabled(info.updateAvailable
                            || (info.apkUrl != null && !info.apkUrl.isEmpty()));
                    setLog(info.message);
                    endBusy();
                });
            } catch (Exception e) {
                mainHandler.post(() -> {
                    textUpdateStatus.setText("失败: " + e.getMessage());
                    setLog("检测失败: " + e.getMessage());
                    endBusy();
                });
            }
        });
    }

    private void downloadAndInstallUpdate() {
        if (lastUpdateInfo == null || lastUpdateInfo.apkUrl == null) {
            setLog("请先检测更新");
            return;
        }
        if (!tryBeginBusy()) {
            return;
        }
        final String apkUrl = lastUpdateInfo.apkUrl;
        setLog("开始下载…");
        io.execute(() -> {
            try {
                File apk = installer.download(apkUrl, "self-update.apk", line ->
                        mainHandler.post(() -> setLog(line)));
                String result = installer.installApk(apk, line ->
                        mainHandler.post(() -> setLog(line)));
                mainHandler.post(() -> {
                    setLog(result);
                    endBusy();
                    InstallResultUi.showFromInstallResult(SettingsActivity.this, result);
                });
            } catch (Exception e) {
                mainHandler.post(() -> {
                    setLog("失败: " + e.getMessage());
                    endBusy();
                    InstallResultUi.show(SettingsActivity.this, false,
                            "安装失败：" + e.getMessage());
                });
            }
        });
    }

    private boolean tryBeginBusy() {
        if (busy) {
            setLog("忙，请稍候…");
            return false;
        }
        busy = true;
        return true;
    }

    private void endBusy() {
        busy = false;
    }

    private void setLog(String text) {
        if (text == null) {
            return;
        }
        // 底栏单行摘要；过长截断尾部
        String one = text.replace('\n', ' ').trim();
        if (one.length() > 160) {
            one = one.substring(0, 157) + "…";
        }
        textSettingsLog.setText(one);
    }
}
