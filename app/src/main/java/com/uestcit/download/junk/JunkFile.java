package com.uestcit.download.junk;

import java.io.File;

/** 垃圾清理列表里的单个文件，可独立勾选。 */
public final class JunkFile {

    public final File file;
    public final String name;
    public final long size;
    public boolean checked = true;
    public boolean expanded;

    public JunkFile(File file) {
        this.file = file;
        this.name = file == null ? "" : file.getName();
        this.size = file == null ? 0 : Math.max(0, file.length());
    }
}
