package com.smartbuilder.export;

import com.smartbuilder.McBootstrap;
import com.smartbuilder.planner.Plan;
import com.smartbuilder.planner.PlanInput;
import com.smartbuilder.planner.PlanMetrics;
import com.smartbuilder.planner.Planner;
import com.smartbuilder.planner.PlannerConfig;
import com.smartbuilder.planner.io.PlanInputFile;
import com.smartbuilder.planner.io.PlanText;
import com.smartbuilder.planner.validate.PlanValidator;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The NEW AUTO BREWER (permanent acceptance test next to the farm, see CLAUDE.md): 63 blocks in a 2 x 6 x 7 box packed with hoppers
 * that point every way, droppers, observers, comparators, repeaters, wall and floor torches, a barrel, a lever, a double chest, a
 * brewing stand and a waterlogged trapdoor. The file is the real {@code /sb export} of the Litematica placement; the rules are
 * re-derived with the current mapper ({@link RealFixtures}).
 *
 * <p>The light block on top cannot be made in survival: the built-in survival-illegal filter (Stage 5, {@code IllegalBlocks}) leaves it out
 * before anything is planned, so {@link RealFixtures#load} drops it too: 62 targets. The waterlogged trapdoor's water is the fluids' job.
 */
class RealBrewerTest {
    @BeforeAll
    static void boot() {
        McBootstrap.init();
    }

    private record Run(PlanInputFile.Data data, Plan plan, PlanValidator.Result validation) {
        String summary() {
            return PlanText.summary(data.name(), "", plan, validation, data::stateName);
        }
    }

    private static Run plan(PlanInputFile.Data d) {
        PlanInput in = d.toPlanInput(PlannerConfig.defaults().withMaxMillis(120_000));
        Plan plan = new Planner(in).plan();
        return new Run(d, plan, PlanValidator.validate(in, plan));
    }

    /**
     * LESSONS.md S5-7: this test once PASSED (placed = 61, validator OK, one manual) on a plan of 514,940 steps that only ended because the
     * planner's 120 s budget ran out - nothing asserted how the plan got there. A real plan of these 62 blocks is about a hundred steps
     * and well under a second; these bounds are generous (an order of magnitude) and still catch that whole class of failure.
     */
    private static void assertNotARunaway(Run r) {
        assertTrue(r.plan().steps().size() < 1500, () -> "steps: " + r.plan().steps().size() + "\n" + r.summary());
        assertTrue(r.plan().stats().planningMillis() < 30_000, () -> "planning took " + r.plan().stats().planningMillis() + " ms");
    }

    @Test
    void theBrewerPlansCompletelyAndTheIndependentCheckAgrees() throws IOException {
        PlanInputFile.Data d = withPlayerAt(RealFixtures.load(RealFixtures.BREWER), 95, -60, 707);
        assertEquals(62, d.targetCount(), "63 blocks in the file, minus the light block that the built-in survival-illegal filter leaves out");
        Run r = plan(d);
        Files.createDirectories(Path.of("build/plans"));
        Files.writeString(Path.of("build/plans/new_auto_brewer.txt"), r.summary());
        PlanMetrics m = PlanMetrics.of(r.plan());
        System.out.println("BREWER " + m);
        assertTrue(r.validation().ok(), () -> "validator: " + r.validation().errors() + "\n" + r.summary());
        assertNotARunaway(r);
        // CLAUDE.md task 4 (LESSONS.md S5-5/S5-6): this fixture's own captured world has nothing east of the whole machine (the
        // .litematic capture's box does not include whatever encloses that side in the owner's real base) - the trapdoor's water
        // would leak there and flood a lever four blocks away. Without a confirmed seal the water stays MANUAL;
        // final power and its dependent chain also wait for that missing fluid. The confirmed-seal test below still builds all targets.
        assertEquals(6, r.plan().manualSteps().size(), r::summary);
        Plan.PlanStep escape = r.plan().manualSteps().stream().filter(step -> step.reason() == Plan.ManualReason.FLUID_ESCAPE).findFirst().orElseThrow();
        assertEquals(Plan.ManualReason.FLUID_ESCAPE, escape.reason(), r::summary);
        assertEquals(new com.smartbuilder.planner.Pos(101, -56, 705), escape.pos(), r::summary);
        assertEquals(56, r.plan().stats().placed(), r::summary);
        // the report names the exact escape cells and says which are inside the schematic's box: the flow reaches the air cells inside the
        // machine (below the hopper, along the floor towards the lever) as well as the open column east of it
        assertTrue(escape.note().startsWith("water would escape to: "), escape.note());
        assertTrue(escape.note().contains("(inside the schematic box)"), escape.note());
        assertTrue(r.plan().steps().stream().noneMatch(s -> s.type() == Plan.StepType.PLACE && s.pos().equals(escape.pos())),
            "the refused block (and so its water, which is what flooded the owner's lever) is never placed");
    }

    /**
     * The export was written with the player 21 blocks away from the build (outside the copied part of the world); the session walks him
     * next to the build before it plans, so the tests start him where the game's plan started (95, -60, 707).
     */
    private static PlanInputFile.Data withPlayerAt(PlanInputFile.Data base, int x, int y, int z) {
        return new PlanInputFile.Data(base.name(), new com.smartbuilder.planner.Pos(x, y, z), base.states(), base.rules(), base.targets(), base.world(), base.temps(),
            base.breakVetoes(), base.clear(), base.clearable(), base.keep(), base.fluid(), base.expectedFluids(), base.refillHome());
    }

    @Test
    void confirmedOutsideSealPlansEveryBrewerBlockAndIndependentReplayAcceptsIt() throws IOException {
        var d = withPlayerAt(RealFixtures.load(RealFixtures.BREWER), 95, -60, 707);
        var bounds = new com.smartbuilder.planner.FluidSealProposal.Box(new com.smartbuilder.planner.Pos(100, -60, 700),
            new com.smartbuilder.planner.Pos(101, -55, 706));
        var proposal = com.smartbuilder.planner.FluidSealProposal.find(d.toPlanInput(PlannerConfig.defaults()), bounds);
        assertTrue(proposal.safe(), proposal.refusal());
        assertEquals(java.util.List.of(new com.smartbuilder.planner.Pos(102, -56, 705)), proposal.seals());
        d = d.withAdditionalTargets(proposal.seals(), "minecraft:stone", com.smartbuilder.planner.BlockRules.solid());
        var result = plan(d);
        assertNotARunaway(result);
        assertTrue(result.validation().ok(), result::summary);
        assertTrue(result.plan().manualSteps().isEmpty(), result::summary);
        assertEquals(63, result.plan().stats().placed(), "62 schematic blocks plus its confirmed permanent seal");
    }

    @Test
    void theBrewerAlsoPlansFromOtherStartingPlaces() throws IOException {
        // the same build with the player standing somewhere else: the plan must not depend on where he starts
        PlanInputFile.Data base = RealFixtures.load(RealFixtures.BREWER);
        for (int[] start : new int[][]{{103, -60, 697}, {101, -60, 708}, {99, -60, 706}}) {
            PlanInputFile.Data d = withPlayerAt(base, start[0], start[1], start[2]);
            Run r = plan(d);
            assertTrue(r.validation().ok(), () -> "validator: " + r.validation().errors() + "\n" + r.summary());
            assertNotARunaway(r);
            // Same open side: the fluid and held power chain remain manual until a seal is confirmed.
            assertEquals(6, r.plan().manualSteps().size(), r::summary);
            assertEquals(1, r.plan().manualSteps().stream().filter(step -> step.reason() == Plan.ManualReason.FLUID_ESCAPE).count(), r::summary);
        }
    }
}
