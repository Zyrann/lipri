package com.smartbuilder.execute.solve;

import com.smartbuilder.planner.BlockRules;
import com.smartbuilder.planner.Face;
import com.smartbuilder.planner.MapWorldView;
import com.smartbuilder.planner.Plan;
import com.smartbuilder.planner.Plan.PlanStep;
import com.smartbuilder.planner.PlanInput;
import com.smartbuilder.planner.Planner;
import com.smartbuilder.planner.PlannerConfig;
import com.smartbuilder.planner.Pos;
import com.smartbuilder.planner.Scene;
import com.smartbuilder.planner.Target;
import com.smartbuilder.planner.validate.PlanValidator;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The planner and the executor must agree on what is clickable. WHY (Task C farm-with-filters run): the planner chose to break a scaffold
 * block from a spot where its only click was 0.1 from the corner of a face, on a ray that passed 0.013 blocks from the wall next to it.
 * The executor's aim for a break only tried points 0.25 / 0.5 / 0.75 across a face, and refuses every click whose ray hits another block
 * when the look is off by a quarter degree (the server gets a rounded look). So from the planned spot it "could not see" a block the
 * plan said it could break, waited 100 ticks, re-planned to the same plan, and the build ended in REPLAN_LOOP with 34 scaffold blocks
 * left in the world. Every planned break must be a click the executor's {@link ClickSolver} finds from the planned spot (and from the few
 * hundredths around it that the walker's tolerance allows).
 */
class PlanExecutorAgreementTest {
    private static final double REACH = PlannerConfig.defaults().effectiveReach(); // 4.25
    private static final double JITTER = 0.03; // the planner's own eye slack: the walker stops within this of the planned spot
    private static final int TEMP_STATE = 1_000_000;

    /**
     * The geometry from the failing run, cubes only. The player stands on the scaffold pillar at (-67,-52,217), feet at y=-51,
     * sneaking at (-66.69, 217.31); the scaffold block to break is (-70,-54,216), behind the wall of the build at x -69..-67, z 216.
     * The only click in reach and in sight is on the +z face 0.1 from its top and side edges (the ray passes the wall 0.013 away), which
     * the executor refuses: with the look off by a quarter degree the crosshair lands on the wall. So no plan may rely on it.
     */
    @Test
    void theGrazingClickOnTheScaffoldBlockIsNotOneTheExecutorMakes() {
        FakeView v = new FakeView().floor(-80, -55, -61, 205, 225);
        for (int x = -69; x <= -67; x++) for (int y = -56; y <= -48; y++) v.block(x, y, 216); // the build's wall next to the scaffold block
        for (int y = -60; y <= -52; y++) v.block(-67, y, 217); // the scaffold pillar the player stands on
        v.block(-70, -54, 216); // the block to break
        Posture p = Posture.at(-66.69, -51.0, 217.31, true);
        assertNull(ClickSolver.hit(-70, -54, 216, p, REACH, 0, 0, v), "the ray of the only click grazes the wall: not a click to rely on");
        // the same spot without the wall next to the block: the block is in reach and in sight, so it is the wall that makes the click unsteady
        FakeView open = new FakeView().floor(-80, -55, -61, 205, 225).block(-70, -54, 216);
        for (int y = -60; y <= -52; y++) open.block(-67, y, 217);
        Click c = ClickSolver.hit(-70, -54, 216, p, REACH, 0, 0, open);
        assertNotNull(c, "without the wall the block is found from the same spot");
        assertTrue(c.distance() <= REACH + 1e-9, c.describe());
    }

    /**
     * The whole stuck situation of the run: the finished farm (151 blocks, cubes), 34 scaffold blocks around it, the player on the
     * pillar at (-67,-51,217). The plan takes the scaffold down; every break of it must be a click the executor can make. (Before the
     * fix the first step was the grazing click of the test above.)
     */
    @Test
    void theCleanupThatGotStuckInTheTaskCRunIsPlannedWithClicksTheExecutorMakes() throws IOException {
        List<Target> targets = new ArrayList<>();
        List<Pos> temps = new ArrayList<>();
        Pos feet = null;
        MapWorldView world = new MapWorldView(-61, 1000, BlockRules.solid());
        for (String line : Files.readAllLines(Path.of("src/test/resources/regression/taskc_scaffold_cleanup.txt"))) {
            if (line.isBlank() || line.startsWith("#")) continue;
            String[] f = line.trim().split("\\s+");
            Pos pos = new Pos(Integer.parseInt(f[1]), Integer.parseInt(f[2]), Integer.parseInt(f[3]));
            switch (f[0]) {
                case "R" -> {
                    targets.add(new Target(pos, 1, BlockRules.solid()));
                    world.put(pos, 1, BlockRules.solid());
                }
                case "T" -> {
                    temps.add(pos);
                    world.put(pos, TEMP_STATE, BlockRules.solid());
                }
                case "P" -> feet = pos;
                default -> throw new IllegalStateException(line);
            }
        }
        PlannerConfig cfg = PlannerConfig.defaults().withMaxMillis(60_000);
        PlanInput in = new PlanInput(targets, world, feet, cfg, temps);
        Plan plan = new Planner(in).plan();
        PlanValidator.Result val = PlanValidator.validate(in, plan);
        assertTrue(val.ok(), "the independent check: " + val.errors());
        assertEquals(0, plan.manualSteps().size(), "the scaffold comes down completely");
        FakeView v = new FakeView().floor(-84, -50, -61, 200, 230);
        for (Target t : targets) v.block(t.pos().x(), t.pos().y(), t.pos().z());
        for (Pos t : temps) v.block(t.x(), t.y(), t.z());
        List<String> failures = new ArrayList<>();
        int[] counts = replay(plan, v, "cleanup", failures);
        System.out.println("Task C cleanup: " + counts[0] + " breaks from a spot and " + counts[1] + " pillar-downs, " + failures.size() + " the executor cannot make");
        assertTrue(counts[0] + counts[1] >= 30, "every one of the 34 scaffold blocks is taken down: " + (counts[0] + counts[1]));
        assertTrue(failures.isEmpty(), String.join("\n", failures));
    }

    /** Random cube-only structures: every planned break (from a spot, or pillar-down) is solvable by the executor. */
    @Test
    void everyPlannedBreakIsAClickTheExecutorCanMake() {
        int checked = 0, below = 0, placed = 0;
        List<String> failures = new ArrayList<>();
        for (int i = 0; i < 40; i++) {
            Scene s = scene(i);
            Scene.Outcome o = s.run();
            assertTrue(o.validation().ok(), "case " + i + ": " + o.validation().errors());
            int[] counts = replay(o.plan(), viewOf(s, o.plan()), "case " + i, failures);
            checked += counts[0];
            below += counts[1];
            placed += counts[2];
        }
        System.out.println("plan/executor agreement: " + checked + " planned breaks from a spot, " + below + " pillar-downs and " + placed + " placements checked");
        assertTrue(checked >= 60, "the test must exercise breaks from a spot (only " + checked + ")");
        assertTrue(placed >= 200, "the test must exercise placements (only " + placed + ")");
        assertTrue(failures.isEmpty(), failures.size() + " planned breaks the executor cannot repeat:\n" + String.join("\n", failures));
    }

    // ------------------------------------------------------------------ the check

    /**
     * Replays the plan in the fake live world (cubes) and asks the executor's solver for the click of every BREAK_TEMP step from the
     * planned spot, and from the corners of the walker's tolerance around it. Returns {breaks from a spot, pillar-downs}.
     */
    private static int[] replay(Plan plan, FakeView v, String label, List<String> failures) {
        int checked = 0, below = 0, places = 0;
        ClickSolver.Interactive noOpeners = (x, y, z) -> false;
        for (PlanStep st : plan.steps()) {
            Pos at = st.pos();
            switch (st.type()) {
                case PLACE, PLACE_TEMP -> {
                    if (!st.jump() && st.neighbor() != null) { // pillaring up (a jump) has its own solver, tested in ClickSolverTest
                        double feet = st.stand().y() + 1.0;
                        Planned planned = new Planned(st.neighbor().x(), st.neighbor().y(), st.neighbor().z(), st.face(), st.hx(), st.hy(), st.hz());
                        for (double[] j : new double[][]{{0, 0}, {JITTER, JITTER}, {-JITTER, JITTER}, {JITTER, -JITTER}, {-JITTER, -JITTER}}) {
                            Posture p = Posture.at(st.px() + j[0], feet, st.pz() + j[1], st.sneak());
                            Click c = ClickSolver.place(at.x(), at.y(), at.z(), BlockRules.solid(), p, REACH, 0, 0, false, v, noOpeners, null, null, planned);
                            if (c == null) {
                                failures.add(label + ": place " + at + " against " + st.neighbor() + " " + st.face() + " from stand " + st.stand() + " at " + st.px() + "," + st.pz()
                                    + " (off by " + j[0] + "," + j[1] + ")" + (st.sneak() ? " sneaking" : "") + ": the plan's hit point is " + st.hx() + "," + st.hy() + "," + st.hz()
                                    + " but the executor finds no click");
                                break;
                            }
                        }
                        places++;
                    }
                    v.block(at.x(), at.y(), at.z());
                }
                case BREAK_TEMP -> {
                    if (st.stand().equals(at)) { // pillar down: the click straight below the feet
                        Posture p = Posture.at(st.px(), at.y() + 1.0, st.pz(), st.sneak());
                        below++;
                        if (ClickSolver.topFaceDown(at.x(), at.y(), at.z(), p, REACH, 0, 0, v) == null) {
                            failures.add(label + ": pillar down at " + at + " from " + st.px() + "," + st.pz() + " finds no click");
                        }
                    } else {
                        double feet = st.stand().y() + 1.0;
                        Planned planned = new Planned(at.x(), at.y(), at.z(), st.face(), st.hx(), st.hy(), st.hz());
                        for (double[] j : new double[][]{{0, 0}, {JITTER, JITTER}, {-JITTER, JITTER}, {JITTER, -JITTER}, {-JITTER, -JITTER}}) {
                            Posture p = Posture.at(st.px() + j[0], feet, st.pz() + j[1], st.sneak());
                            Click c = ClickSolver.hit(at.x(), at.y(), at.z(), p, REACH, 0, 0, planned, v);
                            if (c == null) {
                                failures.add(label + ": break " + at + " from stand " + st.stand() + " at " + st.px() + "," + st.pz() + " (off by " + j[0] + "," + j[1]
                                    + ")" + (st.sneak() ? " sneaking" : "") + ": the plan hits face " + st.face() + " at " + st.hx() + "," + st.hy() + "," + st.hz()
                                    + " but the executor finds no click");
                                break;
                            }
                        }
                        checked++;
                    }
                    v.remove(at.x(), at.y(), at.z());
                }
                default -> {
                }
            }
        }
        return new int[]{checked, below, places};
    }

    // ------------------------------------------------------------------ scenes

    /** Cubes only, in the shapes that need scaffold: noise (dense and sparse), towers with arms, plates with gaps. */
    private static Scene scene(int index) {
        Random r = new Random(4711L + index * 31L);
        Scene s = new Scene();
        int w = 4 + r.nextInt(7), d = 4 + r.nextInt(7), h = 3 + r.nextInt(6);
        switch (index % 4) {
            case 0 -> {
                double p = 0.25 + r.nextDouble() * 0.5;
                for (int y = 0; y < h; y++) for (int z = 0; z < d; z++) for (int x = 0; x < w; x++) if (r.nextDouble() < p) add(s, x, y, z);
            }
            case 1 -> {
                for (int y = 0; y <= h; y++) for (int z = 0; z < d; z++) for (int x = 0; x < w; x++) {
                    boolean shell = x == 0 || z == 0 || x == w - 1 || z == d - 1 || y == 0 || y == h;
                    if (shell || r.nextDouble() < 0.12) add(s, x, y, z);
                }
            }
            case 2 -> {
                int towers = 1 + r.nextInt(4);
                for (int t = 0; t < towers; t++) {
                    int tx = r.nextInt(w), tz = r.nextInt(d), th = 2 + r.nextInt(h + 4);
                    for (int y = 0; y < th; y++) add(s, tx, y, tz);
                    int arm = r.nextInt(5);
                    for (int a = 1; a <= arm; a++) add(s, tx + a, th - 1, tz);
                }
            }
            default -> {
                for (int y = 0; y < h; y += 2) for (int z = 0; z < d; z++) for (int x = 0; x < w; x++) if (r.nextDouble() < 0.85) add(s, x, y, z);
                for (int y = 1; y < h; y += 2) for (int z = 0; z < d; z += 3) for (int x = 0; x < w; x += 3) add(s, x, y, z);
            }
        }
        Set<Pos> seen = new HashSet<>();
        s.targets.removeIf(t -> !seen.add(t.pos()));
        s.player(-2 - r.nextInt(3), 0, r.nextInt(d));
        s.config = s.config.withMaxMillis(30_000);
        return s;
    }

    private static void add(Scene s, int x, int y, int z) {
        s.targets.add(new Target(new Pos(x, y, z), '#', BlockRules.solid()));
    }

    /** The ground (y = -1) around everything the plan touches; the blocks are added as the plan is replayed. */
    private static FakeView viewOf(Scene s, Plan plan) {
        int x0 = s.playerFeet.x(), x1 = x0, z0 = s.playerFeet.z(), z1 = z0;
        for (Target t : s.targets) {
            x0 = Math.min(x0, t.pos().x()); x1 = Math.max(x1, t.pos().x());
            z0 = Math.min(z0, t.pos().z()); z1 = Math.max(z1, t.pos().z());
        }
        for (PlanStep st : plan.steps()) {
            if (st.stand() == null) continue;
            x0 = Math.min(x0, st.stand().x()); x1 = Math.max(x1, st.stand().x());
            z0 = Math.min(z0, st.stand().z()); z1 = Math.max(z1, st.stand().z());
        }
        return new FakeView().floor(x0 - 7, x1 + 7, -1, z0 - 7, z1 + 7);
    }
}
