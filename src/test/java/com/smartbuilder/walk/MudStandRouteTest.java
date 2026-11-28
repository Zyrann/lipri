package com.smartbuilder.walk;

import com.smartbuilder.McBootstrap;
import com.smartbuilder.export.BlockRulesMapper;
import com.smartbuilder.planner.BlockRules;
import com.smartbuilder.planner.Grid;
import com.smartbuilder.planner.Walk;
import net.minecraft.block.Block;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The spot where the "restarted while standing" scenario of runSelftest failed with WALK NO_PATH: the goal stand is a mud block (0.875 high) with a
 * bamboo sapling in its feet cell, one cell away from the player, over cobblestone. The layout is the walker's own log line
 * ("WALK NO_PATH diagnosis"), so the route search can be reproduced without a game.
 */
class MudStandRouteTest {
    @BeforeAll
    static void boot() {
        McBootstrap.init();
    }

    /** Layers (bottom to top) of the 3 x 3 windows around the player (-67,-54,214), rows from north (z 213) to south (z 215). */
    private static final int MIN_X = -70, MAX_X = -64, MIN_Y = -57, MAX_Y = -51, MIN_Z = 211, MAX_Z = 218;

    private static void put(Grid g, int x, int y, int z, Block b) {
        BlockState s = b.getDefaultState();
        g.fill(g.idx(x, y, z), Block.getRawIdFromState(s), BlockRulesMapper.rulesFor(s));
    }

    private static Grid world() {
        Grid g = new Grid(MIN_X, MIN_Y, MIN_Z, MAX_X, MAX_Y, MAX_Z);
        Block c = Blocks.COBBLESTONE;
        // y -55 (the floor layer)
        put(g, -68, -55, 214, c);
        put(g, -67, -55, 214, c);
        put(g, -68, -55, 215, Blocks.MUD);
        put(g, -67, -55, 215, c);
        // the goal window's floor row: mud (-69,-55,215), cobblestone around it
        put(g, -69, -55, 214, c);
        put(g, -69, -55, 215, Blocks.MUD);
        put(g, -69, -55, 216, c);
        put(g, -68, -55, 216, c);
        put(g, -67, -55, 216, c);
        // y -54 (feet layer)
        put(g, -68, -54, 215, Blocks.BAMBOO_SAPLING);
        put(g, -67, -54, 215, c);
        put(g, -66, -54, 215, c);
        put(g, -69, -54, 216, c);
        put(g, -68, -54, 216, Blocks.GLASS);
        put(g, -67, -54, 216, c);
        // y -53 (head layer)
        put(g, -67, -53, 215, c);
        put(g, -69, -53, 214, c);
        put(g, -69, -53, 215, c);
        put(g, -69, -53, 216, c);
        put(g, -67, -53, 216, c);
        return g;
    }

    @Test
    void theMudStandWithASaplingCanBeWalkedTo() {
        Grid g = world();
        Walk walk = new Walk(g, 3);
        walk.setDescend(false);
        int start = g.idx(-67, -55, 214), mid = g.idx(-68, -55, 214), goal = g.idx(-68, -55, 215);
        assertTrue(walk.valid(start) && walk.valid(mid) && walk.valid(goal), "all three are stands");
        assertNotNull(RouteBuilder.build(g, walk, mid, goal, -67.5, 215.5, null), "one step down onto the mud");
        assertNotNull(RouteBuilder.build(g, walk, start, goal, -67.5, 215.5, null), "two steps, the last one down onto the mud");
    }

    /** ROOT CAUSE of the failure: the Dijkstra queue keys are rounded to 1/64, and 1.2 (a step onto a slab or mud block) became 1.203, which the stale check
     *  compared exactly against 1.2 - so the node was discarded before it was expanded. Any cost that rounds up hit it. */
    @Test
    void aStepOntoAnythingThatCostsAFractionIsNotDiscardedAsStale() {
        Grid g = world();
        Walk walk = new Walk(g, 3);
        walk.setDescend(false);
        Route r = RouteBuilder.build(g, walk, g.idx(-68, -55, 214), g.idx(-68, -55, 215), -67.5, 215.5, null);
        assertNotNull(r);
        assertTrue(r.size() >= 2, "the route has the start and the mud stand");
    }
}
