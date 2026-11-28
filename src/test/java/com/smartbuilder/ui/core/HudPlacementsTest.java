package com.smartbuilder.ui.core;

import com.smartbuilder.ui.core.HudLayout.Rect;
import com.smartbuilder.ui.core.HudLayout.XAnchor;
import com.smartbuilder.ui.core.HudLayout.YAnchor;
import com.smartbuilder.ui.core.HudPlacements.Id;
import com.smartbuilder.ui.core.HudPlacements.Placement;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Where the HUD panels sit: the default stack, anchors and offsets, dragging with snapping (the layout mode only follows these numbers). */
class HudPlacementsTest {
    private static final int W = 1920, H = 1080;

    @Test
    void theDefaultIsTheTopRightStackProgressInfoCollect() {
        HudPlacements p = new HudPlacements();
        assertTrue(p.isDefault());
        for (Id id : Id.values()) {
            assertEquals(XAnchor.RIGHT, p.get(id).ax());
            assertEquals(YAnchor.TOP, p.get(id).ay());
            assertEquals(HudPlacements.MARGIN, p.get(id).ox());
            assertEquals(1, p.get(id).scale());
            assertTrue(p.get(id).visible());
        }
        assertFalse(p.get(Id.PROGRESS).stack(), "the first panel has nothing above it");
        assertTrue(p.get(Id.INFO).stack());
        assertTrue(p.get(Id.COLLECT).stack());
        assertEquals(Id.PROGRESS, Id.byKey("progress"));
    }

    @Test
    void theFirstPanelNeverStacksAndAScaleStaysInTheAllowedSteps() {
        HudPlacements p = new HudPlacements();
        p.set(Id.PROGRESS, p.get(Id.PROGRESS).withStack(true));
        assertFalse(p.get(Id.PROGRESS).stack());
        assertEquals(1, p.get(Id.INFO).withScale(0).scale());
        assertEquals(HudPlacements.MAX_SCALE, p.get(Id.INFO).withScale(99).scale());
        p.set(Id.INFO, p.get(Id.INFO).withScale(3));
        assertFalse(p.isDefault());
        p.reset();
        assertTrue(p.isDefault());
    }

    @Test
    void anOffsetIsMeasuredFromTheAnchoredEdge() {
        int gui = 2;
        Placement right = new Placement(XAnchor.RIGHT, YAnchor.TOP, 4, 4, 1, true, false);
        Rect r = HudPlacements.resolve(right, 312, 80, W, H, gui);
        assertEquals(W - 312 - 8, r.x(), "4 GUI pixels = 8 real pixels from the right edge");
        assertEquals(8, r.y());
        Rect bottomLeft = HudPlacements.resolve(new Placement(XAnchor.LEFT, YAnchor.BOTTOM, 3, 5, 1, true, false), 312, 80, W, H, gui);
        assertEquals(6, bottomLeft.x());
        assertEquals(H - 80 - 10, bottomLeft.y());
        Rect centre = HudPlacements.resolve(new Placement(XAnchor.CENTER, YAnchor.CENTER, 0, 0, 1, true, false), 312, 80, W, H, gui);
        assertEquals((W - 312) / 2, centre.x());
        assertEquals((H - 80) / 2, centre.y());
    }

    @Test
    void aPlacementThatIsTurnedIntoARectangleAndBackIsTheSamePlacement() {
        for (int gui = 1; gui <= 4; gui++) {
            for (XAnchor ax : XAnchor.values()) {
                for (YAnchor ay : YAnchor.values()) {
                    Placement p = new Placement(ax, ay, 7, 11, 2, true, false);
                    Rect r = HudPlacements.resolve(p, 300 * gui, 90 * gui, W, H, gui);
                    Placement back = HudPlacements.fromRect(r, W, H, gui, p);
                    assertEquals(p, back, "gui " + gui + " " + ax + "/" + ay + " at " + r);
                }
            }
        }
    }

    @Test
    void aPanelDroppedInTheLeftThirdAnchorsLeftAndOneInTheRightThirdAnchorsRight() {
        Placement keep = HudPlacements.defaultFor(Id.PROGRESS);
        assertEquals(XAnchor.LEFT, HudPlacements.fromRect(new Rect(20, 20, 300, 80), W, H, 2, keep).ax());
        assertEquals(XAnchor.RIGHT, HudPlacements.fromRect(new Rect(W - 320, 20, 300, 80), W, H, 2, keep).ax());
        assertEquals(XAnchor.CENTER, HudPlacements.fromRect(new Rect(800, 20, 300, 80), W, H, 2, keep).ax());
        assertEquals(YAnchor.BOTTOM, HudPlacements.fromRect(new Rect(20, H - 100, 300, 80), W, H, 2, keep).ay());
    }

    @Test
    void aDraggedPanelSnapsToTheWindowEdgesTheCentreAndTheOtherPanels() {
        int gui = 2, margin = HudPlacements.MARGIN * gui;
        Rect panel = new Rect(0, 0, 312, 80);
        // near the top right corner: snaps to the margin on both sides
        Rect s = HudPlacements.snap(new Rect(W - 312 - margin - 5, margin + 3, 312, 80), List.of(), W, H, gui);
        assertEquals(W - 312 - margin, s.x());
        assertEquals(margin, s.y());
        // far from everything: not moved (apart from the whole-GUI-pixel grid)
        Rect free = HudPlacements.snap(new Rect(501, 401, 312, 80), List.of(), W, H, gui);
        assertTrue(Math.abs(free.x() - 501) <= 1 && Math.abs(free.y() - 401) <= 1);
        // the window's centre line
        Rect centre = HudPlacements.snap(new Rect((W - 312) / 2 + 6, 500, 312, 80), List.of(), W, H, gui);
        assertEquals((W - 312) / 2, centre.x());
        // directly under another panel, one stack gap below, on its left edge
        Rect other = new Rect(300, 200, 312, 90);
        Rect under = HudPlacements.snap(new Rect(304, 290 + HudPlacements.GAP * gui + 5, 312, 80), List.of(other), W, H, gui);
        assertEquals(300, under.x());
        assertEquals(290 + HudPlacements.GAP * gui, under.y());
        assertEquals(312, panel.w());
    }

    @Test
    void aPanelCanNeverBeDraggedOutOfTheWindow() {
        Rect r = HudPlacements.clampToWindow(new Rect(-50, -9, 300, 80), W, H);
        assertEquals(0, r.x());
        assertEquals(0, r.y());
        Rect far = HudPlacements.clampToWindow(new Rect(W + 100, H + 100, 300, 80), W, H);
        assertEquals(W - 300, far.x());
        assertEquals(H - 80, far.y());
    }
}
