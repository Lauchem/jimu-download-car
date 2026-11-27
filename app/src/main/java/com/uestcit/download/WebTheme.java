package com.uestcit.download;

/**
 * 两个网页（文件管理器、传 APK）共用的配色变量。
 * 由 App 的日/夜偏好直接注入，保证网页与车机界面主题一致，
 * 不依赖手机/电脑浏览器的 prefers-color-scheme。
 */
final class WebTheme {

    private WebTheme() {
    }

    static String css(boolean night) {
        return night
                ? ":root{--bg:#101825;--card:#1b2839;--fg:#e6edf5;--mut:#94a6ba;"
                    + "--ac:#33c7a5;--line:#2b3c54;--dg:#ef9fac;"
                    + "--shadow:#0008;--mask:#000b}"
                : ":root{--bg:#f4f7fa;--card:#ffffff;--fg:#16202f;--mut:#6b7f95;"
                    + "--ac:#1d9e75;--line:#e1e8f0;--dg:#c4384b;"
                    + "--shadow:#1b304020;--mask:#16202f66}";
    }
}
