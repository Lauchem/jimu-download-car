package com.uestcit.download;

import android.content.Context;
import android.content.SharedPreferences;
import android.text.TextUtils;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** 首页快捷卡片的顺序与可见集合，持久化到 SharedPreferences。 */
public final class ShortcutPrefs {

    private static final String PREFS = "home_shortcuts";
    // v1.2.2：默认卡按参考图改为 应用管理/扫码传APK/文件传输/U盘安装/开机自启
    // 换 key 让老用户也看到新默认
    private static final String KEY_ORDER = "order_v7";

    private final SharedPreferences prefs;

    public ShortcutPrefs(Context context) {
        prefs = context.getApplicationContext()
                .getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    /** 读取已启用卡片（按保存顺序）；从未设置过则返回默认集合。 */
    public List<HomeShortcut> load() {
        String raw = prefs.getString(KEY_ORDER, null);
        List<HomeShortcut> result = new ArrayList<>();
        if (raw == null) {
            for (String id : HomeShortcut.DEFAULT_IDS) {
                HomeShortcut s = HomeShortcut.byId(id);
                if (s != null) {
                    result.add(s);
                }
            }
            return result;
        }
        if (!TextUtils.isEmpty(raw)) {
            for (String id : raw.split(",")) {
                HomeShortcut s = HomeShortcut.byId(id.trim());
                if (s != null) {
                    result.add(s);
                }
            }
        }
        return result;
    }

    /** 保存当前顺序与集合。 */
    public void save(List<HomeShortcut> items) {
        Set<String> seen = new LinkedHashSet<>();
        StringBuilder sb = new StringBuilder();
        for (HomeShortcut s : items) {
            if (seen.add(s.id)) {
                if (sb.length() > 0) {
                    sb.append(',');
                }
                sb.append(s.id);
            }
        }
        prefs.edit().putString(KEY_ORDER, sb.toString()).apply();
    }

    /** 恢复默认卡片集合（当前 5 张，铺满首行）。 */
    public void reset() {
        prefs.edit().putString(KEY_ORDER, join(HomeShortcut.DEFAULT_IDS)).apply();
    }

    private static void appendIfMissing(List<HomeShortcut> items, String id) {
        for (HomeShortcut s : items) {
            if (s.id.equals(id)) {
                return;
            }
        }
        HomeShortcut s = HomeShortcut.byId(id);
        if (s != null) {
            items.add(s);
        }
    }

    private static String join(List<String> ids) {
        StringBuilder sb = new StringBuilder();
        for (String id : ids) {
            if (sb.length() > 0) {
                sb.append(',');
            }
            sb.append(id);
        }
        return sb.toString();
    }
}
