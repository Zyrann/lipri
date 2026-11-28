package com.smartbuilder.watch;

import com.smartbuilder.planner.Plan.ManualReason;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The pure-Java parts of the Stage 6 watchdog, recovery, sweep and end report. */
class WatchTest {
    @Test
    void repeatedRecoveryAndScaffoldActivityCannotForgiveTheNoProgressPlanBudget() {
        var watchdog = new StuckWatchdog(100, 0);
        for (int attempt = 1; attempt <= 5; attempt++) {
            assertEquals(attempt, watchdog.replanned());
            watchdog.rearm(attempt * 100L); // a new plan, restock or scaffold recovery
            watchdog.hold(true);
            assertFalse(watchdog.tripped(attempt * 100L + 10));
            watchdog.hold(false);
            assertEquals(attempt, watchdog.replansWithoutProgress());
        }
        watchdog.progress(600); // a confirmed schematic placement or required repair
        assertEquals(0, watchdog.replansWithoutProgress());
        assertEquals(1, watchdog.replanned());
        watchdog.clearReplans(); // the owner explicitly starts another attempt
        assertEquals(0, watchdog.replansWithoutProgress());
    }

    // ------------------------------------------------------------------------------------------------ the eight reasons

    @Test
    void everyPlannerReasonIsOneOfTheEightAndTheBigOnesKeepTheirName() {
        for (ManualReason r : ManualReason.values()) assertTrue(StuckKind.of(r) != null, r.name());
        assertEquals(StuckKind.UNSAFE_REDSTONE, StuckKind.of(ManualReason.UNSAFE_REDSTONE));
        assertEquals(StuckKind.FLUID_ESCAPE, StuckKind.of(ManualReason.FLUID_ESCAPE));
        assertEquals(StuckKind.FLUID_ESCAPE, StuckKind.of(ManualReason.WOULD_FLOOD));
        assertEquals(StuckKind.UNREACHABLE, StuckKind.of(ManualReason.UNREACHABLE));
        assertEquals(StuckKind.NO_FACE, StuckKind.of(ManualReason.NO_FACE));
        assertEquals(StuckKind.WRONG_BLOCK, StuckKind.of(ManualReason.OCCUPIED));
    }

    @Test
    void theExecutorsOwnWordsAreClassifiedTheWayAPlannerReadsThem() {
        // the sentences are the ones PlaceAction / BreakWorldAction / JumpPlaceAction / BuildSession really produce
        assertEquals(StuckKind.MISSING_ITEM, StuckKind.classify("MISSING_ITEM", "No stone left in your inventory (needed at 1,2,3)."));
        assertEquals(StuckKind.NO_FACE, StuckKind.classify("PLACEMENT_FAILED", "could not make a clean click on 1,2,3: the crosshair is on another block"));
        assertEquals(StuckKind.SERVER_REJECTED, StuckKind.classify("PLACEMENT_FAILED", "placing stone at 1,2,3 failed 3 times: no answer from the server within 20 ticks | x"));
        assertEquals(StuckKind.SERVER_REJECTED, StuckKind.classify("ANTICHEAT_REJECTED", "placing stone at 1,2,3 failed 3 times: the server answered but the block is not there (reverted)"));
        assertEquals(StuckKind.SERVER_REJECTED, StuckKind.classify("BREAK_FAILED", "mining 1,2,3 failed 3 times: no answer"));
        assertEquals(StuckKind.NO_FACE, StuckKind.classify("BREAK_FAILED", "cannot keep the crosshair on 1,2,3 (the ray hits dirt)"));
        assertEquals(StuckKind.WRONG_BLOCK, StuckKind.classify("WRONG_STATE", "wrong block state at 1,2,3: target a, actual b"));
        assertEquals(StuckKind.WRONG_BLOCK, StuckKind.classify("UNSUPPORTED", "no tool in the inventory can mine obsidian at 1,2,3"));
        assertEquals(StuckKind.MISSING_ITEM, StuckKind.classify("UNSUPPORTED", "placing fire needs minecraft:air, which is not a block item: place it by hand"));
        assertEquals(StuckKind.PATH_BLOCKED, StuckKind.classify("JUMP_FAILED", "could not place stone under you at 1,2,3"));
        assertEquals(StuckKind.PATH_BLOCKED, StuckKind.classify("MOVE_STUCK", "no way to 1,2,3"));
        assertEquals(StuckKind.NO_FACE, StuckKind.classify(null, "no legal click on 1,2,3 even from the planned spot (ray blocked)"));
        assertEquals(StuckKind.NO_FACE, StuckKind.classify(null, "nothing to click against at 1,2,3 (the plan clicks 1,1,3, which is gone)"));
        assertEquals(StuckKind.NO_FACE, StuckKind.classify(null, "cannot see the block at 1,2,3 even from the planned spot"));
        assertEquals(StuckKind.NO_FACE, StuckKind.classify(null, "stuck 300 ticks trying to click 1,2,3 (phase AIM)"));
        assertEquals(StuckKind.PATH_BLOCKED, StuckKind.classify(null, "the walker cannot go there (NO_PATH): no way"));
        assertEquals(StuckKind.PATH_BLOCKED, StuckKind.classify(null, "no head room to jump at 1,2,3: something above stops the pillar jump"));
        assertEquals(StuckKind.WRONG_BLOCK, StuckKind.classify(null, "something is already at 1,2,3: stone (the plan expected it empty)"));
        assertEquals(StuckKind.UNREACHABLE, StuckKind.classify(null, "no progress for 90 s"));
    }

    // ------------------------------------------------------------------------------------------------ three strikes

    @Test
    void theThirdFailureEndsTheTriesAndASuccessStartsAgain() {
        StrikeLedger l = new StrikeLedger();
        assertEquals(1, l.strike("stone@1,2,3", StuckKind.NO_FACE, "a"));
        assertFalse(l.exhausted("stone@1,2,3"));
        assertEquals(2, l.strike("stone@1,2,3", StuckKind.NO_FACE, "b"));
        assertFalse(l.exhausted("stone@1,2,3"));
        assertEquals(3, l.strike("stone@1,2,3", StuckKind.SERVER_REJECTED, "c"));
        assertTrue(l.exhausted("stone@1,2,3"));
        assertEquals(StuckKind.SERVER_REJECTED, l.entry("stone@1,2,3").kind(), "the latest reason is the one reported");
        assertEquals(0, l.strikes("dirt@4,5,6"), "another block has its own count");
        l.forgive("stone@1,2,3");
        assertEquals(0, l.strikes("stone@1,2,3"));
    }

    @Test
    void theFinalSweepLeavesExactlyOneTryForAGivenUpBlock() {
        StrikeLedger l = new StrikeLedger();
        for (int i = 0; i < 3; i++) l.strike("k", StuckKind.UNREACHABLE, "x");
        l.leaveOneTry("k");
        assertFalse(l.exhausted("k"));
        l.strike("k", StuckKind.UNREACHABLE, "x");
        assertTrue(l.exhausted("k"), "the one try failed: it is given up for good");
    }

    // ------------------------------------------------------------------------------------------------ the watchdog

    @Test
    void theWatchdogTripsAfterTheLimitWithoutProgressAndProgressStartsTheClockAgain() {
        StuckWatchdog w = new StuckWatchdog(100, 0);
        for (long t = 1; t < 100; t++) assertFalse(w.tripped(t), "tick " + t);
        assertTrue(w.tripped(100));
        w.rearm(100);
        for (long t = 101; t < 200; t++) assertFalse(w.tripped(t));
        w.progress(150);
        for (long t = 200; t < 250; t++) assertFalse(w.tripped(t));
        assertTrue(w.tripped(250));
    }

    @Test
    void aWaitForTheOwnerOrAnUnarmedWatchdogDoesNotCount() {
        StuckWatchdog w = new StuckWatchdog(100, 0);
        w.hold(true); // eating, a chest that still holds items, a missing item
        for (long t = 1; t <= 1000; t++) assertFalse(w.tripped(t));
        w.hold(false);
        for (long t = 1001; t < 1100; t++) assertFalse(w.tripped(t), "the 1000 ticks of waiting did not count");
        assertTrue(w.tripped(1100));
        // nothing left that counts as progress (the clean-up at the end of the plan)
        StuckWatchdog c = new StuckWatchdog(100, 0);
        c.arm(false, 0);
        for (long t = 1; t <= 500; t++) assertFalse(c.tripped(t));
        c.arm(true, 500);
        for (long t = 501; t < 600; t++) assertFalse(c.tripped(t));
        assertTrue(c.tripped(600));
    }

    // ------------------------------------------------------------------------------------------------ the sweep

    @Test
    void theSweepEndsWhenTheWorldMatchesAndNeverRepeatsARoundThatChangedNothing() {
        SweepControl s = new SweepControl();
        assertEquals(SweepControl.Verdict.DONE, s.next(Set.of(), Set.of()));
        assertEquals(SweepControl.Verdict.ANOTHER_ROUND, s.next(Set.of("1,2,3 stone", "4,5,6 observer"), Set.of()));
        assertEquals(SweepControl.Verdict.ANOTHER_ROUND, s.next(Set.of("4,5,6 observer"), Set.of()), "one fixed, one left: the next round starts");
        assertEquals(SweepControl.Verdict.GIVE_UP, s.next(Set.of("4,5,6 observer"), Set.of()), "the round before ended exactly here: no progress, report it");
        SweepControl t = new SweepControl();
        assertEquals(SweepControl.Verdict.ANOTHER_ROUND, t.next(Set.of("a"), Set.of("1,1,1")));
        assertEquals(SweepControl.Verdict.DONE, t.next(Set.of(), Set.of()));
    }

    @Test
    void theSweepHasAHardLimit() {
        SweepControl s = new SweepControl();
        int rounds = 0;
        for (int i = 0; i < 50; i++) {
            // a different mismatch every round (it never converges): only the hard limit can end it
            if (s.next(Set.of("mismatch " + i), Set.of()) == SweepControl.Verdict.GIVE_UP) break;
            rounds++;
        }
        assertEquals(SweepControl.MAX_ROUNDS, rounds);
    }

    // ------------------------------------------------------------------------------------------------ the speed

    @Test
    void theEtaComesFromTheMeasuredSpeedAndNeedsEnoughSteps() {
        SpeedMeter m = new SpeedMeter();
        assertEquals(-1, m.secondsLeft(100));
        for (int i = 1; i < SpeedMeter.MIN_STEPS; i++) m.stepDone(i * 40L);
        assertEquals(-1, m.secondsLeft(100), "five steps are not a measurement");
        m.stepDone(SpeedMeter.MIN_STEPS * 40L);
        assertEquals(40.0, m.ticksPerStep(), 1e-9);
        assertEquals(100 * 40 / 20.0, m.secondsLeft(100), 1e-9);
        // it follows a change of speed: after the window only the new speed counts
        long t = SpeedMeter.MIN_STEPS * 40L;
        for (int i = 0; i < SpeedMeter.WINDOW + 5; i++) m.stepDone(t += 10);
        assertEquals(10.0, m.ticksPerStep(), 1e-9);
        assertEquals("45 s", SpeedMeter.text(45));
        assertEquals("3 min 12 s", SpeedMeter.text(192));
        assertEquals("1 h 05 min", SpeedMeter.text(3900));
        assertEquals("?", SpeedMeter.text(-1));
    }

    // ------------------------------------------------------------------------------------------------ the end report

    @Test
    void theOwnersExamplesOfWhatToDo() {
        LeftItem light = new LeftItem(100, -59, 700, "light[level=15,waterlogged=false]", "CREATIVE_ONLY", "illegal in survival", LeftItem.todoFor("minecraft:light[level=15]", "CREATIVE_ONLY", "x"));
        assertTrue(light.todo().contains("Light block of level 15"), light.todo());
        String water = LeftItem.todoFor("minecraft:oak_trapdoor[open=true,waterlogged=true]", "FLUID_ESCAPE", "water would escape to: 102,-58,705");
        assertTrue(water.contains("water bucket"), water);
        assertTrue(LeftItem.todoFor("minecraft:tnt", "UNSAFE_REDSTONE", "TNT: /sb start confirm-tnt").contains("confirm-tnt"));
        assertTrue(LeftItem.todoFor("minecraft:stone", "UNREACHABLE", "x").contains("by hand"));
        assertEquals("light", LeftItem.idOf("minecraft:light[level=15]"));
        assertEquals("stone", LeftItem.idOf("stone"));
    }

    @Test
    void theReportFileListsEveryItemWithCoordinatesReasonAndWhatToDo(@TempDir Path dir) throws IOException {
        List<LeftItem> items = List.of(
            new LeftItem(101, -58, 705, "oak_trapdoor[open=true,waterlogged=true]", "FLUID_ESCAPE", "water would escape to: 102,-58,705", "Close the gap, fill it with a water bucket."),
            new LeftItem(100, -59, 700, "light[level=15]", "CREATIVE_ONLY", "illegal in survival", "Place a Light block of level 15."));
        Path f = dir.resolve("reports").resolve("left-for-you-test.txt");
        LeftReport.write(f, "NEW AUTO BREWER", List.of("61 of 62 blocks exactly right"), items);
        String text = Files.readString(f);
        assertTrue(text.contains("NEW AUTO BREWER") && text.contains("61 of 62"));
        assertTrue(text.contains("101 -58 705") && text.contains("FLUID_ESCAPE") && text.contains("water bucket"));
        assertTrue(text.contains("100 -59 700") && text.contains("CREATIVE_ONLY") && text.contains("Light block of level 15"));
        assertTrue(text.contains("2 thing(s) left for you"));
        List<String> none = LeftReport.lines("x", List.of(), List.of());
        assertTrue(none.stream().anyMatch(l -> l.contains("Nothing is left for you")));
    }
}
