package com.smartbuilder.export;

import com.smartbuilder.McBootstrap;
import com.smartbuilder.planner.Face;
import com.smartbuilder.planner.Phase;
import com.smartbuilder.planner.Plan;
import com.smartbuilder.planner.Plan.PlanStep;
import com.smartbuilder.planner.Plan.StepType;
import com.smartbuilder.planner.PlanInput;
import com.smartbuilder.planner.Planner;
import com.smartbuilder.planner.PlannerConfig;
import com.smartbuilder.planner.Pos;
import com.smartbuilder.planner.Target;
import com.smartbuilder.planner.io.PlanInputFile;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * KNOWN LIMIT, measured (Task C, farm run: an observer placed before the observer it watches made a piston fire in the middle of the build; the executor saw
 * the changed block, re-planned and the build recovered): the planner orders "observers AFTER the blocks they observe" only as a soft rule (the sort key
 * puts a candidate with a still missing watched cell behind the others, and a phase override or the look-ahead may go against it when the watched cell cannot
 * be placed yet). This test counts, on the two real builds and the filtered farm, the observers placed before the cell they watch and FAILS if the numbers get
 * WORSE than today's (farm 3 of 8, brewer 2 of 2, filtered farm 3 of 8). A hard rule is future work (STAGE REPORT of Task C, PLANNER.md 'Task C').
 */
class DependencyOrderTest {
    @BeforeAll
    static void boot() {
        McBootstrap.init();
    }

    /** @return the number of observers placed before the cell they watch */
    static int report(String label, PlanInput in, Plan plan) {
        Map<Pos, Integer> placedAt = new HashMap<>();
        Map<Pos, Target> targetAt = new HashMap<>();
        for (Target t : in.targets()) targetAt.put(t.pos(), t);
        int i = 0;
        for (PlanStep s : plan.steps()) {
            if (s.type() == StepType.PLACE) placedAt.put(s.pos(), i);
            i++;
        }
        int observers = 0, observerViolations = 0, otherViolations = 0;
        StringBuilder detail = new StringBuilder();
        for (PlanStep s : plan.steps()) {
            if (s.type() != StepType.PLACE) continue;
            Target t = targetAt.get(s.pos());
            if (t == null) continue;
            boolean obs = t.rules().phase() == Phase.OBSERVERS;
            if (obs) observers++;
            for (Face f : t.rules().dependsOnNeighbors()) {
                Pos n = new Pos(s.pos().x() + f.dx, s.pos().y() + f.dy, s.pos().z() + f.dz);
                Integer later = placedAt.get(n);
                if (later != null && later > placedAt.get(s.pos())) {
                    if (obs) {
                        observerViolations++;
                        detail.append("  observer ").append(s.pos()).append(" placed at step ").append(placedAt.get(s.pos())).append(" before its watched cell ").append(n)
                            .append(" (").append(later).append(", ").append(targetAt.get(n) == null ? "?" : targetAt.get(n).rules().phase()).append(")\n");
                    } else otherViolations++;
                }
            }
        }
        System.out.println("ORDER " + label + ": " + observers + " observers, " + observerViolations + " placed before the cell they watch, other dependency violations " + otherViolations
            + ", steps " + plan.steps().size() + ", temps " + plan.count(StepType.PLACE_TEMP) + "\n" + detail);
        return observerViolations;
    }

    @Test
    void observersBeforeTheirWatchedCellDoNotGetWorse() throws IOException {
        PlannerConfig cfg = PlannerConfig.defaults().withMaxMillis(60_000);
        for (var e : Map.of("farm", RealFixtures.FARM, "brewer", RealFixtures.BREWER).entrySet()) {
            PlanInputFile.Data d = RealFixtures.load(e.getValue());
            PlanInput in = d.toPlanInput(cfg);
            int bad = report(e.getKey(), in, new Planner(in).plan());
            assertTrue(bad <= (e.getKey().equals("farm") ? 3 : 2), e.getKey() + ": " + bad + " observers before the cell they watch (was " + (e.getKey().equals("farm") ? 3 : 2) + ")");
        }
        // the filtered farm
        PlanInputFile.Data d = RealFixtures.load(RealFixtures.FARM);
        List<String> states = d.states();
        int stone = states.indexOf("minecraft:stone"), cobble = states.indexOf("minecraft:cobblestone");
        Set<Integer> bamboo = new HashSet<>();
        for (int k = 0; k < states.size(); k++) if (states.get(k).startsWith("minecraft:bamboo[")) bamboo.add(k);
        int[] in = d.targets(), out = new int[in.length];
        int n = 0;
        for (int k = 0; k < in.length; k += 5) {
            int s = in[k + 3];
            if (bamboo.contains(s)) continue;
            if (s == cobble) s = stone;
            out[n++] = in[k]; out[n++] = in[k + 1]; out[n++] = in[k + 2]; out[n++] = s; out[n++] = s;
        }
        PlanInputFile.Data f = RealFixtures.remap(new PlanInputFile.Data(d.name(), d.player(), d.states(), d.rules(), java.util.Arrays.copyOf(out, n), d.world(), d.temps())); // (the rule of a target is derived from its state and place again)
        PlanInput fin = f.toPlanInput(cfg);
        int bad = report("farm filtered", fin, new Planner(fin).plan());
        assertTrue(bad <= 3, "filtered farm: " + bad + " observers before the cell they watch (was 3)");
    }
}
