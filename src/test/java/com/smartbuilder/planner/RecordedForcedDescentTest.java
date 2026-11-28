package com.smartbuilder.planner;

import com.smartbuilder.planner.io.PlanInputFile;
import com.smartbuilder.planner.validate.PlanValidator;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class RecordedForcedDescentTest {
    @Test void replansTheHalfBuiltFarmWithoutBreakingAHighFloatingTreadUnderfoot() throws Exception {
        var data = PlanInputFile.read(Files.readString(Path.of("src/test/resources/regression/farm_forced_descent.json")));
        var input = data.toPlanInput(PlannerConfig.defaults());
        var plan = new Planner(input).plan();
        var validation = PlanValidator.validate(input, plan);
        assertAll(
            () -> assertEquals(77, input.targets().size()),
            () -> assertEquals(77, plan.stats().placed()),
            () -> assertTrue(plan.manualSteps().isEmpty(), plan.manualSteps().toString()),
            () -> assertTrue(validation.ok(), validation.errors().toString()));
    }
}
