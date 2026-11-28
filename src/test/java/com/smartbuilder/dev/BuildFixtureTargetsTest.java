package com.smartbuilder.dev;

import com.smartbuilder.McBootstrap;
import net.minecraft.block.Blocks;
import net.minecraft.state.property.Properties;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import org.junit.jupiter.api.Test;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.*;

class BuildFixtureTargetsTest {
    @Test void bothSlimePistonHeadsRemainInTheNativeAcceptanceCount() {
        McBootstrap.init();
        for (int y : new int[]{19,23}) {
            var headPos = new BlockPos(7,y,7);
            var head = Blocks.PISTON_HEAD.getDefaultState().with(Properties.FACING, Direction.NORTH);
            var base = Blocks.STICKY_PISTON.getDefaultState().with(Properties.FACING, Direction.NORTH).with(Properties.EXTENDED,true);
            var raw = Map.of(headPos, head, headPos.south(), base);
            assertTrue(BuildSelfTest.expectedInSurvival(headPos,head,raw));
            assertFalse(BuildSelfTest.expectedInSurvival(headPos,head,Map.of(headPos,head)), "orphan heads remain impossible in survival");
            assertFalse(BuildSelfTest.expectedInSurvival(headPos,head,Map.of(headPos,head,headPos.south(),base.with(Properties.EXTENDED,false))));
        }
    }

    @Test void creativeOnlyCellsAreStillExcludedFromSurvivalTargets() {
        McBootstrap.init();
        assertFalse(BuildSelfTest.expectedInSurvival(BlockPos.ORIGIN,Blocks.BARRIER.getDefaultState(),Map.of()));
        assertTrue(BuildSelfTest.expectedInSurvival(BlockPos.ORIGIN,Blocks.BUBBLE_COLUMN.getDefaultState(),Map.of()));
    }
}
