package com.smartbuilder.planner;

import com.smartbuilder.planner.Plan.BreakKind;
import com.smartbuilder.planner.Plan.ManualReason;
import com.smartbuilder.planner.Plan.PlanStep;
import com.smartbuilder.planner.Plan.StepType;
import com.smartbuilder.planner.validate.PlanValidator;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Stage 6 (task 2), the temporary pit: a block that must be placed while looking UP is placed from a hole dug next to it, and the hole is filled again.
 * Every plan goes through the independent validator, which re-checks each rule with its own world (the dig is legal, the block is placed from below, every
 * cell that was dug holds again exactly what it held).
 */
class PitTest {
    private static long count(Plan p, StepType type, BreakKind kind) {
        return p.steps().stream().filter(s -> s.type() == type && (kind == null || s.breakKind() == kind)).count();
    }

    /** The task's test: one upward observer on flat ground - nothing else in the world - builds fully and the pit is put back. */
    @Test
    void aSingleUpwardObserverOnFlatGroundIsBuiltFromAPitAndThePitIsRestored() {
        Scene s = new Scene().player(-3, 0, 0);
        s.layers(0, 0, 0, "U");
        Scene.Outcome o = Check.allPlaced(s);
        long dug = count(o.plan(), StepType.BREAK_WORLD, BreakKind.OPEN), put = count(o.plan(), StepType.RESTORE, null);
        assertTrue(dug >= 1, "a pit was dug: " + o.plan().steps());
        assertEquals(dug, put, "every cell that was dug is filled again");
        // the observer is clicked while looking UP: the eyes are below the hit point
        PlanStep place = o.plan().steps().stream().filter(p -> p.type() == StepType.PLACE).findFirst().orElseThrow();
        double eye = place.stand().y() + 1 + (place.sneak() ? PlayerModel.EYE_SNEAK : PlayerModel.EYE_STAND);
        assertTrue(place.hy() > eye, "clicked while looking up: " + place);
        // the pit is left as it was, in the planner's own world too: nothing temporary and nothing missing
        assertEquals(0, o.plan().count(StepType.PLACE_TEMP) - o.plan().count(StepType.BREAK_TEMP));
    }

    /** The same with a real observer (redstone kind, watches the cell above it): the redstone rules do not get in the way of the pit. */
    @Test
    void aRealUpwardObserverAlsoWorksAndItsWatchedCellIsNeverDug() {
        Scene s = new Scene().player(-3, 0, 0);
        s.def('U', Rs.observer(Face.UP).withRequiredLook(Face.UP));
        s.layers(0, 0, 0, "U");
        Scene.Outcome o = Check.allPlaced(s);
        assertTrue(count(o.plan(), StepType.BREAK_WORLD, BreakKind.OPEN) >= 1);
        for (PlanStep st : o.plan().steps()) {
            if (st.type() == StepType.BREAK_WORLD) assertNotEquals(new Pos(0, 1, 0), st.pos(), "the cell the observer watches is never touched");
        }
    }

    /** A block above it (the farm case): the pit is one hole beside it, the block is clicked on its underside. */
    @Test
    void anObserverUnderABlockUsesAOneCellPit() {
        Scene s = new Scene().player(-3, 0, 0);
        s.layers(0, 0, 0, "U", "#");
        Scene.Outcome o = Check.allPlaced(s);
        assertEquals(count(o.plan(), StepType.BREAK_WORLD, BreakKind.OPEN), count(o.plan(), StepType.RESTORE, null));
    }

    /** The switch: with pits off the block is left to the owner, as before, and says so. */
    @Test
    void withPitsSwitchedOffTheBlockIsLeftToTheOwner() {
        Scene s = new Scene().player(-3, 0, 0).config(PlannerConfig.defaults().withMaxMillis(60_000).withAllowPits(false));
        s.layers(0, 0, 0, "U");
        Scene.Outcome o = s.run();
        assertTrue(o.validation().ok(), o.validation().errors().toString());
        assertEquals(1, o.plan().manualSteps().size());
        assertEquals(ManualReason.ORIENTATION_IMPOSSIBLE, o.plan().manualSteps().get(0).reason());
        assertTrue(o.plan().manualSteps().get(0).note().contains("allow-pits"), o.plan().manualSteps().get(0).note());
        assertEquals(0, count(o.plan(), StepType.BREAK_WORLD, null));
    }

    /** Sand or gravel above every candidate cell: it would fall into the hole, so nothing is dug at all. */
    @Test
    void neverDigsUnderAGravityBlock() {
        Scene s = new Scene().player(-6, 0, 0);
        s.layers(0, 0, 0, "U");
        for (int x = -3; x <= 3; x++) for (int z = -3; z <= 3; z++) if (x != 0 || z != 0) s.world.put(new Pos(x, 0, z), 'S', BlockRules.gravity());
        Scene.Outcome o = s.run();
        assertTrue(o.validation().ok(), o.validation().errors().toString());
        assertEquals(0, count(o.plan(), StepType.BREAK_WORLD, null), "nothing dug under sand: " + o.plan().steps());
        assertEquals(ManualReason.ORIENTATION_IMPOSSIBLE, o.plan().manualSteps().get(0).reason());
    }

    /** Water next to the ground around the block: a hole there would let it flow in, so nothing is dug. */
    @Test
    void neverDigsNextToWater() {
        Scene s = new Scene().player(-6, 0, 0);
        s.layers(0, 0, 0, "U");
        // a ring of water around the ground cell under the block: every cell within 2 blocks of the block is next to it or is it
        for (int x = -1; x <= 1; x++) for (int z = -1; z <= 1; z++) if (x != 0 || z != 0) s.world.put(new Pos(x, -1, z), 'W', Scene.WATER);
        Scene.Outcome o = s.run();
        assertTrue(o.validation().ok(), o.validation().errors().toString());
        assertEquals(0, count(o.plan(), StepType.BREAK_WORLD, null), "nothing dug next to water: " + o.plan().steps());
        assertEquals(ManualReason.ORIENTATION_IMPOSSIBLE, o.plan().manualSteps().get(0).reason());
    }

    /** Ground that is part of the schematic (a finished block of the build) is never dug: here every cell within 2 blocks of the block is one. */
    @Test
    void neverDigsACellOfTheSchematic() {
        Scene s = new Scene().player(-6, 0, 0);
        s.layers(0, 0, 0, "U");
        for (int x = -3; x <= 3; x++) for (int z = -3; z <= 3; z++) s.keep.add(new Pos(x, -1, z));
        Scene.Outcome o = s.run();
        assertTrue(o.validation().ok(), o.validation().errors().toString());
        assertEquals(0, count(o.plan(), StepType.BREAK_WORLD, null), "nothing dug in the schematic: " + o.plan().steps());
        assertEquals(ManualReason.ORIENTATION_IMPOSSIBLE, o.plan().manualSteps().get(0).reason());
    }

    // ------------------------------------------------------------------ the validator is a real referee: forged plans

    private static Scene.Outcome pitPlan() {
        Scene s = new Scene().player(-3, 0, 0);
        s.layers(0, 0, 0, "U");
        return Check.allPlaced(s);
    }

    private static PlanValidator.Result validate(Scene.Outcome o, List<PlanStep> steps) {
        return PlanValidator.validate(o.in(), new Plan(steps, o.plan().stats(), o.plan().log(), o.plan().startStand()));
    }

    @Test
    void aPitThatIsNotFilledAgainIsRejected() {
        Scene.Outcome o = pitPlan();
        List<PlanStep> steps = new ArrayList<>(o.plan().steps());
        int last = -1;
        for (int i = 0; i < steps.size(); i++) if (steps.get(i).type() == StepType.RESTORE) last = i;
        steps.remove(last);
        PlanValidator.Result v = validate(o, steps);
        assertFalse(v.ok());
        assertTrue(v.errors().stream().anyMatch(e -> e.contains("never restored")), v.errors().toString());
    }

    @Test
    void aRestoreThatPutsBackAnotherBlockIsRejected() {
        Scene.Outcome o = pitPlan();
        List<PlanStep> steps = new ArrayList<>(o.plan().steps());
        for (int i = 0; i < steps.size(); i++) {
            PlanStep s = steps.get(i);
            if (s.type() == StepType.RESTORE) {
                steps.set(i, new PlanStep(s.type(), s.pos(), s.stateId() + 1, s.phase(), s.stand(), s.px(), s.pz(), s.sneak(), s.jump(), s.neighbor(), s.face(), s.hx(), s.hy(), s.hz(),
                    s.reason(), s.note(), s.blockedBy(), s.breakKind()));
                break;
            }
        }
        PlanValidator.Result v = validate(o, steps);
        assertFalse(v.ok());
        assertTrue(v.errors().stream().anyMatch(e -> e.contains("another block")), v.errors().toString());
    }

    @Test
    void aRestoreOfACellNobodyDugIsRejected() {
        Scene.Outcome o = pitPlan();
        List<PlanStep> steps = new ArrayList<>(o.plan().steps());
        PlanStep r = steps.stream().filter(s -> s.type() == StepType.RESTORE).findFirst().orElseThrow();
        steps.add(steps.indexOf(r), new PlanStep(r.type(), new Pos(r.pos().x() + 5, r.pos().y(), r.pos().z()), r.stateId(), r.phase(), r.stand(), r.px(), r.pz(), r.sneak(), r.jump(),
            r.neighbor(), r.face(), r.hx(), r.hy(), r.hz(), r.reason(), r.note(), r.blockedBy(), r.breakKind()));
        PlanValidator.Result v = validate(o, steps);
        assertFalse(v.ok());
        assertTrue(v.errors().stream().anyMatch(e -> e.contains("no pit step opened")), v.errors().toString());
    }

    /** The plan is valid in its own world, and invalid in the same world with water beside the pit: the referee looks at the world, not at the planner. */
    @Test
    void theSamePlanIsRejectedWhenWaterIsNextToTheHole() {
        Scene.Outcome o = pitPlan();
        PlanStep dig = o.plan().steps().stream().filter(s -> s.type() == StepType.BREAK_WORLD && s.breakKind() == BreakKind.OPEN).findFirst().orElseThrow();
        Scene s = new Scene().player(-3, 0, 0);
        s.layers(0, 0, 0, "U");
        // water directly beside the first dug cell (a cell that is ground in the original world and not one of the cells the plan digs)
        Pos wet = null;
        List<Pos> dugCells = o.plan().steps().stream().filter(x -> x.type() == StepType.BREAK_WORLD).map(PlanStep::pos).toList();
        for (Face f : Face.HORIZONTAL) {
            Pos n = dig.pos().offset(f);
            if (!dugCells.contains(n) && n.y() < 0) wet = n;
        }
        assertTrue(wet != null);
        s.world.put(wet, 'W', Scene.WATER);
        PlanValidator.Result v = PlanValidator.validate(s.input(), o.plan());
        assertFalse(v.ok());
        assertTrue(v.errors().stream().anyMatch(e -> e.contains("flow into the hole") || e.contains("flow in")), v.errors().toString());
    }

    /** A pit dug in a cell that is not plain ground (an ore, a chest...) is rejected: it could not be put back. */
    @Test
    void groundThatIsNotPlainGroundIsNeverDug() {
        Scene.Outcome o = pitPlan();
        PlanStep dig = o.plan().steps().stream().filter(s -> s.type() == StepType.BREAK_WORLD && s.breakKind() == BreakKind.OPEN).findFirst().orElseThrow();
        Scene s = new Scene().player(-3, 0, 0);
        s.layers(0, 0, 0, "U");
        s.world.put(dig.pos(), 'o', BlockRules.solid().withTraits(Traits.CONDUCTOR)); // a cube, but not ground a pit may dig (no 'diggable')
        PlanValidator.Result v = PlanValidator.validate(s.input(), o.plan());
        assertFalse(v.ok());
        assertTrue(v.errors().stream().anyMatch(e -> e.contains("not plain ground")), v.errors().toString());
    }
}
