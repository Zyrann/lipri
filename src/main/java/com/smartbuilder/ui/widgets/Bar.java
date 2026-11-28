package com.smartbuilder.ui.widgets;

import com.smartbuilder.ui.core.Smooth;
import com.smartbuilder.ui.draw.Pal;
import com.smartbuilder.ui.draw.Px;

/**
 * The progress bar: the game's experience-bar look - a black frame, a dark track, an accent-coloured fill and a one pixel notch at every tenth. The fill glides
 * to a new value in about 150 ms (and always ends on a whole pixel). One instance per bar.
 */
public final class Bar {
    public static final int HEIGHT = 7;
    private final Smooth shown = new Smooth(0, 0.035);
    private boolean first = true;

    /** The fraction on screen right now (the glide in progress). */
    public double shown() {
        return shown.get();
    }

    public void snap(double fraction) {
        shown.snap(fraction);
        first = false;
    }

    /** @param w total width; the inside is cut into ten segments (a pixel apart at most: the notches always sit on whole pixels) */
    public void draw(Px p, double dt, int x, int y, int w, double fraction) {
        if (first) {
            shown.snap(fraction);
            first = false;
        }
        shown.set(Math.max(0, Math.min(1, fraction)));
        double f = shown.update(dt);
        int inner = w - 2;
        p.fill(x, y, w, HEIGHT, Pal.BLACK);
        p.fill(x + 1, y + 1, inner, HEIGHT - 2, Pal.TRACK);
        p.fill(x + 1, y + 1, (int) Math.round(inner * f), HEIGHT - 2, Pal.accent());
        for (int i = 1; i <= 9; i++) p.fill(x + (inner * i) / 10, y + 1, 1, HEIGHT - 2, Pal.BG); // the last pixel of each tenth
    }
}
