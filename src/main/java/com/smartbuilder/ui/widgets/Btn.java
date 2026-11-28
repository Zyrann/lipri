package com.smartbuilder.ui.widgets;

import com.smartbuilder.ui.core.Box;
import com.smartbuilder.ui.core.Smooth;
import com.smartbuilder.ui.draw.Pal;
import com.smartbuilder.ui.draw.Px;

/**
 * A flat button: a 1 pixel outline and a text label. The PRIMARY button (the one thing to do: Start, Resume, Try again) is filled with the accent colour and
 * has black text; every other button is just an outline that lights up under the mouse (100 ms). One instance per button on screen.
 */
public final class Btn {
    private final Smooth hover = new Smooth(0, 0.03);
    public String label;
    public boolean primary;
    public boolean enabled = true;
    /** Tooltip body ("" = none). */
    public String tip = "";

    public Btn(String label, boolean primary) {
        this.label = label;
        this.primary = primary;
    }

    /** Width that fits the label: 8 pixels of room each side. */
    public int idealWidth(Px p) {
        return p.width(label) + 16;
    }

    /** Draws the button in {@code b}; true when it was clicked this frame. */
    public boolean render(Px p, UiInput in, Box b, Tip tooltip) {
        boolean over = enabled && in.over(b);
        hover.set(over ? 1 : 0);
        double h = hover.update(in.dt);
        boolean clicked = enabled && in.takeClick(b);
        if (over && tooltip != null && !tip.isEmpty()) tooltip.offer(label, tip);
        int tx = b.x() + (b.w() - p.width(label)) / 2, ty = b.y() + (b.h() - 8) / 2;
        if (!enabled) {
            p.border(b.x(), b.y(), b.w(), b.h(), Pal.LINE);
            p.text(label, tx, ty, Pal.DIM2, false);
        } else if (primary) {
            p.fill(b, Pal.lerp(Pal.accent(), Pal.accentHover(), h));
            p.text(label, tx, ty, Pal.ON_ACCENT, false);
        } else {
            p.fill(b.x() + 1, b.y() + 1, b.w() - 2, b.h() - 2, Pal.mulAlpha(Pal.BTN_HOVER, h));
            p.border(b.x(), b.y(), b.w(), b.h(), Pal.lerp(Pal.BTN_LINE, Pal.BTN_LINE_HOVER, h));
            p.text(label, tx, ty, Pal.TXT, false);
        }
        return clicked;
    }
}
