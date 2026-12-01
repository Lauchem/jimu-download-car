package com.uestcit.download;

import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 本机应用列表：左列表 + 右详情面板（参考同类工具布局，视觉沿用本应用主题）。
 * 支持列表/网格两种视图；点击任一应用弹出居中悬浮窗展示完整信息与管理操作。
 */
public class AppListActivity extends ThemeActivity {

    private static final String PREFS = "app_list_prefs";
    private static final String KEY_VIEW_GRID = "view_grid";

    private PackageAdminController admin;
    private AppAdapter adapter;
    private TextView textStatus;
    private final Button[] filterButtons = new Button[5];
    private EditText editSearch;
    private Button btnViewMode;

    private View detailEmpty;
    private View detailContent;
    private View splitDivider;
    private View detailPanel;
    private ImageView detailIcon;
    private TextView detailLabel;
    private TextView detailPkg;
    private LinearLayout detailBasic;
    private LinearLayout detailMore;
    private View detailOpenDialog;
    private View detailOpenFull;

    private int filter = PackageAdminController.FILTER_ALL;
    private String query = "";
    private boolean gridMode;
    private PackageAdminController.AppEntry selected;
    /** 丢弃过期异步刷新结果。 */
    private final AtomicInteger loadGen = new AtomicInteger();

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_app_list);

        admin = new PackageAdminController(this);
        SharedPreferences prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        gridMode = prefs.getBoolean(KEY_VIEW_GRID, false);

        textStatus = findViewById(R.id.text_app_list_status);
        filterButtons[0] = findViewById(R.id.btn_filter_all);
        filterButtons[1] = findViewById(R.id.btn_filter_user);
        filterButtons[2] = findViewById(R.id.btn_filter_system);
        filterButtons[3] = findViewById(R.id.btn_filter_enabled);
        filterButtons[4] = findViewById(R.id.btn_filter_disabled);
        editSearch = findViewById(R.id.edit_app_search);
        btnViewMode = findViewById(R.id.btn_view_mode);

        detailEmpty = findViewById(R.id.detail_empty);
        detailContent = findViewById(R.id.detail_content);
        splitDivider = findViewById(R.id.view_split_divider);
        detailPanel = findViewById(R.id.detail_panel);
        detailIcon = findViewById(R.id.detail_icon);
        detailLabel = findViewById(R.id.detail_label);
        detailPkg = findViewById(R.id.detail_pkg);
        detailBasic = findViewById(R.id.detail_basic);
        detailMore = findViewById(R.id.detail_more);
        detailOpenDialog = findViewById(R.id.detail_open_dialog);
        detailOpenFull = findViewById(R.id.detail_open_full);

        RecyclerView list = findViewById(R.id.list_apps);
        applyLayoutManager(list);
        adapter = new AppAdapter();
        list.setAdapter(adapter);

        findViewById(R.id.btn_back).setOnClickListener(v -> finish());
        findViewById(R.id.btn_refresh_apps).setOnClickListener(v -> reload());
        btnViewMode.setOnClickListener(v -> {
            gridMode = !gridMode;
            prefs.edit().putBoolean(KEY_VIEW_GRID, gridMode).apply();
            btnViewMode.setText(gridMode
                    ? R.string.app_view_grid : R.string.app_view_list);
            applyLayoutManager(list);
            applyViewMode();
            adapter.notifyDataSetChanged();
        });
        int[] filters = {
                PackageAdminController.FILTER_ALL,
                PackageAdminController.FILTER_USER,
                PackageAdminController.FILTER_SYSTEM,
                PackageAdminController.FILTER_ENABLED,
                PackageAdminController.FILTER_DISABLED
        };
        for (int i = 0; i < filterButtons.length; i++) {
            final int f = filters[i];
            filterButtons[i].setOnClickListener(v -> setFilter(f));
        }
        detailOpenDialog.setOnClickListener(v -> {
            if (selected != null) {
                showInfoDialog(selected);
            }
        });
        detailOpenFull.setOnClickListener(v -> {
            if (selected != null) {
                AppDetailFullActivity.open(this, selected.packageName);
            }
        });

        editSearch.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                query = s != null ? s.toString() : "";
                reload();
            }
        });

        btnViewMode.setText(gridMode ? R.string.app_view_grid : R.string.app_view_list);
        applyViewMode();
        updateFilterButtons();
        reload();
    }

    @Override
    protected void onResume() {
        super.onResume();
        // 详情页停用/启用后回到列表需刷新状态角标
        reload();
    }

    private int dp(int value) {
        return Math.round(getResources().getDisplayMetrics().density * value);
    }

    private void applyLayoutManager(RecyclerView list) {
        if (gridMode) {
            int span = 6;
            list.setLayoutManager(new GridLayoutManager(this, span));
            list.addItemDecoration(new GridSpacingDecoration(span, dp(10)));
        } else {
            list.setLayoutManager(new androidx.recyclerview.widget.LinearLayoutManager(this));
            list.addItemDecoration(new GridSpacingDecoration(1, dp(10)));
        }
    }

    /** 网格视图隐藏右侧详情栏与分隔线，列表占满整宽；列表视图恢复分栏。 */
    private void applyViewMode() {
        int visibility = gridMode ? View.GONE : View.VISIBLE;
        splitDivider.setVisibility(visibility);
        detailPanel.setVisibility(visibility);
    }

    private void setFilter(int newFilter) {
        filter = newFilter;
        updateFilterButtons();
        reload();
    }

    private void updateFilterButtons() {
        int[] filters = {
                PackageAdminController.FILTER_ALL,
                PackageAdminController.FILTER_USER,
                PackageAdminController.FILTER_SYSTEM,
                PackageAdminController.FILTER_ENABLED,
                PackageAdminController.FILTER_DISABLED
        };
        for (int i = 0; i < filterButtons.length; i++) {
            boolean selected = filters[i] == filter;
            styleFilter(filterButtons[i], selected);
        }
    }

    private void styleFilter(Button btn, boolean selected) {
        btn.setBackgroundResource(selected
                ? R.drawable.bg_btn_accent
                : R.drawable.bg_btn_ghost);
        btn.setTextColor(ThemeColor.get(this,
                selected ? R.attr.cBg : R.attr.cTextPrimary));
    }

    private void reload() {
        final int gen = loadGen.incrementAndGet();
        textStatus.setText(R.string.app_manage_loading);
        final int f = filter;
        final String q = query;
        PackageAdminController.runAsync(
                () -> {
                    final List<PackageAdminController.AppEntry> items = admin.listApps(f, q);
                    runOnUiThread(() -> {
                        if (gen != loadGen.get()) {
                            return;
                        }
                        adapter.setItems(items);
                        textStatus.setText(getString(R.string.app_manage_count_fmt, items.size()));
                        // 保持当前选中项刷新（若已被卸载则清空详情）
                        if (selected != null) {
                            PackageAdminController.AppEntry fresh =
                                    admin.getApp(selected.packageName);
                            if (fresh == null) {
                                clearDetail();
                            } else {
                                selected = fresh;
                                bindDetail(fresh);
                            }
                        }
                    });
                },
                null);
    }

    private void clearDetail() {
        selected = null;
        detailEmpty.setVisibility(View.VISIBLE);
        detailContent.setVisibility(View.GONE);
    }

    private void bindDetail(PackageAdminController.AppEntry e) {
        if (e == null) {
            clearDetail();
            return;
        }
        detailEmpty.setVisibility(View.GONE);
        detailContent.setVisibility(View.VISIBLE);
        if (e.icon != null) {
            detailIcon.setImageDrawable(e.icon);
        } else {
            detailIcon.setImageDrawable(getPackageManager().getDefaultActivityIcon());
        }
        detailLabel.setText(e.label);
        detailPkg.setText(e.packageName);
        AppInfoRows.fillBasic(this, detailBasic, e);
        AppInfoRows.fillMore(this, detailMore, e);
    }

    private void showInfoDialog(PackageAdminController.AppEntry e) {
        new AppInfoDialog(this, e, this::reload).show();
    }

    private final class AppAdapter extends RecyclerView.Adapter<AppAdapter.VH> {
        private final List<PackageAdminController.AppEntry> items = new ArrayList<>();

        void setItems(List<PackageAdminController.AppEntry> list) {
            items.clear();
            if (list != null) {
                items.addAll(list);
            }
            notifyDataSetChanged();
        }

        @NonNull
        @Override
        public VH onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            int layout = gridMode ? R.layout.item_app_manage : R.layout.item_app_list_row;
            View v = LayoutInflater.from(parent.getContext())
                    .inflate(layout, parent, false);
            return new VH(v, gridMode);
        }

        @Override
        public void onBindViewHolder(@NonNull VH h, int position) {
            final PackageAdminController.AppEntry e = items.get(position);
            h.label.setText(e.label);
            h.pkg.setText(e.packageName);
            if (e.icon != null) {
                h.icon.setImageDrawable(e.icon);
            } else {
                h.icon.setImageDrawable(getPackageManager().getDefaultActivityIcon());
            }
            String kind = e.systemApp
                    ? getString(R.string.app_badge_system)
                    : getString(R.string.app_badge_user);
            String state = e.enabled
                    ? getString(R.string.app_state_enabled)
                    : getString(R.string.app_state_disabled);
            if (h.badge != null) {
                h.badge.setText(kind);
                h.badge.setTextColor(ThemeColor.get(AppListActivity.this,
                        e.systemApp ? R.attr.cStatusInfo : R.attr.cStatusOk));
            }
            if (h.meta != null) {
                h.meta.setText(getString(R.string.app_row_meta_fmt,
                        kind, state, e.versionName));
            }
            final boolean isSelected = selected != null
                    && selected.packageName.equals(e.packageName);
            h.itemView.setBackgroundResource(isSelected
                    ? R.drawable.bg_card_selected : R.drawable.bg_card);
            h.itemView.setOnClickListener(v -> {
                if (gridMode) {
                    // 网格视图：选中高亮 + 居中悬浮窗（无右栏）
                    selected = e;
                    notifyDataSetChanged();
                    showInfoDialog(e);
                } else {
                    // 列表视图：只更新右侧详情面板，不弹窗
                    selected = e;
                    bindDetail(e);
                    notifyDataSetChanged();
                }
            });
        }

        @Override
        public int getItemCount() {
            return items.size();
        }

        final class VH extends RecyclerView.ViewHolder {
            final ImageView icon;
            final TextView label;
            final TextView pkg;
            final TextView badge;
            final TextView meta;

            VH(View itemView, boolean isGrid) {
                super(itemView);
                icon = itemView.findViewById(isGrid
                        ? R.id.item_app_icon : R.id.app_row_icon);
                label = itemView.findViewById(isGrid
                        ? R.id.item_app_label : R.id.app_row_label);
                pkg = itemView.findViewById(isGrid
                        ? R.id.item_app_pkg : R.id.app_row_pkg);
                badge = isGrid ? itemView.findViewById(R.id.item_app_badge) : null;
                meta = isGrid ? null : itemView.findViewById(R.id.app_row_meta);
            }
        }
    }
}
