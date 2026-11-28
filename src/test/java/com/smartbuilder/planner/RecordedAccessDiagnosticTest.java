package com.smartbuilder.planner;

import com.smartbuilder.planner.io.PlanText;
import com.smartbuilder.planner.validate.PlanValidator;
import org.junit.jupiter.api.Test;
import java.nio.file.Files;
import java.nio.file.Path;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Isolates the recorded failure so diagnosis need not rerun the entire random suite. */
class RecordedAccessDiagnosticTest {
    @Test void seed80UsesTheVisibleEdgeClickAfterCleanup() throws Exception {
        diagnose(80);
    }

    @Test void seed140KeepsTheGroundTargetPlaceable() throws Exception {
        diagnose(140);
    }

    @Test void seed180FinishesWithinTheExistingWholeCaseTimeout() throws Exception {
        org.junit.jupiter.api.Assertions.assertTimeoutPreemptively(java.time.Duration.ofMillis(150_000), () -> diagnose(180));
    }

    private void diagnose(int seed) throws Exception {
        var input = FuzzTest.generate(seed).input();
        Plan plan;
        // Optional verbose diagnosis must not spend the planning deadline
        // constructing hundreds of thousands of rejected-candidate messages.
        boolean previousTrace = Planner.TRACE;
        Planner.TRACE = Boolean.getBoolean("smartbuilder.plannerTrace");
        try { plan = new Planner(input).plan(); }
        finally { Planner.TRACE = previousTrace; }
        // Keep exact hit coordinates for replaying the failed prefix without
        // rebuilding thousands of already placed targets in each diagnosis.
        var gson = new com.google.gson.GsonBuilder().serializeSpecialFloatingPointValues().create();
        Files.writeString(Path.of("build/seed" + seed + "-exact-plan.json"), gson.toJson(plan));
        var validation = PlanValidator.validate(input, plan);
        Files.writeString(Path.of("build/seed" + seed + "-access-trace.txt"),
            PlanText.summary("seed " + seed, "", plan, validation, id -> Integer.toString(id))
            + "\n" + String.join("\n", plan.log()) + "\n" + PlanText.steps(plan, id -> Integer.toString(id)));
        assertTrue(validation.ok(), () -> validation.errors().toString());
    }
}
