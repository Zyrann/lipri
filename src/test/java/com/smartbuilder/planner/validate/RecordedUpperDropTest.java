package com.smartbuilder.planner.validate;

import com.smartbuilder.planner.*;
import com.smartbuilder.planner.io.PlanInputFile;
import com.smartbuilder.walk.RouteBuilder;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class RecordedUpperDropTest {
    @Test void aTrapdoorBelowTheDepartureFloorDoesNotBlockTheRecordedThreeBlockDrop() throws Exception {
        var data = PlanInputFile.read(Files.readString(Path.of("src/test/resources/regression/slime_upper_drop.json")));
        var world = data.toPlanInput(PlannerConfig.defaults()).world();
        var independent = new Motion(new VWorld(87,-64,5994,116,-28,6016,world),3);
        assertTrue(independent.reachable(new int[]{104,-37,6007},new int[]{104,-40,6009}),
            "the independent replay accepts a walking route between the recorded stands");
        assertTrue(independent.edge(104,-37,6008,103,-40,6008), "the drop beside the lower plates is physically clear");
        var grid = new Grid(87,-64,5994,116,-28,6016);
        for (int x=87;x<=116;x++) for (int y=-64;y<=-28;y++) for (int z=5994;z<=6016;z++) {
            var rules=world.rulesAt(x,y,z);
            if (!rules.equals(BlockRules.AIR)) grid.fill(grid.idx(x,y,z),world.stateAt(x,y,z),rules);
        }
        var walk = new Walk(grid,3);
        walk.setDescend(false); // exactly the live walker's non-destructive graph
        int start=grid.idx(104,-37,6007), goal=grid.idx(104,-40,6009);
        walk.setLowPassages(false);
        var standing = RouteBuilder.build(grid,walk,start,goal,104.5,6009.5,null);
        assertNotNull(standing, "the standing planner's recorded route");
        System.out.println("Recorded standing route: " + standing);
        walk.setLowPassages(true);
        assertNotNull(RouteBuilder.build(grid,walk,start,goal,104.5,6009.5,null),
            "enabling dry low passages must preserve this already safe standing drop");
        grid.set(grid.idx(104,-36,6008),123,world.rulesAt(104,-39,6008));
        assertFalse(walk.valid(grid.idx(104,-37,6008)), "a plate in the actual departure body still blocks the stand");
    }
}
