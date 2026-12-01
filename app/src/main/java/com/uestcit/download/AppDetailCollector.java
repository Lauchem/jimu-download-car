package com.uestcit.download;

import android.content.Context;
import android.content.pm.ActivityInfo;
import android.content.pm.ApplicationInfo;
import android.content.pm.ComponentInfo;
import android.content.pm.FeatureInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.PermissionInfo;
import android.content.pm.ProviderInfo;
import android.content.pm.ServiceInfo;
import android.content.pm.Signature;
import android.os.Build;
import android.os.Bundle;
import android.text.TextUtils;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.lang.reflect.Field;
import java.security.MessageDigest;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 应用完整信息采集：为「应用详情·完整信息」页提供分组数据。
 * 全部只读 PackageManager / ApplicationInfo，不做任何修改。
 * 分组顺序参照同类工具：基本信息 → 安装与存储 → 系统标志 → ABI → 组件统计
 * → 四大组件清单 → 请求权限 → 自定义权限 → 签名指纹 → 特性/共享库/Meta-data。
 */
final class AppDetailCollector {

    static final int NORMAL = 0;
    static final int OK = 1;
    static final int WARN = 2;
    static final int INFO = 3;

    /** 一行信息：key + value + 状态色 + 可选的「打开」目标类名。 */
    static final class Row {
        final String key;
        final String value;
        final int status;
        final String action;

        Row(String key, String value, int status, String action) {
            this.key = key;
            this.value = value;
            this.status = status;
            this.action = action;
        }

        static Row of(String k, String v) {
            return new Row(k, v, NORMAL, null);
        }

        static Row of(String k, String v, int s) {
            return new Row(k, v, s, null);
        }
    }

    static final class Group {
        final String title;
        final List<Row> rows = new ArrayList<>();

        Group(String title) {
            this.title = title;
        }

        Group add(String k, String v) {
            rows.add(Row.of(k, v));
            return this;
        }

        Group add(String k, String v, int s) {
            rows.add(Row.of(k, v, s));
            return this;
        }

        Group add(String k, String v, int s, String action) {
            rows.add(new Row(k, v, s, action));
            return this;
        }
    }

    private static final int FLAG_HAS_CODE = 1 << 2;
    private static final int FLAG_ALLOW_CLEAR_USER_DATA = 1 << 6;
    private static final int FLAG_UPDATED_SYSTEM_APP = 1 << 7;
    private static final int FLAG_SYSTEM = 1 << 0;

    private static final Map<String, String> PERMISSION_LABELS = new HashMap<>();

    static {
        PERMISSION_LABELS.put("android.permission.INTERNET", "访问网络");
        PERMISSION_LABELS.put("android.permission.ACCESS_NETWORK_STATE", "检查网络状态");
        PERMISSION_LABELS.put("android.permission.FOREGROUND_SERVICE", "前台服务");
        PERMISSION_LABELS.put("android.permission.RECEIVE_BOOT_COMPLETED", "开机自启动");
        PERMISSION_LABELS.put("android.permission.WAKE_LOCK", "防止休眠");
        PERMISSION_LABELS.put("android.permission.ACCESS_WIFI_STATE", "获取 WiFi 状态");
        PERMISSION_LABELS.put("android.permission.CHANGE_WIFI_STATE", "修改 WiFi 状态");
        PERMISSION_LABELS.put("android.permission.CHANGE_WIFI_MULTICAST_STATE", "WiFi 多播");
        PERMISSION_LABELS.put("android.permission.BLUETOOTH", "使用蓝牙");
        PERMISSION_LABELS.put("android.permission.BLUETOOTH_ADMIN", "管理蓝牙");
        PERMISSION_LABELS.put("android.permission.BLUETOOTH_CONNECT", "连接蓝牙设备");
        PERMISSION_LABELS.put("android.permission.BLUETOOTH_SCAN", "扫描蓝牙设备");
        PERMISSION_LABELS.put("android.permission.BLUETOOTH_ADVERTISE", "蓝牙广播");
        PERMISSION_LABELS.put("android.permission.ACCESS_FINE_LOCATION", "精确位置");
        PERMISSION_LABELS.put("android.permission.ACCESS_COARSE_LOCATION", "粗略位置");
        PERMISSION_LABELS.put("android.permission.READ_EXTERNAL_STORAGE", "读取存储");
        PERMISSION_LABELS.put("android.permission.WRITE_EXTERNAL_STORAGE", "写入存储");
        PERMISSION_LABELS.put("android.permission.READ_MEDIA_IMAGES", "读取图片");
        PERMISSION_LABELS.put("android.permission.CAMERA", "相机");
        PERMISSION_LABELS.put("android.permission.RECORD_AUDIO", "录音");
        PERMISSION_LABELS.put("android.permission.READ_PHONE_STATE", "读取电话状态");
        PERMISSION_LABELS.put("android.permission.CALL_PHONE", "拨打电话");
        PERMISSION_LABELS.put("android.permission.SEND_SMS", "发送短信");
        PERMISSION_LABELS.put("android.permission.RECEIVE_SMS", "接收短信");
        PERMISSION_LABELS.put("android.permission.VIBRATE", "振动");
        PERMISSION_LABELS.put("android.permission.SYSTEM_ALERT_WINDOW", "悬浮窗");
        PERMISSION_LABELS.put("android.permission.WRITE_SETTINGS", "修改系统设置");
        PERMISSION_LABELS.put("android.permission.INSTALL_PACKAGES", "安装应用");
        PERMISSION_LABELS.put("android.permission.DELETE_PACKAGES", "卸载应用");
        PERMISSION_LABELS.put("android.permission.READ_LOGS", "读取系统日志");
        PERMISSION_LABELS.put("android.permission.MOUNT_UNMOUNT_FILESYSTEMS", "挂载文件系统");
        PERMISSION_LABELS.put("android.permission.CHANGE_CONFIGURATION", "修改系统配置");
        PERMISSION_LABELS.put("android.permission.RESTART_PACKAGES", "重启应用进程");
        PERMISSION_LABELS.put("android.permission.KILL_BACKGROUND_PROCESSES", "结束后台进程");
        PERMISSION_LABELS.put("android.permission.PACKAGE_USAGE_STATS", "应用使用情况");
        PERMISSION_LABELS.put("android.permission.QUERY_ALL_PACKAGES", "查询所有应用");
        PERMISSION_LABELS.put("android.permission.SCHEDULE_EXACT_ALARM", "精确闹钟");
        PERMISSION_LABELS.put("android.permission.POST_NOTIFICATIONS", "发送通知");
        PERMISSION_LABELS.put("android.permission.ACCESS_BACKGROUND_LOCATION", "后台定位");
        PERMISSION_LABELS.put("android.permission.FOREGROUND_SERVICE_SPECIAL_USE", "特殊前台服务");
        PERMISSION_LABELS.put("android.permission.READ_INPUT_STATE", "读取输入状态");
    }

    private final Context ctx;
    private final PackageManager pm;

    AppDetailCollector(Context ctx) {
        this.ctx = ctx.getApplicationContext();
        this.pm = ctx.getPackageManager();
    }

    /** 同步采集，须在后台线程调用（签名 X509 解析略耗时）。 */
    List<Group> collect(String pkg) {
        List<Group> out = new ArrayList<>();
        PackageInfo pi = null;
        ApplicationInfo ai = null;
        int flags = PackageManager.GET_META_DATA
                | PackageManager.GET_ACTIVITIES
                | PackageManager.GET_SERVICES
                | PackageManager.GET_RECEIVERS
                | PackageManager.GET_PROVIDERS
                | PackageManager.GET_PERMISSIONS
                | 0x08000000; // GET_SIGNING_CERTIFICATES (API 28)
        try {
            pi = pm.getPackageInfo(pkg, flags);
        } catch (Throwable ignored) {
        }
        if (pi != null) {
            ai = pi.applicationInfo;
        }
        if (ai == null) {
            try {
                ai = pm.getApplicationInfo(pkg, PackageManager.GET_META_DATA);
            } catch (Throwable ignored) {
            }
        }
        if (ai == null) {
            Group g = new Group("基本信息");
            g.add("包名", pkg);
            g.add("说明", "系统未返回该应用的信息");
            out.add(g);
            return out;
        }

        String label = "";
        try {
            CharSequence c = ai.loadLabel(pm);
            label = c != null ? c.toString() : "";
        } catch (Throwable ignored) {
        }
        if (TextUtils.isEmpty(label)) {
            label = pkg;
        }
        int versionCode = pi != null ? pi.versionCode : 0;
        String versionName = pi != null && pi.versionName != null ? pi.versionName : "";

        // ---- 1. 基本信息 ----
        Group basic = new Group("基本信息");
        basic.add("应用名称", label);
        basic.add("包名 (Package Name)", pkg);
        basic.add("版本名称", versionName);
        basic.add("版本号 (VersionCode)", versionCode > 0 ? String.valueOf(versionCode) : "未知");
        basic.add("进程名 (ProcessName)", !TextUtils.isEmpty(ai.processName) ? ai.processName : pkg);
        basic.add("应用类型", (ai.flags & FLAG_SYSTEM) != 0 ? "系统应用" : "用户应用");
        int enabledSetting;
        try {
            enabledSetting = pm.getApplicationEnabledSetting(pkg);
        } catch (Throwable t) {
            enabledSetting = PackageManager.COMPONENT_ENABLED_STATE_DEFAULT;
        }
        boolean enabled = ai.enabled
                && enabledSetting != PackageManager.COMPONENT_ENABLED_STATE_DISABLED
                && enabledSetting != PackageManager.COMPONENT_ENABLED_STATE_DISABLED_USER;
        basic.add("应用状态", enabled ? "已启用" : "已停用", enabled ? OK : WARN);
        if ((ai.flags & FLAG_UPDATED_SYSTEM_APP) != 0) {
            basic.add("系统更新", "已安装更新", INFO);
        }
        out.add(basic);

        // ---- 2. 安装与存储 ----
        Group install = new Group("安装与存储");
        long first = pi != null ? pi.firstInstallTime : 0L;
        long last = pi != null ? pi.lastUpdateTime : 0L;
        install.add("首次安装 (firstInstallTime)", time(first));
        install.add("最后更新 (lastUpdateTime)", time(last));
        int installLoc = reflectInt(ai, "installLocation", -1);
        String loc;
        switch (installLoc) {
            case 0:
                loc = "内部存储 (internal)";
                break;
            case 1:
                loc = "外部存储 (external)";
                break;
            case 2:
                loc = "自动 (auto)";
                break;
            default:
                loc = "unsupported";
                break;
        }
        install.add("安装位置 (安装策略)", loc);
        String installer = null;
        try {
            installer = pm.getInstallerPackageName(pkg);
        } catch (Throwable ignored) {
        }
        install.add("安装来源 (Installer Package)", !TextUtils.isEmpty(installer) ? installer : "未知");
        String sourceDir = !TextUtils.isEmpty(ai.publicSourceDir)
                ? ai.publicSourceDir : ai.sourceDir;
        install.add("APK 大小 (安装包文件大小)", fileSize(sourceDir));
        install.add("应用大小 (应用占用空间)", "未知");
        install.add("数据大小 (应用数据占用)", "未知");
        install.add("缓存大小 (缓存占用)", "未知");
        install.add("源目录 (APK Source Dir)", !TextUtils.isEmpty(ai.sourceDir) ? ai.sourceDir : "未知");
        install.add("数据目录 (App Data Dir)", !TextUtils.isEmpty(ai.dataDir) ? ai.dataDir : "未知");
        out.add(install);

        // ---- 3. 系统标志 ----
        Group sysFlags = new Group("系统标志");
        addFlag(sysFlags, "hasCode", "APK 内包含可执行代码", ai, "FLAG_HAS_CODE", FLAG_HAS_CODE);
        addFlag(sysFlags, "allowClearUserData", "允许系统清除该应用用户数据", ai,
                "FLAG_ALLOW_CLEAR_USER_DATA", FLAG_ALLOW_CLEAR_USER_DATA);
        addFlag(sysFlags, "supportsSmallScreens", "声明支持小屏幕", ai,
                "FLAG_SUPPORTS_SMALL_SCREENS", 0);
        addFlag(sysFlags, "supportsNormalScreens", "声明支持普通屏幕", ai,
                "FLAG_SUPPORTS_NORMAL_SCREENS", 0);
        addFlag(sysFlags, "supportsLargeScreens", "声明支持大屏幕", ai,
                "FLAG_SUPPORTS_LARGE_SCREENS", 0);
        addFlag(sysFlags, "supportsXLargeScreens", "声明支持超大屏幕", ai,
                "FLAG_SUPPORTS_XLARGE_SCREENS", 0);
        addFlag(sysFlags, "resizeable", "界面可根据不同屏幕尺寸调整", ai,
                "FLAG_RESIZEABLE_FOR_SCREENS", 0);
        addFlag(sysFlags, "supportsScreenDensities", "支持多种屏幕密度资源适配", ai,
                "FLAG_SUPPORTS_SCREEN_DENSITIES", 0);
        addFlag(sysFlags, "supportsRtl", "支持从右到左语言布局", ai, "FLAG_SUPPORTS_RTL", 0);
        addFlag(sysFlags, "installed", "应用已为当前用户安装", ai, "FLAG_INSTALLED", 0);
        out.add(sysFlags);

        // ---- 4. ABI 与本地库 ----
        Group abi = new Group("ABI 与本地库");
        String primaryAbi = reflectString(ai, "primaryCpuAbi", null);
        String secondaryAbi = reflectString(ai, "secondaryCpuAbi", null);
        abi.add("Primary ABI (主要 CPU ABI)", !TextUtils.isEmpty(primaryAbi) ? primaryAbi : "共通");
        abi.add("Secondary ABI (次要 CPU ABI)", !TextUtils.isEmpty(secondaryAbi) ? secondaryAbi : "共通");
        String nativeDir = reflectString(ai, "nativeLibraryDir", null);
        abi.add("Native Dir (本地 so 库目录)", !TextUtils.isEmpty(nativeDir) ? nativeDir : "无");
        out.add(abi);

        // ---- 5. 组件统计 ----
        ActivityInfo[] activities = pi != null ? pi.activities : null;
        ServiceInfo[] services = pi != null ? pi.services : null;
        ActivityInfo[] receivers = pi != null ? pi.receivers : null;
        ProviderInfo[] providers = pi != null ? pi.providers : null;
        Group stat = new Group("组件统计");
        stat.add("Activity 界面", String.valueOf(activities != null ? activities.length : 0));
        stat.add("Service 后台服务", String.valueOf(services != null ? services.length : 0));
        stat.add("Receiver 广播", String.valueOf(receivers != null ? receivers.length : 0));
        stat.add("Provider 数据", String.valueOf(providers != null ? providers.length : 0));
        out.add(stat);

        // ---- 6~9. 四大组件清单 ----
        out.add(buildComponents("Activity 列表", activities, pkg));
        out.add(buildServices("Service 列表", services));
        out.add(buildComponents("Receiver 列表", receivers, null));
        out.add(buildProviders("Provider 列表", providers));

        // ---- 10. 请求权限 ----
        Group perms = new Group("请求权限");
        String[] requested = pi != null ? pi.requestedPermissions : null;
        int[] permFlags = pi != null ? pi.requestedPermissionsFlags : null;
        if (requested != null && requested.length > 0) {
            for (int i = 0; i < requested.length; i++) {
                String p = requested[i];
                boolean granted = false;
                if (permFlags != null && i < permFlags.length) {
                    granted = (permFlags[i] & PackageInfo.REQUESTED_PERMISSION_GRANTED) != 0;
                }
                if (!granted) {
                    try {
                        granted = pm.checkPermission(p, pkg) == PackageManager.PERMISSION_GRANTED;
                    } catch (Throwable ignored) {
                    }
                }
                String desc = PERMISSION_LABELS.get(p);
                if (TextUtils.isEmpty(desc)) {
                    desc = resolvePermLabel(p);
                }
                perms.add(p + " · " + desc, granted ? "已授予" : "未授予",
                        granted ? OK : WARN);
            }
        } else {
            perms.add("说明", "无请求权限");
        }
        out.add(perms);

        // ---- 11. 自定义权限 ----
        Group declared = new Group("自定义权限");
        PermissionInfo[] declaredPerms = pi != null ? pi.permissions : null;
        if (declaredPerms != null && declaredPerms.length > 0) {
            for (PermissionInfo p : declaredPerms) {
                String n = p.name;
                CharSequence d = p.loadDescription(pm);
                declared.add(n, !TextUtils.isEmpty(d) ? d.toString() : "应用声明的自定义权限",
                        INFO);
            }
        } else {
            declared.add("说明", "无");
        }
        out.add(declared);

        // ---- 12. 签名指纹 ----
        Group sign = new Group("签名指纹");
        addSignatures(sign, pi);
        out.add(sign);

        // ---- 13. Uses Features（隐藏字段，反射读取）----
        Group features = new Group("Uses Features");
        FeatureInfo[] fis = reflectObject(pi, "usesFeatures", FeatureInfo[].class);
        if (fis != null && fis.length > 0) {
            for (FeatureInfo f : fis) {
                features.add(f.name, "已声明", INFO);
            }
        } else {
            features.add("说明", "无");
        }
        out.add(features);

        // ---- 14. 共享库依赖（usesLibraries 为隐藏字段）----
        Group libs = new Group("共享库依赖");
        String[] usesLibs = reflectObject(pi, "usesLibraries", String[].class);
        String[] sharedLibs = ai.sharedLibraryFiles;
        boolean any = false;
        if (usesLibs != null) {
            for (String l : usesLibs) {
                libs.add(l, "uses-library", INFO);
                any = true;
            }
        }
        if (sharedLibs != null) {
            for (String l : sharedLibs) {
                libs.add(l, "共享库文件", INFO);
                any = true;
            }
        }
        if (!any) {
            libs.add("说明", "无");
        }
        out.add(libs);

        // ---- 15. Meta-data ----
        Group meta = new Group("Meta-data");
        Bundle bundle = ai.metaData;
        if (bundle != null && !bundle.isEmpty()) {
            for (String key : bundle.keySet()) {
                Object v = bundle.get(key);
                meta.add(key, v != null ? String.valueOf(v) : "null");
            }
        } else {
            meta.add("说明", "无");
        }
        out.add(meta);

        return out;
    }

    // -------------------------------------------------------------- 分组构造

    private Group buildComponents(String title, ActivityInfo[] items, String openPkg) {
        Group g = new Group(title);
        if (items == null || items.length == 0) {
            g.add("说明", "无");
            return g;
        }
        List<ActivityInfo> sorted = new ArrayList<>();
        Collections.addAll(sorted, items);
        // 按导出优先排序，与参考软件一致
        Collections.sort(sorted, new Comparator<ActivityInfo>() {
            @Override
            public int compare(ActivityInfo a, ActivityInfo b) {
                if (a.exported != b.exported) {
                    return a.exported ? -1 : 1;
                }
                String na = a.name != null ? a.name : "";
                String nb = b.name != null ? b.name : "";
                return na.compareTo(nb);
            }
        });
        for (ActivityInfo info : sorted) {
            String status = componentStatus(info);
            String perm = !TextUtils.isEmpty(info.permission) ? info.permission : "";
            String value = status + (!TextUtils.isEmpty(perm) ? " · " + perm : "");
            String action = null;
            if (openPkg != null && info.exported && info.enabled) {
                action = openPkg + "/" + info.name;
            }
            g.add(info.name, value, info.exported ? OK : WARN, action);
        }
        return g;
    }

    private Group buildServices(String title, ServiceInfo[] items) {
        Group g = new Group(title);
        if (items == null || items.length == 0) {
            g.add("说明", "无");
            return g;
        }
        for (ServiceInfo info : items) {
            String status = componentStatus(info);
            String perm = !TextUtils.isEmpty(info.permission) ? info.permission : "";
            g.add(info.name, status + (!TextUtils.isEmpty(perm) ? " · " + perm : ""),
                    info.exported ? OK : WARN);
        }
        return g;
    }

    private Group buildProviders(String title, ProviderInfo[] items) {
        Group g = new Group(title);
        if (items == null || items.length == 0) {
            g.add("说明", "无");
            return g;
        }
        for (ProviderInfo info : items) {
            String status = componentStatus(info);
            String extra = "";
            if (!TextUtils.isEmpty(info.authority)) {
                extra = info.authority;
            } else if (!TextUtils.isEmpty(info.readPermission)) {
                extra = info.readPermission;
            }
            g.add(info.name, status + (!TextUtils.isEmpty(extra) ? " · " + extra : ""),
                    info.exported ? OK : WARN);
        }
        return g;
    }

    private static String componentStatus(ComponentInfo info) {
        return (info.exported ? "已导出" : "未导出") + " / "
                + (info.enabled ? "已启用" : "已停用");
    }

    private void addFlag(Group g, String name, String desc, ApplicationInfo ai,
                         String constName, int fallback) {
        int bit = fallback;
        if (!TextUtils.isEmpty(constName)) {
            try {
                Field f = ApplicationInfo.class.getField(constName);
                bit = f.getInt(null);
            } catch (Throwable ignored) {
                bit = fallback;
            }
        }
        boolean on = bit != 0 && (ai.flags & bit) != 0;
        g.add(name + " · " + desc, on ? "已启用" : "未启用", on ? OK : WARN);
    }

    private void addSignatures(Group g, PackageInfo pi) {
        Signature[] sigs = null;
        if (pi != null && pi.signatures != null && pi.signatures.length > 0) {
            sigs = pi.signatures;
        }
        if (sigs == null && pi != null && Build.VERSION.SDK_INT >= 28 && pi.signingInfo != null) {
            try {
                sigs = pi.signingInfo.getSigningCertificateHistory();
            } catch (Throwable ignored) {
            }
        }
        if (sigs == null || sigs.length == 0) {
            g.add("说明", "无签名信息");
            return;
        }
        for (int i = 0; i < sigs.length; i++) {
            String prefix = "签名 " + (i + 1) + " · ";
            try {
                byte[] encoded = sigs[i].toByteArray();
                X509Certificate cert = (X509Certificate) CertificateFactory.getInstance("X.509")
                        .generateCertificate(new ByteArrayInputStream(encoded));
                byte[] der = cert.getEncoded();
                g.add(prefix + "MD5", hex(MessageDigest.getInstance("MD5").digest(der)));
                g.add(prefix + "SHA-1", hex(MessageDigest.getInstance("SHA-1").digest(der)));
                g.add(prefix + "SHA-256", hex(MessageDigest.getInstance("SHA-256").digest(der)));
                g.add(prefix + "Subject", cert.getSubjectX500Principal().getName());
                g.add(prefix + "Issuer", cert.getIssuerX500Principal().getName());
                g.add(prefix + "有效期", time(cert.getNotBefore().getTime())
                        + " ~ " + time(cert.getNotAfter().getTime()));
            } catch (Throwable t) {
                g.add(prefix + "指纹", hex(sigs[i].toByteArray()));
            }
        }
    }

    private String resolvePermLabel(String perm) {
        try {
            PermissionInfo info = pm.getPermissionInfo(perm, 0);
            if (info != null) {
                CharSequence l = info.loadLabel(pm);
                if (!TextUtils.isEmpty(l)) {
                    return l.toString();
                }
            }
        } catch (Throwable ignored) {
        }
        return "自定义权限";
    }

    // -------------------------------------------------------------- 工具

    private static int reflectInt(ApplicationInfo ai, String field, int def) {
        try {
            Field f = ApplicationInfo.class.getField(field);
            return f.getInt(ai);
        } catch (Throwable t) {
            return def;
        }
    }

    private static String reflectString(ApplicationInfo ai, String field, String def) {
        try {
            Field f = ApplicationInfo.class.getField(field);
            Object v = f.get(ai);
            return v != null ? v.toString() : def;
        } catch (Throwable t) {
            return def;
        }
    }

    /** 反射读取 PackageInfo 的隐藏字段（如 usesFeatures / usesLibraries）。 */
    private static <T> T reflectObject(Object target, String field, Class<T> type) {
        if (target == null) {
            return null;
        }
        try {
            Field f = target.getClass().getField(field);
            Object v = f.get(target);
            return type.cast(v);
        } catch (Throwable t) {
            return null;
        }
    }

    private static String hex(byte[] bytes) {
        if (bytes == null) {
            return "未知";
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < bytes.length; i++) {
            if (i > 0) {
                sb.append(':');
            }
            sb.append(String.format(Locale.US, "%02X", bytes[i] & 0xFF));
        }
        return sb.toString();
    }

    private String fileSize(String path) {
        if (TextUtils.isEmpty(path)) {
            return "未知";
        }
        try {
            File f = new File(path);
            if (!f.exists()) {
                return "未知";
            }
            long len = f.length();
            if (len >= 1048576L) {
                return String.format(Locale.US, "%.2f MB", len / 1048576.0);
            }
            return String.format(Locale.US, "%.1f KB", len / 1024.0);
        } catch (Throwable t) {
            return "未知";
        }
    }

    private static String time(long millis) {
        if (millis <= 0L) {
            return "未知";
        }
        try {
            return new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault())
                    .format(new Date(millis));
        } catch (Throwable t) {
            return String.valueOf(millis);
        }
    }
}
