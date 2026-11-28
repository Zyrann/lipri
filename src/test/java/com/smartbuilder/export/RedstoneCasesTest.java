package com.smartbuilder.export;

import com.smartbuilder.McBootstrap;
import com.smartbuilder.dev.RedstoneCases;
import com.smartbuilder.planner.BlockRules;
import com.smartbuilder.planner.Plan;
import com.smartbuilder.planner.Plan.PlanStep;
import com.smartbuilder.planner.Plan.StepType;
import com.smartbuilder.planner.PlanInput;
import com.smartbuilder.planner.Planner;
import com.smartbuilder.planner.PlannerConfig;
import com.smartbuilder.planner.Pos;
import com.smartbuilder.planner.io.PlanInputFile;
import com.smartbuilder.planner.validate.PlanValidator;
import net.minecraft.block.BlockState;
import net.minecraft.command.argument.BlockArgumentParser;
import net.minecraft.util.math.BlockPos;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Stage 6 (task 1), offline: the three redstone structures of the in-game self-test ({@link RedstoneCases}) planned with the REAL block rules
 * ({@link BlockRulesMapper}) on flat ground. Each plan is checked by the independent validator with the redstone rules on (no piston moves, no dispenser
 * fires, no observer sees a change while the build is unfinished), and the order of the parts is what the rules say: the source that starts the structure
 * is the last block of it.
 */
class RedstoneCasesTest {
    @BeforeAll
    static void boot() {
        McBootstrap.init();
    }

    private static PlanInputFile.Data data(String name, Map<BlockPos, BlockState> blocks) {
        return data(name, blocks, null);
    }

    /**
     * The plan input for the blocks at the origin (0,0,0) on a flat ground of grass at y = -1, with the rules mapped from the real block states.
     * {@code remaining}: a re-plan of a running build - only these cells are targets, every other block of {@code blocks} already stands in the world
     * (exactly what the session passes after a hiccup: "3 blocks to place, 6 already right"); null = a fresh build.
     */
    private static PlanInputFile.Data data(String name, Map<BlockPos, BlockState> blocks, java.util.Set<BlockPos> remaining) {
        List<String> states = new ArrayList<>();
        states.add("minecraft:air");
        states.add("minecraft:grass_block[snowy=false]");
        List<BlockRules> rules = new ArrayList<>();
        rules.add(BlockRules.AIR);
        List<Integer> world = new ArrayList<>(), targets = new ArrayList<>();
        for (int x = -8; x <= 14; x++) {
            for (int z = -8; z <= 10; z++) {
                world.add(x);
                world.add(-1);
                world.add(z);
                world.add(1);
                world.add(0);
            }
        }
        Map<String, Integer> ids = new LinkedHashMap<>();
        for (Map.Entry<BlockPos, BlockState> e : blocks.entrySet()) {
            String text = BlockArgumentParser.stringifyBlockState(e.getValue());
            int id = ids.computeIfAbsent(text, k -> {
                states.add(k);
                return states.size() - 1;
            });
            List<Integer> into = remaining == null || remaining.contains(e.getKey()) ? targets : world;
            into.add(e.getKey().getX());
            into.add(e.getKey().getY());
            into.add(e.getKey().getZ());
            into.add(id);
            into.add(0);
        }
        PlanInputFile.Data raw = new PlanInputFile.Data(name, new Pos(-3, 0, 0), states, rules, targets.stream().mapToInt(Integer::intValue).toArray(),
            world.stream().mapToInt(Integer::intValue).toArray());
        return RealFixtures.remap(raw);
    }

    private record Run(Plan plan, PlanValidator.Result validation, PlanInputFile.Data data) {
        int at(int x, int y, int z) {
            for (int i = 0; i < plan.steps().size(); i++) {
                PlanStep s = plan.steps().get(i);
                if (s.type() == StepType.PLACE && s.pos().equals(new Pos(x, y, z))) return i;
            }
            return -1;
        }
    }

    private static Run run(String name, Map<BlockPos, BlockState> blocks, boolean redstoneGuard) {
        PlanInputFile.Data d = data(name, blocks);
        PlanInput in = d.toPlanInput(PlannerConfig.defaults().withMaxMillis(60_000).withRedstoneGuard(redstoneGuard));
        Plan plan = new Planner(in).plan();
        return new Run(plan, PlanValidator.validate(in, plan), d);
    }

    private static void allBuilt(Run r) {
        assertTrue(r.validation().ok(), () -> "validator: " + r.validation().errors() + " " + r.plan().log());
        assertEquals(0, r.plan().manualSteps().size(), r.plan().manualSteps().toString());
        assertEquals(r.data().targetCount(), r.plan().stats().placed());
    }

    /** The same plan judged by the validator with the rules on, whatever the planner did (used for the mutation: with the rules off the plan is wrong). */
    private static PlanValidator.Result judgedWithRules(Run r) {
        PlanInput in = r.data().toPlanInput(PlannerConfig.defaults().withRedstoneGuard(true));
        return PlanValidator.validate(in, r.plan());
    }

    @Test
    void theObserverAndPistonClockIsBuiltPistonFirstAndTheObserverLast() {
        Run r = run("piston clock", RedstoneCases.pistonClock(), true);
        allBuilt(r);
        int piston = r.at(0, 0, 0), observer = r.at(1, 0, 0);
        assertTrue(piston < observer, "the piston is in before the observer that watches it: " + piston + " vs " + observer);
        // (the dust on top of the observer rests on it, so the observer comes first there; what completes the clock is the last of the wiring)
        assertTrue(r.at(1, 1, 0) > observer, "the dust on the observer needs the observer under it");
        assertTrue(Math.max(r.at(1, 1, 0), r.at(2, 1, 0)) > Math.max(piston, observer), "the wiring that closes the loop is built last");
        // (no mutation here: the real phases of these blocks already put the piston first and the wiring last; the rules are proved with forced phases in RedstoneRulesTest)
    }

    @Test
    void theHopperClockIsBuiltWithTheLockTorchLast() {
        Run r = run("hopper clock", RedstoneCases.hopperClock(), true);
        allBuilt(r);
        int torch = r.at(0, 0, 3);
        for (int[] c : new int[][]{{0, 0, 2}, {1, 0, 2}, {2, 0, 2}, {3, 0, 2}, {3, 1, 2}}) assertTrue(torch > r.at(c[0], c[1], c[2]), "the torch is after " + c[0] + "," + c[1] + "," + c[2]);
        Run off = run("hopper clock, rules off", RedstoneCases.hopperClock(), false);
        assertFalse(judgedWithRules(off).ok(), "the mutation must be caught");
    }

    @Test
    void theDustLineIntoTheDispenserIsPoweredLast() {
        Run r = run("dust into dispenser", RedstoneCases.dustIntoDispenser(), true);
        allBuilt(r);
        int block = r.at(0, 0, 0);
        for (int[] c : new int[][]{{1, 0, 0}, {2, 0, 0}, {3, 0, 0}, {4, 0, 0}, {5, 0, 0}, {4, 1, 0}}) assertTrue(block > r.at(c[0], c[1], c[2]), "the redstone block is after " + c[0] + "," + c[1] + "," + c[2]);
        Run off = run("dust into dispenser, rules off", RedstoneCases.dustIntoDispenser(), false);
        assertFalse(judgedWithRules(off).ok(), "the mutation must be caught");
    }

    /**
     * A re-plan of a running build: the dropper, the dust and the comparator already STAND (they are world blocks, no targets any more). The lock torch is
     * still to come, and so are the two hoppers - the torch must wait for them. (Found by the hopper clock in runSelftest: the redstone guard only knew
     * the targets, so after a re-plan it placed the torch first and the dropper that stood already fired.)
     */
    @Test
    void aReplanKeepsProtectingTheMachinesThatAlreadyStand() {
        java.util.Set<BlockPos> left = java.util.Set.of(new BlockPos(0, 0, 0), new BlockPos(1, 0, 0), new BlockPos(0, 0, 3));
        PlanInputFile.Data d = data("hopper clock re-plan", RedstoneCases.hopperClock(), left);
        PlanInput in = d.toPlanInput(PlannerConfig.defaults().withMaxMillis(60_000));
        Plan plan = new Planner(in).plan();
        PlanValidator.Result v = PlanValidator.validate(in, plan);
        assertTrue(v.ok(), () -> v.errors() + " " + plan.log());
        assertEquals(0, plan.manualSteps().size(), plan.manualSteps().toString());
        Run r = new Run(plan, v, d);
        int torch = r.at(0, 0, 3);
        assertTrue(torch > r.at(1, 0, 0) && torch > r.at(0, 0, 0), "the torch is last: it would power the dropper that stands already");
        // the same plan judged with the machine that stands ignored (what the guard did before) is caught by the validator: mutation
        PlanInput off = d.toPlanInput(PlannerConfig.defaults().withMaxMillis(60_000).withRedstoneGuard(false));
        Plan wrong = new Planner(off).plan();
        if (new Run(wrong, v, d).at(0, 0, 3) < new Run(wrong, v, d).at(0, 0, 0)) {
            assertFalse(PlanValidator.validate(in, wrong).ok(), "torch before the hopper with a dropper standing: the referee must refuse it");
        }
    }

    /** The same for an observer that stands: the block it watches must not change any more, in a re-plan too. */
    @Test
    void aReplanKeepsWhatAStandingObserverWatchesFrozen() {
        java.util.Set<BlockPos> left = java.util.Set.of(new BlockPos(2, 0, 0));
        PlanInputFile.Data d = data("observer re-plan", RedstoneCases.pistonClock(), left);
        PlanInput in = d.toPlanInput(PlannerConfig.defaults().withMaxMillis(60_000));
        Plan plan = new Planner(in).plan();
        PlanValidator.Result v = PlanValidator.validate(in, plan);
        assertTrue(v.ok(), () -> v.errors() + " " + plan.log());
        assertEquals(1, plan.stats().placed());
    }
}
