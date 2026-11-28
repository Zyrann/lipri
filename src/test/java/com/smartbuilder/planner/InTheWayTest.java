package com.smartbuilder.planner;

import com.smartbuilder.planner.Plan.BreakKind;
import com.smartbuilder.planner.Plan.PlanStep;
import com.smartbuilder.planner.Plan.StepType;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Stage 6 (task 3): Clear area IN_THE_WAY clears only the cells the plan really needs, and builds exactly what FULL builds. Every case is planned twice, in
 * FULL and in IN_THE_WAY, both through the independent validator; the numbers of cleared cells are compared.
 */
class InTheWayTest {
    private static String rows(int w, int d, char c) {
        StringBuilder sb = new StringBuilder();
        for (int z = 0; z < d; z++) {
            if (z > 0) sb.append('\n');
            sb.append(String.valueOf(c).repeat(w));
        }
        return sb.toString();
    }

    private static String ring(int w, int d, char wall, char inside) {
        StringBuilder sb = new StringBuilder();
        for (int z = 0; z < d; z++) {
            if (z > 0) sb.append('\n');
            for (int x = 0; x < w; x++) sb.append(x == 0 || z == 0 || x == w - 1 || z == d - 1 ? wall : inside);
        }
        return sb.toString();
    }

    /** The scene of ClearPhaseTest: a 7x7 dirt floor, a hill of 3 dirt blocks in the middle of a hollow room (7x7x4 with a roof). */
    private static Scene hill(PlannerConfig.ClearMode mode) {
        Scene s = new Scene().player(-2, 1, 2).config(PlannerConfig.defaults().withMaxMillis(60_000).withClearMode(mode));
        s.layers(rows(7, 7, 'd'));
        for (int y = 1; y <= 3; y++) s.world.put(new Pos(3, y, 3), 900 + y, BlockRules.solid());
        String wall = ring(7, 7, '#', '.');
        s.layers(0, 1, 0, wall, wall, wall);
        s.layers(0, 4, 0, rows(7, 7, '#'));
        for (int y = 1; y <= 3; y++) for (int z = 1; z < 6; z++) for (int x = 1; x < 6; x++) s.clear.add(new Pos(x, y, z));
        return s;
    }

    private static Set<Pos> cleared(Scene.Outcome o) {
        Set<Pos> out = new HashSet<>();
        for (PlanStep st : o.plan().steps()) if (st.type() == StepType.BREAK_WORLD && (st.breakKind() == BreakKind.CLEAR || st.breakKind() == BreakKind.COLLATERAL)) out.add(st.pos());
        return out;
    }

    private static void allBuilt(Scene s, Scene.Outcome o) {
        assertTrue(o.validation().ok(), () -> o.validation().errors() + " " + o.plan().log());
        assertEquals(0, o.plan().manualSteps().size(), o.plan().manualSteps().toString());
        assertEquals(s.targets.size(), o.placed(), o.plan().stats().toString());
    }

    /** The task's test: the hill scenario, FULL against IN_THE_WAY. */
    @Test
    void theHillScenarioBuildsTheSameAndClearsNoMoreThanFull() {
        Scene full = hill(PlannerConfig.ClearMode.FULL), way = hill(PlannerConfig.ClearMode.IN_THE_WAY);
        Scene.Outcome f = full.run(), w = way.run();
        allBuilt(full, f);
        allBuilt(way, w);
        assertEquals(3, cleared(f).size(), "FULL clears the three cells of the hill");
        assertTrue(cleared(w).size() <= cleared(f).size(), "IN_THE_WAY clears no more than FULL: " + cleared(w) + " against " + cleared(f));
        // whatever IN_THE_WAY cleared, FULL cleared too (it never digs anything FULL would leave)
        assertTrue(cleared(f).containsAll(cleared(w)), cleared(w) + " is not inside " + cleared(f));
        assertEquals(f.placed(), w.placed());
        System.out.println("INTHEWAY hill: FULL clears " + cleared(f).size() + " cell(s), IN_THE_WAY clears " + cleared(w).size());
    }

    /**
     * A big hill (6 x 6 x 4 = 144 cells) inside the placement box but far from anything the plan does: FULL digs all of it, IN_THE_WAY leaves nearly all of it
     * where it is - and both build the room completely.
     */
    private static Scene bigHill(PlannerConfig.ClearMode mode) {
        Scene s = new Scene().player(-3, 1, 3).config(PlannerConfig.defaults().withMaxMillis(60_000).withClearMode(mode));
        s.layers(0, 0, 0, rows(20, 20, 'd')); // the ground (terrain)
        String wall = ring(5, 5, '#', '.');
        s.layers(0, 1, 0, wall, wall, wall); // a small hollow tower at the west edge
        for (int y = 1; y <= 4; y++) for (int z = 10; z <= 15; z++) for (int x = 10; x <= 15; x++) {
            s.world.put(new Pos(x, y, z), 1000 + y, BlockRules.solid());
            s.clear.add(new Pos(x, y, z));
        }
        return s;
    }

    @Test
    void aHillFarFromTheBuildIsLeftAloneAndTheBuildIsComplete() {
        Scene full = bigHill(PlannerConfig.ClearMode.FULL), way = bigHill(PlannerConfig.ClearMode.IN_THE_WAY);
        Scene.Outcome f = full.run(), w = way.run();
        allBuilt(full, f);
        allBuilt(way, w);
        assertEquals(144, cleared(f).size());
        assertTrue(cleared(w).size() < 30, "IN_THE_WAY leaves nearly the whole hill: " + cleared(w).size() + " of 144 cleared");
        System.out.println("INTHEWAY big hill: FULL clears " + cleared(f).size() + ", IN_THE_WAY clears " + cleared(w).size());
        assertEquals(f.placed(), w.placed());
    }

    /**
     * A block walled in by terrain: a ring of dirt (2 high) around the cell of an observer, with the player outside. Nothing can see or reach the cell
     * until some of the ring is dug out, so IN_THE_WAY must clear part of it - and only part of it.
     */
    private static Scene walledIn(PlannerConfig.ClearMode mode) {
        Scene s = new Scene().player(-4, 1, 3).config(PlannerConfig.defaults().withMaxMillis(60_000).withClearMode(mode));
        s.layers(0, 0, 0, rows(9, 9, 'd'));
        s.layers(4, 1, 3, "O");
        for (int y = 1; y <= 3; y++) for (int z = 1; z <= 5; z++) for (int x = 2; x <= 6; x++) {
            if (x == 4 && z == 3 && y == 1) continue; // the observer's own cell
            s.world.put(new Pos(x, y, z), 1100 + y, BlockRules.solid());
            s.clear.add(new Pos(x, y, z));
        }
        return s;
    }

    @Test
    void terrainThatWallsInABlockIsClearedOnlyWhereTheBuildNeedsIt() {
        Scene full = walledIn(PlannerConfig.ClearMode.FULL), way = walledIn(PlannerConfig.ClearMode.IN_THE_WAY);
        Scene.Outcome f = full.run(), w = way.run();
        allBuilt(full, f);
        allBuilt(way, w);
        assertTrue(cleared(w).size() > 0, "something has to be dug to get at the block");
        assertTrue(cleared(w).size() < cleared(f).size(), "but not everything: " + cleared(w).size() + " against " + cleared(f).size());
        System.out.println("INTHEWAY walled in: FULL clears " + cleared(f).size() + ", IN_THE_WAY clears " + cleared(w).size());
    }

    /** Every other mode goes through the same entry point unchanged: FULL is the plan the planner alone makes. */
    @Test
    void otherModesAreThePlainPlan() {
        Scene s = hill(PlannerConfig.ClearMode.FULL);
        Scene.Outcome viaDriver = s.run();
        Plan direct = new Planner(s.input()).plan();
        assertEquals(direct.steps(), viaDriver.plan().steps());
    }

    /** Same input, same answer. */
    @Test
    void theResultIsDeterministic() {
        Scene.Outcome a = walledIn(PlannerConfig.ClearMode.IN_THE_WAY).run(), b = walledIn(PlannerConfig.ClearMode.IN_THE_WAY).run();
        assertEquals(a.plan().steps(), b.plan().steps());
        assertFalse(a.plan().steps().isEmpty());
    }
}
