package com.uestcit.download.junk;

import java.io.File;
import java.util.Locale;

/** 删除已勾选类别中的文件；只删文件，不删目录，且再查一次保护路径。 */
public final class JunkCleaner {

    private JunkCleaner() {
    }

    public static Result clean(Iterable<JunkCategory> categories) {
        int ok = 0;
        int fail = 0;
        long freed = 0;
        for (JunkCategory c : categories) {
            if (c == null || (c.groups.isEmpty() && !c.checked)) {
                continue;
            }
            if (!c.groups.isEmpty()) {
                for (JunkGroup g : c.groups) {
                    if (g == null) {
                        continue;
                    }
                    for (JunkFile item : g.files) {
                        if (!item.checked) {
                            continue;
                        }
                        Result one = delete(item.file);
                        ok += one.deleted;
                        fail += one.failed;
                        freed += one.freed;
                    }
                }
                continue;
            }
            for (File f : c.files) {
                Result one = delete(f);
                ok += one.deleted;
                fail += one.failed;
                freed += one.freed;
            }
        }
        return new Result(ok, fail, freed);
    }

    private static Result delete(File f) {
        if (f == null || !f.exists() || isProtected(f.getAbsolutePath())) {
            return new Result(0, 1, 0);
        }
        long len = f.length();
        try {
            if (f.delete()) {
                return new Result(1, 0, Math.max(0, len));
            }
        } catch (Exception e) {
            // 落到下面的失败分支
        }
        return new Result(0, 1, 0);
    }

    private static boolean isProtected(String path) {
        String p = path.replace('\\', '/').toLowerCase(Locale.ROOT);
        String[] parts = {"/autotask/", "/theme/", "/kaiti/", "/开天/",
                "/任务/", "/backup/", "/backups/"};
        for (String part : parts) {
            if (p.contains(part)) {
                return true;
            }
        }
        return false;
    }

    public static final class Result {
        public final int deleted;
        public final int failed;
        public final long freed;

        Result(int deleted, int failed, long freed) {
            this.deleted = deleted;
            this.failed = failed;
            this.freed = freed;
        }
    }
}
