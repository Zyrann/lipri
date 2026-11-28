package com.smartbuilder.export;

import com.smartbuilder.McBootstrap;
import com.smartbuilder.planner.Plan;
import com.smartbuilder.planner.Plan.PlanStep;
import com.smartbuilder.planner.Plan.StepType;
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
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Task C on the owner's real farm, headless: the filters are applied to the planner input by hand (every cobblestone becomes stone, the bamboo is left out) and
 * the plan must be complete, independently valid, contain no cobblestone and no bamboo, and never touch or lean on the ignored cells.
 */
class FilteredPlanTest {
    @BeforeAll
    static void boot() {
        McBootstrap.init();
    }

    @Test
    void theFarmWithCobblestoneReplacedAndBambooIgnoredPlansCompletely() throws IOException {
        PlanInputFile.Data d = RealFixtures.load(RealFixtures.FARM);
        List<String> states = d.states();
        int stone = states.indexOf("minecraft:stone"), cobble = states.indexOf("minecraft:cobblestone");
        assertTrue(stone >= 0 && cobble >= 0, "the farm has both");
        Set<Integer> bambooStates = new HashSet<>();
        for (int i = 0; i < states.size(); i++) if (states.get(i).startsWith("minecraft:bamboo[")) bambooStates.add(i);
        assertFalse(bambooStates.isEmpty());

        int[] in = d.targets();
        int[] out = new int[in.length];
        int n = 0, cobbleCount = 0, bambooCount = 0, stoneBefore = 0;
        Set<Pos> ignoredCells = new HashSet<>();
        for (int i = 0; i < in.length; i += 5) {
            int s = in[i + 3];
            if (bambooStates.contains(s)) {
                bambooCount++;
                ignoredCells.add(new Pos(in[i], in[i + 1], in[i + 2]));
                continue; // ignored: not a target
            }
            if (s == stone) stoneBefore++;
            if (s == cobble) { // replaced: the same cell, the state of stone (neither has properties)
                cobbleCount++;
                s = stone;
            }
            out[n++] = in[i];
            out[n++] = in[i + 1];
            out[n++] = in[i + 2];
            out[n++] = s;
            out[n++] = s;
        }
        int[] targets = java.util.Arrays.copyOf(out, n);
        assertEquals(2, bambooCount);
        assertEquals(61, cobbleCount);
        PlanInputFile.Data filtered = RealFixtures.remap(new PlanInputFile.Data(d.name(), d.player(), d.states(), d.rules(), targets, d.world(), d.temps())); // (the rule of a target is derived from its state and place again)

        PlannerConfig cfg = PlannerConfig.defaults().withMaxMillis(120_000);
        PlanInput input = filtered.toPlanInput(cfg);
        Plan plan = new Planner(input).plan();
        PlanValidator.Result v = PlanValidator.validate(input, plan);
        assertTrue(v.ok(), "independent validator: " + v.errors());
        assertEquals(0, plan.manualSteps().size(), "manual: " + plan.manualSteps());
        assertEquals(in.length / 5 - bambooCount, plan.stats().placed(), "every block that is left is placed");

        int stones = 0;
        for (PlanStep s : plan.steps()) {
            if (s.type() != StepType.PLACE && s.type() != StepType.PLACE_TEMP && s.type() != StepType.BREAK_TEMP) continue;
            assertFalse(ignoredCells.contains(s.pos()), "no step touches an ignored cell: " + s);
            if (s.neighbor() != null) assertFalse(ignoredCells.contains(s.neighbor()), "no click leans on an ignored cell: " + s);
            if (s.type() == StepType.PLACE) {
                assertFalse(states.get(s.stateId()).equals("minecraft:cobblestone"), "nothing places cobblestone: " + s);
                assertFalse(bambooStates.contains(s.stateId()), "nothing places bamboo: " + s);
                if (s.stateId() == stone) stones++;
            }
        }
        assertEquals(stoneBefore + cobbleCount, stones, "13 stones and 61 former cobblestones");
    }
}
