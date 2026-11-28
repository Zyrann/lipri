package com.smartbuilder.planner;

import com.smartbuilder.planner.Placer.Option;
import org.junit.jupiter.api.Test;

import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * LESSONS.md S5-14: the commit rule re-checks the stored click of every remaining block near a change with the FULL check (the planned
 * eye, the eight corners of the eye slack, the four quarter-degree shaken rays: 13 line-of-sight walks) unless {@link
 * Planner#changeMayTouch} proves that no changed cell can be met by any of those rays. That skip is only allowed to be a speed-up: this
 * test drives it at random, straight against the real {@code Placer} checks. Whenever the pre-filter says "this change cannot touch the
 * click", putting a block into that cell must leave the full check's answer exactly as it was. (The other half - that whole plans are
 * unchanged - was proven on the real farm, the brewer and four synthetic farms up to 51,308 blocks by comparing every step of every
 * plan before and after the change.)
 */
class WitnessPrefilterTest {

    private static final BlockRules CUBE = BlockRules.solid();

    /** A click on the face of {@code neighbour} that looks at {@code target}, from the eye (ex, ey, ez): the same call as Planner.witnessValid's. */
    private static boolean fullCheck(Placer placer, Option w, double ey, BlockRules nr) {
        int exempt = -1;
        return placer.clear(w.px(), ey, w.pz(), w.hx(), w.hy(), w.hz(), exempt)
            && placer.steady(w.px(), ey, w.pz(), w.hx(), w.hy(), w.hz(), CUBE, exempt, w.jump() ? -1 : w.neighbor(), w.dir().opposite(), nr);
    }

    @Test
    void whenThePrefilterSaysAChangeCannotTouchAClickThePlacementCheckNeverChangesItsAnswer() {
        Random r = new Random(20260928L);
        int trials = 0, valid = 0, skippable = 0, touching = 0, grazingKept = 0;
        for (int round = 0; round < 400; round++) {
            Grid g = new Grid(0, 0, 0, 13, 9, 13);
            Walk walk = new Walk(g, 3);
            Reach reach = new Reach(walk, g.size);
            Placer placer = new Placer(g, walk, reach, 4.5);
            // sparse scenery so a good share of the random clicks are valid before the change
            for (int y = 0; y <= 9; y++) for (int z = 0; z <= 13; z++) for (int x = 0; x <= 13; x++) {
                if (r.nextDouble() < 0.06) g.set(g.idx(x, y, z), 1, CUBE);
            }
            // the click: a random target cell T in the middle, its neighbour N in direction d made a cube, the hit point on the shared face
            int tx = 4 + r.nextInt(5), ty = 3 + r.nextInt(4), tz = 4 + r.nextInt(5);
            Face d = Face.ALL[r.nextInt(6)];
            int nx = tx + d.dx, ny = ty + d.dy, nz = tz + d.dz;
            g.set(g.idx(tx, ty, tz), 0, BlockRules.AIR);
            int n = g.idx(nx, ny, nz);
            g.set(n, 1, CUBE);
            double u = 0.1 + 0.8 * r.nextDouble(), v = 0.1 + 0.8 * r.nextDouble();
            double hx = d.dx != 0 ? tx + (d.dx > 0 ? 1 : 0) : tx + u;
            double hy = d.dy != 0 ? ty + (d.dy > 0 ? 1 : 0) : ty + (d.dx != 0 ? u : v);
            double hz = d.dz != 0 ? tz + (d.dz > 0 ? 1 : 0) : tz + v;
            Face od = d.opposite();
            for (int attempt = 0; attempt < 30; attempt++) {
                // an eye on the target's side of the face, within reach (and sometimes at the very end of it)
                double dist = 0.6 + (attempt % 5 == 0 ? 3.85 : 3.0) * r.nextDouble();
                double ax = r.nextGaussian(), ay = r.nextGaussian(), az = r.nextGaussian();
                double al = Math.sqrt(ax * ax + ay * ay + az * az);
                if (al < 1e-6) continue;
                double ex = hx + ax / al * dist, ey = hy + ay / al * dist, ez = hz + az / al * dist;
                if ((ex - hx) * od.dx + (ey - hy) * od.dy + (ez - hz) * od.dz <= 0.05) continue; // must be on the target's side
                if (!g.in((int) Math.floor(ex), (int) Math.floor(ey), (int) Math.floor(ez))) continue;
                if (g.blocked((int) Math.floor(ex), (int) Math.floor(ey), (int) Math.floor(ez))) continue; // the eye is not inside a block
                boolean jump = r.nextInt(5) == 0;
                Option w = new Option(-1, ex, ez, jump, false, n, d, hx, hy, hz);
                if (!fullCheck(placer, w, ey, CUBE)) continue; // only clicks that are good before the change say anything
                valid++;
                // changed cells: near the segment (that is where a wrong skip would hide) or anywhere
                for (int k = 0; k < 60; k++) {
                    double f = r.nextDouble();
                    double px = ex + (hx - ex) * f, py = ey + (hy - ey) * f, pz = ez + (hz - ez) * f;
                    double off = k % 3 == 0 ? 2.0 : 1.2;
                    int cx = (int) Math.floor(px + (r.nextDouble() * 2 - 1) * off);
                    int cy = (int) Math.floor(py + (r.nextDouble() * 2 - 1) * off);
                    int cz = (int) Math.floor(pz + (r.nextDouble() * 2 - 1) * off);
                    if (!g.in(cx, cy, cz)) continue;
                    int c = g.idx(cx, cy, cz);
                    if (c == g.idx(tx, ty, tz) || c == n || !g.isAir(c)) continue; // a cell that gets a block: not the target, the neighbour or an occupied one
                    trials++;
                    boolean mayTouch = Planner.changeMayTouch(g, w, ex, ey, ez, new int[]{c});
                    if (mayTouch) {
                        touching++;
                        continue;
                    }
                    skippable++;
                    g.set(c, 1, CUBE);
                    boolean after = fullCheck(placer, w, ey, CUBE);
                    g.set(c, 0, BlockRules.AIR);
                    assertTrue(after, "the pre-filter skipped the check for a block at " + cx + "," + cy + "," + cz + " but it blocks the click from eye ("
                        + ex + ", " + ey + ", " + ez + ") to (" + hx + ", " + hy + ", " + hz + ") on face " + od + (jump ? " (jump)" : ""));
                }
            }
        }
        assertTrue(valid > 1000, "too few valid clicks to say anything: " + valid);
        assertTrue(skippable > 10000, "the pre-filter should skip most far-away changes: " + skippable + " of " + trials);
        assertTrue(touching > 300, "the test must also cover changes that do touch the click: " + touching + " of " + trials);
    }

    /** Target (5,5,5), its east neighbour (6,5,5) clicked on its west face at (6, 5.5, 5.5). */
    private static Option clickFrom(Grid g, double ex, double ey, double ez, boolean jump) {
        return new Option(-1, ex, ez, jump, false, g.idx(6, 5, 5), Face.EAST, 6.0, 5.5, 5.5);
    }

    @Test
    void aClickAtAGrazingAngleToItsFaceIsNeverSkippedAndASquareOnOneIs() {
        Grid g = new Grid(0, 0, 0, 13, 9, 13);
        int far = g.idx(12, 8, 12);
        // 3 blocks away sideways and only 0.1 in front of the face plane: the shaken rays can land almost anywhere on the face
        assertTrue(Planner.changeMayTouch(g, clickFrom(g, 5.9, 5.5, 8.5, false), 5.9, 5.5, 8.5, new int[]{far}), "grazing: always checked in full");
        // square-on, 3.5 blocks in front of the face: a cell on the far side of the grid cannot be met
        assertEquals(false, Planner.changeMayTouch(g, clickFrom(g, 2.5, 5.5, 5.5, false), 2.5, 5.5, 5.5, new int[]{far}));
        // ... but a cell the ray passes through is
        assertTrue(Planner.changeMayTouch(g, clickFrom(g, 2.5, 5.5, 5.5, false), 2.5, 5.5, 5.5, new int[]{g.idx(4, 5, 5)}));
        // a jump placement has no clicked-face test, so a grazing angle does not matter for it
        assertEquals(false, Planner.changeMayTouch(g, clickFrom(g, 5.9, 5.5, 8.5, true), 5.9, 5.5, 8.5, new int[]{far}));
        // a change of the floor cell under the eye is always checked (the eye itself may have moved)
        Option onFloor = new Option(g.idx(2, 4, 5), 2.5, 5.5, false, false, g.idx(6, 5, 5), Face.EAST, 6.0, 5.5, 5.5);
        assertTrue(Planner.changeMayTouch(g, onFloor, 2.5, 5.5, 5.5, new int[]{g.idx(2, 4, 5)}));
    }
}
