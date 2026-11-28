package com.smartbuilder.planner;

import com.smartbuilder.planner.io.PlanInputFile;
import com.smartbuilder.planner.validate.PlanValidator;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class DryCleanupProtectionTest {
    @Test void recordedSlimeStockRecoveryKeepsTheOnlyInstalledTrapdoorAndRemovesEveryOwnedScaffold() throws Exception {
        var recorded = PlanInputFile.read(Files.readString(Path.of("src/test/resources/regression/slime_cleanup_dry.json")));
        var dry = new Pos(105,-38,6008);
        assertEquals(37, recorded.temps().size());
        assertTrue(recorded.clear().contains(dry), "the failed native export incorrectly classified this as terrain");
        assertFalse(recorded.keep().contains(dry));
        var protectedData = recorded.withProtectedCells(List.of(dry));
        assertTrue(protectedData.keep().contains(dry));
        assertFalse(protectedData.clear().contains(dry));
        assertFalse(protectedData.clearable().contains(dry));
        assertTrue(protectedData.temps().stream().noneMatch(protectedData.keep()::contains), "owned scaffold must remain removable");
        var input = protectedData.toPlanInput(PlannerConfig.defaults());
        var plan = new Planner(input).plan();
        var checked = PlanValidator.validate(input,plan);
        assertTrue(checked.ok(),checked.errors().toString());
        assertTrue(plan.manualSteps().isEmpty(),plan.manualSteps().toString());
        assertTrue(plan.steps().stream().noneMatch(s -> s.type()==Plan.StepType.BREAK_WORLD && s.pos().equals(dry)),
            "water is the only work this installed trapdoor still needs");
    }
}
