package com.uestcit.download;

import android.content.Context;
import android.os.Environment;

import java.io.File;

/**
 * 传文件功能的两个固定目录（同一级，位于应用外部 files 下）：
 * <ul>
 *   <li>downloads —— 扫码上传 APK 的默认保存位置，也是网页文件管理器打开后的默认目录；</li>
 *   <li>backups  —— 应用管理页「备份」导出的 APK 保存位置。</li>
 * </ul>
 */
final class TransferPaths {

    private TransferPaths() {
    }

    private static File subDir(Context c, String name) {
        File dir = c.getExternalFilesDir(name);
        if (dir == null) {
            dir = new File(c.getFilesDir(), name);
        }
        //noinspection ResultOfMethodCallIgnored
        dir.mkdirs();
        return dir;
    }

    /** 扫码传 APK 的默认保存目录（也是文件管理器的默认目录）。 */
    static File downloadDir(Context c) {
        return subDir(c, "downloads");
    }

    /** 应用备份目录，与下载目录同级。 */
    static File backupDir(Context c) {
        return subDir(c, "backups");
    }

    /** 转成相对外部存储的路径，供网页服务使用。 */
    static String relExternal(File dir) {
        if (dir == null) {
            return "";
        }
        String path = dir.getAbsolutePath().replace('\\', '/');
        String external = Environment.getExternalStorageDirectory().getAbsolutePath()
                .replace('\\', '/');
        String[] roots = {"/storage/emulated/0", "/sdcard", "/storage/sdcard0", external};
        for (String root : roots) {
            String r = root.endsWith("/") ? root : root + "/";
            if (path.startsWith(r)) {
                return path.substring(r.length());
            }
        }
        return path.replaceFirst("^/+", "");
    }

    static String downloadRel(Context c) {
        return relExternal(downloadDir(c));
    }

    static String backupRel(Context c) {
        return relExternal(backupDir(c));
    }
}
