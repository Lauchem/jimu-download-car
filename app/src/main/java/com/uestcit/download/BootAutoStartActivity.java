package com.uestcit.download;

import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.graphics.drawable.Drawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.Switch;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.uestcit.download.perm.BootAutoStartHelper;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** 设置/首页 → 开机自启：管理声明了开机广播的应用是否允许自启。 */
public class BootAutoStartActivity extends ThemeActivity {

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private final List<Entry> entries = new ArrayList<>();

    private BootAutoStartHelper helper;
    private BootAdapter adapter;
    private TextView textCount;
    private TextView textStatus;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_boot_auto_start);

        helper = new BootAutoStartHelper(this);
        textCount = findViewById(R.id.text_boot_count);
        textStatus = findViewById(R.id.text_boot_status);

        adapter = new BootAdapter();
        RecyclerView list = findViewById(R.id.list_boot_apps);
        list.setLayoutManager(new LinearLayoutManager(this));
        list.setAdapter(adapter);
        list.addItemDecoration(new RecyclerView.ItemDecoration() {
            @Override
            public void getItemOffsets(@NonNull android.graphics.Rect outRect,
                                       @NonNull View view,
                                       @NonNull RecyclerView parent,
                                       @NonNull RecyclerView.State state) {
                outRect.bottom = 8;
            }
        });

        findViewById(R.id.btn_back).setOnClickListener(v -> finish());
        findViewById(R.id.btn_refresh).setOnClickListener(v -> reload());
        findViewById(R.id.btn_allow_all).setOnClickListener(v -> setAll(true));
        findViewById(R.id.btn_deny_all).setOnClickListener(v -> setAll(false));
        reload();
    }

    private void reload() {
        textStatus.setText(getString(R.string.boot_loading));
        io.execute(() -> {
            List<Entry> found = new ArrayList<>();
            PackageManager pm = getPackageManager();
            int flags = PackageManager.GET_META_DATA
                    | PackageManager.MATCH_DISABLED_COMPONENTS;
            List<PackageInfo> packages = pm.getInstalledPackages(flags);
            for (PackageInfo pi : packages) {
                if (pi == null || pi.applicationInfo == null || pi.packageName == null) {
                    continue;
                }
                if (!helper.hasBootReceivers(pi.packageName)) {
                    continue;
                }
                ApplicationInfo ai = pi.applicationInfo;
                String label = ai.loadLabel(pm).toString();
                Drawable icon = ai.loadIcon(pm);
                found.add(new Entry(pi.packageName, label, icon,
                        helper.listBootReceivers(pi.packageName).size(),
                        helper.isAllowed(pi.packageName)));
            }
            Collections.sort(found, (a, b) ->
                    a.label.toLowerCase(Locale.CHINA).compareTo(
                            b.label.toLowerCase(Locale.CHINA)));
            mainHandler.post(() -> {
                entries.clear();
                entries.addAll(found);
                adapter.notifyDataSetChanged();
                textCount.setText(getString(R.string.boot_count_fmt, found.size()));
                textStatus.setText(getString(R.string.boot_hint));
            });
        });
    }

    private void setAll(boolean allow) {
        if (entries.isEmpty()) {
            textStatus.setText(getString(R.string.boot_empty));
            return;
        }
        io.execute(() -> {
            int ok = 0;
            for (Entry e : new ArrayList<>(entries)) {
                if (helper.setAllowed(e.packageName, allow).startsWith("已")) {
                    ok++;
                }
            }
            final int okCount = ok;
            mainHandler.post(() -> {
                textStatus.setText(getString(R.string.boot_batch_fmt,
                        okCount, entries.size()));
                reload();
            });
        });
    }

    @Override
    protected void onDestroy() {
        io.shutdownNow();
        super.onDestroy();
    }

    private final class BootAdapter extends RecyclerView.Adapter<BootAdapter.VH> {

        @NonNull
        @Override
        public VH onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            View v = LayoutInflater.from(parent.getContext())
                    .inflate(R.layout.item_boot_auto_start, parent, false);
            return new VH(v);
        }

        @Override
        public void onBindViewHolder(@NonNull VH h, int position) {
            Entry e = entries.get(position);
            h.name.setText(e.label);
            h.pkg.setText(e.packageName);
            h.count.setText(getString(R.string.boot_receiver_fmt, e.receiverCount));
            h.icon.setImageDrawable(e.icon);
            h.sw.setOnCheckedChangeListener(null);
            h.sw.setChecked(e.allowed);
            h.sw.setOnCheckedChangeListener((button, checked) -> {
                io.execute(() -> {
                    String result = helper.setAllowed(e.packageName, checked);
                    mainHandler.post(() -> {
                        textStatus.setText(result);
                        e.allowed = checked;
                    });
                });
            });
        }

        @Override
        public int getItemCount() {
            return entries.size();
        }

        final class VH extends RecyclerView.ViewHolder {
            final ImageView icon;
            final TextView name;
            final TextView pkg;
            final TextView count;
            final Switch sw;

            VH(@NonNull View v) {
                super(v);
                icon = v.findViewById(R.id.boot_app_icon);
                name = v.findViewById(R.id.boot_app_name);
                pkg = v.findViewById(R.id.boot_app_pkg);
                count = v.findViewById(R.id.boot_receiver_count);
                sw = v.findViewById(R.id.boot_switch);
            }
        }
    }

    private static final class Entry {
        final String packageName;
        final String label;
        final Drawable icon;
        final int receiverCount;
        boolean allowed;

        Entry(String packageName, String label, Drawable icon,
              int receiverCount, boolean allowed) {
            this.packageName = packageName;
            this.label = label;
            this.icon = icon;
            this.receiverCount = receiverCount;
            this.allowed = allowed;
        }
    }
}
