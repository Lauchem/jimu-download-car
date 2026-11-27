package com.uestcit.download;

import android.content.Context;
import android.content.SharedPreferences;

/** 日/夜间主题偏好：持久化到 SharedPreferences，默认夜间。 */
public final class ThemePrefs {

    private static final String PREFS = "theme_prefs";
    private static final String KEY_NIGHT = "night";

    private ThemePrefs() {
    }

    private static SharedPreferences prefs(Context context) {
        return context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    /** 当前是否夜间。默认夜间（与原深石墨配色一致）。 */
    public static boolean isNight(Context context) {
        return prefs(context).getBoolean(KEY_NIGHT, true);
    }

    /** 切换偏好；返回切换后是否夜间。 */
    public static boolean toggle(Context context) {
        boolean night = !isNight(context);
        prefs(context).edit().putBoolean(KEY_NIGHT, night).apply();
        return night;
    }
}
