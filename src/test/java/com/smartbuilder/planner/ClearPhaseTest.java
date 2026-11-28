package com.smartbuilder.planner;

import com.smartbuilder.planner.Plan.BreakKind;
import com.smartbuilder.planner.Plan.ManualReason;
import com.smartbuilder.planner.Plan.PlanStep;
import com.smartbuilder.planner.Plan.StepType;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Stage 5, CLAUDE.md tasks 1-2: breaking wrong blocks and clearing terrain, offline (pure Java, no game). Every case also goes through the
 * independent validator, which has its own BREAK_WORLD rules (see {@code PlanValidator.breakWorld}). Floors and hills are TERRAIN ('d', 'S', 'W',
 * 'x' - lower case / special, already there in the world); the schematic's own blocks (what gets built or is wrong) are TARGETS ('#', 'O', 'g'...).
 */
class ClearPhaseTest {
    private static Scene.Outcome run(Scene s) {
        return s.run();
    }

    private static List<PlanStep> steps(Scene.Outcome o, StepType type) {
        return o.plan().steps().stream().filter(st -> st.type() == type).toList();
    }

    /** A flat dirt floor (terrain, not a target) the player stands on. */
    private static Scene floor(int w, int d) {
        return new Scene().player(-2, 0, -2).layers(rows(w, d, 'd'));
    }

    // ================================================================================================ wrong blocks (task 1)

    @Test
    void aWrongBlockInATargetCellIsBrokenThenTheRightOneIsPlaced() {
        Scene s = floor(5, 5);
        Pos wrong = new Pos(2, 1, 2);
        s.world.put(wrong, 900, BlockRules.solid()); // a plain block is there instead of the observer the schematic wants
        s.targets.add(new Target(wrong, 'O', BlockRules.solid().withPhase(Phase.OBSERVERS).withRequiredLook(Face.DOWN)));
        Scene.Outcome o = run(s);
        assertTrue(o.validation().ok(), () -> o.validation().errors() + " " + o.plan().log());
        assertEquals(1, o.placed());
        List<PlanStep> broke = steps(o, StepType.BREAK_WORLD);
        assertEquals(1, broke.size());
        assertEquals(BreakKind.WRONG, broke.get(0).breakKind());
        assertEquals(wrong, broke.get(0).pos());
        int breakIdx = o.plan().steps().indexOf(broke.get(0));
        int placeIdx = -1;
        for (int i = 0; i < o.plan().steps().size(); i++) if (o.plan().steps().get(i).type() == StepType.PLACE && o.plan().steps().get(i).pos().equals(wrong)) placeIdx = i;
        assertTrue(breakIdx < placeIdx, "the wrong block is broken before the right one is placed");
    }

    @Test
    void switchOffAllowBreakWrongMakesItManualInstead() {
        Scene s = floor(5, 5);
        s.config = s.config.withBreakWrong(false);
        Pos wrong = new Pos(2, 1, 2);
        s.world.put(wrong, 900, BlockRules.solid());
        s.targets.add(new Target(wrong, 'O', BlockRules.solid().withPhase(Phase.OBSERVERS).withRequiredLook(Face.DOWN)));
        Scene.Outcome o = run(s);
        assertTrue(o.validation().ok(), () -> o.validation().errors().toString());
        assertEquals(0, o.placed());
        assertEquals(1, o.plan().manualSteps().size());
        assertEquals(ManualReason.OCCUPIED, o.plan().manualSteps().get(0).reason());
        assertTrue(steps(o, StepType.BREAK_WORLD).isEmpty());
    }

    @Test
    void anUnbreakableWrongBlockStaysAndIsReported() {
        Scene s = floor(5, 5);
        Pos wrong = new Pos(2, 1, 2);
        s.world.put(wrong, 901, BlockRules.solid().withTraits(Traits.NONE.withBreakable(false)));
        s.targets.add(new Target(wrong, 'O', BlockRules.solid().withPhase(Phase.OBSERVERS).withRequiredLook(Face.DOWN)));
        Scene.Outcome o = run(s);
        assertTrue(o.validation().ok(), () -> o.validation().errors().toString());
        assertEquals(1, o.plan().manualSteps().size());
        assertEquals(ManualReason.UNBREAKABLE, o.plan().manualSteps().get(0).reason());
    }

    // ================================================================================================ clearing terrain (task 2)

    /** A 7x7 dirt floor, a hill of dirt poking up through the middle, a 7x7x5 hollow room (the schematic) built around / over it. */
    private static Scene hillScene() {
        Scene s = new Scene().player(-2, 1, 2);
        s.layers(rows(7, 7, 'd')); // y=0 floor (terrain)
        for (int y = 1; y <= 3; y++) s.world.put(new Pos(3, y, 3), 900 + y, BlockRules.solid()); // the hill, 3 blocks tall, inside the box (never touches the roof target)
        String wall = ring(7, 7, '#', '.');
        s.layers(0, 1, 0, wall, wall, wall);
        s.layers(0, 4, 0, rows(7, 7, '#'));
        for (int y = 1; y <= 3; y++) for (int z = 1; z < 6; z++) for (int x = 1; x < 6; x++) s.clear.add(new Pos(x, y, z));
        return s;
    }

    @Test
    void fullClearRemovesAHillInsideTheBuildBox() {
        Scene s = hillScene();
        Scene.Outcome o = run(s);
        assertTrue(o.validation().ok(), () -> o.validation().errors() + " " + o.plan().log());
        java.util.Set<Pos> broken = new java.util.HashSet<>();
        for (PlanStep st : steps(o, StepType.BREAK_WORLD)) broken.add(st.pos());
        assertEquals(3, broken.size(), broken.toString()); // exactly the 3 dirt cells of the hill; nothing else was in the way
        for (Pos c : broken) assertEquals(3, c.x());
        assertEquals(0, o.plan().manualSteps().size(), o.plan().manualSteps().toString());
    }

    @Test
    void clearOffLeavesTheHillAloneEntirely() {
        Scene s = hillScene();
        s.config = s.config.withClearMode(PlannerConfig.ClearMode.OFF);
        Scene.Outcome o = run(s);
        assertTrue(o.validation().ok(), () -> o.validation().errors().toString());
        assertTrue(steps(o, StepType.BREAK_WORLD).isEmpty(), "CLEAR mode is off: nothing is cleared for its own sake");
    }

    @Test
    void sandAndGravelStackedAboveACellToClearComeDownTopFirst() {
        Scene s = floor(5, 5);
        // three sand blocks stacked on a dirt block that sits in a cell the schematic wants cleared
        s.world.put(new Pos(2, 1, 2), 902, BlockRules.solid());
        s.world.put(new Pos(2, 2, 2), 903, BlockRules.gravity());
        s.world.put(new Pos(2, 3, 2), 904, BlockRules.gravity());
        s.world.put(new Pos(2, 4, 2), 905, BlockRules.gravity());
        s.clear.add(new Pos(2, 1, 2));
        Scene.Outcome o = run(s);
        assertTrue(o.validation().ok(), () -> o.validation().errors() + " " + o.plan().log());
        List<PlanStep> broke = steps(o, StepType.BREAK_WORLD);
        assertEquals(4, broke.size());
        for (int i = 1; i < broke.size(); i++) assertTrue(broke.get(i - 1).pos().y() > broke.get(i).pos().y(), broke.toString()); // top to bottom, strictly
        assertEquals(new Pos(2, 1, 2), broke.get(broke.size() - 1).pos());
    }

    @Test
    void aTargetThatStaysIsNeverDroppedByClearingWhatItRestsOn() {
        // a target block (sand, part of the build) rests on a cell the schematic ALSO wants cleared one layer down - impossible without
        // dropping the sand, so that lower cell must stay (HOLDS_UP) and the sand target is still placed normally.
        Scene s = floor(5, 5);
        s.world.put(new Pos(2, 1, 2), 906, BlockRules.solid());
        s.clear.add(new Pos(2, 1, 2));
        s.targets.add(new Target(new Pos(2, 2, 2), 'g', BlockRules.gravity()));
        Scene.Outcome o = run(s);
        assertTrue(o.validation().ok(), () -> o.validation().errors() + " " + o.plan().log());
        assertEquals(1, o.placed());
        assertTrue(steps(o, StepType.BREAK_WORLD).isEmpty(), "the dirt under the future sand target must stay");
        // the schematic asked for this cell to be air and it cannot be: reported (never silently ignored), but the build still finishes
        assertEquals(1, o.plan().manualSteps().size());
        assertEquals(ManualReason.HOLDS_UP, o.plan().manualSteps().get(0).reason());
        assertEquals(new Pos(2, 1, 2), o.plan().manualSteps().get(0).pos());
    }

    // ================================================================================================ fluids never get released (task 2 + 4 overlap)

    @Test
    void waterThatContinuesOutsideTheClearSetIsNeverTouchedAndNeitherIsTheCellNextToIt() {
        Scene s = floor(6, 5);
        // a lake: water at x=2,3,4 z=2; only x=2,3 are inside the schematic's air cells to clear, x=4 continues outside the build
        s.world.put(new Pos(2, 1, 2), 907, Scene.WATER);
        s.world.put(new Pos(3, 1, 2), 908, Scene.WATER);
        s.world.put(new Pos(4, 1, 2), 909, Scene.WATER);
        s.clear.add(new Pos(2, 1, 2));
        s.clear.add(new Pos(3, 1, 2));
        Scene.Outcome o = run(s);
        assertTrue(o.validation().ok(), () -> o.validation().errors() + " " + o.plan().log());
        assertTrue(steps(o, StepType.PLACE_TEMP).isEmpty(), "the body leaks out of the clear set: it must be left alone entirely, not sealed");
        assertEquals(2, o.plan().manualSteps().size(), "both cells of the pond that was asked to be cleared stay: the body is connected and leaks");
        for (PlanStep m : o.plan().manualSteps()) assertEquals(ManualReason.WOULD_FLOOD, m.reason());
    }

    @Test
    void aPondEntirelyInsideTheClearSetIsSealedAndBrokenWithNoScaffoldLeftBehind() {
        Scene s = floor(6, 5);
        s.world.put(new Pos(2, 1, 2), 910, Scene.WATER);
        s.world.put(new Pos(3, 1, 2), 911, Scene.WATER);
        s.clear.add(new Pos(2, 1, 2));
        s.clear.add(new Pos(3, 1, 2));
        Scene.Outcome o = run(s);
        assertTrue(o.validation().ok(), () -> o.validation().errors() + " " + o.plan().log());
        assertTrue(o.plan().manualSteps().isEmpty(), o.plan().manualSteps().toString());
        assertEquals(2, steps(o, StepType.PLACE_TEMP).size());
        assertEquals(2, steps(o, StepType.BREAK_TEMP).size());
    }

    // ================================================================================================ helpers (ScenarioTest style)

    private static String rows(int w, int d, char c) {
        StringBuilder sb = new StringBuilder();
        for (int z = 0; z < d; z++) {
            if (z > 0) sb.append('\n');
            sb.append(String.valueOf(c).repeat(w));
        }
        return sb.toString();
    }

    private static String ring(int w, int d, char wall, char inside) {
        StringBuilder sb = new StringBuilder();
        for (int z = 0; z < d; z++) {
            if (z > 0) sb.append('\n');
            for (int x = 0; x < w; x++) sb.append(x == 0 || z == 0 || x == w - 1 || z == d - 1 ? wall : inside);
        }
        return sb.toString();
    }
}
