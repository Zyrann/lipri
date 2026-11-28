package com.smartbuilder.planner.io;

import com.smartbuilder.planner.*;
import org.junit.jupiter.api.Test;
import java.util.List;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.*;

class ExpectedFluidFileTest {
    private static PlanInputFile.Data empty() {
        return new PlanInputFile.Data("fluids", new Pos(0, 1, 0), List.of("minecraft:air"),
            List.of(), new int[0], new int[0]);
    }

    @Test
    void kindsAndLevelsSurviveExportAndEveryCopyOperation() {
        Pos source = new Pos(2, 1, 4), flow = new Pos(3, 1, 4);
        Map<Pos, ExpectedFluid> cells = Map.of(source, new ExpectedFluid(Fluid.WATER, 0),
            flow, new ExpectedFluid(Fluid.LAVA, 6));
        Pos refill = new Pos(-8, 0, 2);
        var data = empty().withRefillHome(refill).withExpectedFluids(cells).withTemps(List.of()).withBreakVetoes(List.of())
            .withClearing(List.of(), List.of(), List.of()).withFluid(List.of(flow))
            .withAdditionalTargets(List.of(), "minecraft:stone", BlockRules.solid()).withoutTargets(List.of());
        var restored = PlanInputFile.read(PlanInputFile.write(data));
        assertEquals(cells, restored.expectedFluids());
        assertEquals(refill, restored.refillHome());
        var input = restored.toPlanInput(PlannerConfig.defaults()).withClear(List.of(new Pos(9, 1, 9)));
        assertEquals(cells, input.expectedFluids());
        assertEquals(refill, input.refillHome());
    }

    @Test
    void oldFilesDoNotInventFluidKindsFromPositions() {
        var restored = PlanInputFile.read(PlanInputFile.write(empty().withFluid(List.of(new Pos(3, 1, 4)))));
        assertEquals(1, restored.fluid().size());
        assertTrue(restored.expectedFluids().isEmpty());
    }

    @Test void aquaticSupportSurvivesSerializationAndOldRulesRemainDry() {
        var support = new AquaticRules(AquaticPlacement.Soil.KELP, true, false, false);
        var rules = BlockRules.AIR.withTraits(Traits.NONE.withAquatic(support).withWaterNeed(WaterNeed.FULL_CELL));
        var data = new PlanInputFile.Data("kelp", new Pos(0, 1, 0), List.of("minecraft:kelp_plant"),
            List.of(rules), new int[0], new int[0]);
        var restored = PlanInputFile.read(PlanInputFile.write(data));
        assertEquals(support, restored.rules().get(0).traits().aquatic());
        assertEquals(WaterNeed.FULL_CELL, restored.rules().get(0).traits().waterNeed());
    }

    @Test
    void duplicateFluidDeclarationsAreRejected() {
        String json = PlanInputFile.write(empty());
        String duplicates = json.substring(0, json.lastIndexOf('}'))
            + ",\"expectedFluids\":[[2,1,4,\"WATER\",0],[2,1,4,\"LAVA\",0]]}";
        assertThrows(IllegalArgumentException.class, () -> PlanInputFile.read(duplicates));
    }
}
