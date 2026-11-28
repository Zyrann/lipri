package com.smartbuilder.ui.core;

/**
 * Where everything goes, as pure arithmetic on whole GUI pixels (no Minecraft): the panel's size and place for a window, and the rows of the Dashboard and
 * Materials pages for the room a page has. The drawing code only follows these boxes, so "nothing overlaps and nothing is cut off at any window size" is a
 * property of THIS file and is unit-tested for every window size and GUI scale (see UiLayoutTest).
 *
 * <p>How it adapts: the panel is as large as it likes up to {@link #MAX_W} x {@link #MAX_H} and never larger than the window minus a margin. A page is a
 * list of rows in a fixed order of IMPORTANCE; when there is not room for all of them the least important ones are dropped (the table of missing items, the
 * events, the big numbers become one line) - never squeezed, never overlapped.
 */
public final class Layouts {
    private Layouts() {
    }

    public static final int MAX_W = 416, MAX_H = 264, MARGIN = 4, SIDEBAR = 88, STRIP = 14, PAD = 12, PAD_SMALL = 8, EDGE = 2;

    /** Tweaks uses a two-row navigation when six buttons would squeeze their text. */
    public record Editor(Box[] navigation, Box body, Box footer) { }
    public static Editor editor(Box b) {
        int cols = b.w() >= 294 ? 6 : 3, rows = 6 / cols;
        Box[] nav = new Box[6];
        for(int i=0;i<6;i++) nav[i]=new Box(b.x()+i%cols*b.w()/cols,b.y()+26+i/cols*18,Math.max(0,b.w()/cols-2),14).intersect(b);
        int top=Math.min(b.bottom(),b.y()+26+rows*18+2), foot=Math.max(top,b.bottom()-14);
        return new Editor(nav,new Box(b.x(),top,b.w(),Math.max(0,foot-top-6)),new Box(b.x(),foot,b.w(),Math.min(14,b.bottom()-foot)));
    }

    public record Problem(int height,int reasonY,int actionY,int buttonsY) { }

    /** Round the selected value, not the fraction: intermediate layers must remain selectable. */
    public static int selectionValue(int low, int high, double fraction) {
        double clamped = Math.max(0, Math.min(1, fraction));
        return low + (int) Math.round(clamped * ((long) high - low));
    }
    /** Full wrapped reasons/actions always finish before the locator controls. */
    public static Problem problem(int reasonLines,int actionLines,boolean located) {
        int reasonY=22, actionY=reasonY+Math.max(0,reasonLines)*10;
        int buttonsY=actionY+Math.max(0,actionLines)*10+4;
        return new Problem(buttonsY+(located?18:2),reasonY,actionY,buttonsY);
    }

    /**
     * The panel.
     *
     * @param sidebar true: tabs in a sidebar on the left; false (a narrow window): tabs in a strip along the top
     */
    public record Fit(int x, int y, int w, int h, boolean sidebar) {
        public Box panel() {
            return new Box(x, y, w, h);
        }

        /** The tab names' area: a column (sidebar) or a strip (top). */
        public Box tabs() {
            return sidebar ? new Box(x + EDGE, y + EDGE, SIDEBAR, h - 2 * EDGE) : new Box(x + EDGE, y + EDGE, w - 2 * EDGE, STRIP);
        }

        /** Where a page draws (inside its padding). */
        public Box content() {
            // every origin is even (the panel is, and so are all these sizes): the 2x text lands on whole GUI pixels
            if (sidebar) return new Box(x + EDGE + SIDEBAR + PAD, y + EDGE + PAD, Math.max(0, w - 2 * EDGE - SIDEBAR - 2 * PAD), Math.max(0, h - 2 * EDGE - 2 * PAD));
            return new Box(x + EDGE + PAD_SMALL, y + EDGE + STRIP + PAD_SMALL, Math.max(0, w - 2 * EDGE - 2 * PAD_SMALL), Math.max(0, h - 2 * EDGE - STRIP - 2 * PAD_SMALL));
        }
    }

    /** The panel for a window of {@code guiW} x {@code guiH} GUI pixels: centred on an even pixel (the 2x text needs even positions), inside the window. */
    public static Fit fit(int guiW, int guiH) {
        int w = Math.max(16, Math.min(MAX_W, guiW - 2 * MARGIN));
        int h = Math.max(16, Math.min(MAX_H, guiH - 2 * MARGIN));
        int x = Math.max(0, ((guiW - w) / 2) & ~1), y = Math.max(0, ((guiH - h) / 2) & ~1);
        return new Fit(x, y, w, h, w >= 330);
    }

    // ================================================================================================ Dashboard

    private static final int HEADER = 10, SUB = 10, STATS_COMPACT = 10, STATS_BIG = 26, BAR = 7, KV_PITCH = 11, BTN_H = 14, TABLE_HEAD = 12, EVENT_PITCH = 9, GAP = 6;
    /** The pitch of one row of the "short on" table (an 18 pixel slot and 2 pixels of air). */
    public static final int ROW_PITCH = 20;
    /** Width of the two buttons side by side (the Dashboard's footer reserves it). */
    public static final int BUTTONS_W = 112, BUTTONS_H = BTN_H;

    /**
     * The Dashboard's rows for a content area of {@code w} x {@code h}. Boxes are relative to the content's top-left corner; an empty box means "not shown".
     *
     * @param big        the three big numbers (2x text) with their labels; otherwise one compact line
     * @param kvLines    how many of [Phase, Doing, Problem] are shown (the LAST ones: with a problem the problem and what it is doing win)
     * @param tableRows  how many rows of "short on" items (each an 18 pixel slot and its numbers)
     * @param eventLines how many lines of the events list fit beside the buttons
     */
    public record Dash(Box header, Box sub, boolean big, Box stats, Box bar, Box kv, int kvLines, Box tableHead, int tableRows, Box table, Box events, int eventLines, Box buttons) {
    }

    public static Dash dashboard(int w, int h, int kvLinesWanted) {
        int free = h - (HEADER + GAP + STATS_COMPACT + GAP + BAR + GAP + BTN_H); // what the always-shown rows leave
        int kv = 0;
        boolean big = false, sub = false;
        int rows = 0;
        int want = Math.max(1, Math.min(3, kvLinesWanted));
        int evMax = w >= 240 ? 2 : 0;
        int ev = evMax >= 1 ? 1 : 0; // one line fits beside the buttons at no cost
        // The rows, in order of importance. A row is only added when every more important one is already in, so more room never takes anything away.
        boolean go = true;
        if (go) {
            if (free >= KV_PITCH + GAP) {
                kv = 1;
                free -= KV_PITCH + GAP;
            } else go = false;
        }
        if (go) {
            if (free >= STATS_BIG - STATS_COMPACT) {
                big = true;
                free -= STATS_BIG - STATS_COMPACT;
            } else go = false;
        }
        if (go) {
            if (free >= SUB + 2) {
                sub = true;
                free -= SUB + 2;
            } else go = false;
        }
        if (go) {
            if (free >= TABLE_HEAD + 4 + ROW_PITCH + GAP) {
                rows = 1;
                free -= TABLE_HEAD + 4 + ROW_PITCH + GAP;
            } else go = false;
        }
        if (go && want >= 2) {
            if (free >= KV_PITCH) {
                kv = 2;
                free -= KV_PITCH;
            } else go = false;
        }
        if (go && evMax >= 2) {
            if (free >= 4) {
                ev = 2;
                free -= 4;
            } else go = false;
        }
        if (go && want >= 3) {
            if (free >= KV_PITCH) {
                kv = 3;
                free -= KV_PITCH;
            } else go = false;
        }
        while (go && free >= ROW_PITCH) {
            rows++;
            free -= ROW_PITCH;
        }
        // positions, top down
        int y = 0;
        Box header = new Box(0, y, w, HEADER);
        y += HEADER;
        Box subBox = new Box(0, 0, 0, 0);
        if (sub) {
            subBox = new Box(0, y + 2, w, SUB);
            y += 2 + SUB;
        }
        y += GAP;
        Box stats = new Box(0, y, w, big ? STATS_BIG : STATS_COMPACT);
        y += stats.h() + GAP;
        Box bar = new Box(0, y, w, BAR);
        y += BAR + GAP;
        Box kvBox = new Box(0, 0, 0, 0);
        if (kv > 0) {
            kvBox = new Box(0, y, w, kv * KV_PITCH);
            y += kv * KV_PITCH + GAP;
        }
        Box tableHead = new Box(0, 0, 0, 0), table = new Box(0, 0, 0, 0);
        if (rows > 0) {
            tableHead = new Box(0, y, w, TABLE_HEAD);
            table = new Box(0, y + TABLE_HEAD + 4, w, rows * ROW_PITCH);
            y += TABLE_HEAD + 4 + rows * ROW_PITCH + GAP;
        }
        int band = Math.max(BTN_H, ev * EVENT_PITCH);
        int footerY = h - band;
        int bw = Math.min(BUTTONS_W, w);
        Box buttons = new Box(w - bw, h - BTN_H, bw, BTN_H);
        Box events = new Box(0, 0, 0, 0);
        if (ev > 0 && w - bw - 8 >= 80) events = new Box(0, footerY + (band - ev * EVENT_PITCH), w - bw - 8, ev * EVENT_PITCH);
        else ev = 0;
        return new Dash(header, subBox, big, stats, bar, kvBox, kv, tableHead, rows, table, events, ev, buttons);
    }

    // ================================================================================================ the "Short on" table

    /** Width of the scroll bar's lane on the right of the table: the numbers stop before it, so a bar never covers a digit. */
    public static final int SCROLL_LANE = 6;
    /** Column widths of the table, right to left: chest, shulker, have, need (the labels "Chest" 30, "Shulker" 42, "Have" 24, "Need" 24 pixels wide fit with a gap). */
    private static final int COL_CHEST = 38, COL_SHULKER = 46, COL_HAVE = 34, COL_NEED = 34;

    /**
     * The columns of the "Short on" table for a content width {@code w}: right edges (relative to the content's left edge) of Need, Have, Shulker and Chest, or -1 for a
     * column that is not shown. Four columns need 250 pixels (a name still gets over 100); narrower: Need, Have and one "Stored" column (shulker boxes and chests
     * together, the tooltip says which); narrower still: Need and Have. The right edge of the last column leaves {@link #SCROLL_LANE} for the scroll bar.
     *
     * @param nameRight where the name must end (the Need label's left edge minus a gap)
     */
    public record Table(int cols, int needR, int haveR, int shulkerR, int chestR, int nameRight) {
        /** The column that holds the shulker boxes and chests together when there is only one for both. */
        public int storedR() {
            return cols == 3 ? shulkerR : -1;
        }
    }

    public static Table table(int w) {
        int right = w - SCROLL_LANE;
        if (w >= 250) {
            int chest = right, shulker = chest - COL_CHEST, have = shulker - COL_SHULKER, need = have - COL_HAVE;
            return new Table(4, need, have, shulker, chest, need - 24 - 6);
        }
        if (w >= 200) {
            int stored = right, have = stored - COL_SHULKER, need = have - COL_HAVE;
            return new Table(3, need, have, stored, -1, need - 24 - 6);
        }
        int have = right, need = have - COL_HAVE;
        return new Table(2, need, have, -1, -1, need - 24 - 6);
    }

    /** The "Show on HUD" button in the table's header row: right after the "Short on" label, only when it fits before the first column label. Empty box = not shown. */
    public static Box collectButton(Table t, int buttonWidth) {
        final int x = 52, labelNeed = 24;
        if (x + buttonWidth + 8 > t.needR() - labelNeed) return new Box(0, 0, 0, 0);
        return new Box(x, 0, buttonWidth, TABLE_HEAD);
    }

    // ================================================================================================ Materials

    public static final int SLOT = 18;

    /**
     * One layout at every size: search and sort, the mark button, the legend, the grid (it takes whatever is left), the marked chests, the scaffold line.
     * The chests list loses rows before the grid loses height, and goes when there is no room at all.
     */
    public record Mat(Box search, Box sort, Box legend, Box grid, Box mark, Box collect, Box sources, int sourceRows, Box scaffold) {
    }

    public static Mat materials(int w, int h) {
        final int sortW = 82, row = 14, legendH = 10;
        int srcRows = h >= 150 ? 2 : h >= 120 ? 1 : 0;
        int bottom = 10 + (srcRows > 0 ? 4 + 12 + srcRows * 11 : 0);
        Box search = new Box(0, 0, w - sortW - 4, row);
        Box sort = new Box(w - sortW, 0, sortW, row);
        // the "Show on HUD" button sits at the right end of the mark button's row; the mark button gives up that much width
        final int collectW = 86;
        boolean room = w >= 290;
        Box collect = room ? new Box(w - collectW, row + 4, collectW, row) : new Box(0, 0, 0, 0);
        Box mark = new Box(0, row + 4, room ? w - collectW - 4 : w, row);
        Box legend = new Box(0, 2 * row + 8, w, legendH);
        int gridTop = 2 * row + 8 + legendH + 4;
        int gridH = Math.max(0, h - gridTop - bottom - 4);
        Box grid = new Box(0, gridTop, w, gridH);
        int by = gridTop + gridH + 4;
        Box sources = srcRows > 0 ? new Box(0, by, w, 12 + srcRows * 11) : new Box(0, 0, 0, 0);
        Box scaffold = new Box(0, h - 10, w, 10);
        return new Mat(search, sort, legend, grid, mark, collect, sources, srcRows, scaffold);
    }

    // ================================================================================================ Settings

    /** Height of a setting's row and of a section's title row, and the room above a section. */
    public static final int SET_ROW = 18, SET_HEAD = 16, SET_SECTION_GAP = 8;

    /** The SETTINGS page: search and "Reset all" above, the scrolling list, the footer with the layout button. */
    public record SettingsPage(Box search, Box resetAll, Box list, Box footer) {
    }

    public static SettingsPage settings(int w, int h) {
        final int row = 14, resetW = Math.min(78, Math.max(0, w / 3));
        Box search = new Box(0, 0, Math.max(0, w - resetW - (resetW > 0 ? 4 : 0)), row);
        Box reset = new Box(Math.max(0, w - resetW), 0, resetW, row);
        Box footer = new Box(0, Math.max(row + 4, h - row), w, row);
        int listTop = row + 6;
        Box list = new Box(0, listTop, w, Math.max(0, footer.y() - 6 - listTop));
        return new SettingsPage(search, reset, list, footer);
    }

    /** One setting's row: the label on the left, the control on the right (its right edge leaves the scroll bar's lane free). */
    public record SettingRow(Box label, Box control) {
    }

    /** @param controlW how wide the control wants to be (a switch is narrow, a slider with its value box is wide); the label gets everything else */
    public static SettingRow settingRow(Box row, int controlW) {
        int usable = Math.max(0, row.w() - SCROLL_LANE);
        int ctl = Math.max(0, Math.min(usable * 3 / 4, controlW));
        Box control = new Box(row.x() + usable - ctl, row.y() + 3, ctl, Math.max(0, row.h() - 6));
        Box label = new Box(row.x(), row.y(), Math.max(0, usable - ctl - 6), row.h());
        return new SettingRow(label, control);
    }

    /** A number control: the slider on the left, the typed value box on the right. */
    public static Box sliderBox(Box control) {
        return new Box(control.x(), control.y(), Math.max(0, control.w() - VALUE_W - 4), control.h());
    }

    public static final int VALUE_W = 40;

    public static Box valueBox(Box control) {
        return new Box(control.right() - Math.min(VALUE_W, control.w()), control.y(), Math.min(VALUE_W, control.w()), control.h());
    }

    // ================================================================================================ the HUD layout mode

    /**
     * The toolbar of the layout mode: a flat bar at the bottom centre of the window with a hint line on top and the buttons under it (they wrap to a second row
     * when the window is narrow). {@code widths} are the buttons' widths in order; every returned box is inside the bar and the bar is inside the window.
     */
    public record HudBar(Box bar, Box hint, java.util.List<Box> buttons) {
    }

    public static HudBar hudToolbar(int guiW, int guiH, int[] widths) {
        final int pad = 6, gap = 4, btnH = 14, hintH = 9;
        int barW = Math.max(40, Math.min(guiW - 8, 400));
        int inner = barW - 2 * pad;
        java.util.List<int[]> placed = new java.util.ArrayList<>();
        int x = 0, row = 0;
        for (int i = 0; i < widths.length; i++) {
            int w = Math.min(widths[i], inner);
            if (x > 0 && x + w > inner) {
                x = 0;
                row++;
            }
            placed.add(new int[]{x, row, w});
            x += w + gap;
        }
        int rows = widths.length == 0 ? 0 : row + 1;
        int barH = pad + hintH + 4 + rows * btnH + Math.max(0, rows - 1) * gap + pad;
        int bx = Math.max(0, (guiW - barW) / 2), by = Math.max(0, guiH - 6 - barH);
        java.util.List<Box> buttons = new java.util.ArrayList<>();
        for (int[] pl : placed) buttons.add(new Box(bx + pad + pl[0], by + pad + hintH + 4 + pl[1] * (btnH + gap), pl[2], btnH));
        return new HudBar(new Box(bx, by, barW, barH), new Box(bx + pad, by + pad, inner, hintH), buttons);
    }
}
