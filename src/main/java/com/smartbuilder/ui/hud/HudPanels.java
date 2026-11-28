package com.smartbuilder.ui.hud;

import com.smartbuilder.ui.core.CollectList;
import com.smartbuilder.ui.core.Fmt;
import com.smartbuilder.ui.core.MaterialRow;
import com.smartbuilder.ui.draw.Pal;
import com.smartbuilder.ui.draw.Px;
import com.smartbuilder.ui.model.BuildView;
import com.smartbuilder.ui.model.InfoText;
import com.smartbuilder.ui.widgets.Bar;
import com.smartbuilder.ui.widgets.Slots;
import net.minecraft.item.Item;

import java.util.ArrayList;
import java.util.List;

/**
 * The small status panels: the progress panel of the HUD (name, progress, time left), the one that floats above the schematic (the same plus the missing items),
 * the INFO panel (what the builder is doing, why it waits, the items it is short of) and the COLLECT list (what the owner still has to go and get). Flat, on
 * whole pixels, the same bar and slots as the screen. The {@code size...} functions measure first (a panel has to know its size before it is placed).
 * The three HUD panels share one width, so a stack of them has one clean edge.
 */
public final class HudPanels {
    private HudPanels() {
    }

    /** What one panel remembers between frames: its progress bar glides. */
    public static final class Anim {
        public final Bar bar = new Bar();
    }

    private static final int W_DETAILED = 156, W_MINIMAL = 124;
    /** The info panel and the collect list are as wide as the detailed progress panel: a stack of them has one right (or left) edge. */
    public static final int W_INFO = W_DETAILED, W_COLLECT = W_DETAILED;
    private static final int PAD = 6;

    /** The items to list: the most missing first, only those the inventory lacks. */
    public static List<MaterialRow> lacking(List<MaterialRow> all, int max) {
        List<MaterialRow> out = new ArrayList<>();
        for (MaterialRow r : MaterialRow.view(all, "", MaterialRow.Sort.MISSING_FIRST)) {
            if (r.status() != MaterialRow.Status.ENOUGH) out.add(r);
            if (out.size() >= max) break;
        }
        return out;
    }

    private static String right(BuildView v) {
        return switch (v.state()) {
            case RUNNING -> Fmt.clock(v.etaSeconds());
            case PAUSED -> "paused";
            case PLANNING -> "planning";
            case DONE -> "done";
            case FAILED -> "stopped";
            case READY -> "ready";
            case NONE -> "";
        };
    }

    /** What the third line says: the problem, or why it is paused, or what it is doing; empty when that would only repeat the state shown beside the progress. */
    private static String actionLine(BuildView v) {
        boolean why = v.problem() && !v.note().isEmpty(); // a pause's reason is a toast and the Dashboard's note: it does not fit this panel's width
        String s = why ? v.note() : v.action().isEmpty() ? "" : v.action();
        return s.equalsIgnoreCase(right(v)) || s.equalsIgnoreCase(v.state().label) ? "" : s;
    }

    /** Width and height in GUI pixels. */
    public static int[] size(BuildView v, HudStyle style, List<MaterialRow> missing, boolean showAction) {
        if (style == HudStyle.MINIMAL) return new int[]{W_MINIMAL, 28};
        int h = 6 + 8 + 3 + Bar.HEIGHT + 4 + 8;
        if (showAction && !actionLine(v).isEmpty()) h += 11;
        if (!missing.isEmpty()) h += 5 + Slots.SIZE;
        return new int[]{W_DETAILED, h + 5};
    }

    // ================================================================================================ the info panel

    /** The measured info panel: its size and the (wrapped) lines it will draw. */
    public record InfoLayout(int w, int h, String headline, List<String> detail, boolean problem, int slots) {
        public boolean isEmpty() {
            return w == 0;
        }
    }

    /** Headline (bold), the detail wrapped to at most two whole-word lines, then a row of slots for the items the inventory lacks. */
    public static InfoLayout infoLayout(Px p, BuildView v, int slots) {
        InfoText t = InfoText.of(v);
        if (t.headline().isEmpty()) return new InfoLayout(0, 0, "", List.of(), false, 0);
        int inner = W_INFO - 2 * PAD;
        String head = p.fitBold(t.headline(), inner);
        List<String> detail = t.detail().isEmpty() ? List.of() : p.wrapMax(t.detail(), inner, 2);
        int h = PAD + 8 + (detail.isEmpty() ? 0 : 3 + detail.size() * 9 - 1) + (slots > 0 ? 5 + Slots.SIZE : 0) + PAD;
        return new InfoLayout(W_INFO, h, head, detail, t.problem(), slots);
    }

    public static void drawInfo(Px p, InfoLayout l, List<MaterialRow> missing, int x, int y) {
        frame(p, x, y, l.w(), l.h());
        p.bold(l.headline(), x + PAD, y + PAD, Pal.TXT, false);
        int ty = y + PAD + 8 + 3;
        for (String line : l.detail()) {
            p.text(line, x + PAD, ty, l.problem() ? Pal.TXT : Pal.DIM, false);
            ty += 9;
        }
        if (l.slots() > 0) {
            int sy = y + l.h() - PAD - Slots.SIZE;
            for (int i = 0; i < Math.min(l.slots(), missing.size()); i++) {
                MaterialRow r = missing.get(i);
                Slots.draw(p, x + PAD + i * Slots.SIZE, sy, (Item) r.icon(), Fmt.badge(r.lacking()), r.status(), false);
            }
        }
    }

    // ================================================================================================ the collect list

    private static final int COLLECT_ROW = 18;

    /** The measured collect list: how many rows are drawn and whether a "+N more" line follows. */
    public record CollectLayout(int w, int h, int rows, int more) {
        public boolean isEmpty() {
            return w == 0;
        }
    }

    /** A header, then one 18 pixel row per item (at most {@code maxRows}), then "+N more" when the list is longer. */
    public static CollectLayout collectLayout(int entries, int maxRows) {
        if (entries <= 0 || maxRows < 1) return new CollectLayout(0, 0, 0, 0);
        int rows = Math.min(entries, maxRows);
        int more = entries - rows;
        int h = PAD + 8 + 4 + rows * COLLECT_ROW + (more > 0 ? 3 + 8 : 0) + PAD - 2;
        return new CollectLayout(W_COLLECT, h, rows, more);
    }

    public static void drawCollect(Px p, CollectLayout l, List<CollectList.Entry> entries, boolean complete, int x, int y) {
        frame(p, x, y, l.w(), l.h());
        int toGo = 0;
        for (CollectList.Entry e : entries) if (!e.done()) toGo++;
        p.bold("Collect", x + PAD, y + PAD, Pal.TXT, false);
        p.textRight(complete ? "all collected" : toGo + " to go", x + l.w() - PAD, y + PAD, complete ? Pal.GOOD : Pal.DIM, false);
        int ry = y + PAD + 8 + 4;
        int right = x + l.w() - PAD;
        for (int i = 0; i < l.rows(); i++) {
            CollectList.Entry e = entries.get(i);
            p.item((Item) e.icon(), x + PAD, ry);
            String count = String.valueOf(e.missing());
            int nameX = x + PAD + 19; // (the icon is 16 wide)
            int nameRight = right - (e.done() ? 7 : p.numWidth(count)) - 5;
            p.text(p.fit(e.name(), nameRight - nameX), nameX, ry + 4, e.done() ? Pal.DIM2 : Pal.TXT, false);
            if (e.done()) tick(p, right - 7, ry + 5);
            else p.num(count, right, ry + 4, Pal.BAD, false); // still missing = red, the one thing red means
            ry += COLLECT_ROW;
        }
        if (l.more() > 0) p.text("+" + l.more() + " more", x + PAD + 19, ry + 1, Pal.DIM2, false);
    }

    /** A 7 x 6 pixel check mark drawn from single pixels (the font has no reliable tick); green = this one is enough now. */
    private static void tick(Px p, int x, int y) {
        int[][] px = {{6, 0}, {5, 1}, {6, 1}, {0, 2}, {4, 2}, {5, 2}, {0, 3}, {1, 3}, {3, 3}, {4, 3}, {1, 4}, {2, 4}, {3, 4}, {2, 5}};
        for (int[] q : px) p.fill(x + q[0], y + q[1], 1, 1, Pal.GOOD);
    }

    private static void frame(Px p, int x, int y, int w, int h) {
        p.fill(x, y, w, h, Pal.BLACK);
        p.fill(x + 1, y + 1, w - 2, h - 2, Pal.EDGE);
        p.fill(x + 2, y + 2, w - 4, h - 4, 0xF2121214);
    }

    // ================================================================================================ the progress panel

    public static void draw(Px p, double dt, BuildView v, HudStyle style, List<MaterialRow> missing, boolean showAction, Anim a, int x, int y) {
        int[] sz = size(v, style, missing, showAction);
        int w = sz[0], h = sz[1];
        frame(p, x, y, w, h);
        String pct = v.state() == BuildView.State.DONE ? "100%" : Fmt.percent(v.fraction());
        if (style == HudStyle.MINIMAL) {
            p.text(v.state().label, x + 6, y + 6, Pal.DIM, false);
            String eta = v.state() == BuildView.State.RUNNING ? right(v) : ""; // the label on the left already says paused / ready / done
            String r = pct + (eta.isEmpty() ? "" : "  " + eta);
            p.boldRight(r, x + w - 6, y + 6, Pal.TXT, false);
            a.bar.draw(p, dt, x + 6, y + 17, w - 12, v.fraction());
            return;
        }
        p.text(p.fit(v.name().isEmpty() ? "Lipri" : v.name(), w - 12 - p.widthBold(pct) - 10), x + 6, y + 6, Pal.TXT, false);
        p.boldRight(pct, x + w - 6, y + 6, Pal.TXT, false);
        a.bar.draw(p, dt, x + 6, y + 17, w - 12, v.fraction());
        int ly = y + 17 + Bar.HEIGHT + 4;
        p.text(Fmt.count(v.done(), false) + "/" + Fmt.count(v.total(), false), x + 6, ly, Pal.DIM, false);
        p.textRight(right(v), x + w - 6, ly, Pal.TXT, false);
        int sy = ly + 11;
        if (showAction && !actionLine(v).isEmpty()) {
            p.text(p.fit(actionLine(v), w - 12), x + 6, sy, v.problem() ? Pal.TXT : Pal.DIM, false);
            sy += 11;
        }
        if (!missing.isEmpty()) {
            sy += 5 - 3;
            for (int i = 0; i < Math.min(5, missing.size()); i++) {
                MaterialRow r = missing.get(i);
                Slots.draw(p, x + 6 + i * Slots.SIZE, sy, (Item) r.icon(), Fmt.badge(r.lacking()), r.status(), false);
            }
        }
    }
}
