package com.uestcit.download;

import android.content.Context;
import android.content.SharedPreferences;

/**
 * 调测模式开关（默认关闭）。
 * 开启后二维码传 APK / 文件管理页才显示「其它可访问地址」「网卡候选」等调试信息；
 * 关闭时仅保留热点扫码传输，面向实车用户。
 */
public final class DebugModePrefs {

    private static final String PREFS = "debug_mode_prefs";
    private static final String KEY_ENABLED = "enabled";

    private DebugModePrefs() {
    }

    public static boolean isEnabled(Context context) {
        return context.getApplicationContext()
                .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getBoolean(KEY_ENABLED, false);
    }

    public static void setEnabled(Context context, boolean enabled) {
        context.getApplicationContext()
                .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().putBoolean(KEY_ENABLED, enabled).apply();
    }
}
