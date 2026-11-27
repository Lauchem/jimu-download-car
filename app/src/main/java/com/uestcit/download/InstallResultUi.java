package com.uestcit.download;

import android.app.Activity;
import android.app.Dialog;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.TextView;

/**
 * 各装包入口共用的安装结果/确认对话框：主题化卡片，不再出现系统灰框。
 */
final class InstallResultUi {

    private static final int MODE_OK = 0;
    private static final int MODE_FAIL = 1;
    private static final int MODE_INFO = 2;

    private InstallResultUi() {
    }

    /** 根据 {@link DownloadInstaller#installApk} 返回文案弹结果框。 */
    static void showFromInstallResult(Activity activity, String result) {
        if (activity == null || activity.isFinishing()) {
            return;
        }
        String summary = result == null ? "" : result.replace('\n', ' ').trim();
        if (summary.contains("已打开安装确认")) {
            show(activity, R.string.install_result_confirm_title,
                    "系统安装界面已打开，请在车机屏幕上点击确认完成安装。", MODE_INFO,
                    R.string.app_dlg_ok, null, 0, null);
            return;
        }
        boolean ok = looksSuccessful(result);
        show(activity,
                ok ? R.string.install_result_ok_title : R.string.install_result_fail_title,
                humanMessage(result), ok ? MODE_OK : MODE_FAIL,
                R.string.app_dlg_ok, null, 0, null);
    }

    /** 弹出成功/失败结果；{@code activity} 已销毁则忽略。 */
    static void show(Activity activity, boolean ok, String summary) {
        String msg = summary == null ? "" : summary.trim();
        show(activity,
                ok ? R.string.install_result_ok_title : R.string.install_result_fail_title,
                msg.isEmpty() ? activity.getString(
                        ok ? R.string.install_result_ok_title : R.string.install_result_fail_title) : msg,
                ok ? MODE_OK : MODE_FAIL,
                R.string.app_dlg_ok, null, 0, null);
    }

    /** 统一风格的确认框（删除历史等复用）。 */
    static void confirm(Activity activity, String title, String message,
                        int positiveText, Runnable onPositive) {
        show(activity, title, message, MODE_INFO,
                positiveText, onPositive, R.string.app_dlg_cancel, null);
    }

    private static void show(Activity activity, int titleRes, String message, int mode,
                             int okTextRes, Runnable onOk, int cancelTextRes, Runnable onCancel) {
        show(activity, activity.getString(titleRes), message, mode,
                okTextRes, onOk, cancelTextRes, onCancel);
    }

    private static void show(Activity activity, String title, String message, int mode,
                             int okTextRes, Runnable onOk, int cancelTextRes, Runnable onCancel) {
        if (activity == null || activity.isFinishing()) {
            return;
        }
        View view = activity.getLayoutInflater().inflate(R.layout.dialog_install_result, null);
        TextView tvTitle = view.findViewById(R.id.dlg_title);
        TextView tvMsg = view.findViewById(R.id.dlg_message);
        ImageView icon = view.findViewById(R.id.dlg_icon);
        FrameLayout iconWrap = view.findViewById(R.id.dlg_icon_wrap);
        Button ok = view.findViewById(R.id.dlg_ok);
        Button cancel = view.findViewById(R.id.dlg_cancel);

        tvTitle.setText(title);
        tvMsg.setText(message == null || message.isEmpty() ? title : message);

        int color;
        int iconRes;
        if (mode == MODE_OK) {
            color = ThemeColor.get(activity, R.attr.cStatusOk);
            iconRes = R.drawable.ic_check;
        } else if (mode == MODE_FAIL) {
            color = ThemeColor.get(activity, R.attr.cStatusDanger);
            iconRes = R.drawable.ic_close;
        } else {
            color = ThemeColor.get(activity, R.attr.cStatusInfo);
            iconRes = R.drawable.ic_shortcut_file;
        }
        icon.setImageResource(iconRes);
        if (iconWrap.getBackground() instanceof GradientDrawable) {
            ((GradientDrawable) iconWrap.getBackground()).setColor(color);
        }
        icon.setColorFilter(Color.WHITE);
        ok.setText(okTextRes);
        if (cancelTextRes != 0) {
            cancel.setVisibility(View.VISIBLE);
            cancel.setText(cancelTextRes);
        }

        final Dialog dialog = new Dialog(activity, R.style.Theme_Uestcit_Dialog_Custom);
        dialog.setContentView(view);
        Window window = dialog.getWindow();
        if (window != null) {
            window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            WindowManager.LayoutParams lp = window.getAttributes();
            lp.width = WindowManager.LayoutParams.WRAP_CONTENT;
            lp.height = WindowManager.LayoutParams.WRAP_CONTENT;
            lp.dimAmount = 0.55f;
            window.setAttributes(lp);
            window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
        }
        ok.setOnClickListener(v -> {
            dialog.dismiss();
            if (onOk != null) {
                onOk.run();
            }
        });
        cancel.setOnClickListener(v -> {
            dialog.dismiss();
            if (onCancel != null) {
                onCancel.run();
            }
        });
        dialog.show();
    }

    /** 去掉「安装成功」前缀，避免标题与正文重复。 */
    private static String humanMessage(String result) {
        String s = result == null ? "" : result.replace('\n', ' ').trim();
        if (s.contains("已打开安装确认")) {
            return "系统安装界面已打开，请在车机屏幕上点击确认完成安装。";
        }
        if (looksSuccessful(s)) {
            String rest = s.replaceFirst("^安装成功[^\\s]*", "").trim();
            return rest.isEmpty() ? "安装包已完成安装，可在「应用管理」中查看。" : rest;
        }
        return s.isEmpty() ? "未返回安装结果" : s;
    }

    /** 根据返回文案粗判是否成功（DownloadInstaller 约定前缀）。 */
    static boolean looksSuccessful(String result) {
        if (result == null) {
            return false;
        }
        return result.trim().startsWith("安装成功");
    }
}
