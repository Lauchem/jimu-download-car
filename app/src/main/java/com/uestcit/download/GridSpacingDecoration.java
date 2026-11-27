package com.uestcit.download;

import android.graphics.Rect;
import android.view.View;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

/** 网格卡片间距：首列/末列外侧留白，行与行之间留 spacing。 */
final class GridSpacingDecoration extends RecyclerView.ItemDecoration {

    private final int spanCount;
    private final int spacing;

    GridSpacingDecoration(int spanCount, int spacing) {
        this.spanCount = spanCount;
        this.spacing = spacing;
    }

    @Override
    public void getItemOffsets(@NonNull Rect outRect, @NonNull View view,
                               @NonNull RecyclerView parent, @NonNull RecyclerView.State state) {
        int position = parent.getChildAdapterPosition(view);
        if (position == RecyclerView.NO_POSITION) {
            return;
        }
        int column = position % spanCount;
        outRect.left = column == 0 ? 0 : spacing / 2;
        outRect.right = column == spanCount - 1 ? 0 : spacing / 2;
        outRect.top = position < spanCount ? 0 : spacing;
        outRect.bottom = 0;
    }
}
