package com.smartbuilder.planner;

import com.smartbuilder.McBootstrap;
import com.smartbuilder.export.RealFixtures;
import com.smartbuilder.planner.io.PlanText;
import com.smartbuilder.planner.validate.PlanValidator;
import org.junit.jupiter.api.Test;
import java.nio.file.*;
import java.util.ArrayList;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

/** The real elevator after construction, before any water or power is added. */
class ElevatorAccessTest {
    @Test void finishesTheFourElevatorCellsFromTheGround() throws Exception {
        McBootstrap.init();
        var data = RealFixtures.load(Path.of("src/test/resources/real/slime1_refill.json"));
        var original = data.toPlanInput(PlannerConfig.defaults());
        var world = new MapWorldView(-61, 1, BlockRules.solid());
        var targets = new ArrayList<Target>();
        var keep = new ArrayList<Pos>();
        for (Target target : original.targets()) {
            var traits = target.rules().traits();
            if (traits.waterlogged() || traits.fluid() != Fluid.NONE) targets.add(target);
            else if (!target.rules().redstone().isSource()) {
                world.put(target.pos(), target.stateId(), target.rules());
                keep.add(target.pos());
            }
        }
        assertEquals(4, targets.size());
        var input = new PlanInput(targets, world, original.playerFeet(), original.config(), List.of(), List.of(),
            List.of(), List.of(), keep, original.fluid(), original.expectedFluids(), original.refillHome());
        Planner.TRACE = true;
        Plan plan;
        try { plan = new Planner(input).plan(); }
        finally { Planner.TRACE = false; }
        var validation = PlanValidator.validate(input, plan);
        Files.writeString(Path.of("build/slime1-elevator-access.txt"),
            PlanText.summary("slime1 elevator", "", plan, validation, data::stateName) + "\n" + String.join("\n", plan.log()));
        assertTrue(validation.ok(), validation.errors().toString());
        assertTrue(plan.manualSteps().isEmpty(), plan.manualSteps().toString());
        assertEquals(4, plan.stats().placed());
    }
}
