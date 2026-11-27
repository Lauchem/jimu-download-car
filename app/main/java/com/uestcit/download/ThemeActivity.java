package com.uestcit.download;

import android.content.Context;
import android.os.Build;
import android.os.Bundle;

import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;

/**
 * 全应用换肤基类：在 setContentView 之前按主题偏好 setTheme，
 * 让所有页面统一跟随日/夜间配色。
 * attr 引用（?attr/cXxx）会由系统按当前 theme 解析为对应配色，
 * 不依赖车机 ROM 上失效的 AppCompatDelegate / uiMode 机制。
 */
public abstract class ThemeActivity extends AppCompatActivity {

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        boolean night = ThemePrefs.isNight(this);
        setTheme(night
                ? R.style.Theme_UestcitDownload_Night
                : R.style.Theme_UestcitDownload);
        super.onCreate(savedInstanceState);
        // 车机 ROM 上主题里的 statusBarColor/windowLightStatusBar 不生效，
        // 这里用代码再设一次：两模式都用深色底 + 白色图标，保证状态栏可见。
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP && getWindow() != null) {
            getWindow().setStatusBarColor(ContextCompat.getColor(this,
                    night ? R.color.night_status_bar : R.color.day_status_bar));
        }
    }
}
