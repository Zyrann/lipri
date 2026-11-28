package com.smartbuilder.planner;

import org.junit.jupiter.api.Test;
import java.util.List;
import java.util.Set;
import static org.junit.jupiter.api.Assertions.*;

class PillarAccessDependencyTest {
    @Test void aDistantGroundBarrierCannotCutOffTheOnlyCertifiedPillarBase() {
        var planner = towerApproach();
        int barrier = planner.g.idx(-1, 0, 0);
        planner.g.set(barrier, 3, BlockRules.solid());
        assertNull(planner.applyAndVerify(new int[]{barrier}, true, planner.cur, -1),
            "closing a ground route must recheck the target twelve blocks above it");
    }

    @Test void anObstructedColumnIsRecheckedEvenWhenItsBaseStaysReachable() {
        var planner = towerApproach();
        int obstruction = planner.g.idx(0, 2, 0);
        planner.g.set(obstruction, 3, BlockRules.solid().withInteractive(true));
        assertNull(planner.applyAndVerify(new int[]{obstruction}, false, planner.cur, -1),
            "a floating obstruction below the target invalidates its pillar without changing ground reachability");
    }

    private Planner towerApproach() {
        var world = new MapWorldView();
        for (int x = -2; x <= 0; x++) world.put(new Pos(x, -1, 0), 1, BlockRules.solid());
        // The low roof permits walking, but prevents a pillar on either left floor.
        for (int x = -2; x <= -1; x++) world.put(new Pos(x, 2, 0), 1, BlockRules.solid());
        world.put(new Pos(1, 12, 0), 1, BlockRules.solid());
        var target = new Target(new Pos(0, 12, 0), 2,
            BlockRules.solid().withAllowedClickFaces(Set.of(Face.EAST)));
        var planner = new Planner(new PlanInput(List.of(target), world, new Pos(-2, 0, 0), PlannerConfig.defaults())).initForTest();
        int cell = planner.g.idx(target.pos());
        assertNull(planner.witness[cell]);
        assertTrue(planner.revivable[cell], "the reachable right floor permits a real access pillar");
        return planner;
    }
}
