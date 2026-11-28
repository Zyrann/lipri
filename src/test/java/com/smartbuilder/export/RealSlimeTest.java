package com.smartbuilder.export;

import com.smartbuilder.McBootstrap;
import com.smartbuilder.planner.*;
import com.smartbuilder.planner.io.PlanInputFile;
import com.smartbuilder.planner.io.PlanText;
import com.smartbuilder.planner.validate.PlanValidator;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import java.nio.file.*;
import static org.junit.jupiter.api.Assertions.*;

class RealSlimeTest {
    @BeforeAll static void boot() { McBootstrap.init(); }

    @Test void interruptedSlimeBuildKeepsItsCobwebAccessible() throws Exception {
        assertCompleteReplay("slime1-enclosed-cobweb-replan.json");
    }

    @Test void replanningAfterRestockKeepsTheCentralHopperAccessible() throws Exception {
        assertCompleteReplay("slime1-after-restock-hopper.json");
    }

    private static void assertCompleteReplay(String snapshot) throws Exception {
        var file = Path.of("src/test/resources/regression", snapshot);
        // Preserve the live world's geometry, including the scaffold and existing partial build.
        var data = PlanInputFile.read(Files.readString(file));
        var input = data.toPlanInput(PlannerConfig.defaults());
        var plan = new Planner(input).plan();
        var validation = PlanValidator.validate(input, plan);

        if (!validation.ok() || !plan.manualSteps().isEmpty()) {
            String summary = PlanText.summary(snapshot, "", plan, validation, data::stateName);
            Files.writeString(Path.of("build", snapshot + ".failure.txt"),
                summary + "\n" + PlanText.steps(plan, data::stateName));
        }
        assertTrue(validation.ok(), validation.errors().toString());
        assertTrue(plan.manualSteps().isEmpty(), plan.manualSteps().toString());
        assertEquals(input.targets().size(), plan.stats().placed());
    }

    @Test void recordedRefillHomeKeepsItsDryReturnCertificate() throws Exception {
        var data = RealFixtures.load(Path.of("src/test/resources/real/slime1_refill.json"));
        assertNotNull(data.refillHome());
        var input = data.toPlanInput(PlannerConfig.defaults());
        var plan = new Planner(input).plan();
        var validation = PlanValidator.validate(input, plan);
        var summary = PlanText.summary("slime1 with refill", "", plan, validation, data::stateName);
        Files.writeString(Path.of("build/slime1-refill-current-plan.txt"), summary + "\n" + PlanText.steps(plan, data::stateName));
        System.out.println(summary);
        assertTrue(validation.ok(), validation.errors().toString());
        assertTrue(plan.manualSteps().isEmpty(), plan.manualSteps().toString());
        assertEquals(input.targets().size(), plan.stats().placed());
        assertTrue(PlanMetrics.of(plan).peakScaffold() <= 64, PlanMetrics.of(plan).toString());
    }

    @Test void slimeFinishesWithOneStackOfScaffoldAndLessTemporaryWork() throws Exception {
        var data = RealFixtures.load(Path.of("src/test/resources/real/slime1.json"));
        var input = data.toPlanInput(PlannerConfig.defaults());
        var plan = new Planner(input).plan();
        var validation = PlanValidator.validate(input, plan);
        var summary = PlanText.summary("slime1", "", plan, validation, data::stateName);
        Files.writeString(Path.of("build/slime1-current-plan.txt"), summary + "\n" + PlanText.steps(plan, data::stateName));
        System.out.println(summary);
        assertTrue(validation.ok(), validation.errors().toString());
        assertTrue(plan.manualSteps().isEmpty(), plan.manualSteps().toString());
        assertEquals(input.targets().size(), plan.stats().placed());
        var metrics = PlanMetrics.of(plan);
        assertTrue(metrics.peakScaffold() <= 64, metrics.toString());
        assertTrue(metrics.tempSteps() <= 2656, metrics.toString());
    }
}
