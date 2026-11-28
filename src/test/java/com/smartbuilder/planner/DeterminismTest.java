package com.smartbuilder.planner;

import org.junit.jupiter.api.Test;

import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Same input + same seed must give exactly the same plan. */
class DeterminismTest {
    static Scene randomScene(long seed) {
        Random r = new Random(seed);
        Scene s = new Scene().player(-2, 0, 3);
        for (int y = 0; y < 5; y++) {
            for (int z = 0; z < 7; z++) {
                for (int x = 0; x < 7; x++) {
                    boolean shell = x == 0 || z == 0 || x == 6 || z == 6 || y == 0;
                    if (r.nextDouble() < (shell ? 0.85 : 0.3)) s.targets.add(new Target(new Pos(x, y, z), '#', BlockRules.solid()));
                }
            }
        }
        return s;
    }

    @Test
    void sameInputAndSeedGiveTheSamePlan() {
        Plan a = new Planner(randomScene(7).input()).plan();
        Plan b = new Planner(randomScene(7).input()).plan();
        assertEquals(a.steps(), b.steps(), "two runs with the same input and seed produced different plans");
        assertEquals(a.stats().placed(), b.stats().placed());
    }

    @Test
    void differentSeedsBothGiveValidPlans() {
        for (long seed : new long[]{1, 2, 3}) {
            Scene s = randomScene(7);
            s.config = s.config.withSeed(seed);
            Scene.Outcome o = s.run();
            assertTrue(o.validation().ok(), "seed " + seed + ": " + o.validation().errors());
        }
    }
}
