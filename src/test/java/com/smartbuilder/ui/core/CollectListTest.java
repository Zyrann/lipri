package com.smartbuilder.ui.core;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The collect list: what it pins, how it follows the live counts, ticks items off, announces the end and hides itself. */
class CollectListTest {
    private static MaterialRow row(String id, int needed, int have, int shulker, int chest) {
        return new MaterialRow(id, id, needed, have, shulker, chest);
    }

    private static List<MaterialRow> shortRows() {
        return List.of(
            row("stone", 100, 100, 0, 0),   // enough: not listed
            row("hopper", 8, 0, 0, 0),      // missing 8
            row("observer", 4, 1, 0, 0),    // missing 3
            row("glass", 10, 0, 10, 0),     // only in a shulker box: the builder fetches it, nothing to collect
            row("piston", 2, 0, 0, 5));     // only in a chest: same
    }

    @Test
    void itPinsOnlyWhatIsMissingEverywhere() {
        CollectList l = new CollectList();
        assertFalse(l.pinned());
        assertTrue(l.pin(shortRows()));
        assertTrue(l.pinned());
        List<CollectList.Entry> e = l.entries();
        assertEquals(List.of("hopper", "observer"), e.stream().map(CollectList.Entry::name).toList(), "most missing first; shulker / chest items are the builder's job");
        assertEquals(8, e.get(0).missing());
        assertEquals(3, e.get(1).missing());
        assertEquals(2, l.remainingKinds());
    }

    @Test
    void nothingMissingMeansNothingIsPinned() {
        CollectList l = new CollectList();
        assertFalse(l.pin(List.of(row("stone", 5, 5, 0, 0), row("glass", 4, 0, 4, 0))));
        assertFalse(l.pinned());
        assertTrue(l.entries().isEmpty());
        assertEquals(CollectList.Event.NONE, l.update(shortRows(), 0), "an unpinned list does nothing");
    }

    @Test
    void itFollowsPickUpsAndShulkerBoxesAndTicksItemsOff() {
        CollectList l = new CollectList();
        l.pin(shortRows());
        // 5 hoppers picked up, an observer put into a shulker box the owner carries (counts like a pick-up)
        List<MaterialRow> now = List.of(row("stone", 100, 100, 0, 0), row("hopper", 8, 5, 0, 0), row("observer", 4, 1, 3, 0), row("glass", 10, 0, 10, 0), row("piston", 2, 0, 0, 5));
        assertEquals(CollectList.Event.NONE, l.update(now, 1000));
        assertEquals(3, l.entries().get(0).missing(), "hopper: 3 left");
        assertTrue(l.entries().get(1).done(), "observer: the shulker box has them now: ticked off");
        assertEquals("observer", l.entries().get(1).name(), "a ticked item keeps its place: the list never reshuffles");
        assertEquals(1, l.remainingKinds());
        assertTrue(l.pinned());
        assertFalse(l.complete());
    }

    @Test
    void whenEverythingIsCollectedItSaysSoOnceAndHidesItselfAfterTheHold() {
        CollectList l = new CollectList();
        l.pin(shortRows());
        List<MaterialRow> all = List.of(row("hopper", 8, 8, 0, 0), row("observer", 4, 4, 0, 0));
        assertEquals(CollectList.Event.COMPLETED, l.update(all, 5000), "the toast goes out now");
        assertTrue(l.complete());
        assertTrue(l.pinned(), "it stays on the HUD for a moment so the last tick can be seen");
        assertEquals(CollectList.Event.NONE, l.update(all, 5000 + CollectList.HOLD_MILLIS - 1), "the toast is not repeated");
        assertEquals(CollectList.Event.HIDE, l.update(all, 5000 + CollectList.HOLD_MILLIS));
        assertFalse(l.pinned());
        assertTrue(l.entries().isEmpty());
    }

    @Test
    void anItemThatTurnsMissingAgainWhileTheFinishedListIsHeldCancelsTheEnd() {
        CollectList l = new CollectList();
        l.pin(shortRows());
        l.update(List.of(row("hopper", 8, 8, 0, 0), row("observer", 4, 4, 0, 0)), 0);
        assertEquals(CollectList.Event.NONE, l.update(List.of(row("hopper", 8, 6, 0, 0), row("observer", 4, 4, 0, 0)), 1000), "two hoppers were thrown away");
        assertFalse(l.complete());
        assertEquals(2, l.entries().get(0).missing());
        assertEquals(CollectList.Event.COMPLETED, l.update(List.of(row("hopper", 8, 8, 0, 0), row("observer", 4, 4, 0, 0)), 2000), "and picked up again: finished again");
    }

    @Test
    void anItemThatBecomesMissingLaterJoinsTheEnd() {
        CollectList l = new CollectList();
        l.pin(shortRows());
        List<MaterialRow> now = List.of(row("hopper", 8, 0, 0, 0), row("observer", 4, 1, 0, 0), row("redstone", 30, 0, 0, 0));
        l.update(now, 0);
        assertEquals(List.of("hopper", "observer", "redstone"), l.entries().stream().map(CollectList.Entry::name).toList());
        assertEquals(30, l.entries().get(2).missing());
    }

    @Test
    void anItemTheBuildNoLongerNeedsIsDone() {
        CollectList l = new CollectList();
        l.pin(shortRows());
        // the hopper blocks were placed by hand: the build does not list hoppers any more
        l.update(List.of(row("observer", 4, 1, 0, 0)), 0);
        assertTrue(l.entries().get(0).done(), "hopper: no longer needed");
        assertEquals(1, l.remainingKinds());
    }

    @Test
    void theToggleOnTheButtonPinsAndUnpins() {
        CollectList l = new CollectList();
        assertTrue(l.toggle(shortRows()));
        assertFalse(l.toggle(shortRows()));
        assertFalse(l.pinned());
        assertFalse(l.toggle(List.of()), "nothing to pin");
    }
}
