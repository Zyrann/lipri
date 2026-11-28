package com.smartbuilder.ui.widgets;

import com.smartbuilder.ui.core.Box;
import com.smartbuilder.ui.draw.Pal;
import com.smartbuilder.ui.draw.Px;

/**
 * Scrolling for a list or grid: the mouse wheel moves it a whole row at a time (no gliding: the game's own lists do not glide either), a thin bar on the right
 * shows where you are and can be dragged. The caller draws its rows at {@code view.y() - offset()} between {@link #begin} and {@link #end}, which clip to the view.
 */
public final class Scroll {
    private int offset;
    private boolean dragging;
    private int grab;
    private int lastMax;
    private final int step;

    public Scroll(int step) {
        this.step = Math.max(1, step);
    }

    public int offset() {
        return offset;
    }

    public void reset() {
        offset = 0;
    }

    /** Moves to this offset (in pixels; it is brought back into range when the list is drawn): the dev screenshots scroll to a section with it. */
    public void jump(int pixels) {
        offset = Math.max(0, pixels);
    }

    public void begin(Px p, UiInput in, Box view, int contentHeight) {
        int max = Math.max(0, contentHeight - view.h());
        lastMax = max;
        if (in.over(view) && in.scroll != 0) offset -= (int) Math.signum(in.scroll) * step;
        Box thumb = thumb(view, contentHeight);
        Box grabArea = new Box(thumb.x() - 3, view.y(), thumb.w() + 6, view.h());
        if (max > 0 && in.clicked && in.over(grabArea)) {
            dragging = true;
            grab = (int) in.my - thumb.y();
            in.takeClick(grabArea);
        }
        if (!in.down) dragging = false;
        if (dragging && max > 0) {
            int track = Math.max(1, view.h() - thumb.h());
            double f = (in.my - grab - view.y()) / track;
            offset = (int) Math.round(Math.max(0, Math.min(1, f)) * max);
        }
        offset = Math.max(0, Math.min(max, offset));
        p.clip(view.x(), view.y(), view.w(), view.h());
    }

    public void end(Px p, UiInput in, Box view, int contentHeight) {
        p.unclip();
        if (lastMax <= 0) return;
        Box t = thumb(view, contentHeight);
        boolean over = dragging || in.over(new Box(t.x() - 3, t.y(), t.w() + 6, t.h()));
        p.fill(t, over ? Pal.BTN_LINE_HOVER : Pal.BTN_LINE);
    }

    private Box thumb(Box view, int contentHeight) {
        int max = Math.max(1, contentHeight - view.h());
        int h = Math.max(12, view.h() * view.h() / Math.max(view.h(), contentHeight));
        int y = view.y() + (int) Math.round((view.h() - h) * (double) offset / max);
        return new Box(view.right() - 3, y, 3, h);
    }

    /** Is a row (in screen pixels) at least partly inside the view? Skip drawing the ones that are not. */
    public static boolean visible(Box row, Box view) {
        return row.bottom() > view.y() && row.y() < view.bottom();
    }
}
