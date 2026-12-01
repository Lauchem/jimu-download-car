package com.uestcit.download;

import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.util.List;

import androidx.annotation.Nullable;

/**
 * 应用完整信息页：参照同类工具的信息组织，左侧分组导航，右侧分组表格。
 * 每一行都有分隔线，避免看跑行；组件清单带「打开」入口。
 */
public class AppDetailFullActivity extends ThemeActivity {

    public static final String EXTRA_PACKAGE = "package_name";

    private String packageName;
    private LinearLayout nav;
    private LinearLayout sections;
    private TextView titleView;
    private List<AppDetailCollector.Group> groups;
    private int selected = 0;
    private boolean loading;

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_app_detail_full);

        nav = findViewById(R.id.detail_full_nav);
        sections = findViewById(R.id.detail_full_sections);
        titleView = findViewById(R.id.detail_full_title);
        packageName = getIntent().getStringExtra(EXTRA_PACKAGE);
        if (TextUtils.isEmpty(packageName)) {
            packageName = getIntent().getStringExtra(Intent.EXTRA_PACKAGE_NAME);
        }

        findViewById(R.id.btn_back).setOnClickListener(v -> finish());
        findViewById(R.id.btn_detail_full_refresh).setOnClickListener(v -> collect());

        if (TextUtils.isEmpty(packageName)) {
            titleView.setText(R.string.app_detail_full_title);
            addNote("未指定包名");
            return;
        }
        collect();
    }

    private void collect() {
        if (loading || TextUtils.isEmpty(packageName)) {
            return;
        }
        loading = true;
        sections.removeAllViews();
        nav.removeAllViews();
        addNote(getString(R.string.app_manage_loading));
        final String pkg = packageName;
        final java.util.List<AppDetailCollector.Group>[] holder = new java.util.List[1];
        PackageAdminController.runAsync(
                () -> holder[0] = new AppDetailCollector(AppDetailFullActivity.this).collect(pkg),
                () -> {
                    loading = false;
                    groups = holder[0];
                    titleView.setText(pkg);
                    buildNav();
                    if (groups != null && !groups.isEmpty()) {
                        selectGroup(Math.min(selected, groups.size() - 1));
                    } else {
                        addNote("无法读取该应用的信息");
                    }
                });
    }

    private void buildNav() {
        nav.removeAllViews();
        if (groups == null) {
            return;
        }
        for (int i = 0; i < groups.size(); i++) {
            final int index = i;
            TextView btn = (TextView) LayoutInflater.from(this)
                    .inflate(R.layout.item_nav_button, nav, false);
            btn.setText(groups.get(i).title);
            btn.setOnClickListener(v -> selectGroup(index));
            nav.addView(btn);
        }
    }

    private void selectGroup(int index) {
        if (groups == null || index < 0 || index >= groups.size()) {
            return;
        }
        selected = index;
        for (int i = 0; i < nav.getChildCount(); i++) {
            View child = nav.getChildAt(i);
            boolean on = i == index;
            child.setBackgroundResource(on
                    ? R.drawable.bg_card_selected : R.drawable.bg_btn_ghost);
            ((TextView) child).setTextColor(ThemeColor.get(this,
                    on ? R.attr.cAccent : R.attr.cTextPrimary));
        }
        sections.removeAllViews();
        AppDetailCollector.Group g = groups.get(index);
        for (AppDetailCollector.Row row : g.rows) {
            addRow(row);
        }
    }

    private void addRow(AppDetailCollector.Row row) {
        View v = LayoutInflater.from(this).inflate(R.layout.item_detail_row, sections, false);
        TextView key = v.findViewById(R.id.detail_row_key);
        TextView value = v.findViewById(R.id.detail_row_value);
        Button open = v.findViewById(R.id.detail_row_open);
        key.setText(row.key);
        value.setText(TextUtils.isEmpty(row.value) ? "-" : row.value);
        int color = row.status == AppDetailCollector.OK
                ? R.attr.cStatusOk
                : row.status == AppDetailCollector.WARN
                ? R.attr.cStatusWarn
                : row.status == AppDetailCollector.INFO
                ? R.attr.cStatusInfo
                : R.attr.cTextPrimary;
        value.setTextColor(ThemeColor.get(this, color));
        if (!TextUtils.isEmpty(row.action)) {
            open.setVisibility(View.VISIBLE);
            open.setOnClickListener(x -> openComponent(row.action));
        }
        sections.addView(v);
    }

    private void addNote(String text) {
        sections.removeAllViews();
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextColor(ThemeColor.get(this, R.attr.cTextSecondary));
        tv.setTextSize(15f);
        tv.setPadding(8, 16, 8, 16);
        sections.addView(tv);
    }

    /** 打开组件：优先显式 ComponentName，失败回退到启动入口 Activity。 */
    private void openComponent(String target) {
        try {
            Intent intent = new Intent();
            int slash = target.indexOf('/');
            intent.setClassName(target.substring(0, slash), target.substring(slash + 1));
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(intent);
        } catch (Throwable e) {
            try {
                Intent launch = getPackageManager().getLaunchIntentForPackage(packageName);
                if (launch != null) {
                    launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    startActivity(launch);
                    return;
                }
            } catch (Throwable ignored) {
            }
            Toast.makeText(this, "打开失败: " + e.getMessage(), Toast.LENGTH_SHORT).show();
        }
    }

    static void open(Context context, String pkg) {
        Intent i = new Intent(context, AppDetailFullActivity.class);
        i.putExtra(EXTRA_PACKAGE, pkg);
        context.startActivity(i);
    }
}
