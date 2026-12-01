package com.uestcit.download;

import androidx.annotation.DrawableRes;
import androidx.annotation.StringRes;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** 首页快捷卡片定义：一个 id 对应一个功能入口，图标/文案/配色/动作全部在此声明。 */
public final class HomeShortcut {

    public enum Action {
        ACTIVITY,       // 启动本应用内 Activity，target = 类名
        CHECK_UPDATE,   // 检测本包更新（留在首页，不跳页）
        DIAGNOSTIC,     // 外部厂内诊断组件
        REBOOT,         // 重启车机（二次确认）
        DEBUG_TOGGLE    // 切换调测模式（二次确认警告）
    }

    public static final String ID_APPS = "apps";
    public static final String ID_MEM = "mem";
    public static final String ID_QR = "qr";
    public static final String ID_USB = "usb";
    public static final String ID_UNKNOWN = "unknown";
    public static final String ID_FILE = "file";
    public static final String ID_DEVICE = "device";
    public static final String ID_LOCAL_APK = "local_apk";
    public static final String ID_DEBUG = "debug";
    public static final String ID_UPDATE = "update";
    public static final String ID_DIAG = "diag";
    public static final String ID_REBOOT = "reboot";
    public static final String ID_AUTO_START = "auto_start";
    public static final String ID_JUNK = "junk";

    public final String id;
    @StringRes public final int labelRes;
    @StringRes public final int descRes;
    @DrawableRes public final int iconRes;
    public final int bgColorRes;
    public final Action action;
    public final String target;

    private HomeShortcut(String id, int labelRes, int descRes, int iconRes,
                         int bgColorRes, Action action, String target) {
        this.id = id;
        this.labelRes = labelRes;
        this.descRes = descRes;
        this.iconRes = iconRes;
        this.bgColorRes = bgColorRes;
        this.action = action;
        this.target = target;
    }

    /** 全部可用卡片，顺序即「添加」面板中的展示顺序。 */
    public static final List<HomeShortcut> ALL;
    /** 默认上首页：按参考图一行 5 张——应用管理/扫码传APK/文件传输/U盘安装/开机自启。 */
    public static final List<String> DEFAULT_IDS = Arrays.asList(
            ID_APPS, ID_QR, ID_FILE, ID_USB, ID_AUTO_START);

    static {
        ALL = new ArrayList<>();
        ALL.add(new HomeShortcut(ID_APPS, R.string.shortcut_apps_label,
                R.string.shortcut_apps_desc, R.drawable.ic_shortcut_apps,
                R.color.short_apps, Action.ACTIVITY, "AppListActivity"));
        ALL.add(new HomeShortcut(ID_MEM, R.string.shortcut_mem_label,
                R.string.shortcut_mem_desc, R.drawable.ic_shortcut_mem,
                R.color.short_mem, Action.ACTIVITY, "ProcessMemStatsActivity"));
        ALL.add(new HomeShortcut(ID_QR, R.string.shortcut_qr_label,
                R.string.shortcut_qr_desc, R.drawable.ic_shortcut_qr,
                R.color.short_qr, Action.ACTIVITY, "QrApkTransferActivity"));
        ALL.add(new HomeShortcut(ID_USB, R.string.shortcut_usb_label,
                R.string.shortcut_usb_desc, R.drawable.ic_shortcut_usb,
                R.color.short_usb, Action.ACTIVITY, "UsbApkInstallActivity"));
        ALL.add(new HomeShortcut(ID_UNKNOWN, R.string.shortcut_unknown_label,
                R.string.shortcut_unknown_desc, R.drawable.ic_shortcut_unknown,
                R.color.short_unknown, Action.ACTIVITY, "UnknownSourcesActivity"));
        ALL.add(new HomeShortcut(ID_FILE, R.string.shortcut_file_label,
                R.string.shortcut_file_desc, R.drawable.ic_shortcut_file,
                R.color.short_file, Action.ACTIVITY, "FileTransferActivity"));
        ALL.add(new HomeShortcut(ID_DEVICE, R.string.shortcut_device_label,
                R.string.shortcut_device_desc, R.drawable.ic_shortcut_device,
                R.color.short_device, Action.ACTIVITY, "DeviceInfoActivity"));
        ALL.add(new HomeShortcut(ID_LOCAL_APK, R.string.shortcut_local_apk_label,
                R.string.shortcut_local_apk_desc, R.drawable.ic_shortcut_local_apk,
                R.color.short_local_apk, Action.ACTIVITY, "LocalApkSearchActivity"));
        ALL.add(new HomeShortcut(ID_DEBUG, R.string.shortcut_debug_label,
                R.string.shortcut_debug_desc, R.drawable.ic_shortcut_diag,
                R.color.short_diag, Action.DEBUG_TOGGLE, null));
        ALL.add(new HomeShortcut(ID_UPDATE, R.string.shortcut_update_label,
                R.string.shortcut_update_desc, R.drawable.ic_shortcut_update,
                R.color.short_update, Action.CHECK_UPDATE, null));
        ALL.add(new HomeShortcut(ID_DIAG, R.string.shortcut_diag_label,
                R.string.shortcut_diag_desc, R.drawable.ic_shortcut_diag,
                R.color.short_diag, Action.DIAGNOSTIC, null));
        ALL.add(new HomeShortcut(ID_REBOOT, R.string.shortcut_reboot_label,
                R.string.shortcut_reboot_desc, R.drawable.ic_shortcut_reboot,
                R.color.short_reboot, Action.REBOOT, null));
        ALL.add(new HomeShortcut(ID_AUTO_START, R.string.shortcut_auto_start_label,
                R.string.shortcut_auto_start_desc, R.drawable.ic_shortcut_auto_start,
                R.color.short_auto_start, Action.ACTIVITY, "BootAutoStartActivity"));
        ALL.add(new HomeShortcut(ID_JUNK, R.string.shortcut_junk_label,
                R.string.shortcut_junk_desc, R.drawable.ic_shortcut_junk,
                R.color.short_junk, Action.ACTIVITY, "JunkCleanActivity"));
    }

    /** 「添加快捷卡片」弹窗的分类，按使用频率从左到右、从上到下排列。 */
    public static final class PickGroup {
        public final String title;
        public final String[] ids;

        PickGroup(String title, String... ids) {
            this.title = title;
            this.ids = ids;
        }
    }

    public static final List<PickGroup> PICK_GROUPS = Arrays.asList(
            new PickGroup("传输与文件", ID_QR, ID_FILE, ID_USB, ID_LOCAL_APK),
            new PickGroup("系统与安全", ID_APPS, ID_MEM, ID_DEVICE, ID_UNKNOWN,
                    ID_AUTO_START, ID_JUNK, ID_UPDATE),
            new PickGroup("厂内工具", ID_DIAG, ID_DEBUG, ID_REBOOT));

    public static HomeShortcut byId(String id) {
        if (id == null) {
            return null;
        }
        for (HomeShortcut s : ALL) {
            if (s.id.equals(id)) {
                return s;
            }
        }
        return null;
    }
}
