package com.uestcit.download.junk;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/** 垃圾清理中的一个子目录，下面每个文件可单独勾选。 */
public final class JunkGroup {

    public final String path;
    public final String label;
    public final List<JunkFile> files = new ArrayList<>();
    public long size;
    public boolean checked = true;
    public boolean expanded = true;

    public JunkGroup(String path, String label) {
        this.path = path;
        this.label = label;
    }

    public void add(File file) {
        if (file == null || !file.isFile()) {
            return;
        }
        for (JunkFile item : files) {
            if (item.file.equals(file)) {
                return;
            }
        }
        JunkFile item = new JunkFile(file);
        item.checked = checked;
        files.add(item);
        size += item.size;
    }

    public void setChecked(boolean value) {
        checked = value;
        for (JunkFile f : files) {
            f.checked = value;
        }
    }

    public boolean allChecked() {
        if (files.isEmpty()) {
            return checked;
        }
        for (JunkFile f : files) {
            if (!f.checked) {
                return false;
            }
        }
        return true;
    }
}
