package com.uestcit.download;

import android.app.ActivityManager;
import android.content.Context;
import android.content.pm.PackageInfo;
import android.content.res.Resources;
import android.hardware.Sensor;
import android.hardware.SensorManager;
import android.net.ConnectivityManager;
import android.net.NetworkInfo;
import android.net.wifi.WifiInfo;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.Debug;
import android.os.StatFs;
import android.os.SystemClock;
import android.provider.Settings;
import android.telephony.TelephonyManager;
import android.text.format.Formatter;
import android.util.DisplayMetrics;

import java.io.BufferedReader;
import java.io.FileReader;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 本机信息采集：CPU / 内存 / 存储占用 + 系统/硬件/显示/网络/传感器/系统属性。
 * 使用公开 API + 反射 SystemProperties（本应用为 system UID，可读取只读属性）。
 */
final class DeviceInfoCollector {

    static final class InfoGroup {
        final String title;
        final List<String[]> rows = new ArrayList<>();

        InfoGroup(String title) {
            this.title = title;
        }

        InfoGroup add(String key, String value) {
            rows.add(new String[]{key, value == null ? "-" : value});
            return this;
        }
    }

    static final class Snapshot {
        float cpuPercent = -1f;
        String cpuSummary = "-";
        long memTotal;
        long memAvail;
        long memUsed;
        String memSummary = "-";
        long storageTotal;
        long storageAvail;
        long storageUsed;
        String storageSummary = "-";
        final List<InfoGroup> groups = new ArrayList<>();
    }

    private final Context ctx;

    DeviceInfoCollector(Context context) {
        this.ctx = context.getApplicationContext();
    }

    /** 同步采集；含 CPU 采样休眠，须在后台线程调用。 */
    Snapshot collect() {
        Snapshot s = new Snapshot();
        collectUsage(s);
        // 与参考工具一致的 9 个分组：本机信息概览 + 系统 + 硬件 + 显示 + 存储
        // + 网络 + 传感器 + 进程列表 + 系统属性
        s.groups.add(buildDeviceGroup());
        s.groups.add(buildSystemGroup());
        s.groups.add(buildHardwareGroup());
        s.groups.add(buildDisplayGroup());
        s.groups.add(buildStorageGroup(s));
        s.groups.add(buildNetworkGroup());
        s.groups.add(buildSensorGroup());
        s.groups.add(buildProcessGroup());
        s.groups.add(buildPropertiesGroup());
        return s;
    }

    // ------------------------------------------------------------------ 占用指标

    private void collectUsage(Snapshot s) {
        // CPU：/proc/stat 两次采样求差（450ms）
        try {
            long[] a = readCpuJiffies();
            Thread.sleep(450);
            long[] b = readCpuJiffies();
            long totalDelta = b[0] - a[0];
            long idleDelta = b[1] - a[1];
            if (totalDelta > 0) {
                s.cpuPercent = 100f * (totalDelta - idleDelta) / totalDelta;
                s.cpuSummary = String.format(Locale.US, "%.1f%% · %d 核",
                        s.cpuPercent, Runtime.getRuntime().availableProcessors());
            }
        } catch (Throwable ignored) {
            s.cpuSummary = "未知";
        }

        // 内存：ActivityManager + /proc/meminfo 的 MemAvailable
        try {
            ActivityManager am = (ActivityManager) ctx.getSystemService(Context.ACTIVITY_SERVICE);
            ActivityManager.MemoryInfo mi = new ActivityManager.MemoryInfo();
            if (am != null) {
                am.getMemoryInfo(mi);
                s.memTotal = mi.totalMem;
                s.memAvail = mi.availMem;
            }
            long[] mem = readMeminfo();
            if (mem[0] > 0) {
                s.memTotal = mem[0];
            }
            if (mem[1] > 0) {
                s.memAvail = mem[1];
            }
            s.memUsed = Math.max(0L, s.memTotal - s.memAvail);
            s.memSummary = String.format(Locale.US, "%.1f%%  已用 %s / 共 %s",
                    s.memTotal > 0 ? 100f * s.memUsed / s.memTotal : 0f,
                    Formatter.formatFileSize(ctx, s.memUsed),
                    Formatter.formatFileSize(ctx, s.memTotal));
        } catch (Throwable ignored) {
            s.memSummary = "未知";
        }

        // 存储：/data 分区 StatFs
        try {
            StatFs stat = new StatFs(ctx.getFilesDir().getAbsolutePath());
            long total = stat.getTotalBytes();
            long avail = stat.getAvailableBytes();
            s.storageTotal = total;
            s.storageAvail = avail;
            s.storageUsed = Math.max(0L, total - avail);
            s.storageSummary = String.format(Locale.US, "%.1f%%  已用 %s / 共 %s",
                    total > 0 ? 100f * s.storageUsed / total : 0f,
                    Formatter.formatFileSize(ctx, s.storageUsed),
                    Formatter.formatFileSize(ctx, total));
        } catch (Throwable ignored) {
            s.storageSummary = "未知";
        }
    }

    // ------------------------------------------------------------------ 分组信息

    /** 本机信息概览：设备 / 型号 / 系统版本（参考工具的第一个分组）。 */
    private InfoGroup buildDeviceGroup() {
        InfoGroup g = new InfoGroup("本机信息");
        try {
            PackageInfo pi = ctx.getPackageManager().getPackageInfo(ctx.getPackageName(), 0);
            g.add("应用版本", "积木下载器 v" + pi.versionName + " (" + pi.versionCode + ")");
        } catch (Exception e) {
            g.add("应用版本", "-");
        }
        g.add("设备品牌 (BRAND)", Build.BRAND);
        g.add("制造商 (MANUFACTURER)", Build.MANUFACTURER);
        g.add("设备型号 (MODEL)", Build.MODEL);
        g.add("设备代号 (DEVICE)", Build.DEVICE);
        g.add("产品名称 (PRODUCT)", Build.PRODUCT);
        g.add("硬件平台 (HARDWARE)", Build.HARDWARE);
        g.add("主板 (BOARD)", Build.BOARD);
        g.add("Bootloader", Build.BOOTLOADER);
        g.add("Android ID", Settings.Secure.getString(
                ctx.getContentResolver(), Settings.Secure.ANDROID_ID));
        g.add("Android 版本", Build.VERSION.RELEASE + " (API " + Build.VERSION.SDK_INT + ")");
        g.add("系统开机时间", formatUptime(SystemClock.elapsedRealtime()));
        return g;
    }

    /** 系统信息：Build.VERSION.* 各类属性值（参考工具的第二个分组）。 */
    private InfoGroup buildSystemGroup() {
        InfoGroup g = new InfoGroup("系统信息");
        g.add("Android 版本 (RELEASE)", Build.VERSION.RELEASE);
        g.add("SDK 版本 (SDK_INT)", String.valueOf(Build.VERSION.SDK_INT));
        g.add("增量版本 (INCREMENTAL)", Build.VERSION.INCREMENTAL);
        g.add("版本代号 (CODENAME)", Build.VERSION.CODENAME);
        g.add("安全补丁日期", Build.VERSION.SECURITY_PATCH);
        g.add("预览版 SDK", Build.VERSION.PREVIEW_SDK_INT > 0
                ? String.valueOf(Build.VERSION.PREVIEW_SDK_INT) : "-");
        g.add("基线版本 (BASE_OS)", Build.VERSION.BASE_OS);
        g.add("构建 ID (ID)", Build.ID);
        g.add("显示版本 (DISPLAY)", Build.DISPLAY);
        g.add("构建类型 (TYPE)", Build.TYPE);
        g.add("构建标签 (TAGS)", Build.TAGS);
        g.add("构建时间", Build.TIME > 0
                ? new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault())
                .format(new java.util.Date(Build.TIME)) : "-");
        g.add("构建指纹 (FINGERPRINT)", Build.FINGERPRINT);
        g.add("构建主机 (HOST)", Build.HOST);
        g.add("构建用户 (USER)", Build.USER);
        g.add("CPU  ABI", Build.CPU_ABI);
        g.add("CPU  ABI2", Build.CPU_ABI2);
        g.add("支持 ABI", join(Build.SUPPORTED_ABIS, ", "));
        g.add("支持 32 位 ABI", join(Build.SUPPORTED_32_BIT_ABIS, ", "));
        g.add("支持 64 位 ABI", join(Build.SUPPORTED_64_BIT_ABIS, ", "));
        return g;
    }

    /** 进程列表：当前可读取的运行进程（参考工具的「进程列表」分组）。 */
    private InfoGroup buildProcessGroup() {
        InfoGroup g = new InfoGroup("进程列表");
        try {
            ActivityManager am = (ActivityManager) ctx.getSystemService(Context.ACTIVITY_SERVICE);
            List<ActivityManager.RunningAppProcessInfo> procs = am != null
                    ? am.getRunningAppProcesses() : null;
            if (procs == null || procs.isEmpty()) {
                g.add("进程", "无读取权限");
            } else {
                g.add("进程数量", String.valueOf(procs.size()));
                for (ActivityManager.RunningAppProcessInfo p : procs) {
                    g.add(p.processName, "PID " + p.pid + " · 重要度 " + importance(p.importance));
                }
            }
        } catch (Throwable t) {
            g.add("进程", "-" + t.getClass().getSimpleName());
        }
        return g;
    }

    private static String importance(int level) {
        if (level == ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND) {
            return "前台";
        }
        if (level == ActivityManager.RunningAppProcessInfo.IMPORTANCE_VISIBLE) {
            return "可见";
        }
        if (level == ActivityManager.RunningAppProcessInfo.IMPORTANCE_SERVICE) {
            return "服务";
        }
        if (level == ActivityManager.RunningAppProcessInfo.IMPORTANCE_BACKGROUND) {
            return "后台";
        }
        if (level == ActivityManager.RunningAppProcessInfo.IMPORTANCE_CACHED) {
            return "缓存";
        }
        return String.valueOf(level);
    }

    private InfoGroup buildHardwareGroup() {
        InfoGroup g = new InfoGroup("硬件信息");
        g.add("CPU 核数", String.valueOf(Runtime.getRuntime().availableProcessors()));
        g.add("CPU 架构", Build.SUPPORTED_ABIS.length > 0
                ? Build.SUPPORTED_ABIS[0] : "-");
        g.add("支持 ABI", join(Build.SUPPORTED_ABIS, ", "));
        g.add("CPU 型号", readCpuModel());
        g.add("RAM 总量", Formatter.formatFileSize(ctx, readMeminfo()[0]));
        g.add("屏幕密度", ctx.getResources().getDisplayMetrics().densityDpi + " dpi");
        return g;
    }

    private InfoGroup buildDisplayGroup() {
        InfoGroup g = new InfoGroup("显示信息");
        DisplayMetrics dm = ctx.getResources().getDisplayMetrics();
        g.add("分辨率", dm.widthPixels + " × " + dm.heightPixels);
        g.add("密度", String.format(Locale.US, "%.2f", dm.density) + " ("
                + dm.densityDpi + " dpi)");
        g.add("字体缩放", String.format(Locale.US, "%.2f", dm.scaledDensity));
        g.add("跨度像素", dm.widthPixels / dm.density + " × "
                + dm.heightPixels / dm.density + " dp");
        try {
            android.view.WindowManager wm =
                    (android.view.WindowManager) ctx.getSystemService(Context.WINDOW_SERVICE);
            android.view.Display d = wm.getDefaultDisplay();
            g.add("刷新率", String.format(Locale.US, "%.1f Hz", d.getRefreshRate()));
        } catch (Throwable ignored) {
            g.add("刷新率", "-");
        }
        return g;
    }

    private InfoGroup buildStorageGroup(Snapshot s) {
        InfoGroup g = new InfoGroup("存储信息");
        g.add("内部存储总量", Formatter.formatFileSize(ctx, s.storageTotal));
        g.add("内部存储可用", Formatter.formatFileSize(ctx, s.storageAvail));
        g.add("内部存储已用", Formatter.formatFileSize(ctx, s.storageUsed));
        addStoragePath(g, "共享存储 /storage/emulated/0", "/storage/emulated/0");
        addStoragePath(g, "数据分区 /data", "/data");
        addStoragePath(g, "系统分区 /system", "/system");
        addStoragePath(g, "缓存分区 /cache", "/cache");
        return g;
    }

    private void addStoragePath(InfoGroup g, String label, String path) {
        try {
            StatFs stat = new StatFs(path);
            long total = stat.getTotalBytes();
            long avail = stat.getAvailableBytes();
            g.add(label + " · 总量", Formatter.formatFileSize(ctx, total));
            g.add(label + " · 可用", Formatter.formatFileSize(ctx, avail));
        } catch (Throwable ignored) {
            g.add(label, "-");
        }
    }

    private InfoGroup buildNetworkGroup() {
        InfoGroup g = new InfoGroup("网络信息");
        try {
            WifiManager wm = (WifiManager) ctx.getApplicationContext()
                    .getSystemService(Context.WIFI_SERVICE);
            if (wm != null) {
                WifiInfo wi = wm.getConnectionInfo();
                if (wi != null) {
                    g.add("WiFi 名称 (SSID)", wi.getSSID());
                    g.add("BSSID", wi.getBSSID());
                    int ip = wi.getIpAddress();
                    g.add("IP 地址", ip != 0
                            ? String.format(Locale.US, "%d.%d.%d.%d",
                            ip & 0xFF, (ip >> 8) & 0xFF, (ip >> 16) & 0xFF, (ip >> 24) & 0xFF)
                            : "-");
                    g.add("信号强度", wi.getRssi() + " dBm");
                    g.add("MAC 地址", wi.getMacAddress());
                }
            }
        } catch (Throwable ignored) {
            g.add("WiFi", "-");
        }
        try {
            ConnectivityManager cm = (ConnectivityManager)
                    ctx.getSystemService(Context.CONNECTIVITY_SERVICE);
            NetworkInfo ni = cm != null ? cm.getActiveNetworkInfo() : null;
            g.add("网络状态", ni != null && ni.isConnected()
                    ? "已连接 · " + ni.getTypeName() : "未连接");
        } catch (Throwable ignored) {
            g.add("网络状态", "-");
        }
        try {
            TelephonyManager tm = (TelephonyManager)
                    ctx.getSystemService(Context.TELEPHONY_SERVICE);
            g.add("设备 ID (IMEI)", tm != null ? tm.getDeviceId() : "-");
            g.add("网络运营商", tm != null ? tm.getNetworkOperatorName() : "-");
            g.add("SIM 状态", tm != null ? simState(tm.getSimState()) : "-");
        } catch (Throwable ignored) {
            g.add("设备 ID (IMEI)", "-");
        }
        try {
            g.add("主机名", java.net.InetAddress.getLocalHost().getHostName());
        } catch (Throwable ignored) {
            g.add("主机名", "-");
        }
        return g;
    }

    private static String simState(int state) {
        switch (state) {
            case TelephonyManager.SIM_STATE_READY:
                return "就绪";
            case TelephonyManager.SIM_STATE_ABSENT:
                return "无 SIM";
            case TelephonyManager.SIM_STATE_PIN_REQUIRED:
                return "需要 PIN";
            case TelephonyManager.SIM_STATE_PUK_REQUIRED:
                return "需要 PUK";
            default:
                return "未知 (" + state + ")";
        }
    }

    private InfoGroup buildSensorGroup() {
        InfoGroup g = new InfoGroup("传感器信息");
        try {
            SensorManager sm = (SensorManager) ctx.getSystemService(Context.SENSOR_SERVICE);
            List<Sensor> sensors = sm != null
                    ? sm.getSensorList(Sensor.TYPE_ALL) : null;
            if (sensors == null || sensors.isEmpty()) {
                g.add("传感器", "无");
            } else {
                g.add("传感器数量", String.valueOf(sensors.size()));
                for (Sensor sensor : sensors) {
                    g.add(sensor.getName(), sensor.getVendor()
                            + " · 类型 " + sensor.getType());
                }
            }
        } catch (Throwable ignored) {
            g.add("传感器", "-");
        }
        return g;
    }

    private InfoGroup buildPropertiesGroup() {
        InfoGroup g = new InfoGroup("系统属性");
        String[] keys = {
                // ro.* 只读属性
                "ro.build.version.release", "ro.build.version.sdk",
                "ro.build.version.incremental", "ro.build.version.codename",
                "ro.build.version.security_patch", "ro.build.id",
                "ro.build.display.id", "ro.build.type", "ro.build.tags",
                "ro.build.date", "ro.build.date.utc", "ro.build.fingerprint",
                "ro.build.host", "ro.build.user",
                "ro.product.brand", "ro.product.manufacturer",
                "ro.product.model", "ro.product.name", "ro.product.device",
                "ro.product.board", "ro.product.cpu.abi", "ro.product.cpu.abilist",
                "ro.hardware", "ro.arch", "ro.serialno", "ro.bootloader",
                "ro.product.locale",
                // persist.* 持久化属性
                "persist.sys.locale", "persist.sys.language", "persist.sys.country",
                "persist.sys.timezone", "persist.sys.usb.config",
                "persist.device.vin", "persist.device.ihuid", "persist.device.xdsn"
        };
        for (String key : keys) {
            String value = systemProperty(key);
            if (value == null || value.isEmpty() || "null".equals(value)) {
                value = "-";
            }
            g.add(key, value);
        }
        return g;
    }

    // ------------------------------------------------------------------ 底层工具

    private static String systemProperty(String key) {
        try {
            Class<?> clz = Class.forName("android.os.SystemProperties");
            Method get = clz.getMethod("get", String.class);
            return (String) get.invoke(null, key);
        } catch (Throwable ignored) {
            return "-";
        }
    }

    /** 返回 {total jiffies, idle jiffies}。 */
    private static long[] readCpuJiffies() {
        long[] out = new long[]{1L, 0L};
        BufferedReader br = null;
        try {
            br = new BufferedReader(new FileReader("/proc/stat"), 256);
            String line = br.readLine();
            if (line == null || !line.startsWith("cpu")) {
                return out;
            }
            String[] p = line.trim().split("\\s+");
            long total = 0L;
            for (int i = 1; i < p.length; i++) {
                total += Long.parseLong(p[i]);
            }
            long idle = Long.parseLong(p[4]) + (p.length > 5 ? Long.parseLong(p[5]) : 0L);
            out[0] = total > 0 ? total : 1L;
            out[1] = idle;
        } catch (Throwable ignored) {
            // 保留默认
        } finally {
            close(br);
        }
        return out;
    }

    /** 返回 {total bytes, available bytes}（来自 /proc/meminfo）。 */
    private static long[] readMeminfo() {
        long[] out = new long[2];
        BufferedReader br = null;
        try {
            br = new BufferedReader(new FileReader("/proc/meminfo"), 512);
            String line;
            long total = 0L, available = 0L, free = 0L, cached = 0L;
            while ((line = br.readLine()) != null) {
                if (line.startsWith("MemTotal:")) {
                    total = parseKb(line);
                } else if (line.startsWith("MemAvailable:")) {
                    available = parseKb(line);
                } else if (line.startsWith("MemFree:")) {
                    free = parseKb(line);
                } else if (line.startsWith("Cached:")) {
                    cached = parseKb(line);
                }
            }
            out[0] = total * 1024L;
            out[1] = (available > 0 ? available : free + cached) * 1024L;
        } catch (Throwable ignored) {
            // 保留 0
        } finally {
            close(br);
        }
        return out;
    }

    private static long parseKb(String line) {
        try {
            String[] p = line.split("\\s+");
            if (p.length >= 2) {
                return Long.parseLong(p[1]);
            }
        } catch (Throwable ignored) {
        }
        return 0L;
    }

    private static String readCpuModel() {
        BufferedReader br = null;
        try {
            br = new BufferedReader(new FileReader("/proc/cpuinfo"), 512);
            String line;
            while ((line = br.readLine()) != null) {
                if (line.startsWith("model name") || line.startsWith("Hardware")) {
                    int colon = line.indexOf(':');
                    if (colon > 0 && colon + 1 < line.length()) {
                        return line.substring(colon + 1).trim();
                    }
                }
            }
        } catch (Throwable ignored) {
        } finally {
            close(br);
        }
        return "-";
    }

    private static String formatUptime(long millis) {
        long sec = millis / 1000L;
        long days = sec / 86400L;
        long hours = (sec % 86400L) / 3600L;
        long mins = (sec % 3600L) / 60L;
        return days + " 天 " + hours + " 小时 " + mins + " 分";
    }

    private static String join(String[] arr, String sep) {
        if (arr == null || arr.length == 0) {
            return "-";
        }
        StringBuilder sb = new StringBuilder();
        for (String s : arr) {
            if (sb.length() > 0) {
                sb.append(sep);
            }
            sb.append(s);
        }
        return sb.toString();
    }

    private static void close(BufferedReader br) {
        if (br != null) {
            try {
                br.close();
            } catch (Throwable ignored) {
            }
        }
    }
}
