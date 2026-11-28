package com.smartbuilder.planner;

import com.smartbuilder.planner.Plan.ManualReason;
import com.smartbuilder.planner.Plan.PlanStep;
import com.smartbuilder.planner.Plan.StepType;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * LESSONS.md S5-16 / S5-17: the pond scenarios of the in-game verification pass ({@code BuildSelfTest.pondInsideTheBuild} and
 * {@code pondLeakingOutsideTheBuild}), reproduced offline with exactly their geometry: four 6-high stone corner pillars (the schematic, so
 * its box is 7 x 6 x 7 and everything else in it is AIR to clear) and a pool of terrain water on the ground - 3 blocks wide (z = 2..4), held in
 * by dirt on every side that touches it (no corners) - from x0 to x1 (x1 may run out of the box: the box ends at x = 6).
 */
class PondScenarioTest {
    private static Scene scene(int x0, int x1, int zLo, int zHi) {
        int width = Math.max(7, x1 + 3);
        Scene s = new Scene().player(-3, 0, 3);
        char[][] rows = new char[7][width];
        for (int y = 0; y < 6; y++) {
            for (char[] r : rows) java.util.Arrays.fill(r, '.');
            for (int cz : new int[]{0, 6}) for (int cx : new int[]{0, 6}) rows[cz][cx] = '#';
            if (y == 0) {
                for (int x = x0; x <= x1; x++) {
                    rows[zLo - 1][x] = 'd';
                    rows[zHi + 1][x] = 'd';
                    for (int z = zLo; z <= zHi; z++) rows[z][x] = 'W';
                }
                for (int z = zLo; z <= zHi; z++) {
                    rows[z][x0 - 1] = 'd';
                    rows[z][x1 + 1] = 'd';
                }
            }
            StringBuilder sb = new StringBuilder();
            for (int z = 0; z < 7; z++) sb.append(new String(rows[z])).append(z < 6 ? "\n" : "");
            s.layers(0, y, 0, sb.toString());
        }
        // what the exporter would list to clear: the real blocks inside the box that the schematic marks AIR (x <= 6)
        for (Map.Entry<Pos, Character> e : s.terrain.entrySet()) if (e.getKey().x() <= 6) s.clear.add(e.getKey());
        return s;
    }

    /** The corner pillars and a one-block-wide channel RAISED off the ground (floor at y = 1, water at y = 2, walls and caps at y = 2): no spot on the ground sees into it. */
    private static Scene raisedChannel(int x0, int x1) {
        Scene s = new Scene().player(-3, 0, 3);
        for (int y = 0; y < 6; y++) {
            char[][] rows = new char[7][7];
            for (char[] r : rows) java.util.Arrays.fill(r, '.');
            for (int cz : new int[]{0, 6}) for (int cx : new int[]{0, 6}) rows[cz][cx] = '#';
            if (y == 1) for (int x = x0; x <= x1; x++) rows[3][x] = 'd';
            if (y == 2) {
                for (int x = x0; x <= x1; x++) {
                    rows[2][x] = 'd';
                    rows[4][x] = 'd';
                    rows[3][x] = 'W';
                }
                rows[3][x0 - 1] = 'd';
                rows[3][x1 + 1] = 'd';
            }
            StringBuilder sb = new StringBuilder();
            for (int z = 0; z < 7; z++) sb.append(new String(rows[z])).append(z < 6 ? "\n" : "");
            s.layers(0, y, 0, sb.toString());
        }
        for (Map.Entry<Pos, Character> e : s.terrain.entrySet()) s.clear.add(e.getKey());
        return s;
    }

    private static List<PlanStep> steps(Scene.Outcome o, StepType t) {
        return o.plan().steps().stream().filter(st -> st.type() == t).toList();
    }

    /** The scaffold blocks the plan puts INTO the cells of the pond (its seals), not the pillars it builds to reach things. */
    private static java.util.Set<Pos> seals(Scene s, Scene.Outcome o) {
        java.util.Set<Pos> water = new java.util.HashSet<>();
        for (Map.Entry<Pos, Character> e : s.terrain.entrySet()) if (e.getValue() == 'W') water.add(e.getKey());
        // (distinct cells: once a pond cell is cleared a later pillar block may stand in it again - that is not a seal)
        java.util.Set<Pos> sealed = new java.util.HashSet<>();
        for (PlanStep st : steps(o, StepType.PLACE_TEMP)) if (water.contains(st.pos())) sealed.add(st.pos());
        return sealed;
    }

    @Test
    void aPondFullyInsideTheBuildAreaIsSealedBrokenAndGone() {
        Scene sc = scene(2, 4, 2, 4);
        Scene.Outcome o = sc.run();
        assertTrue(o.validation().ok(), () -> o.validation().errors() + "\n" + o.plan().log());
        assertEquals(0, o.plan().manualSteps().size(), o.plan().manualSteps().toString());
        assertEquals(24, o.placed(), "the four pillars");
        // 12 dirt cells are mined; the 9 water cells are sealed with a scaffold block each, which then comes down again
        assertTrue(steps(o, StepType.BREAK_WORLD).size() >= 12, "mined: " + steps(o, StepType.BREAK_WORLD).size());
        assertEquals(9, seals(sc, o).size(), "seals: " + seals(sc, o));
        assertTrue(o.plan().steps().size() < 600, "steps: " + o.plan().steps().size());
    }

    @Test
    void aPondThatLeaksOutsideTheBuildAreaIsLeftAloneInFullAndReported() {
        Scene sc = scene(4, 8, 2, 4);
        Scene.Outcome o = sc.run();
        assertTrue(o.validation().ok(), () -> o.validation().errors() + "\n" + o.plan().log());
        assertEquals(24, o.placed(), "the four pillars are built");
        assertTrue(steps(o, StepType.BREAK_WORLD).isEmpty(), "nothing of the pond is touched: " + steps(o, StepType.BREAK_WORLD));
        assertTrue(seals(sc, o).isEmpty(), "nothing is sealed: " + seals(sc, o));
        // 9 water cells and the 9 dirt cells of the pool that are inside the box, every one touching the water that stays
        assertEquals(9 + 9, o.plan().manualSteps().size(), o.plan().manualSteps().toString());
        for (PlanStep m : o.plan().manualSteps()) assertEquals(ManualReason.WOULD_FLOOD, m.reason(), m.toString());
    }

    /**
     * A 1-block-wide channel walled in on every side (its inside can only be seen from above): sealing it cell by cell walls the sealer in (each
     * seal blocks the view of the next). Half sealed would be dangerous - the cleanup takes the seals down again and the water that was not
     * sealed flows out over the site - so the whole body is sealed or none of it is: the plan must be valid, must not seal or mine any of it,
     * and must say why.
     */
    @Test
    void aWalledInChannelIsSealedWholeOrLeftAloneNeverHalfSealed() {
        Scene sc = raisedChannel(2, 4);
        Scene.Outcome o = sc.run();
        assertTrue(o.validation().ok(), () -> o.validation().errors() + "\n" + o.plan().log());
        assertEquals(24, o.placed());
        boolean allGone = o.plan().manualSteps().isEmpty();
        if (allGone) {
            assertEquals(3, seals(sc, o).size(), "sealed: " + seals(sc, o));
        } else {
            for (PlanStep m : o.plan().manualSteps()) assertEquals(ManualReason.WOULD_FLOOD, m.reason(), m.toString());
            assertTrue(seals(sc, o).isEmpty(), "half sealed: " + seals(sc, o));
        }
    }
}
