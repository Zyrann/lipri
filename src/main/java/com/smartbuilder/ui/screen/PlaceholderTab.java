package com.smartbuilder.ui.screen;

import com.smartbuilder.ui.core.Box;
import com.smartbuilder.ui.draw.Pal;
import com.smartbuilder.ui.draw.Px;
import com.smartbuilder.ui.widgets.Tip;
import com.smartbuilder.ui.widgets.UiInput;

import java.util.List;

/** A page that is not built yet: its name, one plain sentence about what will be here, and "Coming soon". No picture, no box. */
final class PlaceholderTab implements ScreenTab {
    private final String title;
    private final String text;

    PlaceholderTab(String title, String text) {
        this.title = title;
        this.text = text;
    }

    @Override
    public void render(Px p, UiInput in, Box c, Tip tip) {
        int y = c.y() + 1;
        p.bold(title, c.x(), y, Pal.TXT, false);
        p.textRight("Coming soon", c.right(), y, Pal.DIM2, false);
        p.fill(c.x(), y + 11, c.w(), 1, Pal.LINE);
        y += 20;
        List<String> lines = p.wrap(text, Math.min(c.w(), 260));
        for (String l : lines) {
            if (y + 8 > c.bottom()) break;
            p.text(l, c.x(), y, Pal.DIM, false);
            y += 11;
        }
    }
}
