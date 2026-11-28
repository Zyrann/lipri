package com.smartbuilder.planner;

import com.smartbuilder.planner.validate.PlanValidator;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class LocalityCleanupRegressionTest {
    @Test void enclosedStructuresKeepAccessUntilEveryTemporaryBlockIsRemoved() {
        // These seeds exposed cleanup routes and local stand choices that abandoned scaffold.
        for (int seed : new int[]{80, 140, 180, 181, 220}) {
            System.out.println("Checking cleanup regression seed " + seed);
            var input = FuzzTest.generate(seed).input();
            var planner = new Planner(input);
            var plan = planner.plan();
            var validation = PlanValidator.validate(input, plan);
            assertTrue(validation.ok(), () -> "case " + seed + ": " + validation.errors());
            // Validate the returned plan, including any bounded reorder: the
            // independent replay above rejects every leftover owned scaffold.
        }
    }
}
