package com.smartbuilder.planner;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Stage 4: a re-plan can start with the player standing ABOVE the ground - on the half-built build or on this build's own scaffold.
 * The ground below must become the home the player can always get back to (not the roof he happens to stand on), and the plan must be
 * complete and accepted by the independent checker.
 */
class ElevatedStartTest {

    /** Standing on top of existing blocks 3 high (a half-built build: drop 3 is allowed), the rest of the build is on the ground. */
    @Test
    void startOnTopOfTheBuild() {
        Scene s = new Scene();
        s.legend.put('w', new Scene.Def(BlockRules.solid(), true));
        String block3x3 = "www\nwww\nwww";
        s.layers(5, 0, 5, block3x3, block3x3, block3x3); // existing blocks, 3 high
        s.layers(0, 0, 0, "####", "####"); // still to build, on the ground, a few blocks away
        s.player(6, 3, 6);
        Scene.Outcome o = s.run();
        assertTrue(o.validation().ok(), "validator: " + o.validation().errors());
        assertEquals(0, o.plan().manualSteps().size(), "MANUAL: " + o.plan().manualSteps());
        assertEquals(s.targets.size(), o.placed());
        assertTrue(o.plan().log().stream().anyMatch(l -> l.startsWith("START ABOVE THE GROUND")), "home moved to the ground: " + o.plan().log());
    }

    /** Standing on this build's own scaffold pillar 5 high (too high to drop): it is pillared down as part of the plan. */
    @Test
    void startOnOwnScaffoldPillar() {
        Scene s = new Scene();
        s.layers(0, 0, 0, "#.#\n...\n#.#", "#.#\n...\n#.#");
        List<Pos> temps = new ArrayList<>();
        for (int y = 0; y < 5; y++) {
            Pos p = new Pos(4, y, 4);
            s.world.put(p, 's', BlockRules.solid());
            temps.add(p);
        }
        PlanInput in = new PlanInput(s.targets, s.world, new Pos(4, 5, 4), s.config, temps);
        Plan plan = new Planner(in).plan();
        var v = com.smartbuilder.planner.validate.PlanValidator.validate(in, plan);
        assertTrue(v.ok(), "validator: " + v.errors());
        assertEquals(0, plan.manualSteps().size(), "MANUAL: " + plan.manualSteps());
        assertEquals(s.targets.size(), plan.count(Plan.StepType.PLACE));
        assertTrue(plan.count(Plan.StepType.BREAK_TEMP) >= 5, "the pillar is taken down: " + plan.count(Plan.StepType.BREAK_TEMP));
    }
}
