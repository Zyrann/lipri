package com.smartbuilder.export;

import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.smartbuilder.McBootstrap;
import com.smartbuilder.planner.BlockRules;
import com.smartbuilder.planner.Plan;
import com.smartbuilder.planner.Plan.ManualReason;
import com.smartbuilder.planner.PlanInput;
import com.smartbuilder.planner.Planner;
import com.smartbuilder.planner.PlannerConfig;
import com.smartbuilder.planner.Pos;
import com.smartbuilder.planner.io.PlanInputFile;
import com.smartbuilder.planner.io.PlanText;
import com.smartbuilder.planner.validate.PlanValidator;
import net.minecraft.block.BlockState;
import net.minecraft.command.argument.BlockArgumentParser;
import net.minecraft.registry.Registries;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The owner's first real schematic (iron farm, exported with /sb export) as a regression suite. The block states come from the
 * file; the rules are re-derived from them with the CURRENT {@link BlockRulesMapper}, exactly as a fresh /sb export would (the
 * file itself was written before the observer rule was corrected). Floating variants shift the TARGETS (not the terrain) up.
 */
class RealFarmTest {
    private static final Path FIXTURE = Path.of("src/test/resources/real/farm_grounded.json");

    @BeforeAll
    static void boot() {
        McBootstrap.init();
    }

    /** The fixture with every cell's rules re-mapped from the real block state at its place, and the targets moved up by {@code shift}. */
    static PlanInputFile.Data load(int shift) throws IOException {
        PlanInputFile.Data d = PlanInputFile.read(Files.readString(FIXTURE));
        int[] t = d.targets().clone();
        for (int i = 0; i < t.length; i += 5) t[i + 1] += shift;
        PlanInputFile.Data moved = new PlanInputFile.Data(d.name() + (shift == 0 ? "" : " +" + shift), d.player(), d.states(), d.rules(), t, d.world());
        return RealFixtures.remap(moved);
    }

    /**
     * The farm as the owner described RUN 1 / RUN 2 (153 blocks, 16 layers): the exported file plus the observer[facing=up] that sat
     * at the very bottom, under the observer[facing=down]. {@code lift} = how far the whole farm is above the exported position.
     */
    static PlanInputFile.Data describedFarm(int lift) throws IOException {
        PlanInputFile.Data d = load(lift + 1);
        List<String> states = new ArrayList<>(d.states());
        List<BlockRules> rules = new ArrayList<>(d.rules());
        states.add("minecraft:observer[facing=up,powered=false]");
        rules.add(BlockRulesMapper.rulesFor(parse(states.get(states.size() - 1))));
        int id = states.size() - 1;
        int[] t = Arrays.copyOf(d.targets(), d.targets().length + 5);
        int n = d.targets().length;
        t[n] = -54;
        t[n + 1] = -60 + lift;
        t[n + 2] = 221;
        t[n + 3] = id;
        t[n + 4] = rules.size() - 1; // (rules are shared between cells, so a rule's index is not its state's)
        return new PlanInputFile.Data(d.name() + " as described, lift " + lift, d.player(), states, rules, t, d.world());
    }

    static BlockState parse(String s) {
        try {
            return BlockArgumentParser.block(Registries.BLOCK.getReadOnlyWrapper(), s, false).blockState();
        } catch (CommandSyntaxException e) {
            throw new IllegalArgumentException(s, e);
        }
    }

    private record Run(PlanInputFile.Data data, Plan plan, PlanValidator.Result validation) {
        String summary() {
            return PlanText.summary(data.name(), "", plan, validation, data::stateName);
        }
    }

    private static Run plan(PlanInputFile.Data d) {
        return plan(d, PlannerConfig.defaults().withMaxMillis(120_000));
    }

    private static Run plan(PlanInputFile.Data d, PlannerConfig config) {
        PlanInput in = d.toPlanInput(config);
        Plan plan = new Planner(in).plan();
        return new Run(d, plan, PlanValidator.validate(in, plan));
    }

    private static void allPlaced(Run r) {
        assertTrue(r.validation().ok(), () -> "validator: " + r.validation().errors() + "\n" + r.summary());
        assertEquals(0, r.plan().manualSteps().size(), r::summary);
        assertEquals(r.data().targetCount(), r.plan().stats().placed(), r::summary);
    }

    @Test
    void farmGroundedAsExportedPlansCompletely() throws IOException {
        Run r = plan(load(0));
        assertEquals(152, r.data().targetCount());
        allPlaced(r);
        // the bottom observer (facing=down, on the ground) is placed looking down at the grass it stands on
        Plan.PlanStep obs = r.plan().steps().stream().filter(s -> s.pos().equals(new Pos(-54, -60, 221)) && s.type() == Plan.StepType.PLACE).findFirst().orElseThrow();
        assertEquals(new Pos(-54, -61, 221), obs.neighbor(), obs.toString());
    }

    @Test
    void farmFloatingOneBlockAboveTheGround() throws IOException {
        allPlaced(plan(load(1))); // RUN 1: the planner used to give up on all 152 blocks here
    }

    @Test
    void farmFloatingThreeBlocksAboveTheGround() throws IOException {
        allPlaced(plan(load(3)));
    }

    @Test
    void describedFarmOneBlockUpPlansCompletely() throws IOException {
        // the owner's 153-block farm with its bottom observer[facing=up] floating one block above the grass: that observer needs a look
        // UP, so it is clicked against the underside of the block above it (top-down) or a helper beside it, sneaking
        allPlaced(plan(describedFarm(1)));
    }

    /**
     * The same farm with the observer[facing=up] directly on flat ground: every face it could be clicked on is below the player's eyes, so looking UP
     * at it is impossible without digging - the owner's real situation. Stage 6: it is placed from a temporary pit, which is filled again.
     */
    @Test
    void describedFarmGroundedIsBuiltCompletelyFromATemporaryPit() throws IOException {
        Run r = plan(describedFarm(0));
        allPlaced(r);
        long dug = r.plan().steps().stream().filter(s -> s.type() == Plan.StepType.BREAK_WORLD && s.breakKind() == Plan.BreakKind.OPEN).count();
        long put = r.plan().steps().stream().filter(s -> s.type() == Plan.StepType.RESTORE).count();
        assertTrue(dug >= 1 && dug == put, "a pit was dug (" + dug + ") and every cell of it filled again (" + put + ")");
    }

    @Test
    void describedFarmGroundedWithPitsOffHasExactlyOneRootAndNothingCascades() throws IOException {
        // with the pit technique switched off (setting allow-pits) it must be ONE root problem; the other 152 blocks are planned.
        Run r = plan(describedFarm(0), PlannerConfig.defaults().withMaxMillis(120_000).withAllowPits(false));
        assertTrue(r.validation().ok(), () -> "validator: " + r.validation().errors() + "\n" + r.summary());
        List<Plan.PlanStep> manual = r.plan().manualSteps();
        assertEquals(1, manual.size(), r::summary);
        assertEquals(new Pos(-54, -60, 221), manual.get(0).pos());
        assertEquals(ManualReason.ORIENTATION_IMPOSSIBLE, manual.get(0).reason(), manual.get(0).note());
        assertEquals(152, r.plan().stats().placed(), r::summary);
        writeSummary("farm-described-grounded", r);
    }

    /**
     * The owner's fresh export of the farm (153 blocks, rules from the current mapper, saved as it came from /sb export): the efficiency
     * acceptance of the Stage 2 efficiency pass. Correct first (every block, independent check OK), then little work for the player.
     */
    @Test
    void farmV3MeetsTheEfficiencyAcceptance() throws IOException {
        PlanInputFile.Data d = PlanInputFile.read(Files.readString(Path.of("src/test/resources/real/farm_v3.json")));
        Run r = plan(d);
        assertEquals(153, d.targetCount());
        allPlaced(r);
        com.smartbuilder.planner.PlanMetrics m = com.smartbuilder.planner.PlanMetrics.of(r.plan());
        writeSummary("farm_v3", r);
        System.out.println("FARM_V3 " + m);
        assertTrue(m.tempSteps() <= 80, () -> "temporary steps must be at most 80, got " + m.tempSteps() + "\n" + r.summary());
        assertTrue(m.totalSteps() <= 400, () -> "total steps must be at most 400, got " + m.totalSteps() + "\n" + r.summary());
    }

    private static void writeSummary(String name, Run r) throws IOException {
        Files.createDirectories(Path.of("build/plans"));
        Files.writeString(Path.of("build/plans/" + name + ".txt"), r.summary());
    }

    @Test
    void writesTheRemappedFixtureForPlanFile() throws IOException {
        // what a fresh /sb export of the farm writes now (rules from the current mapper): used for the planFile run in the stage report
        Files.createDirectories(Path.of("build/plans"));
        Files.writeString(Path.of("build/plans/farm_grounded-remapped.json"), PlanInputFile.write(load(0)));
        assertTrue(Files.size(Path.of("build/plans/farm_grounded-remapped.json")) > 1000);
    }
}
