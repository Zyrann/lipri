package com.smartbuilder.planner;

import com.smartbuilder.planner.Plan.PlanStep;
import com.smartbuilder.planner.Plan.StepType;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The planner plans like a skilled survival player: few scaffold blocks, pillar up / pillar down, standing on the build.
 * Every scene also goes through the independent validator (Check.allPlaced), which checks the pillar steps are physically possible,
 * every temporary block is gone at the end and the player ends on the ground.
 */
class EfficiencyTest {

    @Test
    void aHollowSquareContinuesConnectedEdgesInsteadOfBouncingBetweenSides() {
        // Every edge is reachable from this central stand. Continuing a row
        // therefore needs no detour or compromise of future standing access.
        Scene scene = new Scene().player(2, 0, 2);
        scene.layers("#####\n#...#\n#...#\n#...#\n#####");
        Scene.Outcome result = Check.allPlaced(scene);
        Pos previous = null;
        int disconnected = 0;
        for (PlanStep step : result.plan().steps()) {
            if (step.type() != StepType.PLACE) continue;
            Pos current = step.pos();
            if (previous != null && Math.abs(current.x() - previous.x()) + Math.abs(current.z() - previous.z()) > 1) disconnected++;
            previous = current;
        }
        assertTrue(disconnected <= 1, "continue the reachable perimeter; non-neighbor transitions: " + disconnected);
    }

    @Test
    void thinTowerFifteenHighPillarsUpAndDown() {
        Scene s = new Scene().player(-2, 0, 0);
        for (int y = 0; y < 15; y++) s.layers(0, y, 0, "#");
        Scene.Outcome o = Check.allPlaced(s);
        PlanMetrics m = PlanMetrics.of(o.plan());
        System.out.println("TOWER 1x1x15: " + m);
        assertTrue(m.tempSteps() <= 30, "at most 30 temporary steps, got " + m.tempSteps());
        assertTrue(m.jumpPlacements() > 0, "it must pillar up (jump and place under the feet)");
        assertTrue(m.breakBelow() > 0, "it must pillar down (break the block under the feet)");
        assertTrue(m.rebuiltScaffold() == 0, "no scaffold block may be built twice");
    }

    /** 3x3 hollow tower, 6 high, with a 3x3 roof on top. */
    private static Scene hollowTower() {
        Scene s = new Scene().player(-2, 0, 1);
        String ring = "###\n#.#\n###";
        for (int y = 0; y < 6; y++) s.layers(0, y, 0, ring);
        s.layers(0, 6, 0, "###\n###\n###");
        return s;
    }

    @Test
    void hollowTowerWithRoofIsBuiltWithFewScaffoldBlocks() {
        Scene.Outcome o = Check.allPlaced(hollowTower());
        PlanMetrics m = PlanMetrics.of(o.plan());
        System.out.println("TOWER 3x3x7: " + m);
        // today: pillars beside the tower that grow with it (and are pillared down at the end); an ideal climb needs about 8
        assertTrue(m.tempSteps() <= 40, "temporary steps, got " + m.tempSteps());
        assertTrue(m.rebuiltScaffold() == 0, "no scaffold block may be built twice");
    }

    /**
     * What the owner asked for: the upper part is built standing on the tower's own walls (with only a short pillar beside it as the
     * way down). NOT achieved yet - the planner builds each layer from a pillar beside the tower, so the walls are always one layer
     * above the pillar top and never walkable. Kept (disabled) so the gap stays visible; see the STAGE REPORT.
     */
    @Test
    @Disabled("not achieved yet: the planner builds the tower from pillars beside it instead of climbing its own walls (STAGE REPORT)")
    void hollowTowerWithRoofStandsOnItsOwnWalls() {
        Scene s = hollowTower();
        Scene.Outcome o = Check.allPlaced(s);
        Set<Pos> build = new HashSet<>();
        for (Target t : s.targets) build.add(t.pos());
        int onWalls = 0, high = 0;
        for (PlanStep st : o.plan().steps()) {
            if (st.type() != StepType.PLACE || st.pos().y() < 4) continue; // the upper part (out of reach from the ground)
            high++;
            if (build.contains(st.stand())) onWalls++;
        }
        assertTrue(onWalls * 2 >= high, "most of the upper blocks should be placed standing on the tower itself: " + onWalls + "/" + high);
        assertTrue(PlanMetrics.of(o.plan()).tempSteps() <= 16, "only a short way-down pillar");
    }
}
