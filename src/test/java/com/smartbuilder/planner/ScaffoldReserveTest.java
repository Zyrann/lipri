package com.smartbuilder.planner;

import org.junit.jupiter.api.Test;
import java.util.ArrayList;
import static org.junit.jupiter.api.Assertions.assertEquals;

class ScaffoldReserveTest {
    @Test
    void slimeExistingThreeBlocksCanBeRecoveredBeforeTheNextSixtyTwo() {
        var steps = new ArrayList<Plan.PlanStep>();
        Pos floor = new Pos(0, -1, 0);
        for (int i = 0; i < 65; i++) {
            var type = i < 3 ? Plan.StepType.BREAK_TEMP : Plan.StepType.PLACE_TEMP;
            steps.add(new Plan.PlanStep(type, new Pos(0, i, 0), 1, Phase.STRUCTURE, floor, false, false, floor, Face.UP, .5, 0, .5, null, ""));
        }
        assertEquals(59, PlanMetrics.remainingScaffold(steps, 0));
        assertEquals(62, PlanMetrics.remainingScaffold(steps, 3));
        assertEquals(0, PlanMetrics.remainingScaffold(steps, steps.size()));
    }
    @Test void anUncollectedDropDoesNotBlockWorkBeforeTheNextRecovery() {
        var steps = new ArrayList<Plan.PlanStep>();
        for (int i = 0; i < 5; i++) steps.add(step(Plan.StepType.PLACE));
        steps.add(step(Plan.StepType.BREAK_TEMP));
        for (int i = 0; i < 26; i++) steps.add(step(Plan.StepType.PLACE_TEMP));
        assertEquals(25, PlanMetrics.remainingScaffold(steps, 0));
        assertEquals(0, PlanMetrics.scaffoldBeforeRecovery(steps, 0, ignored -> 0));
        assertEquals(26, PlanMetrics.scaffoldBeforeRecovery(steps, 6, ignored -> 0));
    }

    @Test void theWholeUpcomingExcursionAndSchematicUseStillNeedRealStock() {
        var steps = new ArrayList<Plan.PlanStep>();
        for (int i = 0; i < 25; i++) steps.add(step(Plan.StepType.PLACE_TEMP));
        steps.add(step(Plan.StepType.PLACE));
        steps.add(step(Plan.StepType.BREAK_TEMP));
        assertEquals(27, PlanMetrics.scaffoldBeforeRecovery(steps, 0, ignored -> 2));
        assertEquals(0, PlanMetrics.scaffoldBeforeRecovery(steps, steps.size(), ignored -> 2));
    }

    private static Plan.PlanStep step(Plan.StepType type) {
        Pos floor = new Pos(0, -1, 0);
        return new Plan.PlanStep(type, new Pos(0, 0, 0), 1, Phase.STRUCTURE, floor,
            false, false, floor, Face.UP, .5, 0, .5, null, "");
    }

}
