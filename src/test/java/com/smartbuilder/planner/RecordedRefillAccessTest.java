package com.smartbuilder.planner;

import com.smartbuilder.planner.io.PlanInputFile;
import com.smartbuilder.planner.io.PlanText;
import com.smartbuilder.planner.validate.PlanValidator;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class RecordedRefillAccessTest {
    @Test void reachesTheNextTargetBeforeTheNoProgressDeadline() throws Exception {
        checkAccess("slime_refill_access", false);
    }

    @Test void aStockCleanupCanReuseThePermanentBuildWithoutOwnedScaffold() throws Exception {
        checkAccess("slime_refill_after_cleanup", true);
    }

    private static void checkAccess(String fixture, boolean afterCleanup) throws Exception {
        var data = PlanInputFile.read(Files.readString(Path.of("src/test/resources/regression/" + fixture + ".json")));
        var input = data.toPlanInput(PlannerConfig.defaults());
        if (afterCleanup) {
            assertTrue(input.temps().isEmpty());
            assertFalse(input.keep().isEmpty());
        }
        var plan = new Planner(input).plan();
        String report = fixture.replace('_', '-');
        Files.writeString(Path.of("build/" + report + "-steps.txt"), PlanText.steps(plan, Integer::toString));
        Files.writeString(Path.of("build/" + report + "-log.txt"), String.join("\n", plan.log()));
        var validation = PlanValidator.validate(input, plan);
        assertTrue(validation.ok(), validation.errors().toString());
        int first = 0;
        while (first < plan.steps().size() && !plan.steps().get(first).type().finishesTarget()) first++;
        assertTrue(first < plan.steps().size(), "must reach a target");
        var prefix = new Plan(plan.steps().subList(0, first + 1), plan.stats(), plan.log(), plan.startStand());
        var metrics = PlanMetrics.of(prefix);
        double longest = longestGap(plan);
        System.out.printf(java.util.Locale.ROOT, "%s: %d targets, %d temporary steps, longest access %.1f s%n",
            fixture, plan.stats().placed(), plan.count(Plan.StepType.PLACE_TEMP) + plan.count(Plan.StepType.BREAK_TEMP), longest);
        assertAll(
            () -> assertTrue(plan.manualSteps().isEmpty(), plan.manualSteps().toString()),
            () -> assertEquals(input.targets().size(), plan.stats().placed()),
            () -> assertTrue(metrics.estimatedSeconds() < 120, "access before first target: " + metrics),
            () -> assertTrue(longest < 120, "longest gap between verified work: " + longest + " s"));
        if (afterCleanup) {
            assertEquals(41, input.targets().size());
            assertTrue(longest <= 84.0, "recorded 41-target replan gap: " + longest + " s");
            assertTrue(plan.log().stream().anyMatch(line -> line.startsWith("SIDE SUPPORT:")
                || line.startsWith("LANDING EXTENSION:")), "finished upper blocks must remain available for reuse after cleanup");
        }
    }

    private static double longestGap(Plan plan) {
        double longest = 0;
        int from = 0;
        Pos start = plan.startStand();
        for (int i = 0; i < plan.steps().size(); i++) {
            var step = plan.steps().get(i);
            if (!step.type().consumesMaterials() && step.type() != Plan.StepType.BREAK_WORLD
                && step.type() != Plan.StepType.RESTORE) continue;
            var gap = new Plan(plan.steps().subList(from, i + 1), plan.stats(), List.of(), start);
            longest = Math.max(longest, PlanMetrics.of(gap).estimatedSeconds());
            from = i + 1;
            start = step.jump() ? step.pos() : step.stand();
        }
        return longest;
    }
}
