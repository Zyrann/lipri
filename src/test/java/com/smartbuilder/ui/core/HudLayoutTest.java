package com.smartbuilder.ui.core;

import com.smartbuilder.ui.core.HudLayout.Rect;
import com.smartbuilder.ui.core.HudLayout.XAnchor;
import com.smartbuilder.ui.core.HudLayout.YAnchor;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The stack of HUD panels and the toasts under it: placement arithmetic (the drawing code only follows these numbers). */
class HudLayoutTest {
    @Test
    void aPanelUnderThePanelAboveSharesItsRightEdgeAtTheTopRight() {
        Rect progress = new Rect(1100, 8, 592, 164); // a 1920-wide window, GUI scale 4: 148 x 41 panel pixels
        int[] info = HudLayout.follow(progress, 592, 240, 16, XAnchor.RIGHT, YAnchor.TOP);
        assertEquals(progress.right(), info[0] + 592, "the right edges line up");
        assertEquals(progress.bottom() + 16, info[1], "directly below, one gap");
        // a third panel under the second one: the same edge and the same gap again
        int[] collect = HudLayout.follow(new Rect(info[0], info[1], 592, 240), 592, 300, 16, XAnchor.RIGHT, YAnchor.TOP);
        assertEquals(progress.right(), collect[0] + 592);
        assertEquals(info[1] + 240 + 16, collect[1]);
    }

    @Test
    void panelsOfOtherWidthsStillShareTheAnchoredEdge() {
        Rect above = new Rect(1000, 10, 300, 100);
        assertEquals(1000 + 300 - 200, HudLayout.follow(above, 200, 50, 8, XAnchor.RIGHT, YAnchor.TOP)[0], "right edges");
        assertEquals(1000, HudLayout.follow(above, 200, 50, 8, XAnchor.LEFT, YAnchor.TOP)[0], "left edges");
        assertEquals(1050, HudLayout.follow(above, 200, 50, 8, XAnchor.CENTER, YAnchor.TOP)[0], "centred");
    }

    @Test
    void aStackThatHangsFromTheBottomGrowsUpwards() {
        Rect master = new Rect(10, 600, 300, 100);
        int[] f = HudLayout.follow(master, 300, 80, 8, XAnchor.LEFT, YAnchor.BOTTOM);
        assertEquals(600 - 8 - 80, f[1], "the next panel sits above, with the same gap");
        assertArrayEquals(new int[]{10, 512}, f);
    }

    @Test
    void theToastsStartBelowTheStackWhenItIsOverTheirColumn() {
        // GUI pixels: a 480 x 270 window, toasts in the column 304..472
        Rect stack = new Rect(324, 4, 148, 160);
        assertEquals(164 + 8, HudLayout.toastTop(stack, 304, 472, 270, 8, 8), "below the stack, with a gap");
        assertEquals(8, HudLayout.toastTop(null, 304, 472, 270, 8, 8), "no stack on the screen: the usual margin");
        assertEquals(8, HudLayout.toastTop(new Rect(0, 0, 0, 0), 304, 472, 270, 8, 8));
    }

    @Test
    void aStackSomewhereElseDoesNotMoveTheToasts() {
        assertEquals(8, HudLayout.toastTop(new Rect(4, 4, 148, 160), 304, 472, 270, 8, 8), "the stack is at the top LEFT");
        assertEquals(8, HudLayout.toastTop(new Rect(324, 200, 148, 60), 304, 472, 270, 8, 8), "the stack is at the bottom right: the toasts at the top do not touch it");
    }

    @Test
    void toastsFollowTheStackWhenItMoves() {
        int[] tops = new int[3];
        int i = 0;
        for (int y : new int[]{4, 40, 90}) tops[i++] = HudLayout.toastTop(new Rect(324, y, 148, 60), 304, 472, 270, 8, 8);
        assertEquals(4 + 60 + 8, tops[0]);
        assertEquals(40 + 60 + 8, tops[1]);
        assertEquals(90 + 60 + 8, tops[2]);
    }

    @Test
    void theToastColumnIsBesideTheStackWhenThereIsNoRoomUnderIt() {
        // 1280x720 at GUI scale 3 = 426 x 240 GUI pixels: the stack (progress, info, collect list) takes nearly the whole right column
        HudLayout.ToastSpot below = HudLayout.toastSpot(new Rect(277, 4, 148, 100), 426, 240, 168, 8, 8, 56);
        assertEquals(new HudLayout.ToastSpot(418, 112), below, "room under the stack: below it");
        HudLayout.ToastSpot beside = HudLayout.toastSpot(new Rect(277, 4, 148, 200), 426, 240, 168, 8, 8, 56);
        assertEquals(new HudLayout.ToastSpot(269, 8), beside, "no room under it (only 28 pixels): beside it, on its left, from the top");
        assertTrue(beside.right() <= 277 - 8, "never on a panel");
        HudLayout.ToastSpot nowhere = HudLayout.toastSpot(new Rect(60, 4, 366, 200), 426, 240, 168, 8, 8, 56);
        assertEquals(212, nowhere.top(), "no better place: under the stack as far as the window shows");
        assertEquals(new HudLayout.ToastSpot(418, 8), HudLayout.toastSpot(null, 426, 240, 168, 8, 8, 56), "no stack: the usual corner");
        assertEquals(new HudLayout.ToastSpot(418, 8), HudLayout.toastSpot(new Rect(4, 4, 148, 100), 426, 240, 168, 8, 8, 56), "a stack on the left does not matter");
    }

    @Test
    void overlapNeedsASharedPixel() {
        Rect a = new Rect(0, 0, 10, 10);
        assertTrue(HudLayout.overlap(a, new Rect(9, 9, 5, 5)));
        assertFalse(HudLayout.overlap(a, new Rect(10, 0, 5, 5)), "touching edges share no pixel");
        assertFalse(HudLayout.overlap(a, new Rect(0, 0, 0, 0)));
    }

    @Test
    void rowsThatFitCountsWholeRowsBelowTheTop() {
        assertEquals(7, HudLayout.rowsThatFit(100, 30, 18, 270, 4), "270 - 4 - 100 - 30 = 136 pixels: seven whole rows of 18");
        assertEquals(0, HudLayout.rowsThatFit(260, 30, 18, 270, 4));
        assertEquals(0, HudLayout.rowsThatFit(0, 400, 18, 270, 4));
    }

    @Test
    void theUnionIgnoresEmptyRectangles() {
        Rect a = new Rect(10, 10, 100, 50), b = new Rect(40, 70, 100, 30), none = new Rect(0, 0, 0, 0);
        assertEquals(new Rect(10, 10, 130, 90), a.union(b));
        assertEquals(a, a.union(none));
        assertEquals(b, none.union(b));
        assertTrue(none.union(none).isEmpty());
        assertFalse(a.isEmpty());
    }
}
