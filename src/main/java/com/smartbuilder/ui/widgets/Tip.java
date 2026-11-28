package com.smartbuilder.ui.widgets;

import com.smartbuilder.ui.core.Box;
import com.smartbuilder.ui.draw.Pal;
import com.smartbuilder.ui.draw.Px;

import java.util.List;

/**
 * The tooltip: a small flat box with a 1 pixel outline, shown after the mouse rested on something for 0.3 s. Widgets call {@link #offer} every frame the mouse is
 * over them; the screen calls {@link #draw} last so the tip is above everything, and it always stays inside the window.
 */
public final class Tip {
    private static final double DELAY = 0.3;
    private static final int MAX_TEXT_W = 170;

    private String title = "", body = "", shownKey = "";
    private double hover;
    private boolean offered;

    public void offer(String title, String body) {
        offered = true;
        String key = title + "\u0000" + body;
        if (!key.equals(shownKey)) {
            shownKey = key;
            hover = 0;
        }
        this.title = title;
        this.body = body == null ? "" : body;
    }

    /** Draws it (when one has waited long enough) and gets ready for the next frame. */
    public void draw(Px p, UiInput in, Box screen) {
        if (offered) hover += in.dt;
        else {
            hover = 0;
            shownKey = "";
        }
        boolean show = offered && hover >= DELAY && !title.isEmpty();
        offered = false;
        if (!show) return;
        List<String> lines = body.isEmpty() ? List.of() : p.wrap(body, MAX_TEXT_W);
        int w = p.widthBold(title);
        for (String l : lines) w = Math.max(w, p.width(l));
        w += 12;
        int h = 6 + 8 + (lines.isEmpty() ? 0 : 3 + lines.size() * 9 - 1) + 6;
        int x = (int) in.mx + 8, y = (int) in.my + 10;
        if (x + w > screen.right() - 2) x = (int) in.mx - w - 6;
        if (y + h > screen.bottom() - 2) y = (int) in.my - h - 6;
        x = Math.max(screen.x() + 2, x);
        y = Math.max(screen.y() + 2, y);
        p.raise(400f);
        p.fill(x, y, w, h, Pal.BLACK);
        p.fill(x + 1, y + 1, w - 2, h - 2, Pal.BG);
        p.border(x + 1, y + 1, w - 2, h - 2, Pal.LINE);
        p.bold(title, x + 6, y + 6, Pal.TXT, false);
        int ty = y + 6 + 8 + 3;
        for (String l : lines) {
            p.text(l, x + 6, ty, Pal.DIM, false);
            ty += 9;
        }
        p.lower();
    }
}
