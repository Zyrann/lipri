package com.smartbuilder.planner;

import com.smartbuilder.planner.io.PlanInputFile;
import com.smartbuilder.planner.io.PlanText;
import com.smartbuilder.planner.validate.PlanValidator;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class RecordedLowerCleanupTest {
    @Test void stockRecoveryRemovesAllFortyFiveOwnedSupportsInTheRecordedLowerWorld() throws Exception {
        var data=PlanInputFile.read(Files.readString(Path.of("src/test/resources/regression/slime_cleanup_lower.json")));
        assertEquals(45,data.temps().size());
        var input=data.toPlanInput(PlannerConfig.defaults());
        boolean old=Planner.TRACE;
        Plan plan;
        var planner=new Planner(input);
        try { Planner.TRACE=true; plan=planner.plan(); }
        finally { Planner.TRACE=old; }
        var validation=PlanValidator.validate(input,plan);
        Files.writeString(Path.of("build/slime-lower-cleanup-trace.txt"),String.join("\n",plan.log())+"\n"+PlanText.steps(plan,Integer::toString));
        assertTrue(validation.ok(),validation.errors().toString());
        assertTrue(PlanText.summary("lower cleanup", "", plan, validation, Integer::toString)
            .contains("0 scaffold placements, 45 removals"));
    }
}
