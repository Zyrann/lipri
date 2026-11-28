package com.smartbuilder.execute;

import net.minecraft.util.math.BlockPos;
import org.junit.jupiter.api.Test;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;

class PlanningStartTest {
    @Test void theRecordedSlimeOverhangUsesTheTreadSupportingThePlayer() {
        BlockPos feet = new BlockPos(101, -49, 6003);
        BlockPos tread = new BlockPos(101, -50, 6002);
        assertEquals(tread.up(), ExecContext.planningFeet(feet, Optional.of(tread), true));
        assertEquals(feet, ExecContext.planningFeet(feet, Optional.of(tread), false));
        assertEquals(feet, ExecContext.planningFeet(feet, Optional.empty(), true));
    }
}
