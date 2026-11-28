package com.smartbuilder.planner;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The scaffold comes down in the order that needs the least walking (2026-10-02: "plan the cleanup order to minimise walking between pillars"): the block that
 * can be broken from where the player already stands first, then from the nearest other stand, the highest block among equally far ones. Before, every round
 * took the highest block of the whole build, which sends the player back and forth between towers. Every scene also goes through the independent validator
 * ({@link Check#allPlaced}): the order is a choice, never a way round a rule.
 */
class CleanupOrderTest {
    @Test
    void fourTowersAreNotCleanedUpByWalkingBackAndForth() {
        Scene s = new Scene().player(-2, 0, 0);
        for (int y = 0; y < 12; y++) {
            s.layers(0, y, 0, "#");
            s.layers(0, y, 6, "#");
            s.layers(6, y, 0, "#");
            s.layers(6, y, 6, "#");
        }
        PlanMetrics m = PlanMetrics.of(Check.allPlaced(s).plan());
        // measured: highest-first 16 stand changes / 40.3 blocks of walking, nearest-first 10 / 35.3
        assertTrue(m.standChanges() <= 12, "stand changes " + m);
        assertTrue(m.walkDistance() <= 38.0, "walking " + m);
        assertTrue(m.rebuiltScaffold() <= 12, "scaffold built twice " + m);
    }

    @Test
    void aHollowTowerNeedsNoMoreWalkingThanBefore() {
        Scene s = new Scene().player(-2, 0, 1);
        String ring = "###\n#.#\n###";
        for (int y = 0; y < 6; y++) s.layers(0, y, 0, ring);
        s.layers(0, 6, 0, "###\n###\n###");
        PlanMetrics m = PlanMetrics.of(Check.allPlaced(s).plan());
        assertTrue(m.walkDistance() <= 61.3, "walking " + m); // measured before: 61.23, after: 60.05
    }

    @Test
    void aPillarTheOwnerStandsOnIsPillaredDownToTheGround() {
        // MEASURED in game (2026-10-02, tools/baseline/*cleanup*): a block under the feet comes down in 9 ticks (the vanilla floor: the cooldown runs during the
        // fall), a block broken from the ground in 11 - 13, and stepping off a 3-high pillar to a ground stand cost 50 ticks of walking. So the pillar he stands
        // on goes down from the top, all of it; the owner's idea (pillar down only while taller than reach, the rest from the ground) assumed the fall costs time.
        Scene s = new Scene().player(-2, 0, 0);
        for (int y = 0; y < 10; y++) s.layers(0, y, 0, "#");
        Scene.Outcome o = Check.allPlaced(s);
        long below = o.plan().steps().stream().filter(st -> st.action() == Plan.Action.BREAK_BELOW).count();
        long fromGround = o.plan().steps().stream().filter(st -> st.type() == Plan.StepType.BREAK_TEMP && st.action() == Plan.Action.BREAK).count();
        assertTrue(below >= 8, "the whole pillar of 8 is pillared down from the top: " + below);
        assertTrue(fromGround == 0, "nothing is broken from the ground: " + fromGround);
    }
}
