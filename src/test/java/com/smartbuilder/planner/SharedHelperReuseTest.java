package com.smartbuilder.planner;

import java.util.Set;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class SharedHelperReuseTest {
    @Test void oppositeFacingTargetsShareOneHelperInsteadOfBuildingItTwice() {
        for (int height : new int[]{0, 2}) {
            Scene scene = new Scene().player(-2, 0, 0);
            // Side-facing components on opposite sides of the same empty cell
            // need the same helper face, rather than separate support columns.
            scene.legend.put('a', new Scene.Def(BlockRules.solid().withAllowedClickFaces(Set.of(Face.EAST)), false));
            scene.legend.put('b', new Scene.Def(BlockRules.solid().withAllowedClickFaces(Set.of(Face.WEST)), false));
            scene.layers(0, height, 0, "a.b");
            var result = Check.allPlaced(scene);
            var metrics = PlanMetrics.of(result.plan());
            System.out.println("Shared helper at height " + height + ": " + metrics);
            assertTrue(metrics.tempSteps() <= 2 * (height + 1), "one column, placed once and removed completely: " + metrics);
            assertEquals(0, metrics.rebuiltScaffold(), "keep the common click face until both targets are built");
        }
    }
}
