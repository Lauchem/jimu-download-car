package com.uestcit.download;

import android.content.Context;
import android.text.TextUtils;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * 把应用详情字段填充为信息行视图（key / value 两列），
 * 供应用管理右侧面板与居中悬浮窗共用，避免重复代码。
 */
final class AppInfoRows {

    private AppInfoRows() {
    }

    /**
     * 填充「基本信息」分组。
     * 原则：只展示系统能可靠取到的字段；取自应用私有 meta 的 groupName/appTag/
     * description 大多为空，若展示会出现一排 "-" 显得信息残缺，故有值才显示。
     */
    static void fillBasic(Context ctx, LinearLayout container,
                          PackageAdminController.AppEntry e) {
        container.removeAllViews();
        String kind = e.systemApp
                ? ctx.getString(R.string.app_badge_system)
                : ctx.getString(R.string.app_badge_user);
        String state = e.enabled
                ? ctx.getString(R.string.app_state_enabled)
                : ctx.getString(R.string.app_state_disabled);
        // 与参考应用字段顺序一致，中文 UI：名称 / 用户组 / 包名 / 版本 / 进程 / 类型 / 状态
        add(ctx, container, ctx.getString(R.string.info_label_name), e.label);
        addIfPresent(ctx, container, ctx.getString(R.string.info_label_group), e.groupName);
        addIfPresent(ctx, container, ctx.getString(R.string.info_label_tag), e.appTag);
        addIfPresent(ctx, container, ctx.getString(R.string.info_label_desc), e.description);
        add(ctx, container, ctx.getString(R.string.info_label_pkg), e.packageName);
        add(ctx, container, ctx.getString(R.string.info_label_version_name), e.versionName);
        addIfPresent(ctx, container, ctx.getString(R.string.info_label_version_code),
                e.versionCode > 0 ? String.valueOf(e.versionCode) : null);
        add(ctx, container, ctx.getString(R.string.info_label_process), e.processName);
        add(ctx, container, ctx.getString(R.string.info_label_kind), kind);
        add(ctx, container, ctx.getString(R.string.info_label_state), state);
    }

    /** 填充「更多信息」分组；同样跳过取不到的字段。 */
    static void fillMore(Context ctx, LinearLayout container,
                         PackageAdminController.AppEntry e) {
        container.removeAllViews();
        addIfPresent(ctx, container, ctx.getString(R.string.info_label_target_sdk),
                e.targetSdk > 0 ? String.valueOf(e.targetSdk) : null);
        addIfPresent(ctx, container, ctx.getString(R.string.info_label_min_sdk),
                e.minSdk > 0 ? String.valueOf(e.minSdk) : null);
        addIfPresent(ctx, container, ctx.getString(R.string.info_label_sign_md5),
                e.signatureMd5);
        addIfPresent(ctx, container, ctx.getString(R.string.info_label_install_time),
                formatTime(e.firstInstallTime));
        addIfPresent(ctx, container, ctx.getString(R.string.info_label_update_time),
                formatTime(e.lastUpdateTime));
        addIfPresent(ctx, container, ctx.getString(R.string.info_label_data_dir), e.dataDir);
        addIfPresent(ctx, container, ctx.getString(R.string.info_label_source_dir), e.sourceDir);
    }

    /** 空值行不渲染，避免详情页出现一串 "-"。 */
    private static void addIfPresent(Context ctx, LinearLayout container, String key, String value) {
        if (!TextUtils.isEmpty(value)) {
            add(ctx, container, key, value);
        }
    }

    private static String formatTime(long millis) {
        if (millis <= 0L) {
            return null;
        }
        try {
            return new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault())
                    .format(new Date(millis));
        } catch (Throwable t) {
            return String.valueOf(millis);
        }
    }

    private static void add(Context ctx, LinearLayout container, String key, String value) {
        View v = LayoutInflater.from(ctx).inflate(R.layout.item_app_info_row, container, false);
        ((TextView) v.findViewById(R.id.info_row_key)).setText(key);
        ((TextView) v.findViewById(R.id.info_row_value)).setText(
                TextUtils.isEmpty(value) ? "-" : value);
        container.addView(v);
    }
}
