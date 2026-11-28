package com.smartbuilder.planner;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class BreakRayGeometryTest {
    @Test void reusedFaceGeometryDoesNotReuseVisibilityAcrossWorldEdits() {
        var g = new Grid(-6,-3,-6,6,7,6);
        var solid = BlockRules.solid();
        for (int x=-6;x<=6;x++) for (int z=-6;z<=6;z++) g.set(g.idx(x,-1,z),1,solid);
        int target = g.idx(0,2,0);
        g.set(target,1,solid);
        for (int y=0;y<=5;y++) for (int x=-2;x<=2;x++) for (int z=-2;z<=2;z++)
            if (Math.abs(x)==2 || Math.abs(z)==2) g.set(g.idx(x,y,z),1,solid);
        for (int x=-2;x<=2;x++) for (int z=-2;z<=2;z++) g.set(g.idx(x,5,z),1,solid);
        int from=g.idx(-4,-1,0);
        var walk=new Walk(g,3);
        var reach=new Reach(walk,g.size);
        reach.recompute(from);
        var placer=new Placer(g,walk,reach,4.25);
        assertNull(placer.findBreak(target,from), "solid walls block every target ray");
        for (int y=0;y<=4;y++) g.clear(g.idx(-2,y,0));
        reach.recompute(from);
        var opened=placer.findBreak(target,from);
        assertNotNull(opened, "a later opening must immediately expose the actual face");
        assertEquals(target,opened.neighbor());
        assertTrue(Geometry.lineClear(g,opened.px(),walk.feet(opened.stand())
            +(opened.sneak()?PlayerModel.EYE_SNEAK:PlayerModel.EYE_STAND),opened.pz(),opened.hx(),opened.hy(),opened.hz()));
    }
}
