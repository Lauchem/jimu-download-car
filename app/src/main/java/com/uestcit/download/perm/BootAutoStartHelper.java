package com.uestcit.download.perm;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.text.TextUtils;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 开机自启管理：启停声明了 BOOT_COMPLETED 系列广播的接收器。
 * 与官方新版语义一致，不依赖厂商私有 AppOps。
 */
public final class BootAutoStartHelper {

    private static final String[] BOOT_ACTIONS = {
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_LOCKED_BOOT_COMPLETED,
            "android.intent.action.QUICKBOOT_POWERON",
            "com.htc.intent.action.QUICKBOOT_POWERON"
    };

    private final Context context;

    public BootAutoStartHelper(Context context) {
        this.context = context.getApplicationContext();
    }

    /** 只列出确实声明了开机广播的组件，按组件名去重。 */
    public List<ComponentName> listBootReceivers(String packageName) {
        if (TextUtils.isEmpty(packageName)) {
            return Collections.emptyList();
        }
        PackageManager pm = context.getPackageManager();
        Set<String> seen = new LinkedHashSet<>();
        List<ComponentName> out = new ArrayList<>();
        for (String action : BOOT_ACTIONS) {
            Intent intent = new Intent(action);
            List<ResolveInfo>ris;
            try {
                ris = pm.queryBroadcastReceivers(intent,
                        PackageManager.MATCH_DISABLED_COMPONENTS);
            } catch (Exception e) {
                continue;
            }
            if (ris == null) {
                continue;
            }
            for (ResolveInfo ri : ris) {
                ActivityInfo ai = ri.activityInfo;
                if (ai == null || !packageName.equals(ai.packageName)
                        || TextUtils.isEmpty(ai.name)) {
                    continue;
                }
                ComponentName cn = new ComponentName(ai.packageName, ai.name);
                if (seen.add(cn.flattenToString())) {
                    out.add(cn);
                }
            }
        }
        return out;
    }

    public boolean hasBootReceivers(String packageName) {
        return !listBootReceivers(packageName).isEmpty();
    }

    /** 任一相关接收器有效即视为允许自启。 */
    public boolean isAllowed(String packageName) {
        List<ComponentName> comps = listBootReceivers(packageName);
        if (comps.isEmpty()) {
            return false;
        }
        PackageManager pm = context.getPackageManager();
        for (ComponentName cn : comps) {
            if (isComponentEffectivelyEnabled(pm, cn)) {
                return true;
            }
        }
        return false;
    }

    private static boolean isComponentEffectivelyEnabled(PackageManager pm,
                                                          ComponentName cn) {
        int state = pm.getComponentEnabledSetting(cn);
        if (state == PackageManager.COMPONENT_ENABLED_STATE_DISABLED
                || state == PackageManager.COMPONENT_ENABLED_STATE_DISABLED_USER
                || state == PackageManager.COMPONENT_ENABLED_STATE_DISABLED_UNTIL_USED) {
            return false;
        }
        if (state == PackageManager.COMPONENT_ENABLED_STATE_ENABLED) {
            return true;
        }
        try {
            ActivityInfo info = pm.getReceiverInfo(cn,
                    PackageManager.MATCH_DISABLED_COMPONENTS);
            return info != null && info.enabled;
        } catch (PackageManager.NameNotFoundException e) {
            return false;
        }
    }

    /** 启停该包所有开机接收器；返回给用户看的摘要。 */
    public String setAllowed(String packageName, boolean allow) {
        if (TextUtils.isEmpty(packageName)) {
            return "失败：参数无效";
        }
        List<ComponentName> comps = listBootReceivers(packageName);
        if (comps.isEmpty()) {
            return "失败：无开机自启组件";
        }
        PackageManager pm = context.getPackageManager();
        int state = allow ? PackageManager.COMPONENT_ENABLED_STATE_ENABLED
                : PackageManager.COMPONENT_ENABLED_STATE_DISABLED;
        int ok = 0;
        int fail = 0;
        String firstError = null;
        for (ComponentName cn : comps) {
            try {
                pm.setComponentEnabledSetting(cn, state,
                        PackageManager.DONT_KILL_APP);
                ok++;
            } catch (Exception e) {
                fail++;
                if (firstError == null) {
                    firstError = e.getClass().getSimpleName();
                    if (e.getMessage() != null) {
                        firstError += ": " + e.getMessage();
                    }
                }
            }
        }
        if (fail == 0) {
            return allow ? "已允许开机自启（" + ok + " 个组件）"
                    : "已禁止开机自启（" + ok + " 个组件）";
        }
        return "部分失败：成功 " + ok + " / 失败 " + fail
                + (firstError != null ? "（" + firstError + "）" : "");
    }

    public String describe(String packageName) {
        List<ComponentName> comps = listBootReceivers(packageName);
        return "开机接收器 " + comps.size() + " 个 · "
                + (isAllowed(packageName) ? "允许" : "禁止");
    }
}
