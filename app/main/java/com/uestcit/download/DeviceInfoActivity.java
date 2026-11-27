package com.uestcit.download;

import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import java.util.Locale;

/**
 * 本机信息页：顶部 CPU / 内存 / 存储占用指标卡，左侧分组导航 + 右侧信息表。
 * 参照同类工具的信息组织方式，视觉与本应用日/夜主题保持一致。
 */
public class DeviceInfoActivity extends ThemeActivity {

    private DeviceInfoCollector.Snapshot snapshot;
    private LinearLayout nav;
    private LinearLayout rows;
    private TextView groupTitle;
    private TextView cpuValue;
    private TextView cpuDetail;
    private TextView memValue;
    private TextView memDetail;
    private TextView storageValue;
    private TextView storageDetail;
    private ProgressBar cpuBar;
    private ProgressBar memBar;
    private ProgressBar storageBar;
    private int selectedGroup = 0;
    private boolean loading;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_device_info);

        nav = findViewById(R.id.device_nav);
        rows = findViewById(R.id.device_rows);
        groupTitle = findViewById(R.id.device_group_title);
        cpuValue = findViewById(R.id.device_cpu_value);
        cpuDetail = findViewById(R.id.device_cpu_detail);
        memValue = findViewById(R.id.device_mem_value);
        memDetail = findViewById(R.id.device_mem_detail);
        storageValue = findViewById(R.id.device_storage_value);
        storageDetail = findViewById(R.id.device_storage_detail);
        cpuBar = findViewById(R.id.device_cpu_bar);
        memBar = findViewById(R.id.device_mem_bar);
        storageBar = findViewById(R.id.device_storage_bar);

        findViewById(R.id.btn_back).setOnClickListener(v -> finish());
        findViewById(R.id.btn_device_refresh).setOnClickListener(v -> collect());

        setBarTint(cpuBar);
        setBarTint(memBar);
        setBarTint(storageBar);
        collect();
    }

    private void setBarTint(ProgressBar bar) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(ThemeColor.get(this, R.attr.cAccent));
        d.setCornerRadius(4f * getResources().getDisplayMetrics().density);
        // 用 ClipDrawable 包装，进度条才会按 setProgress 裁剪，不会一直画满
        bar.setProgressDrawable(new android.graphics.drawable.ClipDrawable(
                d, android.view.Gravity.START,
                android.graphics.drawable.ClipDrawable.HORIZONTAL));
    }

    private void collect() {
        if (loading) {
            return;
        }
        loading = true;
        cpuValue.setText(R.string.device_loading);
        memValue.setText(R.string.device_loading);
        storageValue.setText(R.string.device_loading);
        final DeviceInfoCollector collector = new DeviceInfoCollector(this);
        new Thread(() -> {
            final DeviceInfoCollector.Snapshot s = collector.collect();
            runOnUiThread(() -> {
                loading = false;
                snapshot = s;
                bindUsage(s);
                buildNav(s);
                selectGroup(Math.min(selectedGroup, s.groups.size() - 1));
            });
        }, "device-info").start();
    }

    private void bindUsage(DeviceInfoCollector.Snapshot s) {
        cpuValue.setText(s.cpuPercent >= 0f
                ? String.format(Locale.US, "%.1f%%", s.cpuPercent) : "未知");
        cpuDetail.setText(s.cpuSummary);
        cpuBar.setProgress(Math.max(0, Math.min(100, Math.round(s.cpuPercent))));

        memValue.setText(s.memTotal > 0
                ? String.format(Locale.US, "%.1f%%", 100f * s.memUsed / s.memTotal)
                : "未知");
        memDetail.setText(s.memSummary);
        memBar.setProgress(s.memTotal > 0
                ? Math.max(0, Math.min(100, Math.round(100f * s.memUsed / s.memTotal)))
                : 0);

        storageValue.setText(s.storageTotal > 0
                ? String.format(Locale.US, "%.1f%%", 100f * s.storageUsed / s.storageTotal)
                : "未知");
        storageDetail.setText(s.storageSummary);
        storageBar.setProgress(s.storageTotal > 0
                ? Math.max(0, Math.min(100,
                Math.round(100f * s.storageUsed / s.storageTotal))) : 0);
    }

    private void buildNav(DeviceInfoCollector.Snapshot s) {
        nav.removeAllViews();
        for (int i = 0; i < s.groups.size(); i++) {
            final int index = i;
            DeviceInfoCollector.InfoGroup g = s.groups.get(i);
            TextView btn = (TextView) LayoutInflater.from(this)
                    .inflate(R.layout.item_nav_button, nav, false);
            btn.setText(g.title);
            btn.setOnClickListener(v -> selectGroup(index));
            nav.addView(btn);
        }
    }

    private void selectGroup(int index) {
        if (snapshot == null || index < 0 || index >= snapshot.groups.size()) {
            return;
        }
        selectedGroup = index;
        DeviceInfoCollector.InfoGroup g = snapshot.groups.get(index);
        groupTitle.setText(g.title);
        rows.removeAllViews();
        for (int i = 0; i < nav.getChildCount(); i++) {
            View child = nav.getChildAt(i);
            boolean selected = i == index;
            child.setBackgroundResource(selected
                    ? R.drawable.bg_card_selected : R.drawable.bg_btn_ghost);
            ((TextView) child).setTextColor(ThemeColor.get(this,
                    selected ? R.attr.cAccent : R.attr.cTextPrimary));
        }
        for (String[] row : g.rows) {
            View v = LayoutInflater.from(this)
                    .inflate(R.layout.item_app_info_row, rows, false);
            ((TextView) v.findViewById(R.id.info_row_key)).setText(row[0]);
            ((TextView) v.findViewById(R.id.info_row_value)).setText(row[1]);
            rows.addView(v);
        }
    }
}
