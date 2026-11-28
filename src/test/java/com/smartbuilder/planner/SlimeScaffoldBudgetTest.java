package com.smartbuilder.planner;

import com.smartbuilder.planner.Plan.PlanStep;
import com.smartbuilder.planner.Plan.StepType;
import org.junit.jupiter.api.Test;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class SlimeScaffoldBudgetTest {
    @Test
    void aCappedReplayStopsBeforeClimbingAndFundedReplayNeedsNoDropsAboveGround() throws Exception {
        List<PlanStep> steps;
        try (var stream = getClass().getResourceAsStream("/regression/slime_climb_steps.csv");
             var reader = new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8))) {
            steps = reader.lines().skip(1).map(SlimeScaffoldBudgetTest::step).toList();
        }
        Pos ground = steps.getFirst().stand();
        Plan replay = new Plan(steps, null, List.of(), ground);
        int reserve = 4;
        ScaffoldBudget funded = ScaffoldBudget.of(replay, Set.of(), reserve, step -> 0);
        int requirement = funded.before(0);
        assertEquals(65, requirement);
        assertTrue(PlanMetrics.remainingScaffold(steps, 0) < requirement - reserve,
            "the previous rule used elevated breaks as income");
        int cappedAt = 64;
        assertEquals(1, requirement - cappedAt, "the whole climb must be refused from the starting ground");
        int inventory = requirement;
        for (int i = 0; i < steps.size() - 1; i++) {
            assertTrue(inventory >= funded.before(i), "recorded step " + (262 + i));
            if (steps.get(i).type() == StepType.PLACE_TEMP) inventory--;
            // Even when every elevated drop becomes unreachable, the climb is funded.
            assertTrue(inventory > 0);
        }
        assertEquals(reserve, inventory);
    }

    @Test
    void theSlimeGrassFoundationIsGroundEvenThoughTheApproachStartsOneBlockLower() {
        Pos approach = new Pos(95, -61, 6000);
        var steps = List.of(
            step("PLACE_TEMP,103,-59,6010,103,-60,6010,true"),
            step("PLACE_TEMP,103,-58,6010,103,-59,6010,true"),
            step("BREAK_TEMP,103,-58,6010,103,-58,6010,false"),
            step("BREAK_TEMP,103,-59,6010,103,-59,6010,false"),
            step("PLACE_TEMP,106,-59,6010,106,-60,6010,true"),
            step("PLACE_TEMP,106,-58,6010,106,-59,6010,true"));
        var budget = ScaffoldBudget.of(new Plan(steps, null, List.of(), approach), Set.of(), 4, step -> 0);
        assertEquals(6, budget.peak());
        assertEquals(5, budget.before(1), "the first owned rise is part of the same climb");
        assertEquals(6, budget.before(4), "the walkable foundation funds a separate climb");
    }

    private static PlanStep step(String row) {
        String[] fields = row.split(",");
        Pos pos = pos(fields, 1);
        Pos stand = pos(fields, 4);
        return new PlanStep(StepType.valueOf(fields[0]), pos, 1, Phase.STRUCTURE, stand,
            false, Boolean.parseBoolean(fields[7]), stand, Face.UP, 0, 0, 0, null, "");
    }

    private static Pos pos(String[] fields, int start) {
        return new Pos(Integer.parseInt(fields[start]), Integer.parseInt(fields[start + 1]), Integer.parseInt(fields[start + 2]));
    }
}
