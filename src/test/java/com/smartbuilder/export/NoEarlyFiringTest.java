package com.smartbuilder.export;

import com.smartbuilder.McBootstrap;
import com.smartbuilder.planner.Plan;
import com.smartbuilder.planner.PlanInput;
import com.smartbuilder.planner.Planner;
import com.smartbuilder.planner.PlannerConfig;
import com.smartbuilder.planner.Pos;
import com.smartbuilder.planner.io.PlanInputFile;
import com.smartbuilder.planner.validate.PlanValidator;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The owner's acceptance for the redstone rules: the two real schematics - the farm (plain AND with the filters typed) and the auto brewer - build with ZERO
 * mid-build firings. A machine is "fired" the moment it is powered; here that is checked on the plan by the independent validator
 * ({@link PlanValidator#earlyFirings}): no piston, dispenser, dropper or crafter is powered while any block of the build that is no power source is still to
 * be built. (The same claim is made about the real world by the in-game self-test, which watches every tick.)
 * <p>Found by the first in-game farm run: the farm's observer clock was completed at step 118 of 281 and its crafter clicked for three minutes of the build;
 * before that a per-machine rule (the machine's own neighbourhood finished) was all there was.
 */
class NoEarlyFiringTest {
    @BeforeAll
    static void boot() {
        McBootstrap.init();
    }

    private static void check(PlanInputFile.Data d, int fluidRefusals) {
        PlanInput in = d.toPlanInput(PlannerConfig.defaults().withMaxMillis(120_000));
        Plan plan = new Planner(in).plan();
        PlanValidator.Result v = PlanValidator.validate(in, plan);
        assertTrue(v.ok(), "validator: " + v.errors());
        assertEquals(fluidRefusals, plan.manualSteps().size(), plan.manualSteps().toString());
        List<String> early = PlanValidator.earlyFirings(in, plan);
        assertTrue(early.isEmpty(), "machines powered before the build was complete: " + early + " | "
            + plan.log().stream().filter(l -> l.startsWith("REDSTONE")).toList());
    }

    @Test
    void theFarmBuildsWithNothingFiringBeforeItIsComplete() throws IOException {
        check(RealFixtures.load(RealFixtures.FARM), 0);
    }

    @Test
    void theFilteredFarmBuildsWithNothingFiringBeforeItIsComplete() throws IOException {
        PlanInputFile.Data d = RealFixtures.load(RealFixtures.FARM);
        List<String> states = d.states();
        int stone = states.indexOf("minecraft:stone");
        Set<Integer> bamboo = new HashSet<>();
        for (int i = 0; i < states.size(); i++) if (states.get(i).startsWith("minecraft:bamboo[")) bamboo.add(i);
        int cobble = states.indexOf("minecraft:cobblestone");
        int[] in = d.targets(), out = new int[in.length];
        int n = 0;
        for (int i = 0; i < in.length; i += 5) {
            int s = in[i + 3];
            if (bamboo.contains(s)) continue; // ignored
            if (s == cobble) s = stone;      // replaced
            out[n++] = in[i];
            out[n++] = in[i + 1];
            out[n++] = in[i + 2];
            out[n++] = s;
            out[n++] = s;
        }
        check(RealFixtures.remap(new PlanInputFile.Data(d.name(), d.player(), d.states(), d.rules(), java.util.Arrays.copyOf(out, n), d.world(), d.temps())), 0);
    }

    @Test
    void theBrewerBuildsWithNothingFiringBeforeItIsComplete() throws IOException {
        check(brewerWithConfirmedSeal(), 0);
    }

    private static PlanInputFile.Data brewerWithConfirmedSeal() throws IOException {
        var data = RealFixtures.sealedBrewer();
        assertEquals(63, data.targetCount(), "all62 schematic targets and the permanent seal");
        return data;
    }

    /**
     * The claim itself, read straight off the plan (no power model in between): every power source is placed after every block that is neither a source nor
     * an observer. Found by the in-game brewer run: a torch that an observer watches was placed at step 81 of 118 (the observer had to wait for the torch, the
     * repeater on that observer had to wait for the observer, so "sources last" gave way), the torch powered the repeater the moment it stood, the repeater
     * disabled two hoppers, the second observer saw the hopper change and the dispenser fired. The power model does not know that hoppers change with power,
     * so only this direct check sees it.
     */
    private static void sourcesComeAfterEverythingElse(PlanInputFile.Data d) {
        PlanInput in = d.toPlanInput(PlannerConfig.defaults().withMaxMillis(120_000));
        Plan plan = new Planner(in).plan();
        java.util.Map<Pos, com.smartbuilder.planner.BlockRules> rules = new java.util.HashMap<>();
        for (com.smartbuilder.planner.Target t : in.targets()) rules.put(t.pos(), t.rules());
        int lastOther = -1, firstSource = Integer.MAX_VALUE;
        Pos lastOtherAt = null, firstSourceAt = null;
        List<Plan.PlanStep> steps = plan.steps();
        for (int i = 0; i < steps.size(); i++) {
            Plan.PlanStep st = steps.get(i);
            if (st.type() != Plan.StepType.PLACE) continue;
            com.smartbuilder.planner.BlockRules r = rules.get(st.pos());
            if (r == null) continue;
            if (r.redstone().isSource()) {
                if (i < firstSource) {
                    firstSource = i;
                    firstSourceAt = st.pos();
                }
            } else if (r.redstone().kind() != com.smartbuilder.planner.Redstone.Kind.OBSERVER && i > lastOther) {
                lastOther = i;
                lastOtherAt = st.pos();
            }
        }
        if (rules.values().stream().anyMatch(rule -> rule.redstone().isSource()))
            assertTrue(firstSource < Integer.MAX_VALUE, "the test must actually place its final power sources");
        // The farm uses an observer clock, rather than a plain source; its
        // early-firing tests above independently cover that clock's activation.
        assertTrue(firstSource > lastOther, "the source at " + firstSourceAt + " (step " + firstSource + ") comes before the block at " + lastOtherAt + " (step " + lastOther + ")");
    }

    @Test
    void inTheBrewerEverySourceIsPlacedAfterEveryOtherBlock() throws IOException {
        sourcesComeAfterEverythingElse(brewerWithConfirmedSeal());
    }

    @Test
    void inTheFarmEverySourceIsPlacedAfterEveryOtherBlock() throws IOException {
        sourcesComeAfterEverythingElse(RealFixtures.load(RealFixtures.FARM));
    }
}
