package com.uestcit.download;

import android.content.Context;
import android.util.TypedValue;

import androidx.annotation.AttrRes;
import androidx.core.content.ContextCompat;

/** 从当前主题的 attr 解析颜色值（配合日/夜间主题切换）。 */
final class ThemeColor {
    private ThemeColor() {
    }

    static int get(Context context, @AttrRes int attr) {
        TypedValue tv = new TypedValue();
        if (context.getTheme().resolveAttribute(attr, tv, true)) {
            return tv.data;
        }
        return ContextCompat.getColor(context, android.R.color.white);
    }
}
