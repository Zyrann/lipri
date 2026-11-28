package com.smartbuilder.ui.core;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ProblemRowTest {
    @Test void completedReportKeepsCoordinatesAndSpecificOwnerAction() {
        var item = new com.smartbuilder.watch.LeftItem(101,-60,705,"Dirt","LEFT_LYING",
            "Item is beyond the pickup route", "Walk here and collect the dropped dirt.");
        var row = ProblemRow.fromReport(null,"Dirt",item);
        assertEquals("101, -60, 705",row.coordinates());
        assertEquals("Dropped scaffold item: Item is beyond the pickup route",row.reason());
        assertEquals(item.todo(),row.action());
        assertEquals("Hole still open: fill with dirt",ProblemRow.words("PIT_OPEN: fill with dirt"));
    }
    @Test void reasonsUseWholeCodesAndRemainReadableForNewReasons() {
        assertEquals("Cannot reach the block: no dry route", ProblemRow.words("CLEAR_UNREACHABLE: no dry route"));
        assertEquals("Scaffold budget: need 80 blocks", ProblemRow.words("SCAFFOLD_BUDGET: need 80 blocks"));
        assertEquals("Path is blocked", ProblemRow.words("PATH_BLOCKED"));
        assertEquals("Cannot see a face to click: wall in the way", ProblemRow.words("NO_LOS: wall in the way"));
        assertEquals("Wait for a safe route", ProblemRow.words("Wait for a safe route"));
    }
    @Test void fluidReasonIsShortAndKeepsAnActionThePlayerCanTake() {
        String reason="FLUID_ESCAPE: water would escape to 1000 cells";
        assertEquals("Fluid would flow into cells the schematic keeps dry.", ProblemRow.words(reason));
        assertTrue(ProblemRow.actionFor(reason).contains("Close the leak"));
        assertEquals("101, -56, 705",new ProblemRow(null,"Trapdoor",101,-56,705,"","").coordinates());
        assertEquals("",new ProblemRow(null,"Stone",null,null,null,"","").coordinates());
    }
}
