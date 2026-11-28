package com.smartbuilder.ui.core;

/**
 * Where the SmartBuilder HUD panels sit relative to each other and to the toasts, as pure arithmetic on whole pixels (no Minecraft: unit-tested).
 *
 * <p>The three HUD elements (progress, info, collect list) form a STACK: the first one is placed by the owner (top right by default, movable in the layout
 * mode of the screen), every other one sits directly below the one above it, on the same edge (right edges aligned when the stack is at the right, left edges at the left,
 * centred when it is in the middle) with the same gap, and follows it when it moves. An element the owner drags out of the stack stays where it is dropped.
 * The toasts come in below the whole stack and move with it.
 */
public final class HudLayout {
    private HudLayout() {
    }

    public enum XAnchor { LEFT, CENTER, RIGHT }

    public enum YAnchor { TOP, CENTER, BOTTOM }

    /** An element's place on the window in real pixels (x, y = top-left corner). */
    public record Rect(int x, int y, int w, int h) {
        public int right() {
            return x + w;
        }

        public int bottom() {
            return y + h;
        }

        public boolean isEmpty() {
            return w <= 0 || h <= 0;
        }

        /** The smallest rectangle holding both (an empty one is ignored). */
        public Rect union(Rect o) {
            if (isEmpty()) return o;
            if (o == null || o.isEmpty()) return this;
            int nx = Math.min(x, o.x), ny = Math.min(y, o.y);
            return new Rect(nx, ny, Math.max(right(), o.right()) - nx, Math.max(bottom(), o.bottom()) - ny);
        }
    }

    /**
     * The top-left corner of an element of {@code w} x {@code h} that sits directly under (or, when the stack hangs from the bottom of the window, directly above)
     * {@code above}, with {@code gap} pixels between them and the shared edge given by {@code xAnchor}.
     */
    public static int[] follow(Rect above, int w, int h, int gap, XAnchor xAnchor, YAnchor yAnchor) {
        int x = switch (xAnchor) {
            case LEFT -> above.x();
            case CENTER -> above.x() + (above.w() - w) / 2;
            case RIGHT -> above.right() - w;
        };
        int y = yAnchor == YAnchor.BOTTOM ? above.y() - gap - h : above.bottom() + gap;
        return new int[]{x, y};
    }

    /**
     * The y where the toasts start. {@code stack} is everything of SmartBuilder on the HUD (null / empty when nothing shows), {@code toastLeft..toastRight} the column
     * the toasts use, {@code margin} their normal distance from the top. When the stack lies over the toast column in the upper half of the window the toasts start
     * below it; a stack somewhere else (the left side, the bottom) does not move them.
     */
    public static int toastTop(Rect stack, int toastLeft, int toastRight, int windowH, int margin, int gap) {
        if (stack == null || stack.isEmpty()) return margin;
        boolean overColumn = stack.x() < toastRight && stack.right() > toastLeft;
        boolean upper = stack.y() < windowH / 2;
        return overColumn && upper ? Math.max(margin, stack.bottom() + gap) : margin;
    }

    /** Where the toast column goes: its right edge and the y of its first toast. */
    public record ToastSpot(int right, int top) {
    }

    /**
     * The place of the toast column. Normally the top right ({@code margin} from the edge and the top). When the SmartBuilder stack lies over that column in the upper half
     * of the window the toasts start below it - and when less than {@code minRoom} pixels are left under the stack (a big GUI scale on a small window: the stack
     * takes the whole height) they sit BESIDE it, on its left, from the top, so a toast is never cut off by the window's bottom and never on a panel.
     */
    public static ToastSpot toastSpot(Rect stack, int windowW, int windowH, int toastW, int margin, int gap, int minRoom) {
        int right = windowW - margin;
        if (stack == null || stack.isEmpty()) return new ToastSpot(right, margin);
        boolean overColumn = stack.x() < right && stack.right() > right - toastW;
        boolean upper = stack.y() < windowH / 2;
        if (!overColumn || !upper) return new ToastSpot(right, margin);
        int below = Math.max(margin, stack.bottom() + gap);
        if (windowH - below >= minRoom) return new ToastSpot(right, below);
        int beside = stack.x() - gap;
        if (beside - toastW >= 0) return new ToastSpot(beside, margin);
        return new ToastSpot(right, below); // no better place: under the stack, as far as the window shows
    }

    /** Do two rectangles share a pixel? */
    public static boolean overlap(Rect a, Rect b) {
        return !a.isEmpty() && !b.isEmpty() && a.x() < b.right() && b.x() < a.right() && a.y() < b.bottom() && b.y() < a.bottom();
    }

    /** How many rows of {@code rowH} fit between {@code top} and the bottom of a window {@code windowH} high, keeping {@code keep} pixels free below. */
    public static int rowsThatFit(int top, int fixedH, int rowH, int windowH, int keep) {
        int room = windowH - keep - top - fixedH;
        return room <= 0 ? 0 : room / Math.max(1, rowH);
    }
}
