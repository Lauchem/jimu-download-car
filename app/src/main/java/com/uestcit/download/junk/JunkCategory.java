package com.uestcit.download.junk;

import java.io.File;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 一个可清理类别（安装包残留 / OTA / 媒体缓存 / 公共导出），下面按子目录分组。 */
public final class JunkCategory {

    public final String key;
    public final int titleRes;
    public final int descRes;
    public final List<File> files = new ArrayList<>();
    public final List<JunkGroup> groups = new ArrayList<>();
    public long size;
    public boolean checked = true;
    public boolean expanded;

    private final Map<String, JunkGroup> groupMap = new LinkedHashMap<>();

    public JunkCategory(String key, int titleRes, int descRes) {
        this.key = key;
        this.titleRes = titleRes;
        this.descRes = descRes;
    }

    /** 同一父目录的文件归到同一组，界面上作为一个可勾选的子目录条目。 */
    public void add(File file, String groupPath, String groupLabel) {
        if (file == null || !file.isFile() || files.contains(file)) {
            return;
        }
        files.add(file);
        long len = file.length();
        if (len > 0) {
            size += len;
        }
        JunkGroup group = groupMap.get(groupPath);
        if (group == null) {
            group = new JunkGroup(groupPath, groupLabel);
            groupMap.put(groupPath, group);
            groups.add(group);
            group.checked = checked;
        }
        group.add(file);
    }

    /** 兼容旧调用：不指定子目录时归到“其他”。 */
    public void add(File file) {
        add(file, "", "其他");
    }

    public void setGroupsChecked(boolean value) {
        checked = value;
        for (JunkGroup g : groups) {
            g.setChecked(value);
        }
    }

    /** 父级勾选状态：全部子目录勾选才为 true。 */
    public boolean allGroupsChecked() {
        if (groups.isEmpty()) {
            return checked;
        }
        for (JunkGroup g : groups) {
            if (!g.allChecked()) {
                return false;
            }
        }
        return true;
    }

    public void setCheckedKeepGroups(boolean value) {
        checked = value;
    }
}
