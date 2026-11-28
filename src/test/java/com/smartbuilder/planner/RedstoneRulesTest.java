package com.smartbuilder.planner;

import com.smartbuilder.planner.Plan.ManualReason;
import com.smartbuilder.planner.Plan.PlanStep;
import com.smartbuilder.planner.Plan.StepType;
import com.smartbuilder.planner.validate.PlanValidator;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The HARD redstone rules (Stage 6, {@link RedstoneGuard}). Every scene here is built so that the SOFT order of the phases gives the wrong answer on
 * purpose (an observer or a source in an early phase, the block it depends on in a late one): with the rules on the plan must come out safe, and - the
 * mutation check - the very same scene planned with the rules OFF must be caught by the independent validator. A test that cannot fail proves nothing
 * (LESSONS.md R37).
 */
class RedstoneRulesTest {
    private static Pos p(int x, int y, int z) {
        return new Pos(x, y, z);
    }

    private static Scene scene() {
        Scene s = new Scene();
        s.def('#', Rs.stone());
        s.def('D', Rs.dust());
        return s;
    }

    private static int at(Plan plan, Pos pos) {
        for (int i = 0; i < plan.steps().size(); i++) {
            PlanStep st = plan.steps().get(i);
            if (st.type() == StepType.PLACE && st.pos().equals(pos)) return i;
        }
        return -1;
    }

    /** The same plan judged with the redstone rules switched ON (the plan itself may have been made with them off). */
    private static PlanValidator.Result judgedWithRulesOn(Scene s, Plan plan) {
        PlanInput in = s.input();
        PlanInput on = new PlanInput(in.targets(), in.world(), in.playerFeet(), in.config().withRedstoneGuard(true), in.temps(), in.breakVetoes(),
            in.clear(), in.clearable(), in.keep());
        return PlanValidator.validate(on, plan);
    }

    private static Scene.Outcome planWith(Scene s, boolean rulesOn) {
        s.config = s.config.withRedstoneGuard(rulesOn);
        return s.run();
    }

    private static String errors(PlanValidator.Result r) {
        return String.join(" | ", r.errors());
    }

    // ------------------------------------------------------------------------------------------------ rule 1: observers

    private static Scene observerBeforeItsBlock() {
        // the observer is in the FIRST phase and the block it watches in the LAST: the soft order would place the observer first
        Scene s = scene();
        s.def('O', Rs.observer(Face.EAST).withPhase(Phase.STRUCTURE));
        s.def('C', BlockRules.solid().withPhase(Phase.POWER));
        s.layers("OC");
        return s;
    }

    @Test
    void anObserverWaitsForTheBlockItWatchesWhateverThePhasesSay() {
        Scene.Outcome o = Check.allPlaced(observerBeforeItsBlock());
        assertTrue(at(o.plan(), p(1, 0, 0)) < at(o.plan(), p(0, 0, 0)), "the watched block goes first");

        Scene off = observerBeforeItsBlock();
        Scene.Outcome wrong = planWith(off, false);
        assertTrue(at(wrong.plan(), p(0, 0, 0)) < at(wrong.plan(), p(1, 0, 0)), "(the mutation: without the rules the observer really is placed first)");
        PlanValidator.Result judged = judgedWithRulesOn(off, wrong.plan());
        assertFalse(judged.ok(), "the independent check must catch it");
        assertTrue(errors(judged).contains("observer at 0,0,0"), errors(judged));
    }

    private static Scene observerPistonClock() {
        // The piston is the block the observer watches; the observer's output goes through a stone and two dust back to the cell above the piston
        // (quasi-connectivity): the classic observer-piston clock. Whatever moves first would start it, so the observer must come after the piston.
        Scene s = scene();
        s.def('P', Rs.piston(Face.NORTH).withPhase(Phase.POWER));
        s.def('O', Rs.observer(Face.WEST).withPhase(Phase.STRUCTURE));
        // layer 0: piston (0,0,0), observer (1,0,0), stone (2,0,0); layer 1: dust (1,1,0) on the observer, dust (2,1,0) on the stone
        s.layers("PO#", ".DD");
        return s;
    }

    @Test
    void anObserverAndPistonClockIsBuiltWithoutTheObserverEverSeeingAChange() {
        Scene.Outcome o = Check.allPlaced(observerPistonClock());
        assertTrue(at(o.plan(), p(0, 0, 0)) < at(o.plan(), p(1, 0, 0)), "piston before the observer that watches it");

        Scene off = observerPistonClock();
        Scene.Outcome wrong = planWith(off, false);
        assertTrue(at(wrong.plan(), p(1, 0, 0)) < at(wrong.plan(), p(0, 0, 0)), "(the mutation: observer first)");
        assertFalse(judgedWithRulesOn(off, wrong.plan()).ok());
    }

    @Test
    void aCellThatAStandingObserverWatchesIsNeverOfferedForScaffold() {
        // An observer that is already built (the finished part of a build in progress) watches the empty cell east of it: scaffold, a pillar or a
        // helper block put there and taken away again would make it fire, though the cell ends up as it was, so the planner never chooses that cell.
        Scene s = scene();
        BlockRules obs = Rs.observer(Face.EAST);
        s.def('O', obs);
        s.layers("O");
        s.world.put(p(0, 0, 0), 'O', obs); // it stands already: the same state id as the target
        Planner planner = new Planner(s.input()).initForTest();
        RedstoneGuard guard = planner.redstone();
        int watched = planner.g.idx(p(1, 0, 0)), elsewhere = planner.g.idx(p(2, 0, 0));
        assertTrue(guard.isWatched(watched));
        assertFalse(guard.isWatched(elsewhere));
        assertFalse(planner.tempCellFree(watched), "no scaffold there");
        assertTrue(planner.tempCellFree(elsewhere));
        assertTrue(guard.changesFrozen(new int[]{watched}), "a change there is a violation of the commit rule");
        assertFalse(guard.changesFrozen(new int[]{elsewhere}));
    }

    @Test
    void anObserverWhoseWatchedBlockCannotBeBuiltIsRefusedNamingTheBlock() {
        // the wall block (a ladder, a sign) at (1,0,0) hangs on (2,0,0), which does not exist: it can never be placed (MANUAL). The observer watching it
        // must not be built silently: it is refused, and the note names the block that is left to the owner.
        Scene s = scene();
        s.def('O', Rs.observer(Face.EAST));
        s.def('W', BlockRules.wallAttached(Face.EAST, Phase.STRUCTURE));
        s.layers("OW");
        Scene.Outcome o = s.run();
        assertTrue(o.validation().ok(), errors(o.validation()));
        PlanStep observer = o.plan().manualSteps().stream().filter(m -> m.pos().equals(p(0, 0, 0))).findFirst().orElseThrow();
        assertEquals(ManualReason.UNSAFE_REDSTONE, observer.reason());
        assertTrue(observer.note().contains("1,0,0"), observer.note());
    }

    @Test
    void anObserverMayStandBeforeThePowerSourceItWatchesSoThatSourcesStayLast() {
        // Rule 1 gives way to "sources last" for a watched power source: the observer is built first and pulses once when the source goes in - the last thing
        // of the build. (Waiting for the source instead put the brewer's torch early; see LESSONS.md S6-17.) A lever that is left to the owner does not stop it.
        Scene s = scene();
        s.def('O', Rs.observer(Face.EAST));
        s.def('L', Rs.lever(Face.EAST));
        s.layers("OL");
        Scene.Outcome o = s.run();
        assertTrue(o.validation().ok(), errors(o.validation()));
        assertTrue(o.plan().manualSteps().stream().noneMatch(m -> m.pos().equals(p(0, 0, 0))), "the observer is built: " + o.plan().manualSteps());
    }

    // ------------------------------------------------------------------------------------------------ rule 2 and 3: sources and machines

    private static Scene dustIntoDropper() {
        // redstone block, three dust, a dropper: the dust line points into the dropper. Stones around the dropper are in the LAST phase and the
        // redstone block and the dust in the FIRST, so the soft order would power the dropper long before its surroundings exist.
        Scene s = scene();
        s.def('R', Rs.redstoneBlock().withPhase(Phase.STRUCTURE));
        s.def('D', Rs.dust().withPhase(Phase.STRUCTURE));
        s.def('X', Rs.dropper(Face.NORTH));
        s.def('L', BlockRules.solid().withPhase(Phase.POWER));
        s.layers("RDDDXL", "....L.");
        return s;
    }

    @Test
    void aRedstoneBlockFeedingADustLineIntoADropperComesLastAndNothingFiresEarly() {
        Scene.Outcome o = Check.allPlaced(dustIntoDropper());
        int rb = at(o.plan(), p(0, 0, 0)), dropper = at(o.plan(), p(4, 0, 0)), stoneAbove = at(o.plan(), p(4, 1, 0)), stoneBeside = at(o.plan(), p(5, 0, 0));
        assertTrue(rb > dropper && rb > stoneAbove && rb > stoneBeside, "the redstone block is the last of them: rb=" + rb + " dropper=" + dropper + " stones=" + stoneAbove + "," + stoneBeside);
        for (int x = 1; x <= 3; x++) assertTrue(rb > at(o.plan(), p(x, 0, 0)), "dust " + x + " before the source");

        Scene off = dustIntoDropper();
        Scene.Outcome wrong = planWith(off, false);
        PlanValidator.Result judged = judgedWithRulesOn(off, wrong.plan());
        assertFalse(judged.ok(), "the mutation must be caught");
        assertTrue(errors(judged).contains("dropper") || errors(judged).contains("redstone"), errors(judged));
    }

    private static Scene hopperClock() {
        // two hoppers pointing at each other, a comparator reading one of them, dust from the comparator into a dropper, and a torch beside the first
        // dust that powers the line (the lock / clock switch). The torch is in the first phase: it must still come after the dust and the dropper.
        Scene s = scene();
        s.def('H', BlockRules.solid().withPhase(Phase.COMPONENTS).withInteractive(true)); // a hopper: no redstone role of its own
        s.def('C', Rs.comparator(Face.NORTH));                                              // input side north: it reads the hopper at (0,0,0)
        s.def('D', Rs.dust().withPhase(Phase.STRUCTURE));
        s.def('T', Rs.torch().withPhase(Phase.STRUCTURE));
        s.def('X', Rs.dropper(Face.EAST));
        s.def('L', BlockRules.solid().withPhase(Phase.POWER));
        // hoppers (0,0,0) (1,0,0); comparator (0,0,1); dust (0,0,2) (1,0,2) (2,0,2); dropper (3,0,2); torch (0,0,3); a stone above the dropper
        s.layers("HH..\nC...\nDDDX\nT...", "....\n....\n...L");
        return s;
    }

    @Test
    void aHopperClockWithALockTorchIsBuiltWithoutTheDropperFiring() {
        Scene.Outcome o = Check.allPlaced(hopperClock());
        int torch = at(o.plan(), p(0, 0, 3));
        for (Pos dust : List.of(p(0, 0, 2), p(1, 0, 2), p(2, 0, 2))) assertTrue(torch > at(o.plan(), dust), "torch after " + dust);
        assertTrue(torch > at(o.plan(), p(3, 0, 2)), "torch after the dropper");
        assertTrue(torch > at(o.plan(), p(3, 1, 2)), "torch after the stone above the dropper");

        Scene off = hopperClock();
        Scene.Outcome wrong = planWith(off, false);
        assertFalse(judgedWithRulesOn(off, wrong.plan()).ok(), "the mutation must be caught");
    }

    // ------------------------------------------------------------------------------------------------ clocks

    private static Scene clockScene() {
        // Two observers watching each other (the owner's farm has two such pairs): whichever is placed second starts the other, so the ring is a power
        // source. Its output (the block behind the second observer) powers a dropper next to it, which must have its surroundings built first.
        Scene s = scene();
        s.def('U', Rs.observer(Face.EAST).withPhase(Phase.STRUCTURE));  // (0,0,0) watches (1,0,0)
        s.def('W', Rs.observer(Face.WEST).withPhase(Phase.STRUCTURE));  // (1,0,0) watches (0,0,0); its back is (2,0,0), a stone that conducts
        s.def('X', Rs.dropper(Face.NORTH).withPhase(Phase.POWER));      // (2,0,1) beside that stone
        s.def('L', BlockRules.solid().withPhase(Phase.POWER));
        s.layers("UW#\n..X", "...\n..L");
        return s;
    }

    @Test
    void anObserverRingIsAClockThatIsBuiltAfterEverythingItPowers() {
        Scene.Outcome o = Check.allPlaced(clockScene());
        int dropper = at(o.plan(), p(2, 0, 1)), above = at(o.plan(), p(2, 1, 1)), first = at(o.plan(), p(0, 0, 0)), second = at(o.plan(), p(1, 0, 0));
        assertTrue(first > dropper && second > dropper, "the clock after the dropper: " + first + "," + second + " vs " + dropper);
        // (the first observer alone starts nothing; it is the second one that completes the ring and starts it)
        assertTrue(Math.max(first, second) > above, "the ring is completed after the stone above the dropper");

        Scene off = clockScene();
        Scene.Outcome wrong = planWith(off, false);
        assertFalse(judgedWithRulesOn(off, wrong.plan()).ok(), "without the rules the ring starts while the dropper's surroundings are unfinished");
    }

    @Test
    void theGuardKnowsWhichObserversAreClocks() {
        Scene s = clockScene();
        RedstoneGuard g = new Planner(s.input()).initForTest().redstone();
        assertTrue(g.clockAt(p(0, 0, 0)) && g.clockAt(p(1, 0, 0)));
        assertTrue(g.pulsingAt(p(0, 0, 0)));
        // an observer that watches a plain block is silent
        Scene t = scene();
        t.def('O', Rs.observer(Face.EAST));
        t.layers("O#");
        RedstoneGuard q = new Planner(t.input()).initForTest().redstone();
        assertFalse(q.clockAt(p(0, 0, 0)) || q.pulsingAt(p(0, 0, 0)));
    }

    // ------------------------------------------------------------------------------------------------ TNT

    @Test
    void tntIsNotPlacedWithoutConfirmationAndWithItGoesLastAndOnlyWhereNothingCouldPowerIt() {
        Scene s = scene();
        s.def('N', Rs.tnt());
        s.layers("#N#");
        Scene.Outcome without = s.run();
        assertTrue(without.validation().ok(), errors(without.validation()));
        assertEquals(1, without.plan().manualSteps().size());
        PlanStep m = without.plan().manualSteps().get(0);
        assertEquals(ManualReason.UNSAFE_REDSTONE, m.reason());
        assertTrue(m.note().contains("confirm-tnt"), m.note());

        Scene c = scene();
        c.def('N', Rs.tnt().withPhase(Phase.STRUCTURE));
        c.layers("#N#");
        c.config = c.config.withConfirmTnt(true);
        Scene.Outcome ok = Check.allPlaced(c);
        assertEquals(2, at(ok.plan(), p(1, 0, 0)), "TNT after both stones (whatever its phase says)");

        Scene t = scene();
        t.def('N', Rs.tnt());
        t.def('T', Rs.torch());
        t.layers("NT#");
        t.config = t.config.withConfirmTnt(true);
        Scene.Outcome near = t.run();
        assertTrue(near.validation().ok(), errors(near.validation()));
        assertEquals(1, near.plan().manualSteps().size(), near.plan().manualSteps().toString());
        PlanStep refused = near.plan().manualSteps().get(0);
        assertEquals(ManualReason.UNSAFE_REDSTONE, refused.reason());
        assertEquals(p(0, 0, 0), refused.pos());
        assertTrue(refused.note().contains("torch at 1,0,0"), refused.note());
    }
}
