package com.smartbuilder.planner;

import com.smartbuilder.planner.Plan.ManualReason;
import com.smartbuilder.planner.Plan.PlanStep;
import com.smartbuilder.planner.Plan.StepType;
import com.smartbuilder.planner.validate.PlanValidator;
import org.junit.jupiter.api.Test;

import java.util.EnumSet;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The validator must REJECT illegal plans. Each test hand-builds a plan with exactly one kind of illegal step and checks
 * that the independent referee names the problem. (A validator that accepts everything would make every other test worthless.)
 */
class ValidatorTest {
    private static final Pos ORIGIN = new Pos(0, 0, 0);

    private static Plan plan(PlanStep... steps) {
        return new Plan(List.of(steps), new Plan.Stats(steps.length, 0, 0, 0, 0, 0, 0, 0), List.of(), null);
    }

    /** PLACE the block at pos, standing on floor cell {@code stand}, clicking {@code neighbor}'s face {@code face} at hit point h. */
    private static PlanStep place(Pos pos, int state, Pos stand, Pos neighbor, Face face, double hx, double hy, double hz) {
        return new PlanStep(StepType.PLACE, pos, state, Phase.STRUCTURE, stand, false, false, neighbor, face, hx, hy, hz, null, "");
    }

    /** The one legal step of the baseline scene: solid block at 0,0,0 placed from the ground at -1,-1,0 against the ground below it. */
    private static PlanStep goodStep() {
        return place(ORIGIN, '#', new Pos(-1, -1, 0), new Pos(0, -1, 0), Face.UP, 0.5, 0.0, 0.5);
    }

    private static Scene base() {
        return new Scene().layers("#");
    }

    private static void rejects(Scene s, Plan p, String... keywords) {
        PlanValidator.Result r = PlanValidator.validate(s.input(), p);
        assertFalse(r.ok(), "the validator accepted an illegal plan");
        String all = String.join(" | ", r.errors()).toLowerCase();
        for (String k : keywords) assertTrue(all.contains(k.toLowerCase()), "expected the error to mention '" + k + "' but got: " + all);
    }

    @Test
    void baselineIsAccepted() {
        Scene s = base();
        PlanValidator.Result r = PlanValidator.validate(s.input(), plan(goodStep()));
        assertTrue(r.ok(), r.errors().toString());
    }

    @Test
    void reachExceeded() {
        Scene s = base();
        rejects(s, plan(place(ORIGIN, '#', new Pos(-6, -1, 0), new Pos(0, -1, 0), Face.UP, 0.5, 0.0, 0.5)), "reach");
    }

    @Test
    void noLineOfSight() {
        Scene s = base();
        s.layers(-1, 0, 0, "w", "w"); // a two-high wall directly between the stand and the block
        rejects(s, plan(place(ORIGIN, '#', new Pos(-2, -1, 0), new Pos(0, -1, 0), Face.UP, 0.5, 0.0, 0.5)), "line of sight");
    }

    @Test
    void clickedNeighbourIsNotThere() {
        Scene s = base();
        rejects(s, plan(place(ORIGIN, '#', new Pos(-1, -1, 0), new Pos(0, 0, 1), Face.NORTH, 0.5, 0.5, 1.0)), "neighbour");
    }

    @Test
    void wrongFaceForTheState() {
        Scene s = new Scene().layers("T");
        s.layers(1, 0, 0, "w"); // a wall to the east: a floor torch may only be clicked on the block BELOW it
        rejects(s, plan(place(ORIGIN, 'T', new Pos(-1, -1, 0), new Pos(1, 0, 0), Face.WEST, 1.0, 0.5, 0.5)), "wrong face");
    }

    @Test
    void placedBlockOverlapsThePlayer() {
        Scene s = base();
        s.layers(1, 0, 0, "w");
        rejects(s, plan(place(ORIGIN, '#', new Pos(0, -1, 0), new Pos(1, 0, 0), Face.WEST, 1.0, 0.5, 0.5)), "hitbox");
    }

    @Test
    void gravityBlockWithoutSupport() {
        Scene s = new Scene().layers(0, 1, 0, "g"); // sand at 0,1,0 with air below it
        s.layers(1, 1, 0, "w");
        rejects(s, plan(place(new Pos(0, 1, 0), 'g', new Pos(-1, -1, 0), new Pos(1, 1, 0), Face.WEST, 1.0, 1.5, 0.5)), "gravity");
    }

    @Test
    void attachedBlockBeforeItsAttachment() {
        BlockRules attached = new BlockRules(false, 0, true, false, false, Face.WEST, null, null, Phase.COMPONENTS, HitHalf.ANY, null, null, false);
        Scene s = new Scene().def('a', attached).layers("#a"); // the block at 1,0,0 must hang on 0,0,0, which does not exist yet
        rejects(s, plan(place(new Pos(1, 0, 0), 'a', new Pos(1, -1, -1), new Pos(1, -1, 0), Face.UP, 1.5, 0.0, 0.5)), "attach");
    }

    @Test
    void temporaryBlockLeftBehind() {
        Scene s = base();
        PlanStep temp = new PlanStep(StepType.PLACE_TEMP, new Pos(5, 0, 5), -1, Phase.STRUCTURE, new Pos(4, -1, 5), false, false,
            new Pos(5, -1, 5), Face.UP, 5.5, 0.0, 5.5, null, "");
        rejects(s, plan(temp, goodStep()), "temporary block is still");
    }

    @Test
    void temporaryBlockOnATargetCell() {
        Scene s = base();
        PlanStep temp = new PlanStep(StepType.PLACE_TEMP, ORIGIN, -1, Phase.STRUCTURE, new Pos(-1, -1, 0), false, false,
            new Pos(0, -1, 0), Face.UP, 0.5, 0.0, 0.5, null, "");
        // (Stage 6: a temporary block may stand in a cell of the build for a while - a helper for a hopper that faces another hopper - but a
        // temporary block that is still there at the end is an error, and so is a block placed into a cell that is not empty)
        rejects(s, plan(temp), "temporary block");
    }

    @Test
    void standNotReachableOnFoot() {
        Scene s = base();
        s.layers(-1, 0, 0, "w", "w", "w", "w", "w"); // a 5-high tower: nobody can walk onto it
        rejects(s, plan(place(ORIGIN, '#', new Pos(-1, 4, 0), new Pos(-1, 4, 0), Face.EAST, 0.0, 0.0, 0.0)), "reachable");
    }

    @Test
    void worldDiffersAtTheEnd() {
        Scene s = base();
        rejects(s, plan(), "differs");
    }

    @Test
    void wrongStatePlaced() {
        Scene s = base();
        PlanStep wrong = place(ORIGIN, 'X', new Pos(-1, -1, 0), new Pos(0, -1, 0), Face.UP, 0.5, 0.0, 0.5);
        rejects(s, plan(wrong), "wrong state");
    }

    @Test
    void manualStepForABlockThatCouldStillBePlaced() {
        Scene s = base();
        PlanStep giveUp = PlanStep.manual(ORIGIN, '#', Phase.STRUCTURE, ManualReason.UNREACHABLE, "gave up too early");
        rejects(s, plan(giveUp), "not justified");
    }

    @Test
    void placingIntoAnOccupiedCell() {
        Scene s = base();
        s.layers(0, 0, 0, "w"); // terrain already has a different block there
        PlanValidator.Result r = PlanValidator.validate(s.input(), plan(goodStep()));
        assertFalse(r.ok());
    }

    @Test
    void facingBlockPlacedFromTheWrongViewDirection() {
        Scene s = new Scene().layers("P"); // must be placed LOOKING WEST; here the player looks east/down
        rejects(s, plan(place(ORIGIN, 'P', new Pos(-1, -1, 0), new Pos(0, -1, 0), Face.UP, 0.5, 0.0, 0.5)), "look");
    }

    @Test
    void interactiveNeighbourNeedsSneaking() {
        BlockRules chest = BlockRules.solid().withInteractive(true);
        Scene s = new Scene().def('c', chest).layers("#");
        s.world.put(new Pos(1, 0, 0), 'c', chest);
        rejects(s, plan(place(ORIGIN, '#', new Pos(-1, -1, 0), new Pos(1, 0, 0), Face.WEST, 1.0, 0.5, 0.5)), "sneak");
    }

    @Test
    void topSlabHitInTheBottomHalf() {
        BlockRules top = BlockRules.topSlab().withAllowedClickFaces(EnumSet.noneOf(Face.class));
        Scene s = new Scene().layers("=");
        s.world.put(new Pos(1, 0, 0), 'w', BlockRules.solid());
        rejects(s, plan(place(ORIGIN, '=', new Pos(-1, -1, 0), new Pos(1, 0, 0), Face.WEST, 1.0, 0.25, 0.5)), "top half");
    }

    @Test
    void wrongHorizontalFacingIsRejectedAndRightOneAccepted() {
        // the step looks EAST (stand west of the block, aim at the ground under it)
        Scene wrong = new Scene();
        wrong.def('S', BlockRules.solid().withRequiredYaw(Face.WEST));
        wrong.layers("S");
        rejects(wrong, plan(place(ORIGIN, 'S', new Pos(-1, -1, 0), new Pos(0, -1, 0), Face.UP, 0.5, 0.0, 0.5)), "face", "WEST");
        Scene right = new Scene();
        right.def('S', BlockRules.solid().withRequiredYaw(Face.EAST));
        right.layers("S");
        PlanValidator.Result r = PlanValidator.validate(right.input(), plan(place(ORIGIN, 'S', new Pos(-1, -1, 0), new Pos(0, -1, 0), Face.UP, 0.5, 0.0, 0.5)));
        assertTrue(r.ok(), r.errors().toString());
    }
}
