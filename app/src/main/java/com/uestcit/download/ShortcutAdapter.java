package com.uestcit.download;

import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import java.util.List;

/** 首页快捷卡片网格；编辑态显示删除角标与拖拽手柄。 */
public final class ShortcutAdapter extends RecyclerView.Adapter<RecyclerView.ViewHolder> {

    interface Listener {
        void onShortcutClick(HomeShortcut shortcut);
        void onRemove(int position);
        void onRequestAdd();
        void onItemMoved(int from, int to);
    }

    private static final int TYPE_SHORTCUT = 0;
    private static final int TYPE_ADD = 1;

    private final List<HomeShortcut> items;
    private final Listener listener;
    private boolean editing;

    public ShortcutAdapter(List<HomeShortcut> items, Listener listener) {
        this.items = items;
        this.listener = listener;
    }

    public void setEditing(boolean editing) {
        this.editing = editing;
        notifyDataSetChanged();
    }

    public boolean isEditing() {
        return editing;
    }

    public void move(int from, int to) {
        if (from < 0 || to < 0 || from >= items.size() || to >= items.size()
                || from == to) {
            return;
        }
        HomeShortcut moved = items.remove(from);
        items.add(to, moved);
        notifyItemMoved(from, to);
        listener.onItemMoved(from, to);
    }

    @Override
    public int getItemViewType(int position) {
        return editing && position == items.size() ? TYPE_ADD : TYPE_SHORTCUT;
    }

    @NonNull
    @Override
    public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        LayoutInflater inflater = LayoutInflater.from(parent.getContext());
        if (viewType == TYPE_ADD) {
            return new AddHolder(inflater.inflate(
                    R.layout.item_shortcut_add, parent, false));
        }
        return new ShortcutHolder(inflater.inflate(
                R.layout.item_shortcut, parent, false));
    }

    @Override
    public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position) {
        if (holder instanceof AddHolder) {
            holder.itemView.setOnClickListener(v -> listener.onRequestAdd());
            return;
        }
        ShortcutHolder h = (ShortcutHolder) holder;
        HomeShortcut s = items.get(position);
        h.icon.setImageResource(s.iconRes);
        int bgColor = androidx.core.content.ContextCompat.getColor(
                h.itemView.getContext(), s.bgColorRes);
        android.graphics.drawable.GradientDrawable tile =
                new android.graphics.drawable.GradientDrawable();
        tile.setColor(bgColor);
        tile.setCornerRadius(h.itemView.getResources().getDisplayMetrics().density * 18);
        ((View) h.icon.getParent()).setBackground(tile);
        h.label.setText(s.labelRes);
        h.desc.setText(s.descRes);
        h.remove.setVisibility(editing ? View.VISIBLE : View.GONE);
        h.drag.setVisibility(editing ? View.VISIBLE : View.GONE);
        h.itemView.setOnClickListener(v -> {
            if (editing) {
                return;
            }
            listener.onShortcutClick(s);
        });
        final int pos = position;
        h.remove.setOnClickListener(v -> listener.onRemove(pos));
    }

    @Override
    public int getItemCount() {
        return items.size() + (editing ? 1 : 0);
    }

    static final class ShortcutHolder extends RecyclerView.ViewHolder {
        final ImageView icon;
        final TextView label;
        final TextView desc;
        final ImageView remove;
        final ImageView drag;

        ShortcutHolder(View itemView) {
            super(itemView);
            icon = itemView.findViewById(R.id.shortcut_icon);
            label = itemView.findViewById(R.id.shortcut_label);
            desc = itemView.findViewById(R.id.shortcut_desc);
            remove = itemView.findViewById(R.id.shortcut_remove);
            drag = itemView.findViewById(R.id.shortcut_drag);
        }
    }

    static final class AddHolder extends RecyclerView.ViewHolder {
        AddHolder(View itemView) {
            super(itemView);
        }
    }
}
