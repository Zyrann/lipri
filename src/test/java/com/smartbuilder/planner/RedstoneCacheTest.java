package com.smartbuilder.planner;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Two lookahead branches can have equal journal lengths while carrying different power. */
class RedstoneCacheTest {
    @Test
    void aGateDoesNotReuseTheVerdictOfAnotherBranchAtTheSameUndoDepth() {
        Scene scene = new Scene();
        scene.legend.put('L', new Scene.Def(Rs.lever(Face.EAST), true));
        scene.legend.put('G', new Scene.Def(Rs.glass(), true));
        scene.legend.put('M', new Scene.Def(Rs.dropper(Face.UP), true));
        scene.def('D', Rs.dust());
        scene.layers("LGDM", "...#");
        Planner planner = new Planner(scene.input()).initForTest();
        Grid grid = planner.g;
        int changed = grid.idx(1, 0, 0), dust = grid.idx(2, 0, 0);
        int before = grid.mark();
        grid.set(changed, 'G', Rs.glass());
        int branchDepth = grid.mark();
        assertNull(planner.redstoneNote(dust));
        grid.rollback(before);
        grid.set(changed, '#', Rs.stone());
        assertEquals(branchDepth, grid.mark());
        assertNotNull(planner.redstoneNote(dust), "the conductor carries the lever into dust and the unfinished dropper");
    }

    @Test
    void scaffoldScreeningDoesNotReusePowerFromAnotherBranch() {
        Scene scene = new Scene();
        scene.legend.put('S', new Scene.Def(Rs.redstoneBlock(), true));
        scene.legend.put('G', new Scene.Def(Rs.glass(), true));
        scene.legend.put('M', new Scene.Def(Rs.dropper(Face.UP), true));
        scene.layers("SG.M", "...#");
        Planner planner = new Planner(scene.input()).initForTest();
        Grid grid = planner.g;
        int changed = grid.idx(1, 0, 0), scaffold = grid.idx(2, 0, 0);
        int before = grid.mark();
        grid.set(changed, 'G', Rs.glass());
        int branchDepth = grid.mark();
        assertFalse(planner.redstone().scaffoldFires(scaffold));
        grid.rollback(before);
        grid.set(changed, 'R', Rs.repeater(Face.WEST));
        assertEquals(branchDepth, grid.mark());
        assertTrue(planner.redstone().scaffoldFires(scaffold), "the repeater strongly powers the scaffold beside the unfinished dropper");
    }
}
