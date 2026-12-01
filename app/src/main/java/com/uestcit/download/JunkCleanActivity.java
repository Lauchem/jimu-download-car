package com.uestcit.download;

import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.format.Formatter;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.uestcit.download.junk.JunkCategory;
import com.uestcit.download.junk.JunkCleaner;
import com.uestcit.download.junk.JunkFile;
import com.uestcit.download.junk.JunkGroup;
import com.uestcit.download.junk.JunkScanner;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 设置/首页 → 垃圾清理：类别 → 子目录 → 单个文件，三级均可通过复选框勾选；
 * 只清理安装残留与可再生缓存，不删目录，且再查一次保护路径。
 */
public class JunkCleanActivity extends ThemeActivity {

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private final List<JunkCategory> categories = new ArrayList<>();
    private final List<Row> rows = new ArrayList<>();

    private JunkAdapter adapter;
    private TextView textStatus;
    private Button btnClean;
    private volatile boolean busy;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_junk_clean);

        textStatus = findViewById(R.id.text_junk_status);
        btnClean = findViewById(R.id.btn_clean);

        adapter = new JunkAdapter();
        RecyclerView list = findViewById(R.id.list_junk);
        list.setLayoutManager(new LinearLayoutManager(this));
        list.setAdapter(adapter);

        findViewById(R.id.btn_back).setOnClickListener(v -> finish());
        findViewById(R.id.btn_scan).setOnClickListener(v -> scan());
        findViewById(R.id.btn_select_all).setOnClickListener(v -> setAllChecked(true));
        findViewById(R.id.btn_deselect_all).setOnClickListener(v -> setAllChecked(false));
        btnClean.setOnClickListener(v -> clean());
        scan();
    }

    private void scan() {
        if (busy) {
            return;
        }
        busy = true;
        btnClean.setEnabled(false);
        textStatus.setText(getString(R.string.junk_clean_scanning));
        io.execute(() -> {
            List<JunkCategory> found = JunkScanner.scan(this);
            mainHandler.post(() -> {
                categories.clear();
                categories.addAll(found);
                for (JunkCategory c : categories) {
                    c.expanded = !c.groups.isEmpty();
                    for (JunkGroup g : c.groups) {
                        g.expanded = true;
                    }
                }
                rebuildRows();
                busy = false;
                btnClean.setEnabled(true);
                long total = 0;
                int files = 0;
                for (JunkCategory c : categories) {
                    for (JunkGroup g : c.groups) {
                        if (!g.files.isEmpty()) {
                            files += g.files.size();
                            total += g.size;
                        }
                    }
                }
                textStatus.setText(getString(R.string.junk_clean_summary_fmt,
                        Formatter.formatFileSize(this, total), files));
            });
        });
    }

    private void rebuildRows() {
        rows.clear();
        for (JunkCategory c : categories) {
            rows.add(new Row(c, null, null));
            if (c.expanded) {
                for (JunkGroup g : c.groups) {
                    rows.add(new Row(c, g, null));
                    if (g.expanded) {
                        for (JunkFile f : g.files) {
                            rows.add(new Row(c, g, f));
                        }
                    }
                }
            }
        }
        adapter.notifyDataSetChanged();
    }

    private void setAllChecked(boolean checked) {
        for (JunkCategory c : categories) {
            c.setGroupsChecked(checked);
        }
        rebuildRows();
    }

    private void clean() {
        if (busy) {
            return;
        }
        boolean any = false;
        for (JunkCategory c : categories) {
            if (!c.groups.isEmpty()) {
                for (JunkGroup g : c.groups) {
                    for (JunkFile f : g.files) {
                        if (f.checked) {
                            any = true;
                            break;
                        }
                    }
                    if (any) {
                        break;
                    }
                }
            } else if (c.checked && !c.files.isEmpty()) {
                any = true;
            }
            if (any) {
                break;
            }
        }
        if (!any) {
            Toast.makeText(this, R.string.junk_clean_none_selected,
                    Toast.LENGTH_SHORT).show();
            return;
        }
        busy = true;
        btnClean.setEnabled(false);
        textStatus.setText(getString(R.string.junk_clean_working));
        io.execute(() -> {
            JunkCleaner.Result r = JunkCleaner.clean(categories);
            mainHandler.post(() -> {
                busy = false;
                btnClean.setEnabled(true);
                String msg = getString(R.string.junk_clean_done_fmt,
                        Formatter.formatFileSize(this, r.freed), r.deleted);
                if (r.failed > 0) {
                    msg += " · " + getString(R.string.junk_clean_partial_fail, r.failed);
                }
                textStatus.setText(msg);
                Toast.makeText(this, msg, Toast.LENGTH_SHORT).show();
                scan();
            });
        });
    }

    @Override
    protected void onDestroy() {
        io.shutdownNow();
        super.onDestroy();
    }

    private static final class Row {
        final JunkCategory category;
        final JunkGroup group;
        final JunkFile file;

        Row(JunkCategory category, JunkGroup group, JunkFile file) {
            this.category = category;
            this.group = group;
            this.file = file;
        }
    }

    private final class JunkAdapter extends RecyclerView.Adapter<RecyclerView.ViewHolder> {

        private static final int TYPE_CATEGORY = 0;
        private static final int TYPE_GROUP = 1;
        private static final int TYPE_FILE = 2;

        @Override
        public int getItemViewType(int position) {
            Row row = rows.get(position);
            if (row.file != null) {
                return TYPE_FILE;
            }
            return row.group == null ? TYPE_CATEGORY : TYPE_GROUP;
        }

        @NonNull
        @Override
        public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent,
                                                          int viewType) {
            LayoutInflater inflater = LayoutInflater.from(parent.getContext());
            if (viewType == TYPE_FILE) {
                return new FileVH(inflater.inflate(R.layout.item_junk_file,
                        parent, false));
            }
            if (viewType == TYPE_GROUP) {
                return new GroupVH(inflater.inflate(R.layout.item_junk_group,
                        parent, false));
            }
            return new CategoryVH(inflater.inflate(R.layout.item_junk_category,
                    parent, false));
        }

        @Override
        public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder,
                                     int position) {
            Row row = rows.get(position);
            if (holder instanceof CategoryVH) {
                bindCategory((CategoryVH) holder, row.category);
            } else if (holder instanceof GroupVH) {
                bindGroup((GroupVH) holder, row.category, row.group);
            } else {
                bindFile((FileVH) holder, row.category, row.group, row.file);
            }
        }

        private void bindCategory(CategoryVH h, JunkCategory c) {
            h.title.setText(c.titleRes);
            h.desc.setText(getString(c.descRes, c.files.size()));
            h.size.setText(Formatter.formatFileSize(JunkCleanActivity.this, c.size));
            h.expand.setText(c.expanded ? "▴" : "▾");
            h.check.setOnCheckedChangeListener(null);
            h.check.setChecked(c.allGroupsChecked());
            h.check.setOnCheckedChangeListener((button, checked) -> {
                c.setGroupsChecked(checked);
                rebuildRows();
            });
            View.OnClickListener toggle = v -> {
                c.expanded = !c.expanded;
                rebuildRows();
            };
            h.expand.setOnClickListener(toggle);
            h.title.setOnClickListener(toggle);
            h.desc.setOnClickListener(toggle);
            h.size.setOnClickListener(toggle);
        }

        private void bindGroup(GroupVH h, JunkCategory c, JunkGroup g) {
            h.label.setText(g.label);
            h.count.setText(getString(R.string.junk_group_count_fmt, g.files.size()));
            h.size.setText(Formatter.formatFileSize(JunkCleanActivity.this, g.size));
            h.expand.setText(g.expanded ? "▴" : "▾");
            h.check.setOnCheckedChangeListener(null);
            h.check.setChecked(g.allChecked());
            h.check.setOnCheckedChangeListener((button, checked) -> {
                g.setChecked(checked);
                c.setCheckedKeepGroups(c.allGroupsChecked());
                rebuildRows();
            });
            View.OnClickListener toggle = v -> {
                g.expanded = !g.expanded;
                rebuildRows();
            };
            h.expand.setOnClickListener(toggle);
            h.label.setOnClickListener(toggle);
            h.count.setOnClickListener(toggle);
            h.size.setOnClickListener(toggle);
        }

        private void bindFile(FileVH h, JunkCategory c, JunkGroup g, JunkFile f) {
            h.name.setText(f.name);
            h.size.setText(Formatter.formatFileSize(JunkCleanActivity.this, f.size));
            h.check.setOnCheckedChangeListener(null);
            h.check.setChecked(f.checked);
            h.check.setOnCheckedChangeListener((button, checked) -> {
                f.checked = checked;
                g.checked = g.allChecked();
                c.setCheckedKeepGroups(c.allGroupsChecked());
                rebuildRows();
            });
        }

        @Override
        public int getItemCount() {
            return rows.size();
        }

        final class CategoryVH extends RecyclerView.ViewHolder {
            final CheckBox check;
            final TextView title;
            final TextView desc;
            final TextView size;
            final TextView expand;

            CategoryVH(@NonNull View v) {
                super(v);
                check = v.findViewById(R.id.junk_check);
                title = v.findViewById(R.id.junk_title);
                desc = v.findViewById(R.id.junk_desc);
                size = v.findViewById(R.id.junk_size);
                expand = v.findViewById(R.id.junk_expand);
            }
        }

        final class GroupVH extends RecyclerView.ViewHolder {
            final CheckBox check;
            final TextView label;
            final TextView count;
            final TextView size;
            final TextView expand;

            GroupVH(@NonNull View v) {
                super(v);
                check = v.findViewById(R.id.junk_group_check);
                label = v.findViewById(R.id.junk_group_label);
                count = v.findViewById(R.id.junk_group_count);
                size = v.findViewById(R.id.junk_group_size);
                expand = v.findViewById(R.id.junk_group_expand);
            }
        }

        final class FileVH extends RecyclerView.ViewHolder {
            final CheckBox check;
            final TextView name;
            final TextView size;

            FileVH(@NonNull View v) {
                super(v);
                check = v.findViewById(R.id.junk_file_check);
                name = v.findViewById(R.id.junk_file_name);
                size = v.findViewById(R.id.junk_file_size);
            }
        }
    }
}
