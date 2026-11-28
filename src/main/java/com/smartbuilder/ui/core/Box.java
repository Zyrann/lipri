package com.smartbuilder.ui.core;

/**
 * A rectangle in whole GUI pixels (x, y = top-left corner). The interface lives on the GUI pixel grid, so there are no fractions anywhere: every box is
 * four ints and every edge falls exactly between two GUI pixels. No Minecraft imports: unit-tested.
 */
public record Box(int x, int y, int w, int h) {
    public int right() {
        return x + w;
    }

    public int bottom() {
        return y + h;
    }

    public boolean contains(double px, double py) {
        return px >= x && px < x + w && py >= y && py < y + h;
    }

    public Box inset(int all) {
        return inset(all, all, all, all);
    }

    public Box inset(int left, int top, int right, int bottom) {
        return new Box(x + left, y + top, Math.max(0, w - left - right), Math.max(0, h - top - bottom));
    }

    public Box offset(int dx, int dy) {
        return new Box(x + dx, y + dy, w, h);
    }

    /** True when the two boxes share at least one pixel. */
    public boolean overlaps(Box o) {
        return w > 0 && h > 0 && o.w > 0 && o.h > 0 && x < o.right() && o.x < right() && y < o.bottom() && o.y < bottom();
    }

    /** True when this box lies completely inside {@code outer}. */
    public boolean within(Box outer) {
        return x >= outer.x && y >= outer.y && right() <= outer.right() && bottom() <= outer.bottom();
    }

    public Box intersect(Box o) {
        int nx = Math.max(x, o.x), ny = Math.max(y, o.y);
        int nr = Math.min(right(), o.right()), nb = Math.min(bottom(), o.bottom());
        return nr <= nx || nb <= ny ? new Box(nx, ny, 0, 0) : new Box(nx, ny, nr - nx, nb - ny);
    }

    public boolean isEmpty() {
        return w <= 0 || h <= 0;
    }
}
