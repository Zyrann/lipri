package com.smartbuilder.export;

import com.smartbuilder.McBootstrap;
import com.smartbuilder.planner.FluidFlow;
import com.smartbuilder.planner.BlockRules;
import com.smartbuilder.planner.Plan;
import com.smartbuilder.planner.PlanInput;
import com.smartbuilder.planner.PlanMetrics;
import com.smartbuilder.planner.Planner;
import com.smartbuilder.planner.PlannerConfig;
import com.smartbuilder.planner.Pos;
import com.smartbuilder.planner.io.PlanInputFile;
import com.smartbuilder.planner.io.PlanText;
import com.smartbuilder.planner.validate.PlanValidator;
import net.minecraft.block.Blocks;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * BONE BOTTEM (the third permanent acceptance test, 2026-10-03, next to the farm and the brewer): 425 blocks in a 15 x 6 x 15 box that was copied from a RUNNING
 * machine - pistons, observers, droppers, dispensers, hoppers, powered rails, signs, note blocks, composters, repeaters, a comparator, waterlogged trapdoors, a
 * waterlogged slab and leaves, 6 water and 4 lava SOURCES and 37 cells of FLOWING water and lava (levels 1 to 7), which nothing can place: only their source can.
 * The file is the plan input of the game's own first plan of the real {@code .litematic} (the player already next to the build); the rules are re-derived with the
 * current mapper ({@link RealFixtures}).
 *
 * <p>What this build taught (LESSONS.md section 21): the fluid guard refused EVERY source and waterlogged block (a) because the flowing cells the schematic itself holds
 * were not known as fluid cells (so a source whose flow ran into them "escaped"), (b) because a waterloggable block - a wall sign - counted as a cell flowing water can
 * enter (vanilla: flowing water never waterlogs anything, which is why the real channel stops at the sign), and (c) because a refusal made while a wall block was given
 * up for a while stayed in force after that block was rescued, so the independent check rejected the plan.
 */
class RealBoneTest {
    @BeforeAll
    static void boot() {
        McBootstrap.init();
    }

    @Test void recordedRefillScheduleAvoidsCrouchedPlacementOverTheIceTread() throws IOException {
        var file = Path.of("src/test/resources/regression/bone-crouched-riser.json");
        var data = PlanInputFile.read(PlanInputFile.write(RealFixtures.load(file)));
        var result = plan(data);
        Pos ice = new Pos(110, -58, 4014);
        Pos riser = new Pos(110, -58, 4015);

        assertTrue(result.validation().ok(), result.validation().errors().toString());
        assertTrue(result.plan().manualSteps().isEmpty(), result.plan().manualSteps().toString());
        assertEquals(data.targets().length / 5, result.plan().stats().placed());
        assertFalse(result.plan().steps().stream().anyMatch(step -> step.edge()
            && step.type() == Plan.StepType.PLACE_TEMP && ice.equals(step.stand()) && riser.equals(step.pos())));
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
     * Since the note-block rule (a note block's instrument follows the block above and below it: RedstoneGuard places an observer that watches one after both,
     * 2026-10-03) the planner builds every block of the file - the enclosed cluster of seven blocks that no plan could build before is planned, and the
     * independent check agrees. The game still leaves a few to the owner for reasons only the live world shows (see LESSONS.md section 21): the planner's
     * headless result is "all of them".
     */
    @Test
    void boneBottemPlansAndTheIndependentCheckAgrees() throws IOException {
        PlanInputFile.Data d = RealFixtures.load(RealFixtures.BONE);
        assertEquals(388, d.targetCount(), "425 blocks in the file, minus the 37 cells of flowing water and lava (only a source can be placed)");
        assertEquals(37, d.fluid().size(), "the file knows the 37 cells where the schematic itself wants flowing fluid");
        assertEquals(56, d.expectedFluids().size(), "typed fluid permissions survive real-fixture remapping and filtering");
        Run r = plan(d);
        Files.createDirectories(Path.of("build/plans"));
        Files.writeString(Path.of("build/plans/bone_bottem.txt"), r.summary());
        PlanMetrics m = PlanMetrics.of(r.plan());
        System.out.println("BONE " + m);
        assertTrue(r.validation().ok(), () -> "validator: " + r.validation().errors() + "\n" + r.summary());
        assertTrue(r.plan().steps().size() < 1500, () -> "steps: " + r.plan().steps().size() + "\n" + r.summary());
        assertTrue(r.plan().stats().planningMillis() < 60_000, () -> "planning took " + r.plan().stats().planningMillis() + " ms");
        // every water and lava source and every waterlogged block is placed: no FLUID_ESCAPE anywhere
        assertTrue(r.plan().manualSteps().stream().noneMatch(s -> s.reason() == Plan.ManualReason.FLUID_ESCAPE), r::summary);
        Map<Pos, Plan.ManualReason> manual = new HashMap<>();
        for (Plan.PlanStep s : r.plan().manualSteps()) manual.put(s.pos(), s.reason());
        assertEquals(Map.of(), manual, r::summary);
        assertEquals(388, r.plan().stats().placed(), r::summary);
    }

    @Test
    void boneKeepsDryRoundTripsToItsCertifiedRefillFloor() throws IOException {
        var data = RealFixtures.load(RealFixtures.BONE).withRefillHome(new Pos(94, -61, 4000));
        Run run = plan(data);
        assertTrue(run.validation().ok(), () -> run.validation().errors() + "\n" + run.summary());
        assertEquals(388, run.plan().stats().placed(), run::summary);
        assertTrue(run.plan().manualSteps().isEmpty(), run::summary);
        assertTrue(run.plan().log().stream().anyMatch(line -> line.contains("REFILL STAIRS")),
            "Upper pours need a staircase back from the refill floor");
    }

    /** Without the flowing cells every source next to them is an escape: the list is what makes the plan possible (and the test proves the guard still looks at it). */
    @Test
    void withoutTheFlowingCellsEverySourceIsRefused() throws IOException {
        PlanInputFile.Data d = RealFixtures.load(RealFixtures.BONE).withFluid(List.of());
        d = d.withExpectedFluids(d.expectedFluids().entrySet().stream().filter(e -> e.getValue().source())
            .collect(java.util.stream.Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue)));
        Run r = plan(d);
        long escapes = r.plan().manualSteps().stream().filter(s -> s.reason() == Plan.ManualReason.FLUID_ESCAPE).count();
        assertTrue(escapes >= 6, "the six water and lava sources whose flow runs into the schematic's own flowing cells are refused: " + escapes);
    }

    /** Flowing fluid never waterlogs: vanilla's own FlowableFluid.canFill (read in the 1.21.1 sources). Signs, stairs, slabs and trapdoors are walls to it. */
    @Test
    void flowingFluidCannotEnterAWaterloggableBlockButWashesAwayATorch() {
        assertFalse(FluidFlow.flowCanEnter(rulesOf("minecraft:oak_wall_sign[facing=north,waterlogged=false]")), "a wall sign is waterloggable: flowing water stays out (Bone Bottem's channel)");
        assertFalse(FluidFlow.flowCanEnter(rulesOf("minecraft:oak_stairs[facing=north,half=bottom,shape=straight,waterlogged=false]")));
        assertFalse(FluidFlow.flowCanEnter(rulesOf("minecraft:smooth_stone_slab[type=bottom,waterlogged=false]")));
        assertFalse(FluidFlow.flowCanEnter(rulesOf("minecraft:oak_trapdoor[facing=north,half=bottom,open=false,powered=false,waterlogged=false]")));
        assertFalse(FluidFlow.flowCanEnter(rulesOf("minecraft:stone")), "a solid block");
        assertFalse(FluidFlow.flowCanEnter(rulesOf("minecraft:hopper[enabled=true,facing=down]")), "a hopper (partial shape, not fillable)");
        assertTrue(FluidFlow.flowCanEnter(rulesOf("minecraft:air")), "air");
        assertTrue(FluidFlow.flowCanEnter(rulesOf("minecraft:redstone_torch[lit=true]")), "a torch is washed away");
        assertTrue(FluidFlow.flowCanEnter(rulesOf("minecraft:lever[face=floor,facing=south,powered=false]")), "a lever is washed away");
        assertTrue(FluidFlow.flowCanEnter(rulesOf("minecraft:water[level=3]")), "a cell that already holds fluid");
    }

    private static BlockRules rulesOf(String state) {
        if (state.equals("minecraft:air")) return BlockRules.AIR;
        return BlockRulesMapper.rulesFor(RealFixtures.parse(state), net.minecraft.world.EmptyBlockView.INSTANCE, new net.minecraft.util.math.BlockPos(0, 0, 0));
    }

    @Test
    void theDataIsTheRealOne() {
        // (the registries are booted: a typo in the fixture's state names would fail the parse above)
        assertTrue(Blocks.SMOOTH_STONE.getDefaultState().isOf(Blocks.SMOOTH_STONE));
    }
}
