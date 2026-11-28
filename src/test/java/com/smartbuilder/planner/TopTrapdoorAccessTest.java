package com.smartbuilder.planner;

import com.smartbuilder.McBootstrap;
import com.smartbuilder.export.BlockRulesMapper;
import net.minecraft.block.Blocks;
import net.minecraft.block.enums.BlockHalf;
import net.minecraft.state.property.Properties;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class TopTrapdoorAccessTest {
    @Test void theActualTwoPlateExitRequiresCrouchingAndKeepsThatOnTheRoute() {
        McBootstrap.init();
        var bottom = Blocks.OAK_TRAPDOOR.getDefaultState();
        Grid grid = new Grid(102, -43, 6007, 107, -35, 6009);
        int inside = grid.idx(105, -41, 6008), exit = grid.idx(104, -40, 6008);
        grid.fill(inside, 1, BlockRulesMapper.rulesFor(Blocks.SOUL_SAND.getDefaultState()));
        int outside = grid.idx(103, -41, 6008);
        grid.fill(outside, 1, BlockRules.solid());
        grid.fill(grid.idx(104, -41, 6008), 1, BlockRules.solid());
        grid.fill(exit, 2, BlockRulesMapper.rulesFor(bottom));
        int ceiling = grid.idx(104, -39, 6008);
        grid.fill(ceiling, 3, BlockRulesMapper.rulesFor(bottom.with(Properties.BLOCK_HALF, BlockHalf.TOP)));
        Walk walk = new Walk(grid, 3);
        walk.setDescend(false);
        var costs = new WalkDistance(grid, walk);
        walk.setLowPassages(false);
        assertTrue(costs.from(outside, inside) >= 24, "standing cannot cross the two-plate exit");
        walk.setLowPassages(true);
        assertTrue(costs.from(outside, inside) < 5, "enabling crouching must invalidate the old travel graph");
        assertTrue(walk.valid(exit));
        assertTrue(walk.requiresSneak(exit), "only a 1.5-high crouched body fits in the 1.625 gap");
        var route = com.smartbuilder.walk.RouteBuilder.build(grid, walk, inside, exit, 104.5, 6008.5, null);
        assertNotNull(route);
        assertTrue(route.last().crouch());
        assertTrue(route.last().withPoint(104.4, 6008.5).crouch());
        assertNotNull(com.smartbuilder.walk.RouteBuilder.build(grid, walk, outside, inside, 105.5, 6008.5, null),
            "the 0.3125 step from soul sand must clear the solid block below the exit floor");
        grid.set(ceiling, 4, BlockRules.solid());
        assertFalse(walk.valid(exit), "a full block closes the opening below crouching height");
    }

    @Test void dryCeilingPlateLeavesTheElevatorExitOpenButWaterStillBlocksIt() {
        McBootstrap.init();
        var state = Blocks.OAK_TRAPDOOR.getDefaultState().with(Properties.BLOCK_HALF, BlockHalf.TOP);
        var dry = BlockRulesMapper.rulesFor(state);
        Grid grid = new Grid(102, -42, 6007, 106, -36, 6009);
        int outside = grid.idx(104, -41, 6008), inside = grid.idx(105, -41, 6008);
        grid.fill(outside, 1, BlockRules.solid());
        grid.fill(inside, 1, BlockRules.solid());
        int ceiling = grid.idx(104, -39, 6008);
        grid.fill(ceiling, 2, dry);
        Walk walk = new Walk(grid, 3);
        assertTrue(walk.valid(outside), "1.8-high body fits below the plate at feet + 1.8125");
        int[] neighbors = new int[walk.maxEdges];
        int n = walk.neighbors(inside, neighbors);
        assertTrue(java.util.Arrays.stream(neighbors, 0, n).anyMatch(c -> c == outside));
        grid.set(ceiling, 3, BlockRulesMapper.rulesFor(state.with(Properties.WATERLOGGED, true)));
        assertFalse(walk.valid(outside), "a dry-route certificate cannot pass through the wet cell");
        grid.set(ceiling, 4, BlockRulesMapper.rulesFor(state.with(Properties.OPEN, true)));
        assertTrue(walk.valid(outside), "the centre body clears the upright edge");
        // Yarn TrapdoorBlock.NORTH_SHAPE occupies z=13/16..1.
        int south = grid.idx(104, -41, 6009);
        grid.set(south, 1, BlockRules.solid());
        n = walk.neighbors(outside, neighbors);
        assertFalse(java.util.Arrays.stream(neighbors, 0, n).anyMatch(c -> c == south),
            "the player cannot walk through that upright edge");
    }
}
