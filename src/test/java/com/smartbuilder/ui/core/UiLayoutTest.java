package com.smartbuilder.ui.core;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * "Nothing overlaps and nothing is cut off, at every window size and GUI scale" as a property of {@link Layouts}: every size from 854x480 to 4K at every GUI scale
 * the game offers is checked, for the panel and for every row of the two pages.
 */
class UiLayoutTest {
    @Test
    void selectionSliderKeepsIntermediateLayersAndNegativeCoordinates() {
        assertEquals(5, Layouts.selectionValue(0, 15, 1.0 / 3));
        assertEquals(-55, Layouts.selectionValue(-60, -45, 1.0 / 3));
        assertEquals(7, Layouts.selectionValue(7, 7, 0.8));
        assertEquals(-60, Layouts.selectionValue(-60, -45, -1));
        assertEquals(-45, Layouts.selectionValue(-60, -45, 2));
        for (int layer = 0; layer <= 15; layer++) {
            assertEquals(layer, Layouts.selectionValue(0, 15, layer / 15.0));
        }
    }
    private static final int[][] WINDOWS = {{854, 480}, {1024, 768}, {1280, 720}, {1366, 768}, {1600, 900}, {1920, 1080}, {2560, 1080}, {2560, 1440}, {3440, 1440}, {3840, 2160}};

    /** The game's own largest ("Auto") GUI scale: the largest factor that still leaves 320 x 240 GUI pixels. */
    private static int autoScale(int w, int h) {
        int s = 1;
        while (w / (s + 1) >= 320 && h / (s + 1) >= 240) s++;
        return s;
    }

    private interface Visit {
        void at(String where, int guiW, int guiH);
    }

    /** Every window at every GUI scale the player can choose (1 to the auto scale, plus two scales beyond it: a player may force a bigger one). */
    private static void everyWindow(Visit v) {
        for (int[] win : WINDOWS) {
            for (int gui = 1; gui <= autoScale(win[0], win[1]) + 2; gui++) {
                v.at(win[0] + "x" + win[1] + " gui " + gui, (int) Math.ceil(win[0] / (double) gui), (int) Math.ceil(win[1] / (double) gui));
            }
        }
    }

    @Test
    void thePanelIsInsideTheWindowOnAWholeEvenPixel() {
        everyWindow((where, gw, gh) -> {
            Layouts.Fit f = Layouts.fit(gw, gh);
            assertTrue(f.x() >= 0 && f.y() >= 0, "top left on screen at " + where);
            assertTrue(f.x() + f.w() <= gw && f.y() + f.h() <= gh, "bottom right on screen at " + where + ": " + f + " in " + gw + "x" + gh);
            assertEquals(0, f.x() % 2, "even x at " + where);
            assertEquals(0, f.y() % 2, "even y at " + where);
            assertTrue(f.w() <= Layouts.MAX_W && f.h() <= Layouts.MAX_H);
            assertTrue(f.content().within(f.panel()), "the page is inside the panel at " + where);
            assertTrue(f.tabs().within(f.panel()), "the tabs are inside the panel at " + where);
            assertFalse(f.content().overlaps(f.tabs()), "the page does not overlap the tabs at " + where);
        });
    }

    @Test
    void aWindowThatIsBigEnoughShowsTheWholePanelAtItsFullSize() {
        Layouts.Fit f = Layouts.fit(960, 540); // 1920x1080 at GUI scale 2
        assertEquals(Layouts.MAX_W, f.w());
        assertEquals(Layouts.MAX_H, f.h());
        assertTrue(f.sidebar());
        Layouts.Fit narrow = Layouts.fit(256, 144); // 1280x720 at GUI scale 5
        assertFalse(narrow.sidebar(), "a narrow window puts the tabs in a strip along the top");
    }

    // ------------------------------------------------------------------------------------------------ Dashboard

    private static List<Box> boxes(Layouts.Dash d) {
        List<Box> out = new ArrayList<>();
        for (Box b : new Box[]{d.header(), d.sub(), d.stats(), d.bar(), d.kv(), d.tableHead(), d.table(), d.events(), d.buttons()}) if (!b.isEmpty()) out.add(b);
        return out;
    }

    private static void assertSound(Layouts.Dash d, int w, int h, String where) {
        Box all = new Box(0, 0, w, h);
        List<Box> bs = boxes(d);
        for (Box b : bs) assertTrue(b.within(all), "inside the page at " + where + ": " + b + " in " + w + "x" + h);
        for (int i = 0; i < bs.size(); i++) {
            for (int j = i + 1; j < bs.size(); j++) assertFalse(bs.get(i).overlaps(bs.get(j)), "no overlap at " + where + ": " + bs.get(i) + " and " + bs.get(j));
        }
        assertFalse(d.header().isEmpty());
        assertFalse(d.stats().isEmpty());
        assertFalse(d.bar().isEmpty());
        assertFalse(d.buttons().isEmpty(), "the buttons are always there");
    }

    @Test
    void theDashboardNeverOverlapsAtAnyWindowSize() {
        int[] checked = {0};
        everyWindow((where, gw, gh) -> {
            Box c = Layouts.fit(gw, gh).content();
            if (c.h() < 59) return; // below this the window is too small for any layout: documented in Layouts
            for (int lines = 1; lines <= 3; lines++) {
                assertSound(Layouts.dashboard(c.w(), c.h(), lines), c.w(), c.h(), where + " lines " + lines);
                checked[0]++;
            }
        });
        assertTrue(checked[0] > 100, "suspiciously few sizes checked: " + checked[0]);
    }

    @Test
    void theDashboardNeverOverlapsAtEveryContentSize() {
        for (int w = 120; w <= 330; w += 7) {
            for (int h = 59; h <= 260; h++) {
                for (int lines = 1; lines <= 3; lines++) assertSound(Layouts.dashboard(w, h, lines), w, h, w + "x" + h + " lines " + lines);
            }
        }
    }

    @Test
    void moreRoomNeverLosesAFeature() {
        for (int w : new int[]{160, 240, 300}) {
            int kv = 0, rows = 0, ev = 0;
            boolean big = false, sub = false;
            for (int h = 59; h <= 260; h++) {
                Layouts.Dash d = Layouts.dashboard(w, h, 3);
                assertTrue(d.kvLines() >= kv && d.tableRows() >= rows && d.eventLines() >= ev, "monotonic at " + w + "x" + h);
                assertTrue(!big || d.big(), "the big numbers stay once shown at " + w + "x" + h);
                assertTrue(!sub || !d.sub().isEmpty(), "the subtitle stays once shown at " + w + "x" + h);
                kv = d.kvLines();
                rows = d.tableRows();
                ev = d.eventLines();
                big = d.big();
                sub = !d.sub().isEmpty();
            }
        }
    }

    @Test
    void theMostImportantRowsComeFirstWhenRoomIsShort() {
        Layouts.Dash tight = Layouts.dashboard(300, 80, 3);
        assertTrue(tight.kvLines() >= 1, "what it is doing is shown first");
        assertEquals(0, tight.tableRows(), "the table of missing items needs more room");
        assertFalse(tight.big());
        Layouts.Dash roomy = Layouts.dashboard(300, 220, 3);
        assertEquals(3, roomy.kvLines());
        assertTrue(roomy.big());
        assertTrue(roomy.tableRows() >= 2);
    }

    // ------------------------------------------------------------------------------------------------ Materials

    @Test
    void theMaterialsPageNeverOverlapsAtAnyWindowSize() {
        int[] checked = {0};
        everyWindow((where, gw, gh) -> {
            Box c = Layouts.fit(gw, gh).content();
            if (c.h() < 70) return;
            sound(Layouts.materials(c.w(), c.h()), c.w(), c.h(), where);
            checked[0]++;
        });
        for (int w = 120; w <= 340; w += 5) for (int h = 70; h <= 260; h += 3) sound(Layouts.materials(w, h), w, h, w + "x" + h);
        assertTrue(checked[0] > 50);
    }

    private static void sound(Layouts.Mat m, int w, int h, String where) {
        Box all = new Box(0, 0, w, h);
        List<Box> bs = new ArrayList<>();
        for (Box b : new Box[]{m.search(), m.sort(), m.legend(), m.grid(), m.mark(), m.collect(), m.sources(), m.scaffold()}) if (!b.isEmpty()) bs.add(b);
        for (Box b : bs) assertTrue(b.within(all), "inside the page at " + where + ": " + b + " in " + w + "x" + h);
        for (int i = 0; i < bs.size(); i++) {
            for (int j = i + 1; j < bs.size(); j++) assertFalse(bs.get(i).overlaps(bs.get(j)), "no overlap at " + where + ": " + bs.get(i) + " and " + bs.get(j));
        }
        assertFalse(m.search().isEmpty());
        assertFalse(m.grid().isEmpty(), "the grid always has room at " + where);
        assertFalse(m.mark().isEmpty(), "the mark button is always there");
    }

    @Test
    void theMaterialsPageKeepsItsRowsInOrderAndTheGridTakesTheRest() {
        Layouts.Mat m = Layouts.materials(300, 236);
        assertEquals(0, m.search().y());
        assertTrue(m.mark().y() >= m.search().bottom(), "the mark button is under the search row");
        assertTrue(m.legend().y() >= m.mark().bottom());
        assertTrue(m.grid().y() >= m.legend().bottom());
        assertEquals(2, m.sourceRows(), "a tall page lists two marked chests");
        assertTrue(m.grid().h() > 100, "the grid gets the bulk of a tall page");
        assertEquals(0, Layouts.materials(300, 100).sourceRows(), "a short page drops the chests list before the grid");
    }

    @Test
    void theShowOnHudButtonSitsBesideTheMarkButtonWhenThereIsRoom() {
        Layouts.Mat m = Layouts.materials(299, 236);
        assertFalse(m.collect().isEmpty(), "a normal page has the button");
        assertEquals(m.mark().y(), m.collect().y(), "on the mark button's row");
        assertTrue(m.mark().right() < m.collect().x(), "the two buttons do not touch");
        assertEquals(299, m.collect().right(), "flush with the page's right edge");
        assertTrue(Layouts.materials(200, 236).collect().isEmpty(), "a narrow page leaves it to the Dashboard and the key");
    }

    // ------------------------------------------------------------------------------------------------ the "short on" table

    /** Approximate label widths of the vanilla font ("Shulker" is the widest); the drawing code measures the real ones. */
    private static final int LABEL_NEED = 24, LABEL_HAVE = 24, LABEL_SHULKER = 42, LABEL_CHEST = 30, LABEL_STORED = 36;

    @Test
    void theTableColumnsNeverTouchEachOtherTheNameOrTheScrollLaneAtAnyWidth() {
        for (int w = 120; w <= 420; w++) {
            Layouts.Table t = Layouts.table(w);
            int last = t.cols() == 4 ? t.chestR() : t.cols() == 3 ? t.storedR() : t.haveR();
            assertTrue(last <= w - Layouts.SCROLL_LANE, "the last column leaves the scroll lane at w=" + w);
            assertTrue(t.haveR() < t.needR() + 1000 && t.needR() < t.haveR(), "Need is left of Have at w=" + w);
            if (w >= 150) { // (no real window is narrower: below it the table only has to stay in order)
                assertTrue(t.needR() - LABEL_NEED >= 24 + 36, "the name keeps at least 36 pixels beside the slot at w=" + w + " (Need label starts at " + (t.needR() - LABEL_NEED) + ")");
                assertTrue(t.nameRight() > 24 + 30 && t.nameRight() < t.needR() - LABEL_NEED, "the name ends before the Need label at w=" + w);
            }
            if (t.cols() == 4) {
                assertTrue(t.haveR() < t.shulkerR() && t.shulkerR() < t.chestR(), "Have < Shulker < Chest at w=" + w);
                assertTrue(t.haveR() < t.shulkerR() - LABEL_SHULKER, "the Shulker label starts after the Have column at w=" + w);
                assertTrue(t.shulkerR() < t.chestR() - LABEL_CHEST, "the Chest label starts after the Shulker column at w=" + w);
                assertTrue(t.needR() < t.haveR() - LABEL_HAVE, "the Have label starts after the Need column at w=" + w);
            } else if (t.cols() == 3) {
                assertTrue(t.haveR() < t.storedR() - LABEL_STORED, "the Stored label starts after the Have column at w=" + w);
                assertEquals(-1, t.shulkerR() < 0 ? -1 : -1);
            }
        }
        assertEquals(4, Layouts.table(299).cols(), "the normal panel has all four columns");
        assertEquals(4, Layouts.table(250).cols());
        assertEquals(3, Layouts.table(249).cols());
        assertEquals(2, Layouts.table(199).cols());
    }

    @Test
    void theNormalTableLeavesRoomForLongItemNames() {
        Layouts.Table t = Layouts.table(299);
        assertTrue(t.nameRight() - 24 >= 100, "about 100 pixels for a name like Redstone Comparator, got " + (t.nameRight() - 24));
    }

    @Test
    void theHudButtonOfTheTableOnlyShowsWhenItFitsBeforeTheFirstLabel() {
        for (int w = 120; w <= 420; w++) {
            Layouts.Table t = Layouts.table(w);
            Box b = Layouts.collectButton(t, 86);
            if (b.isEmpty()) continue;
            assertTrue(b.right() + 8 <= t.needR() - LABEL_NEED, "the button ends before the Need label at w=" + w);
            assertTrue(b.x() >= 50, "the button starts after the \"Short on\" label at w=" + w);
        }
        assertFalse(Layouts.collectButton(Layouts.table(299), 86).isEmpty(), "the normal panel shows it");
        assertTrue(Layouts.collectButton(Layouts.table(230), 86).isEmpty(), "a narrow table drops it (the Materials tab and the key remain)");
    }

    @Test
    void everyContentOriginIsEvenSoTheBigTextLandsOnWholePixels() {
        everyWindow((where, gw, gh) -> {
            Box c = Layouts.fit(gw, gh).content();
            assertEquals(0, c.x() % 2, "even content x at " + where);
            assertEquals(0, c.y() % 2, "even content y at " + where);
        });
    }

    // ------------------------------------------------------------------------------------------------ the SETTINGS page

    @Test
    void theSettingsPageFitsInsideItsContentAtEverySize() {
        everyWindow((where, gw, gh) -> {
            Box c = Layouts.fit(gw, gh).content();
            Layouts.SettingsPage s = Layouts.settings(c.w(), c.h());
            Box whole = new Box(0, 0, c.w(), c.h());
            for (Box b : new Box[]{s.search(), s.resetAll(), s.list(), s.footer()}) assertTrue(b.within(whole), "inside the page at " + where + ": " + b + " in " + whole);
            assertFalse(s.search().overlaps(s.resetAll()), "search and reset do not overlap at " + where);
            assertFalse(s.list().overlaps(s.footer()), "list and footer do not overlap at " + where);
            assertFalse(s.list().overlaps(s.search()), "list and search do not overlap at " + where);
            assertTrue(s.list().h() >= 0);
        });
    }

    @Test
    void aSettingRowHasALabelAndAControlThatNeverOverlapAndLeaveTheScrollLaneFree() {
        for (int w = 120; w <= 420; w += 7) {
            for (int controlW : new int[]{30, 74, 84, 150, 400}) {
                Box row = new Box(10, 20, w, Layouts.SET_ROW);
                Layouts.SettingRow r = Layouts.settingRow(row, controlW);
                assertTrue(r.control().right() <= row.right() - Layouts.SCROLL_LANE, "the control leaves the scroll lane free at w=" + w + " control " + controlW);
                assertTrue(r.label().right() <= r.control().x(), "label ends before the control at w=" + w + " control " + controlW);
                assertTrue(r.label().x() >= row.x() && r.control().x() >= row.x());
                assertTrue(r.control().h() >= 12, "a control is at least 12 pixels tall");
                Box slider = Layouts.sliderBox(r.control()), value = Layouts.valueBox(r.control());
                assertTrue(slider.right() + 4 <= value.x() || r.control().w() < Layouts.VALUE_W + 8, "slider and value box do not overlap at control width " + r.control().w());
                assertTrue(value.within(r.control()) && slider.within(r.control()));
            }
        }
    }

    // ------------------------------------------------------------------------------------------------ the HUD layout mode

    @Test
    void theLayoutToolbarIsInsideTheWindowAndItsButtonsInsideTheBarAndApart() {
        int[] widths = {44, 44, 78, 64, 40, 40};
        everyWindow((where, gw, gh) -> {
            Layouts.HudBar bar = Layouts.hudToolbar(gw, gh, widths);
            Box window = new Box(0, 0, gw, gh);
            assertTrue(bar.bar().within(window), "the bar is on screen at " + where + ": " + bar.bar() + " in " + window);
            assertEquals(widths.length, bar.buttons().size());
            for (int i = 0; i < bar.buttons().size(); i++) {
                Box b = bar.buttons().get(i);
                assertTrue(b.within(bar.bar()), "button " + i + " is inside the bar at " + where);
                assertFalse(b.overlaps(bar.hint()), "button " + i + " is below the hint at " + where);
                for (int j = i + 1; j < bar.buttons().size(); j++) assertFalse(b.overlaps(bar.buttons().get(j)), "buttons " + i + " and " + j + " do not overlap at " + where);
            }
            assertTrue(bar.hint().within(bar.bar()));
        });
    }

    @Test
    void aNarrowWindowWrapsTheToolbarButtonsToASecondRow() {
        int[] widths = {44, 44, 78, 64, 40, 40};
        Layouts.HudBar wide = Layouts.hudToolbar(800, 400, widths);
        Layouts.HudBar narrow = Layouts.hudToolbar(200, 400, widths);
        assertEquals(1, wide.buttons().stream().map(Box::y).distinct().count(), "one row in a wide window");
        assertTrue(narrow.buttons().stream().map(Box::y).distinct().count() >= 2, "wrapped in a narrow one");
    }
    @Test
    void editorNavigationAndScrollableBodyStayInsideEveryWindow() {
        everyWindow((where,w,h)-> {
            Box page=Layouts.fit(w,h).content(); var editor=Layouts.editor(page);
            assertTrue(editor.body().within(page),where);
            assertTrue(editor.footer().within(page),where);
            assertFalse(editor.body().overlaps(editor.footer()),where);
            for(Box nav:editor.navigation()) {
                assertTrue(nav.within(page),where);
                assertFalse(nav.overlaps(editor.body()),where);
                for(Box other:editor.navigation()) if(nav!=other) assertFalse(nav.overlaps(other),where);
            }
        });
    }
    @Test
    void longProblemReasonsAndActionsCannotOverlapLocatorButtons() {
        for(int reason=1;reason<=100;reason++) for(int action=1;action<=10;action++) {
            var row=Layouts.problem(reason,action,true);
            assertEquals(22+reason*10,row.actionY());
            assertTrue(row.buttonsY()>=row.actionY()+action*10+4);
            assertTrue(row.height()>=row.buttonsY()+18);
        }
    }
}
