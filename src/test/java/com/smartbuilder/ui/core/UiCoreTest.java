package com.smartbuilder.ui.core;

import com.smartbuilder.ui.draw.Pal;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The pure logic of the interface (animation, formatting, boxes, toasts, the events list, the materials rows, colours): no game needed. */
class UiCoreTest {

    // ------------------------------------------------------------------------------------------------ Smooth

    @Test
    void smoothGlidesToItsTargetAndNeverOvershoots() {
        Smooth s = new Smooth(0, 0.035);
        s.set(1);
        double last = 0;
        for (int i = 0; i < 600; i++) {
            double v = s.update(1.0 / 60);
            assertTrue(v >= last - 1e-12, "monotonic");
            assertTrue(v <= 1.0 + 1e-12, "no overshoot");
            last = v;
        }
        assertEquals(1.0, last, 1e-9);
        assertTrue(s.settled());
    }

    @Test
    void smoothLooksTheSameAtAnyFrameRateAndIsDoneInAboutAHundredAndFiftyMilliseconds() {
        double a = run(30, 0.3), b = run(60, 0.3), c = run(240, 0.3);
        assertEquals(a, b, 1e-6);
        assertEquals(b, c, 1e-6);
        // the interface's 0.035 s half-life: 95 % of the way after 0.15 s, the same at 60 and at 240 frames per second
        assertEquals(1 - Math.pow(0.5, 0.15 / 0.035), run(60, 0.15), 1e-9);
        assertEquals(run(60, 0.15), run(240, 0.15), 1e-9);
        assertTrue(run(60, 0.15) > 0.94);
    }

    private static double run(int fps, double seconds) {
        Smooth s = new Smooth(0, 0.035);
        s.set(1);
        int steps = (int) Math.round(fps * seconds);
        for (int i = 0; i < steps; i++) s.update(1.0 / fps);
        return s.get();
    }

    @Test
    void smoothSurvivesAHitchAndSnaps() {
        Smooth s = new Smooth(0, 0.1);
        s.set(10);
        assertTrue(s.update(5.0) <= 10.0);
        s.snap(3);
        assertEquals(3, s.get());
        assertEquals(3, s.update(0), "no time, no movement");
    }

    // ------------------------------------------------------------------------------------------------ Fmt

    @Test
    void numbersAndTimesReadLikeAPerson() {
        assertEquals("0%", Fmt.percent(0));
        assertEquals("61%", Fmt.percent(0.614));
        assertEquals("99%", Fmt.percent(0.9996), "never 100 % before it is done");
        assertEquals("100%", Fmt.percent(1.0));
        assertEquals("1:32", Fmt.clock(92));
        assertEquals("12:05", Fmt.clock(725));
        assertEquals("1:02:10", Fmt.clock(3730));
        assertEquals("--:--", Fmt.clock(-1), "not known yet");
        assertEquals("1,234", Fmt.count(1234, false));
        assertEquals("64", Fmt.badge(64));
        assertEquals("1.5k", Fmt.badge(1500));
        assertEquals("12k", Fmt.badge(12_345));
        assertEquals("3 min 20 s", Fmt.eta(200));
        assertEquals("4 min 12 s", Fmt.duration(252));
    }

    // ------------------------------------------------------------------------------------------------ Box

    @Test
    void boxesNeverGoNegativeAndAnswerOverlapExactly() {
        Box b = new Box(10, 20, 100, 60);
        assertTrue(b.contains(10, 20));
        assertFalse(b.contains(110, 20), "the right edge is outside");
        assertEquals(0, new Box(0, 0, 10, 10).inset(8).w(), "an inset that eats everything leaves nothing, never a negative size");
        assertFalse(b.overlaps(new Box(110, 20, 10, 10)), "touching edges do not overlap");
        assertTrue(b.overlaps(new Box(109, 79, 10, 10)));
        assertTrue(new Box(12, 22, 5, 5).within(b));
        assertFalse(new Box(12, 22, 500, 5).within(b));
        assertTrue(b.intersect(new Box(500, 500, 5, 5)).isEmpty());
        assertFalse(new Box(0, 0, 0, 5).overlaps(b), "an empty box overlaps nothing");
    }

    // ------------------------------------------------------------------------------------------------ ToastQueue

    @Test
    void toastsStackExpireAndMerge() {
        ToastQueue<String> q = new ToastQueue<>(3);
        q.post("a", "a", 2.0);
        q.post("b", "b", 2.0);
        q.post("c", "c", 2.0);
        assertEquals(List.of("c", "b", "a"), q.entries().stream().map(ToastQueue.Entry::payload).toList(), "newest on top");
        q.post("d", "d", 2.0);
        assertTrue(q.entries().get(3).leaving(), "only three fit: the oldest leaves");
        for (int i = 0; i < 30; i++) q.update(0.05);
        assertEquals(3, q.entries().size());
        q.post("c2", "c", 2.0); // the same kind that is still showing is refreshed, not stacked
        assertEquals(3, q.entries().size());
        for (int i = 0; i < 200; i++) q.update(0.05);
        assertTrue(q.isEmpty());
    }

    // ------------------------------------------------------------------------------------------------ EventFeed

    @Test
    void theEventListKeepsTheNewestAndSkipsRepeats() {
        EventFeed f = new EventFeed(3);
        f.add(1000, EventFeed.Mood.INFO, "one");
        f.add(2000, EventFeed.Mood.INFO, "two");
        f.add(2500, EventFeed.Mood.INFO, "two");
        assertEquals(2, f.size(), "the same words within 3 s are one event");
        f.add(9000, EventFeed.Mood.WARN, "three");
        f.add(10000, EventFeed.Mood.BAD, "four");
        assertEquals(3, f.size());
        assertEquals("four", f.latest(10).get(0).text());
        assertEquals("now", EventFeed.agoShort(5000, 3000));
        assertEquals("12s", EventFeed.agoShort(15_000, 3000));
        assertEquals("3m", EventFeed.agoShort(200_000, 20_000));
        assertEquals("12 s ago", EventFeed.ago(15_000, 3000));
    }

    // ------------------------------------------------------------------------------------------------ MaterialRow

    private static List<MaterialRow> sample() {
        return List.of(
            new MaterialRow("a", "Stone Bricks", 100, 100, 0, 0),
            new MaterialRow("b", "Hopper", 24, 12, 0, 0),
            new MaterialRow("c", "Observer", 36, 8, 0, 28),
            new MaterialRow("d", "Dispenser", 6, 0, 0, 3),
            new MaterialRow("e", "Glass", 280, 300, 0, 0));
    }

    @Test
    void whereTheItemsAreDecidesTheColour() {
        List<MaterialRow> s = sample();
        assertEquals(MaterialRow.Status.ENOUGH, s.get(0).status());
        assertEquals(MaterialRow.Status.MISSING, s.get(1).status());
        assertEquals(MaterialRow.Status.IN_STORAGE, s.get(2).status());
        assertEquals(MaterialRow.Status.MISSING, s.get(3).status());
        assertEquals(12, s.get(1).missing());
        assertEquals(28, s.get(2).lacking());
        assertEquals(0, s.get(2).missing());
    }

    @Test
    void sortingPutsWhatMattersFirstAndSearchFindsAnyPartOfTheName() {
        List<String> mf = MaterialRow.view(sample(), "", MaterialRow.Sort.MISSING_FIRST).stream().map(MaterialRow::name).toList();
        assertEquals(List.of("Hopper", "Dispenser", "Observer", "Glass", "Stone Bricks"), mf);
        assertEquals("Glass", MaterialRow.view(sample(), "", MaterialRow.Sort.BY_COUNT).get(0).name());
        assertEquals("Dispenser", MaterialRow.view(sample(), "", MaterialRow.Sort.BY_NAME).get(0).name());
        assertEquals(MaterialRow.Sort.MISSING_FIRST, MaterialRow.Sort.BY_NAME.next());
        assertEquals(List.of("Hopper"), MaterialRow.view(sample(), "  hop ", MaterialRow.Sort.BY_NAME).stream().map(MaterialRow::name).toList());
        assertEquals(4, MaterialRow.view(sample(), "S", MaterialRow.Sort.BY_NAME).size());
        assertTrue(MaterialRow.view(sample(), "zzz", MaterialRow.Sort.BY_NAME).isEmpty());
    }

    // ------------------------------------------------------------------------------------------------ Pal

    @Test
    void colourHelpersKeepAlphaAndBlendLinearly() {
        assertEquals(0x80FF0000, Pal.withAlpha(0xFFFF0000, 128));
        assertEquals(0x40FFFFFF, Pal.mulAlpha(0x80FFFFFF, 0.5));
        assertEquals(0xFF000000, Pal.lerp(0xFF000000, 0xFFFFFFFF, 0));
        assertEquals(0xFFFFFFFF, Pal.lerp(0xFF000000, 0xFFFFFFFF, 1));
        int mid = Pal.lerp(0xFF000000, 0xFFFFFFFF, 0.5);
        assertTrue(Math.abs(((mid >> 16) & 255) - 127.5) <= 1);
        assertEquals(0xFF, Pal.accent() >>> 24, "the accent is always opaque");
    }
}
