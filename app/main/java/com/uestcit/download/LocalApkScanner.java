package com.uestcit.download;

import android.content.Context;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * 扫描车机本机存储中的 APK 文件（内部存储 + 可选 SD 卡），
 * 只读不改动文件；限制深度/数量/跳过系统目录，避免扫描卡死。
 */
final class LocalApkScanner {

    /** 单条 APK 结果。 */
    static final class ApkItem {
        final File file;
        final String name;
        final String packageName;
        final String version;
        final int versionCode;
        final long size;
        final String path;
        boolean installed;
        String installedVersion;

        ApkItem(File file, String name, String packageName, String version,
                int versionCode, long size, String path) {
            this.file = file;
            this.name = name;
            this.packageName = packageName;
            this.version = version;
            this.versionCode = versionCode;
            this.size = size;
            this.path = path;
        }
    }

    interface Progress {
        void onProgress(String message);
    }

    // 放宽深度/数量并减少跳过目录，避免漏掉 Android/data 等处的应用安装包
    private static final int MAX_DEPTH = 12;
    private static final int MAX_RESULTS = 1000;
    private static final Set<String> SKIP_DIRS = new HashSet<>(Arrays.asList(
            "obb", "cache", "tmp", ".thumbnails", "Lost+Found", "lossy.0"));

    private final Context ctx;
    private final PackageManager pm;
    private final Progress progress;
    private int found;
    private volatile boolean cancelled;

    LocalApkScanner(Context context, Progress progress) {
        this.ctx = context.getApplicationContext();
        this.pm = context.getPackageManager();
        this.progress = progress;
    }

    void cancel() {
        cancelled = true;
    }

    /** 同步扫描；须在后台线程调用。 */
    List<ApkItem> scan() {
        found = 0;
        List<ApkItem> results = new ArrayList<>();
        Set<String> seenPaths = new HashSet<>();
        List<File> roots = roots();
        for (File root : roots) {
            if (cancelled) {
                break;
            }
            report("扫描 " + root.getAbsolutePath() + " …");
            walk(root, 0, results, seenPaths);
        }
        Collections.sort(results, new Comparator<ApkItem>() {
            @Override
            public int compare(ApkItem a, ApkItem b) {
                return Long.compare(b.file.lastModified(), a.file.lastModified());
            }
        });
        report("找到 " + results.size() + " 个安装包");
        return results;
    }

    private List<File> roots() {
        List<File> out = new ArrayList<>();
        String[] paths = {"/storage/emulated/0", "/sdcard", "/storage/sdcard0"};
        for (String path : paths) {
            File f = new File(path);
            if (f.exists() && f.isDirectory()) {
                boolean dup = false;
                for (File e : out) {
                    if (e.getAbsolutePath().equals(f.getAbsolutePath())) {
                        dup = true;
                        break;
                    }
                }
                if (!dup) {
                    out.add(f);
                }
                break;
            }
        }
        File external = ctx.getExternalFilesDir(null);
        if (external != null && external.exists() && !out.isEmpty()) {
            out.add(external);
        }
        File[] ext = ctx.getExternalFilesDirs(null);
        if (ext != null) {
            for (File f : ext) {
                if (f == null || !f.exists() || out.isEmpty()) {
                    continue;
                }
                String p = f.getAbsolutePath();
                if (p.contains("/Android/data/")) {
                    continue;
                }
                boolean dup = false;
                for (File e : out) {
                    if (e.getAbsolutePath().equals(p)) {
                        dup = true;
                        break;
                    }
                }
                if (!dup) {
                    out.add(f);
                }
            }
        }
        return out;
    }

    private void walk(File dir, int depth, List<ApkItem> out, Set<String> seen) {
        if (cancelled || depth > MAX_DEPTH || out.size() >= MAX_RESULTS) {
            return;
        }
        File[] children;
        try {
            children = dir.listFiles();
        } catch (Throwable t) {
            return;
        }
        if (children == null || children.length == 0) {
            return;
        }
        Arrays.sort(children, new Comparator<File>() {
            @Override
            public int compare(File a, File b) {
                return a.getName().compareToIgnoreCase(b.getName());
            }
        });
        for (File f : children) {
            if (cancelled || out.size() >= MAX_RESULTS) {
                return;
            }
            String name = f.getName();
            if (f.isDirectory()) {
                if (SKIP_DIRS.contains(name) || name.startsWith(".")) {
                    continue;
                }
                walk(f, depth + 1, out, seen);
            } else if (f.isFile() && ApkFileNames.looksLikeApkName(name)) {
                String path = f.getAbsolutePath();
                if (!seen.add(path)) {
                    continue;
                }
                ApkItem item = readApk(f);
                if (item != null) {
                    markInstalled(item);
                    out.add(item);
                    found++;
                    if (found % 5 == 0) {
                        report("已找到 " + found + " 个安装包…");
                    }
                }
            }
        }
    }

    private ApkItem readApk(File file) {
        String rel = relativePath(file);
        try {
            PackageInfo pi = pm.getPackageArchiveInfo(file.getAbsolutePath(), 0);
            if (pi == null) {
                // 解析不了也列出来（其它文件管理器就是只按文件名列的），
                // 否则明明存在却「搜不到」。包名留空，界面显示「未识别安装包」。
                return new ApkItem(file, file.getName(), "", "", -1, file.length(), rel);
            }
            String label = file.getName();
            if (pi.applicationInfo != null) {
                CharSequence l = pm.getApplicationLabel(pi.applicationInfo);
                if (l != null && l.length() > 0) {
                    label = l.toString();
                }
            }
            String version = pi.versionName != null ? pi.versionName : "";
            return new ApkItem(file, label,
                    pi.packageName != null ? pi.packageName : "",
                    version, pi.versionCode, file.length(), rel);
        } catch (Throwable t) {
            return new ApkItem(file, file.getName(), "", "", -1, file.length(), rel);
        }
    }

    private static String relativePath(File file) {
        try {
            String root = "/storage/emulated/0";
            String abs = file.getAbsolutePath();
            return abs.startsWith(root) ? abs.substring(root.length()) : abs;
        } catch (Throwable ignored) {
            return file.getParent();
        }
    }

    private void markInstalled(ApkItem item) {
        refreshInstalled(item);
    }

    /** 安装后刷新单条的安装状态（主线程调用即可，仅一次 PackageManager 查询）。 */
    void refreshInstalled(ApkItem item) {
        if (item.packageName == null || item.packageName.isEmpty()) {
            return;
        }
        try {
            PackageInfo installed = pm.getPackageInfo(item.packageName, 0);
            item.installed = true;
            item.installedVersion = installed.versionName != null
                    ? installed.versionName : "";
        } catch (PackageManager.NameNotFoundException ignored) {
            item.installed = false;
        }
    }

    private void report(String message) {
        if (progress != null) {
            progress.onProgress(message);
        }
    }
}
