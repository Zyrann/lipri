package com.smartbuilder.planner;

import com.smartbuilder.planner.Plan.PlanStep;
import com.smartbuilder.planner.Plan.StepType;
import com.smartbuilder.planner.io.PlanInputFile;
import com.smartbuilder.planner.validate.PlanValidator;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A {@link BreakVeto} (the executor could not click a scaffold block from the stand the plan broke it from) makes the next plan use
 * another stand for that block - the plan may not come back unchanged (Task C farm run: the same plan came back five times, then the
 * build stopped with REPLAN_LOOP and 34 scaffold blocks in the world).
 */
class BreakVetoTest {

    private static Scene noise(long seed) {
        Random r = new Random(seed);
        Scene s = new Scene();
        int w = 5 + r.nextInt(4), d = 5 + r.nextInt(4), h = 4 + r.nextInt(4);
        double p = 0.3 + r.nextDouble() * 0.4;
        Set<Pos> seen = new HashSet<>();
        for (int y = 0; y < h; y++) for (int z = 0; z < d; z++) for (int x = 0; x < w; x++) {
            if (r.nextDouble() < p && seen.add(new Pos(x, y, z))) s.targets.add(new Target(new Pos(x, y, z), '#', BlockRules.solid()));
        }
        s.player(-2, 0, r.nextInt(d));
        s.config = s.config.withMaxMillis(30_000);
        return s;
    }

    private static boolean breaksFrom(Plan plan, Pos target, Pos stand) {
        for (PlanStep st : plan.steps()) {
            if (st.type() == StepType.BREAK_TEMP && st.pos().equals(target) && stand.equals(st.stand())) return true;
        }
        return false;
    }

    @Test
    void aVetoedStandIsNotUsedAgainForThatBlock() {
        int tried = 0;
        for (long seed = 1; seed < 60 && tried < 6; seed++) {
            Scene s = noise(seed);
            PlanInput in = s.input();
            Plan plan = new Planner(in).plan();
            PlanStep first = null;
            for (PlanStep st : plan.steps()) {
                if (st.type() == StepType.BREAK_TEMP && !st.stand().equals(st.pos())) {
                    first = st;
                    break;
                }
            }
            if (first == null) continue;
            tried++;
            BreakVeto veto = new BreakVeto(first.pos(), first.stand());
            PlanInput again = new PlanInput(in.targets(), in.world(), in.playerFeet(), in.config(), in.temps(), List.of(veto));
            Plan plan2 = new Planner(again).plan();
            PlanValidator.Result v = PlanValidator.validate(again, plan2);
            assertTrue(v.ok(), "seed " + seed + ": the plan with the veto is still valid: " + v.errors());
            assertEquals(0, plan2.manualSteps().size(), "seed " + seed + ": nothing is given up because of the veto");
            assertFalse(breaksFrom(plan2, first.pos(), first.stand()), "seed " + seed + ": " + first.pos() + " is not broken from " + first.stand() + " again");
        }
        assertTrue(tried >= 3, "the test must find plans that break scaffold from a stand (found " + tried + ")");
    }

    @Test
    void theVetoSurvivesTheInputFile() {
        Scene s = noise(3);
        PlanInput in = s.input();
        BreakVeto a = new BreakVeto(new Pos(1, 2, 3), new Pos(-4, 5, 6)), b = new BreakVeto(new Pos(7, 8, 9), new Pos(10, -11, 12));
        PlanInputFile.Data d = new PlanInputFile.Data("veto", in.playerFeet(), List.of("minecraft:air", "x"), List.of(BlockRules.AIR, BlockRules.solid()),
            new int[]{0, 0, 0, 1, 1}, new int[]{}, List.of(new Pos(1, 1, 1)), List.of(a, b));
        PlanInputFile.Data back = PlanInputFile.read(PlanInputFile.write(d));
        assertEquals(List.of(a, b), back.breakVetoes());
        assertEquals(List.of(new Pos(1, 1, 1)), back.temps());
        PlanInput planInput = back.toPlanInput(PlannerConfig.defaults());
        assertEquals(List.of(a, b), planInput.breakVetoes(), "the planner input carries them");
        // and a file without the field reads as before
        PlanInputFile.Data plain = new PlanInputFile.Data("plain", in.playerFeet(), List.of("minecraft:air", "x"), List.of(BlockRules.AIR, BlockRules.solid()),
            new int[]{0, 0, 0, 1, 1}, new int[]{});
        assertTrue(PlanInputFile.read(PlanInputFile.write(plain)).breakVetoes().isEmpty());
        assertNotNull(new ArrayList<>(plain.temps()));
    }
}
