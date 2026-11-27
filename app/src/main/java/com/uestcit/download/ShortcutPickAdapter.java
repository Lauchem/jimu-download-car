package com.uestcit.download;

import android.graphics.drawable.GradientDrawable;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** 「添加快捷卡片」弹窗：按分类分组的小卡片网格 + 恢复默认。 */
public final class ShortcutPickAdapter extends RecyclerView.Adapter<ShortcutPickAdapter.Holder> {

    interface Listener {
        void onPick(HomeShortcut shortcut);
        void onReset();
    }

    private static final int TYPE_HEADER = 0;
    private static final int TYPE_CARD = 1;

    private final List<Row> rows = new ArrayList<>();
    private final Listener listener;

    ShortcutPickAdapter(List<HomeShortcut> available, Listener listener) {
        this.listener = listener;
        Set<String> ids = new HashSet<>();
        for (HomeShortcut s : available) {
            ids.add(s.id);
        }
        for (HomeShortcut.PickGroup group : HomeShortcut.PICK_GROUPS) {
            List<HomeShortcut> inGroup = new ArrayList<>();
            for (String id : group.ids) {
                HomeShortcut s = HomeShortcut.byId(id);
                if (s != null && ids.contains(id)) {
                    inGroup.add(s);
                }
            }
            if (inGroup.isEmpty()) {
                continue;
            }
            rows.add(Row.header(group.title));
            for (HomeShortcut s : inGroup) {
                rows.add(Row.shortcut(s));
            }
        }
        rows.add(Row.header("布局"));
        rows.add(Row.reset());
    }

    boolean isHeader(int position) {
        return position >= 0 && position < rows.size() && rows.get(position).header != null;
    }

    @NonNull
    @Override
    public Holder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        int layout = viewType == TYPE_HEADER
                ? R.layout.item_pick_header : R.layout.item_shortcut_pick;
        View v = LayoutInflater.from(parent.getContext()).inflate(layout, parent, false);
        return new Holder(v, viewType);
    }

    @Override
    public int getItemViewType(int position) {
        return isHeader(position) ? TYPE_HEADER : TYPE_CARD;
    }

    @Override
    public void onBindViewHolder(@NonNull Holder h, int position) {
        Row row = rows.get(position);
        if (row.header != null) {
            ((TextView) h.itemView).setText(row.header);
            return;
        }
        if (row.reset) {
            h.label.setText(R.string.home_reset);
            h.icon.setImageResource(R.drawable.ic_add);
            tintTile(h, ContextCompat.getColor(h.itemView.getContext(), R.color.short_update));
            h.itemView.setOnClickListener(v -> listener.onReset());
            return;
        }
        HomeShortcut s = row.shortcut;
        h.label.setText(s.labelRes);
        h.icon.setImageResource(s.iconRes);
        tintTile(h, ContextCompat.getColor(h.itemView.getContext(), s.bgColorRes));
        h.itemView.setOnClickListener(v -> listener.onPick(s));
    }

    private static void tintTile(Holder h, int color) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(h.itemView.getResources().getDisplayMetrics().density * 14);
        h.tile.setBackground(d);
    }

    @Override
    public int getItemCount() {
        return rows.size();
    }

    private static final class Row {
        final String header;
        final HomeShortcut shortcut;
        final boolean reset;

        private Row(String header, HomeShortcut shortcut, boolean reset) {
            this.header = header;
            this.shortcut = shortcut;
            this.reset = reset;
        }

        static Row header(String text) {
            return new Row(text, null, false);
        }

        static Row shortcut(HomeShortcut s) {
            return new Row(null, s, false);
        }

        static Row reset() {
            return new Row(null, null, true);
        }
    }

    static final class Holder extends RecyclerView.ViewHolder {
        final ImageView icon;
        final TextView label;
        final View tile;

        Holder(View itemView, int viewType) {
            super(itemView);
            if (viewType == TYPE_HEADER) {
                icon = null;
                label = null;
                tile = null;
            } else {
                icon = itemView.findViewById(R.id.pick_icon);
                label = itemView.findViewById(R.id.pick_label);
                tile = itemView.findViewById(R.id.pick_tile);
            }
        }
    }
}
