package com.smartbuilder.execute;

import org.junit.jupiter.api.Test;
import java.util.List;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.*;

class RepairMaterialsTest {
    @Test void boneWrongFacingDispenserIsRecoveredBeforeItsTwoRemainingPlacements() {
        var held = Map.of("dispenser", 1);
        assertTrue(RepairMaterials.canRecover(Map.of("dispenser", 2), held, List.of(
            recover("dispenser"), use("dispenser"), use("dispenser"))));
        assertEquals(1, held.get("dispenser"), "planning recovery never credits inventory");
    }

    @Test void aBreakAfterTheShortageCannotSupplyAnEarlierPlacement() {
        assertFalse(RepairMaterials.canRecover(Map.of("dispenser", 2), Map.of("dispenser", 1),
            List.of(use("dispenser"), use("dispenser"), recover("dispenser"))));
    }

    @Test void anUnrelatedDropAndAStillMissingReplacementRemainShortages() {
        assertFalse(RepairMaterials.canRecover(Map.of("dispenser", 1), Map.of(), List.of(recover("dirt"))));
        assertFalse(RepairMaterials.canRecover(Map.of("dispenser", 2), Map.of(), List.of(recover("dispenser"))));
    }

    private static RepairMaterials.Event<String> use(String item) { return new RepairMaterials.Event<>(item, 1, false); }
    private static RepairMaterials.Event<String> recover(String item) { return new RepairMaterials.Event<>(item, 1, true); }
}
