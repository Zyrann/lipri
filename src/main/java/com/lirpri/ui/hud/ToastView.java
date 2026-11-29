package com.lirpri.ui.hud;

import com.lirpri.ui.core.ToastQueue;
import com.lirpri.ui.draw.Pal;
import com.lirpri.ui.draw.Px;
import com.lirpri.ui.model.Toast;
import net.minecraft.item.Item;

import java.util.List;

/**
 * Draws the toasts: small flat boxes (the game's black-and-grey edge) stacked down the top right BELOW the Lirpri HUD stack, newest on top. A 2 pixel strip on the left says what kind it is
 * - red = a problem, yellow = missing items, green = finished; the others have no colour. A toast fades in and out in about 120 ms; nothing slides.
 */
public final class ToastView {
    private ToastView() {
    }

    public static final int WIDTH = 168, MARGIN = 8, GAP = 4;
    private static final int LOGO_INSET = 8;
    private static final int TEXT_INSET = LOGO_INSET + Px.LOGO_SIZE + 4;
    private static final int TEXT_WIDTH = WIDTH - TEXT_INSET - 8;
    /** Most lines of detail a toast shows; a longer text ends in "..." at a whole word (the texts are written to fit). */
    static final int MAX_LINES = 3;

    private static int strip(Toast.Kind k) {
        return switch (k) {
            case PROBLEM -> Pal.BAD;
            case MISSING, PAUSED -> Pal.WARN;
            case FINISHED, COLLECTED -> Pal.GOOD;
            default -> 0x00000000;
        };
    }

    /** Height of one toast. */
    public static int height(Px p, Toast t) {
        int lines = p.wrapMax(t.detail(), TEXT_WIDTH, MAX_LINES).size();
        boolean hasDetail = !t.detail().isEmpty();
        int textHeight = 8 + (hasDetail ? 3 + lines * 9 - 1 : 0);
        return 6 + Math.max(Px.LOGO_SIZE, textHeight) + (t.icons().isEmpty() ? 0 : 4 + 16) + 6;
    }

    /**
     * @param right where the toasts' right edge is (GUI pixels): the window's right edge minus the margin, or left of the Lirpri HUD stack when there is no
     *              room under it ({@code UiHooks.toastSpot})
     * @param top   where the first toast starts (GUI pixels from the top): below the Lirpri HUD stack when that is in the way
     */
    public static void render(Px p, ToastQueue<Toast> queue, int right, int top) {
        int y = top;
        for (ToastQueue.Entry<Toast> e : queue.entries()) {
            Toast t = e.payload();
            double vis = e.visibility();
            if (vis <= 0.01) continue;
            int h = height(p, t);
            int x = right - WIDTH;
            p.alpha(vis);
            card(p, x, y, h, t);
            p.alpha(1);
            y += (int) Math.round((h + GAP) * vis);
        }
    }

    private static void card(Px p, int x, int y, int h, Toast t) {
        p.fill(x, y, WIDTH, h, Pal.BLACK);
        p.fill(x + 1, y + 1, WIDTH - 2, h - 2, Pal.EDGE);
        p.fill(x + 2, y + 2, WIDTH - 4, h - 4, Pal.BG);
        int sc = strip(t.kind());
        if (Pal.alpha(sc) > 0) p.fill(x + 2, y + 2, 2, h - 4, sc);
        p.logo(x + LOGO_INSET, y + 3);
        int tx = x + TEXT_INSET;
        int titleY = y + 6;
        p.bold(p.fit(t.title(), TEXT_WIDTH), tx, titleY, Pal.TXT, false);
        int ty = titleY + 8 + 3;
        for (String line : p.wrapMax(t.detail(), TEXT_WIDTH, MAX_LINES)) {
            if (!line.isEmpty()) p.text(line, tx, ty, Pal.DIM, false);
            ty += 9;
        }
        if (!t.icons().isEmpty()) {
            int ix = x + LOGO_INSET;
            int iy = y + h - 6 - 16;
            for (Object icon : t.icons()) {
                p.item((Item) icon, ix, iy);
                ix += 18;
            }
        }
    }
}
