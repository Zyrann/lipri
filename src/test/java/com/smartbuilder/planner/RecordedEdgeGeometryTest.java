package com.smartbuilder.planner;

import com.google.gson.Gson;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class RecordedEdgeGeometryTest {
    @Test void theMissedFinalClickHasLostItsRouteBackToTheAnchor() throws Exception {
        var scene = FuzzTest.generate(80);
        var targets = new java.util.HashMap<Pos, Target>();
        for (var target : scene.targets) targets.put(target.pos(), target);
        var cells = new Gson().fromJson(Files.readString(Path.of("src/test/resources/regression/seed80-final-cells.json")), Pos[].class);
        for (var cell : cells) {
            var target = targets.get(cell);
            scene.world.put(cell, target.stateId(), target.rules());
        }
        var grid = new Grid(-6,-4,-6,25,16,18);
        for(int x=-6;x<=25;x++) for(int y=-4;y<=16;y++) for(int z=-6;z<=18;z++) {
            var rules=scene.world.rulesAt(x,y,z);
            if(!rules.equals(BlockRules.AIR)) grid.fill(grid.idx(x,y,z),scene.world.stateAt(x,y,z),rules);
        }
        var walk=new Walk(grid,3);
        walk.setDescend(false);
        var reach=new Reach(walk,grid.size);
        int start=grid.idx(19,-1,11), stand=grid.idx(12,0,8), target=grid.idx(13,2,5);
        reach.home=()->start;
        reach.recompute(start);
        assertFalse(reach.contains(stand), "this recorded stand has lost the planner's return route");
        reach.home=null;
        reach.recompute(start);
        assertTrue(reach.contains(stand), "the same stand remains reachable in the forward graph");
        var placer=new Placer(grid,walk,reach,4.25);
        var option=placer.find(target,BlockRules.solid(),start,false,null,-1,true);
        System.out.println("Recorded edge option="+option);
        assertNotNull(option,"the final-world edge click must be repeatable with the existing margins");
    }
}
