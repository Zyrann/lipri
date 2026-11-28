package com.smartbuilder.planner;

import com.smartbuilder.planner.Plan.ManualReason;
import com.smartbuilder.planner.Plan.PlanStep;
import com.smartbuilder.planner.Plan.StepType;
import com.smartbuilder.planner.validate.PlanValidator;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Stage 5, CLAUDE.md task 4 at the PLANNER level ({@link FluidFlowTest} proves the flow rules on their own, {@code RealBrewerTest} the
 * real machine): a fluid whose flow would escape is refused (MANUAL, FLUID_ESCAPE) and everything else is still built; a fluid that is
 * sealed IN THE FINISHED STRUCTURE is placed, however early it is first looked at. Every case also goes through the independent
 * validator, which re-simulates each refusal in its own end-of-plan world.
 *
 * <p>Each scene is a 3x3 patch at (1, 0, 1) on flat ground: {@code #} a wall, {@code H} a water source, {@code L} a waterlogged bottom
 * slab, {@code T} a floor torch, {@code K} a chest-like block (a partial shape water can never flow into). LESSONS.md S5-6 / S5-7 for
 * the bugs these guard against.
 */
class FluidGuardPlannerTest {
    private static final BlockRules WATERLOGGED_SLAB = BlockRules.bottomSlab().withPhase(Phase.FLUIDS)
        .withTraits(Traits.NONE.withOutline(Outline.of(0, 0, 0, 1, 0.5, 1)).withWater(true, true));
    /** A chest: interactive, a shape inset 1 px on every side (no face is full), not waterloggable - vanilla water can never flow into it. */
    private static final BlockRules CHEST = BlockRules.solid().withPhase(Phase.COMPONENTS).withInteractive(true)
        .withTraits(Traits.NONE.withOutline(Outline.of(0.0625, 0, 0.0625, 0.9375, 0.875, 0.9375)).withContainer(true));

    private static final Pos CENTER = new Pos(2, 0, 2);

    private static Scene patch(String layer) {
        return new Scene().def('H', Scene.WATER).def('L', WATERLOGGED_SLAB).def('K', CHEST).layers(1, 0, 1, layer);
    }

    private static int indexOfPlace(Scene.Outcome o, Pos p) {
        List<PlanStep> steps = o.plan().steps();
        for (int i = 0; i < steps.size(); i++) if (steps.get(i).type() == StepType.PLACE && steps.get(i).pos().equals(p)) return i;
        return -1;
    }

    private static void assertSane(Scene.Outcome o) {
        assertTrue(o.validation().ok(), () -> o.validation().errors() + "\n" + o.plan().log());
        // LESSONS.md S5-7: the second-chance pass once looped on a refused fluid until the planner's whole time budget was gone (515,000
        // steps for 61 blocks); a real plan of a 3x3 patch is a few dozen steps at most
        assertTrue(o.plan().steps().size() < 200, "steps: " + o.plan().steps().size());
        assertTrue(o.plan().stats().planningMillis() < 10_000, "planning took " + o.plan().stats().planningMillis() + " ms");
    }

    private static PlanStep theOnlyManual(Scene.Outcome o) {
        assertEquals(1, o.plan().manualSteps().size(), o.plan().manualSteps().toString());
        return o.plan().manualSteps().get(0);
    }

    // ---------------------------------------------------------------------------------------------------------- sealed: placed

    /**
     * The water is asked about long before its walls exist (it is a candidate from the first scan); judged against the half-built grid it
     * would be refused for walls the plan is about to build (LESSONS.md S5-7) - judged against the finished structure it is placed, last.
     */
    @Test
    void aSourceInsideAClosedBasinIsPlacedAfterItsWalls() {
        Scene.Outcome o = patch(".#.\n#H#\n.#.").run();
        assertSane(o);
        assertEquals(0, o.plan().manualSteps().size(), o.plan().manualSteps().toString());
        assertEquals(5, o.placed());
        int source = indexOfPlace(o, CENTER);
        assertTrue(source >= 0);
        for (Pos wall : new Pos[]{new Pos(2, 0, 1), new Pos(1, 0, 2), new Pos(3, 0, 2), new Pos(2, 0, 3)}) {
            assertTrue(indexOfPlace(o, wall) < source, "the wall " + wall + " comes before the water");
        }
    }

    @Test
    void aWaterloggedSlabInsideAClosedBasinIsPlaced() {
        Scene.Outcome o = patch(".#.\n#L#\n.#.").run();
        assertSane(o);
        assertEquals(0, o.plan().manualSteps().size(), o.plan().manualSteps().toString());
        assertEquals(5, o.placed());
    }

    /** A chest's own faces are not full, but water can never flow into a chest cell: a false "escape" here refused a perfectly safe slab. */
    @Test
    void aWaterloggedSlabNextToAChestIsNotRefusedForWaterThatCanNeverEnterIt() {
        Scene.Outcome o = patch(".#.\n#LK\n.#.").run();
        assertSane(o);
        assertEquals(0, o.plan().manualSteps().size(), o.plan().manualSteps().toString());
        assertEquals(5, o.placed());
    }

    /**
     * LESSONS.md S5-15, found by the in-game waterlogged scenario: the executor fills a waterlogged block the moment it places it, so its water is
     * released THEN - placed before its walls (the inside-out order does exactly that: the four walls "enclose" the slab, so it sorts first) the
     * water runs over the site however sealed the finished build is. Even if a block of the FLUIDS kind is (wrongly) in an earlier phase, it must
     * wait until the walls that hold its water are built.
     */
    @Test
    void aWaterloggedBlockInTheStructurePhaseStillWaitsForItsWalls() {
        Scene s = new Scene().def('H', Scene.WATER.withPhase(Phase.STRUCTURE))
            .def('L', WATERLOGGED_SLAB.withPhase(Phase.STRUCTURE)).def('K', CHEST).layers(1, 0, 1, ".#.\n#L#\n.#.");
        Scene.Outcome o = s.run();
        assertSane(o);
        assertEquals(0, o.plan().manualSteps().size(), o.plan().manualSteps().toString());
        int slab = indexOfPlace(o, CENTER);
        assertTrue(slab >= 0);
        for (Pos wall : new Pos[]{new Pos(2, 0, 1), new Pos(1, 0, 2), new Pos(3, 0, 2), new Pos(2, 0, 3)}) {
            assertTrue(indexOfPlace(o, wall) < slab, "the wall " + wall + " must be built before the waterlogged slab that its walls hold in");
        }
        Scene src = new Scene().def('H', Scene.WATER.withPhase(Phase.STRUCTURE)).layers(1, 0, 1, ".#.\n#H#\n.#.");
        Scene.Outcome o2 = src.run();
        assertSane(o2);
        int source = indexOfPlace(o2, CENTER);
        for (Pos wall : new Pos[]{new Pos(2, 0, 1), new Pos(1, 0, 2), new Pos(3, 0, 2), new Pos(2, 0, 3)}) {
            assertTrue(indexOfPlace(o2, wall) < source, "the wall " + wall + " must be built before the water source");
        }
    }

    // ---------------------------------------------------------------------------------------------------------- open: refused

    @Test
    void anOpenSourceIsRefusedReportedAndTheRestIsStillBuilt() {
        Scene.Outcome o = patch(".#.\n#H.\n.#.").run();
        assertSane(o);
        PlanStep refused = theOnlyManual(o);
        assertEquals(ManualReason.FLUID_ESCAPE, refused.reason());
        assertEquals(CENTER, refused.pos());
        assertTrue(refused.note().contains("outside the schematic box"), refused.note());
        assertEquals(3, o.placed(), "the three walls are built; the water is not, and never counts as done");
        assertEquals(-1, indexOfPlace(o, CENTER), "the refused water was never placed");
    }

    /** The owner's lever: the flow reaches a cell the schematic DOES use (a torch here) - reported as inside the schematic box. */
    @Test
    void aLeakThatReachesABuiltBlockIsReportedAsInsideTheSchematicBox() {
        Scene.Outcome o = patch(".#.\n#HT\n.#.").run();
        assertSane(o);
        PlanStep refused = theOnlyManual(o);
        assertEquals(ManualReason.FLUID_ESCAPE, refused.reason());
        assertTrue(refused.note().contains("3,0,2 (inside the schematic box)"), refused.note());
        assertEquals(4, o.placed(), "three walls and the torch");
    }

    @Test
    void aWaterloggedSlabWithAnOpenSideIsRefusedNotPlacedDry() {
        Scene.Outcome o = patch(".#.\n#L.\n.#.").run();
        assertSane(o);
        PlanStep refused = theOnlyManual(o);
        assertEquals(ManualReason.FLUID_ESCAPE, refused.reason());
        assertEquals(CENTER, refused.pos());
        assertEquals(3, o.placed());
    }

    // ---------------------------------------------------------------------------------------------------------- the referee

    /** The independent validator is only worth having if it can say no: a plan that refuses a perfectly sealed source must NOT validate. */
    @Test
    void theValidatorRejectsARefusalOfAFluidThatWouldNotEscape() {
        Scene.Outcome ok = patch(".#.\n#H#\n.#.").run();
        List<PlanStep> steps = new ArrayList<>(ok.plan().steps());
        PlanStep place = steps.stream().filter(s -> s.type() == StepType.PLACE && s.pos().equals(CENTER)).findFirst().orElseThrow();
        steps.set(steps.indexOf(place), PlanStep.manual(CENTER, place.stateId(), place.phase(), ManualReason.FLUID_ESCAPE, "water would escape to: nowhere (a false claim)"));
        Plan forged = new Plan(steps, ok.plan().stats(), ok.plan().log(), ok.plan().startStand());
        PlanValidator.Result v = PlanValidator.validate(ok.in(), forged);
        assertFalse(v.ok(), "a refusal of a fluid that is sealed in the finished structure must be caught");
        assertTrue(v.errors().stream().anyMatch(e -> e.contains("MANUAL(FLUID_ESCAPE)") && e.contains("not justified")), v.errors().toString());
    }

    // ---------------------------------------------------------------------------------------------------------- the oracle itself

    /**
     * LESSONS.md S5-7: the flood-fill is the expensive part, and a fluid target is asked about by four different commit paths, some of
     * them many times over. The answer is cached INSIDE the oracle, so no caller can forget to (the first version cached it only where the
     * scan happened to queue it, and re-ran it ~100,000 times on the real brewer).
     */
    @Test
    void theOracleAnswersFromItsCacheAfterTheFirstSimulation() {
        Planner p = new Planner(patch(".#.\n#H.\n.#.").input());
        p.plan();
        int center = p.g.idx(CENTER);
        String first = p.fluidEscapeNote(center);
        assertNotNull(first);
        assertSame(first, p.fluidEscapeNote(center));

        Planner sealed = new Planner(patch(".#.\n#H#\n.#.").input());
        sealed.plan();
        assertEquals(null, sealed.fluidEscapeNote(sealed.g.idx(CENTER)));
    }
}
