package com.uestcit.download.junk;

import android.content.Context;
import android.os.Environment;

import com.uestcit.download.R;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 只扫描「安装残留 + 可再生缓存」，不碰任务/主题/开天资源与用户备份目录。
 * 每个文件同时记录它所在的子目录，供界面按目录逐项勾选。
 */
public final class JunkScanner {

    private static final int MAX_DEPTH = 4;
    private static final String[] PROTECTED = {
            "/autotask/", "/theme/", "/kaiti/", "/开天/", "/任务/",
            "/backup/", "/backups/"
    };

    private JunkScanner() {
    }

    public static List<JunkCategory> scan(Context ctx) {
        File sdcard = Environment.getExternalStorageDirectory();
        File downloads = new File(sdcard, "Download");

        List<JunkCategory> result = new ArrayList<>();

        JunkCategory apk = new JunkCategory("apk",
                R.string.junk_cat_apk_title, R.string.junk_cat_apk_hint);
        JunkCategory ota = new JunkCategory("ota",
                R.string.junk_cat_ota_title, R.string.junk_cat_ota_hint);
        JunkCategory media = new JunkCategory("media",
                R.string.junk_cat_media_title, R.string.junk_cat_media_hint);
        JunkCategory pub = new JunkCategory("public",
                R.string.junk_cat_public_title, R.string.junk_cat_public_hint);

        scanInstallApks(ctx, downloads, apk, ota);
        if (ctx.getCacheDir() != null) {
            scanFlat(ctx, ctx.getCacheDir(), apk, ota);
        }
        if (ctx.getExternalCacheDir() != null) {
            scanFlat(ctx, ctx.getExternalCacheDir(), apk, ota);
        }

        scanThumbnails(ctx, new File(sdcard, "DCIM/.thumbnails"), media);
        scanThumbnails(ctx, new File(sdcard, "Movies/.thumbnails"), media);
        scanFlat(ctx, ctx.getCacheDir(), null, null, media);
        scanFlat(ctx, ctx.getExternalCacheDir(), null, null, media);

        scanFlat(ctx, new File(downloads, "jimu-export"), null, null, null, pub);

        result.add(apk);
        result.add(ota);
        result.add(media);
        result.add(pub);
        return result;
    }

    private static void scanInstallApks(Context ctx, File dir,
                                        JunkCategory apk, JunkCategory ota) {
        walk(ctx, dir, 0, apk, ota, null, null);
    }

    private static void scanFlat(Context ctx, File dir,
                                 JunkCategory apk, JunkCategory ota) {
        scanFlat(ctx, dir, apk, ota, null, null);
    }

    private static void scanFlat(Context ctx, File dir, JunkCategory apk,
                                 JunkCategory ota, JunkCategory media) {
        scanFlat(ctx, dir, apk, ota, media, null);
    }

    private static void scanFlat(Context ctx, File dir, JunkCategory apk,
                                 JunkCategory ota, JunkCategory media,
                                 JunkCategory pub) {
        walk(ctx, dir, 0, apk, ota, media, pub);
    }

    private static void walk(Context ctx, File dir, int depth, JunkCategory apk,
                             JunkCategory ota, JunkCategory media, JunkCategory pub) {
        if (dir == null || depth > MAX_DEPTH || !dir.exists() || !dir.isDirectory()) {
            return;
        }
        String path = dir.getAbsolutePath();
        if (isProtected(path)) {
            return;
        }
        File[] children;
        try {
            children = dir.listFiles();
        } catch (Exception e) {
            return;
        }
        if (children == null) {
            return;
        }
        for (File f : children) {
            if (f == null || isProtected(f.getAbsolutePath())) {
                continue;
            }
            if (f.isDirectory()) {
                walk(ctx, f, depth + 1, apk, ota, media, pub);
                continue;
            }
            if (!f.isFile()) {
                continue;
            }
            String name = f.getName().toLowerCase(Locale.ROOT);
            boolean install = name.endsWith(".apk") || name.endsWith(".apk.1");
            boolean otaName = name.contains("ota") || name.contains("upgrade")
                    || name.startsWith("ecarx.upgrade");
            if (pub != null) {
                addTo(ctx, pub, f);
                continue;
            }
            if (media != null) {
                if (name.endsWith(".tmp") || name.endsWith(".partial")
                        || name.startsWith("thumb") || name.endsWith(".thumb")) {
                    addTo(ctx, media, f);
                }
                continue;
            }
            if (otaName && (install || name.endsWith(".zip")
                    || name.endsWith(".bin"))) {
                addTo(ctx, ota, f);
            } else if (install) {
                addTo(ctx, apk, f);
            }
        }
    }

    private static void scanThumbnails(Context ctx, File dir, JunkCategory media) {
        walk(ctx, dir, 0, null, null, media, null);
    }

    private static void addTo(Context ctx, JunkCategory category, File file) {
        if (category == null) {
            return;
        }
        File parent = file.getParentFile();
        String path = parent == null ? "" : parent.getAbsolutePath();
        String label = groupLabel(ctx, path);
        category.add(file, path, label);
    }

    /** 把绝对路径转成简短、可辨认的目录名。 */
    private static String groupLabel(Context ctx, String path) {
        if (path == null || path.isEmpty()) {
            return "其他";
        }
        File internal = ctx.getCacheDir();
        if (internal != null) {
            String p = internal.getAbsolutePath();
            if (path.equals(p)) {
                return "应用内部缓存";
            }
            if (path.startsWith(p + File.separator)) {
                return "应用内部缓存/" + path.substring(p.length() + 1);
            }
        }
        File external = ctx.getExternalCacheDir();
        if (external != null) {
            String p = external.getAbsolutePath();
            if (path.equals(p)) {
                return "应用外部缓存";
            }
            if (path.startsWith(p + File.separator)) {
                return "应用外部缓存/" + path.substring(p.length() + 1);
            }
        }
        String sd = Environment.getExternalStorageDirectory().getAbsolutePath();
        if (path.startsWith(sd + File.separator)) {
            return path.substring(sd.length() + 1);
        }
        return path;
    }

    private static boolean isProtected(String path) {
        String p = path.replace('\\', '/');
        for (String part : PROTECTED) {
            if (p.contains(part)) {
                return true;
            }
        }
        return false;
    }
}
