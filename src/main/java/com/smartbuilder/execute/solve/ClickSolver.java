package com.smartbuilder.execute.solve;

import com.smartbuilder.planner.BlockRules;
import com.smartbuilder.planner.Face;
import com.smartbuilder.planner.Geometry;
import com.smartbuilder.planner.HitHalf;

/**
 * The click RE-SOLVER: before every click, find a click that works from where the player REALLY is (the plan's standing spot is
 * only where to go - nobody stands exactly at x.31). Stage 3 uses it for every action; Stage 4 reuses it.
 *
 * <p>A click is accepted only if
 * <ol>
 * <li>its hit point is within reach of the real eye (the one reach setting, see {@code PlannerConfig.DEFAULT_REACH_MARGIN});</li>
 * <li>the game's own raycast from the eye reaches exactly that face of that block first (line of sight in the LIVE world, real
 *     shapes - not our model), the same ray as the crosshair (as far as the reach), and still does with the look off by
 *     {@link #RAY_SHAKE} degrees each way;</li>
 * <li>the look direction / facing the block needs wins clearly (the planner's 2 % margin), and</li>
 * <li>the game's own placement code says the click gives exactly the wanted state - for the exact look AND for the look shaken by
 *     {@link #SHAKE} degrees each way, so rounding of the rotation the server receives can never change the result.</li>
 * </ol>
 * Among the clicks that pass, the one closest to where the player already looks wins (least turning), preferring clicks near the
 * middle of a face and no change of sneaking. Sneaking is forced when the clicked block would otherwise open (chest, hopper...).
 */
public final class ClickSolver {
    private ClickSolver() {
    }

    /** Degrees the look is shaken each way when checking that a click gives the wanted state. */
    public static final float SHAKE = 0.5f;
    /** Degrees the look is shaken each way when checking that the crosshair stays on the same block face (no knife-edge rays). */
    public static final float RAY_SHAKE = 0.25f;
    /**
     * Positions across a face (fractions of its width) where aim points are tried. It contains every fraction the PLANNER uses for its
     * hit points (0.25 / 0.5 / 0.75 of the cell face and 0.1 / 0.5 / 0.9), so a click the plan found on a full face is always among the
     * candidates here too (Stage 4 brewer test: the old grid 0.1 / 0.3 / 0.5 / 0.7 / 0.9 missed the plan's 0.25).
     */
    private static final double[] GRID = {0.1, 0.25, 0.5, 0.75, 0.9};
    /** Inner positions for aiming at a whole block (to use or break it). */
    private static final double[] INNER = {0.25, 0.5, 0.75};

    /** What the executor already knows about the block that will be clicked: must it be sneaked against? */
    public interface Interactive {
        boolean opensWhenClicked(int x, int y, int z);
    }

    // ================================================================== placing

    /**
     * A click that places the wanted state into target cell (tx,ty,tz) by clicking one of its neighbours.
     *
     * @param rules          the target's rules (which neighbour faces may be clicked, the look / facing it needs, the hit half)
     * @param mayChangeSneak may the result need the other sneak state than the current one (the executor then changes it first)
     * @return the best click, or null if none works from here
     */
    public static Click place(int tx, int ty, int tz, BlockRules rules, Posture p, double reach, float yaw, float pitch,
                              boolean mayChangeSneak, LiveView v, Interactive opens) {
        return place(tx, ty, tz, rules, p, reach, yaw, pitch, mayChangeSneak, v, opens, null);
    }

    /** Like the method above; {@code accept} (or null) can turn down clicks, e.g. a face whose clicks the game kept refusing. */
    public static Click place(int tx, int ty, int tz, BlockRules rules, Posture p, double reach, float yaw, float pitch,
                              boolean mayChangeSneak, LiveView v, Interactive opens, java.util.function.Predicate<Click> accept) {
        return place(tx, ty, tz, rules, p, reach, yaw, pitch, mayChangeSneak, v, opens, accept, null);
    }

    /** Like the method above; {@code diag} (or null) is filled with why candidates were thrown out. */
    public static Click place(int tx, int ty, int tz, BlockRules rules, Posture p, double reach, float yaw, float pitch,
                              boolean mayChangeSneak, LiveView v, Interactive opens, java.util.function.Predicate<Click> accept, Diag diag) {
        return place(tx, ty, tz, rules, p, reach, yaw, pitch, mayChangeSneak, v, opens, accept, diag, null);
    }

    /** Like the method above; {@code planned} (or null) is the click the plan chose: its exact point is tried as one more candidate. */
    public static Click place(int tx, int ty, int tz, BlockRules rules, Posture p, double reach, float yaw, float pitch,
                              boolean mayChangeSneak, LiveView v, Interactive opens, java.util.function.Predicate<Click> accept, Diag diag,
                              Planned planned) {
        // A legal crosshair is already an exact aim. Rescoring face-grid points after
        // the main turn used to produce another tiny turn, even when this ray works.
        Click held = placeAtLook(tx, ty, tz, rules, p, reach, yaw, pitch, v, opens, accept);
        if (held != null) return held;
        Click best = null;
        double bestScore = Double.MAX_VALUE;
        for (Face d : Face.ALL) { // d: from the target to the clicked neighbour
            if (!rules.acceptsClickNeighbor(d)) continue;
            int nx = tx + d.dx, ny = ty + d.dy, nz = tz + d.dz;
            if (diag != null) diag.neighbours++;
            if (!v.clickable(nx, ny, nz)) {
                if (diag != null) diag.notClickable++;
                continue;
            }
            double[] box = v.box(nx, ny, nz);
            if (box == null) {
                if (diag != null) diag.noShape++;
                continue;
            }
            Face side = d.opposite(); // the clicked face points from the neighbour to the target
            boolean mustSneak = opens.opensWhenClicked(nx, ny, nz);
            for (boolean sneak : sneakOptions(p.sneaking(), mustSneak, mayChangeSneak)) {
                double[] eye = p.eye(sneak);
                for (double[] pt : aimPoints(v, nx, ny, nz, side, planned)) {
                    Click c = tryPlace(tx, ty, tz, rules, nx, ny, nz, side, pt, eye, sneak, reach, v, diag, mustSneak && sneak);
                    if (c == null) continue;
                    if (accept != null && !accept.test(c)) {
                        if (diag != null) diag.denied++;
                        continue;
                    }
                    double score = score(c, p.sneaking(), yaw, pitch, pt, box, side);
                    if (score < bestScore) {
                        bestScore = score;
                        best = c;
                    }
                }
            }
        }
        return best;
    }

    private static Click placeAtLook(int tx, int ty, int tz, BlockRules rules, Posture p, double reach, float yaw, float pitch,
                                     LiveView v, Interactive opens, java.util.function.Predicate<Click> accept) {
        double[] eye = p.eye(p.sneaking());
        double yr = Math.toRadians(yaw), pr = Math.toRadians(pitch);
        double dx = -Math.sin(yr) * Math.cos(pr), dy = -Math.sin(pr), dz = Math.cos(yr) * Math.cos(pr);
        RayHit h = v.raycast(eye[0], eye[1], eye[2], eye[0] + dx * reach, eye[1] + dy * reach, eye[2] + dz * reach, reach);
        if (h == null) return null;
        Face d = h.face().opposite();
        if (h.x() != tx + d.dx || h.y() != ty + d.dy || h.z() != tz + d.dz
            || !rules.acceptsClickNeighbor(d)
            || !v.clickable(h.x(), h.y(), h.z())) return null;
        boolean opener = opens.opensWhenClicked(h.x(), h.y(), h.z());
        if (opener && !p.sneaking()) return null;
        Click checked = tryPlace(tx, ty, tz, rules, h.x(), h.y(), h.z(), h.face(), new double[]{h.hx(), h.hy(), h.hz()},
            eye, p.sneaking(), reach, v, null, opener);
        if (checked == null || !steadyRay(eye, yaw, pitch, reach, h.x(), h.y(), h.z(), h.face(), v)
            || !robust(tx, ty, tz, h.x(), h.y(), h.z(), h.face(), h, yaw, pitch, p.sneaking(), v)) return null;
        Click held = new Click(h.x(), h.y(), h.z(), h.face(), h.hx(), h.hy(), h.hz(), yaw, pitch, p.sneaking(), dist(eye, h));
        return accept == null || accept.test(held) ? held : null;
    }

    /**
     * A click INTO the block already in the target cell (a second slab that makes a double slab): its own faces are clicked.
     * Sneaking is never used (it would not change anything and a sneak-click against some blocks does something else).
     */
    public static Click placeInto(int tx, int ty, int tz, Posture p, double reach, float yaw, float pitch, LiveView v) {
        double[] box = v.box(tx, ty, tz);
        if (box == null) return null;
        Click best = null;
        double bestScore = Double.MAX_VALUE;
        for (Face side : Face.ALL) {
            double[] eye = p.eye(p.sneaking());
            for (double[] pt : facePoints(box, side)) {
                Click c = tryPlace(tx, ty, tz, BlockRules.solid(), tx, ty, tz, side, pt, eye, p.sneaking(), reach, v, null, false);
                if (c == null) continue;
                double score = score(c, p.sneaking(), yaw, pitch, pt, box, side);
                if (score < bestScore) {
                    bestScore = score;
                    best = c;
                }
            }
        }
        return best;
    }

    private static Click tryPlace(int tx, int ty, int tz, BlockRules rules, int cx, int cy, int cz, Face side, double[] pt,
                                  double[] eye, boolean sneak, double reach, LiveView v, Diag diag, boolean sneakAgainstOpener) {
        double vx = pt[0] - eye[0], vy = pt[1] - eye[1], vz = pt[2] - eye[2];
        if (diag != null) diag.facesTried++;
        // the face must look at the eye
        if (-(vx * side.dx + vy * side.dy + vz * side.dz) <= 1e-6) {
            if (diag != null) diag.backFace++;
            return null;
        }
        double dist = Math.sqrt(vx * vx + vy * vy + vz * vz);
        if (dist > reach) {
            if (diag != null) diag.tooFar++;
            return null;
        }
        // the look / facing the block needs, with the planner's margin (cheap, before asking the game)
        // Facing from the player's yaw ... except a chest half placed by sneaking against the SIDE of a neighbouring chest: the game then
        // takes facing and left / right from that neighbour ({@code ChestBlock.getPlacementState}), whatever way the player looks. So
        // for a sneak click on a block that opens, the game itself (the prediction below) decides, not the yaw rule. (Stage 4 farm test:
        // the second half of the double chest had no click at all.)
        Face requiredYaw = rules.yawForClick(side);
        boolean yawRule = requiredYaw != null && (!sneakAgainstOpener || rules.redstone().kind() == com.smartbuilder.planner.Redstone.Kind.TRAPDOOR);
        if ((rules.requiredLook() != null && !Geometry.looksClearly(rules.requiredLook(), vx, vy, vz))
            || (yawRule && !Geometry.facesClearly(requiredYaw, vx, vz))) {
            if (diag != null) diag.lookMismatch++;
            return null;
        }
        // a side click lands in the upper or lower half of the new block's cell: keep clear of the middle
        if (side.horizontal() && rules.hitHalf() != HitHalf.ANY) {
            double rel = pt[1] - ty;
            if (rules.hitHalf() == HitHalf.TOP ? rel < 0.56 : rel > 0.44) {
                if (diag != null) diag.halfMismatch++;
                return null;
            }
        }
        RayHit hit = rayTo(eye, pt, reach, v);
        if (hit == null || !hit.is(cx, cy, cz) || hit.face() != side) {
            if (diag != null) {
                diag.rayMiss++;
                if (diag.firstRayMiss.isEmpty()) {
                    diag.firstRayMiss = hit == null ? "nothing in reach towards " + cx + "," + cy + "," + cz + " " + side
                        : hit.x() + "," + hit.y() + "," + hit.z() + " " + hit.face() + " instead of " + cx + "," + cy + "," + cz + " " + side;
                }
                diag.rayBlockers.merge(hit == null ? "nothing" : hit.x() + "," + hit.y() + "," + hit.z() + " " + hit.face(), 1, Integer::sum);
            }
            return null;
        }
        float yaw = yawOf(vx, vz), pitch = pitchOf(vx, vy, vz);
        if (!steadyRay(eye, yaw, pitch, reach, cx, cy, cz, side, v)) {
            if (diag != null) diag.notSteady++;
            return null;
        }
        if (!robust(tx, ty, tz, cx, cy, cz, side, hit, yaw, pitch, sneak, v)) {
            if (diag != null) {
                diag.notRobust++;
                if (diag.firstUnrobust.isEmpty()) {
                    diag.firstUnrobust = "click " + cx + "," + cy + "," + cz + " " + side + (sneak ? " sneaking" : "") + " at look " + String.format(java.util.Locale.ROOT, "%.1f/%.1f", yaw, pitch);
                }
            }
            return null;
        }
        return new Click(cx, cy, cz, side, hit.hx(), hit.hy(), hit.hz(), yaw, pitch, sneak, dist(eye, hit));
    }

    /** The wanted state comes out for the exact look and for the look shaken a little each way. */
    private static boolean robust(int tx, int ty, int tz, int cx, int cy, int cz, Face side, RayHit hit, float yaw, float pitch,
                                  boolean sneak, LiveView v) {
        float[][] looks = {{0, 0}, {SHAKE, 0}, {-SHAKE, 0}, {0, SHAKE}, {0, -SHAKE}};
        for (float[] l : looks) {
            float pt = Math.max(-90f, Math.min(90f, pitch + l[1]));
            if (!v.placesWanted(tx, ty, tz, cx, cy, cz, side, hit.hx(), hit.hy(), hit.hz(), yaw + l[0], pt, sneak)) return false;
        }
        return true;
    }

    // ================================================================== using and breaking a block

    /**
     * A click ON the block in cell (x,y,z) itself: a right-click to change it (repeater delay, comparator mode, trapdoor open...),
     * never sneaking (sneaking with an item in hand skips the block's own action). Any visible face works.
     */
    public static Click use(int x, int y, int z, Posture p, double reach, float yaw, float pitch, LiveView v) {
        return use(x, y, z, p, reach, yaw, pitch, null, v);
    }

    /**
     * Like {@link #use(int, int, int, Posture, double, float, float, LiveView)}; {@code avoidFacing}: the player must clearly NOT face
     * that way (opening a fence gate while facing its back turns the gate around), or null.
     */
    public static Click use(int x, int y, int z, Posture p, double reach, float yaw, float pitch, Face avoidFacing, LiveView v) {
        if (p.sneaking()) return null; // the executor releases sneak first
        return aimAtBlock(x, y, z, p.eye(false), false, reach, yaw, pitch, avoidFacing, null, v);
    }

    /**
     * A click ON the block in cell (x,y,z) itself, SNEAKING: using an item on a block that would otherwise absorb a plain right-click
     * as ITS OWN action instead (a trapdoor toggling open/closed, a fence gate swinging...) - e.g. a water bucket to waterlog it
     * ({@link com.smartbuilder.execute.FollowUp.Kind#FILL_WATER}). The opposite of {@link #use}: that one is for a follow-up that
     * WANTS the block's own action (never sneaks); this one is for a follow-up that must NOT trigger it (always sneaks). Found by
     * inspection after a real build produced a dry, closed trapdoor instead of an open, waterlogged one (NEW AUTO BREWER, step 95,
     * 2026-09-27): the FILL_WATER follow-up was reusing {@link #use}, which forced sneaking OFF - exactly backwards for a bucket click
     * on an interactive block, where sneaking OFF just re-toggles the trapdoor instead of placing water. Any visible face works.
     */
    public static Click useSneaking(int x, int y, int z, Posture p, double reach, float yaw, float pitch, LiveView v) {
        if (!p.sneaking()) return null; // the executor holds sneak first
        return aimAtBlock(x, y, z, p.eye(true), true, reach, yaw, pitch, null, null, v);
    }

    /** Where to look to break the block in cell (x,y,z): any visible face of it, within reach. */
    public static Click hit(int x, int y, int z, Posture p, double reach, float yaw, float pitch, LiveView v) {
        return hit(x, y, z, p, reach, yaw, pitch, null, v);
    }

    /**
     * Like {@link #hit(int, int, int, Posture, double, float, float, LiveView)}; {@code planned} is the click the PLAN chose for this
     * block (its {@code cx,cy,cz} are the block's own cell, {@code side} the face of it that the plan hits), or null.
     */
    public static Click hit(int x, int y, int z, Posture p, double reach, float yaw, float pitch, Planned planned, LiveView v) {
        return aimAtBlock(x, y, z, p.eye(p.sneaking()), p.sneaking(), reach, yaw, pitch, null, planned, v);
    }

    /**
     * A click on the TOP face of the block in cell (x,y,z), aimed from the REAL eye: the player stands on it (breaking it: pillaring
     * down) or jumps above it (placing a block on top of it while pillaring up). Any point of the face with a clear ray works: the
     * point straight below the eye when the eye is over the block, else the point of the face nearest to it. So a player who is a
     * little off the middle of the column - or hangs over the neighbouring column - still aims at the RIGHT block (Stage 3 log: the
     * ray straight down hit the neighbour's top and the jump was wasted). The result is the click closest to the current look.
     * Null if no point of the face can be hit from here.
     */
    public static Click topFace(int x, int y, int z, Posture p, double reach, float yaw, float pitch, LiveView v) {
        return topFace(x, y, z, p, reach, yaw, pitch, v, null);
    }

    /**
     * Like {@link #topFace(int, int, int, Posture, double, float, float, LiveView)}; {@code requiredYaw} (or null) is the horizontal
     * direction the player must FACE for the block that is placed (a repeater, a comparator, a chest, stairs take their facing from the
     * player's yaw: {@code ItemPlacementContext.getHorizontalPlayerFacing}). Only points whose look clearly faces that way are used, and
     * the point a quarter block towards it is tried too - the plan aims there ({@code Placer.pillarOption}). Without this a repeater
     * pillared under the feet came out facing the wrong way, the game's prediction refused every click, and the build stopped
     * (NEW AUTO BREWER test).
     */
    public static Click topFace(int x, int y, int z, Posture p, double reach, float yaw, float pitch, LiveView v, Face requiredYaw) {
        double[] box = v.box(x, y, z);
        if (box == null) return null;
        double[] eye = p.eye(p.sneaking());
        Click best = null;
        double bestScore = Double.MAX_VALUE;
        double inset = 0.12;
        double px = Math.max(box[0] + inset, Math.min(box[3] - inset, eye[0])), pz = Math.max(box[2] + inset, Math.min(box[5] - inset, eye[2]));
        double[][] pts = new double[2 + GRID.length * GRID.length][];
        pts[0] = new double[]{px, box[4], pz};
        // a quarter block towards the facing the block needs (still inside the face), like the plan's own click
        double qx = requiredYaw == null ? px : Math.max(box[0] + inset, Math.min(box[3] - inset, eye[0] + 0.25 * requiredYaw.dx));
        double qz = requiredYaw == null ? pz : Math.max(box[2] + inset, Math.min(box[5] - inset, eye[2] + 0.25 * requiredYaw.dz));
        pts[1] = new double[]{qx, box[4], qz};
        double[][] grid = facePoints(box, Face.UP);
        System.arraycopy(grid, 0, pts, 2, grid.length);
        for (double[] pt : pts) {
            double vx = pt[0] - eye[0], vy = pt[1] - eye[1], vz = pt[2] - eye[2];
            if (vy >= -1e-6) continue; // the face must look at the eye (the eye is above it)
            if (requiredYaw != null && !Geometry.facesClearly(requiredYaw, vx, vz)) continue;
            RayHit h = rayTo(eye, pt, reach, v);
            if (h == null || !h.is(x, y, z) || h.face() != Face.UP) continue;
            double dist = dist(eye, h);
            if (dist > reach) continue;
            double hx = h.hx() - eye[0], hy = h.hy() - eye[1], hz = h.hz() - eye[2];
            float cy = yawOf(hx, hz), cp = pitchOf(hx, hy, hz);
            if (!steadyRay(eye, cy, cp, reach, x, y, z, Face.UP, v)) continue;
            double score = angle(yaw, pitch, cy, cp) + 4 * Math.hypot(h.hx() - (box[0] + box[3]) / 2, h.hz() - (box[2] + box[5]) / 2);
            if (score < bestScore) {
                bestScore = score;
                best = new Click(x, y, z, Face.UP, h.hx(), h.hy(), h.hz(), cy, cp, p.sneaking(), dist);
            }
        }
        return best;
    }

    /**
     * The click for PILLARING DOWN ({@code BreakAction} below the feet): like {@link #topFace} - any clear point of the top face of the block the player stands
     * on - but a look whose ray, once that block is gone, goes on into the column and meets the top of the block below (the one he drops onto). WHY: the vanilla
     * break cooldown (5 calls) only runs down while the crosshair is on a block, and he falls for as long as the cooldown lasts; a look that is shallow
     * (pitch 72: the ray leaves the column after one block) has nothing under the crosshair during the fall, so the cooldown does not run and every block
     * of the pillar costs 3 ticks more (measured, 2026-10-02: 11 ticks per block instead of 9). The steeper look keeps the same view for every block of the
     * pillar as well. A look that turns more than a shallow one is worth that only once per pillar, so it is a preference (25 degrees), not a rule.
     */
    public static Click topFaceDown(int x, int y, int z, Posture p, double reach, float yaw, float pitch, LiveView v) {
        double[] box = v.box(x, y, z);
        if (box == null) return null;
        double[] below = v.box(x, y - 1, z);
        double[] eye = p.eye(p.sneaking());
        Click best = null;
        double bestScore = Double.MAX_VALUE;
        double inset = 0.12;
        double px = Math.max(box[0] + inset, Math.min(box[3] - inset, eye[0])), pz = Math.max(box[2] + inset, Math.min(box[5] - inset, eye[2]));
        double[][] pts = new double[1 + GRID.length * GRID.length][];
        pts[0] = new double[]{px, box[4], pz};
        double[][] grid = facePoints(box, Face.UP);
        System.arraycopy(grid, 0, pts, 1, grid.length);
        for (double[] pt : pts) {
            double vx = pt[0] - eye[0], vy = pt[1] - eye[1], vz = pt[2] - eye[2];
            if (vy >= -1e-6) continue;
            RayHit h = rayTo(eye, pt, reach, v);
            if (h == null || !h.is(x, y, z) || h.face() != Face.UP) continue;
            double dist = dist(eye, h);
            if (dist > reach) continue;
            double hx = h.hx() - eye[0], hy = h.hy() - eye[1], hz = h.hz() - eye[2];
            float cy = Math.abs(hx) < 1e-4 && Math.abs(hz) < 1e-4 ? yaw : yawOf(hx, hz), cp = pitchOf(hx, hy, hz);
            if (!steadyRay(eye, cy, cp, reach, x, y, z, Face.UP, v)) continue;
            // where the ray is, one block lower (the plane of the top of the block he drops onto): is that the top of a block?
            boolean through = false;
            if (below != null) {
                double k = (below[4] - eye[1]) / hy; // hy < 0 and below[4] is the bottom of this block: k > 1
                double fx = eye[0] + hx * k, fz = eye[2] + hz * k;
                through = fx > below[0] + 0.05 && fx < below[3] - 0.05 && fz > below[2] + 0.05 && fz < below[5] - 0.05;
            }
            double score = angle(yaw, pitch, cy, cp) + 4 * Math.hypot(h.hx() - (box[0] + box[3]) / 2, h.hz() - (box[2] + box[5]) / 2) + (through ? 0 : 25);
            if (score < bestScore) {
                bestScore = score;
                best = new Click(x, y, z, Face.UP, h.hx(), h.hy(), h.hz(), cy, cp, p.sneaking(), dist);
            }
        }
        return best;
    }

    /**
     * The look for PILLARING UP ({@code JumpPlaceAction}): a click on the top face of the stand block that the crosshair keeps for the
     * WHOLE jump. The eye rises more than a block between standing and the click, so a look at a point AHEAD of the player (a shallow
     * pitch) walks off the face on the way up - the view would have to turn during the few ticks in which the click works, and a hand
     * needs longer than that (NEW AUTO BREWER, CAREFUL profile: the aim lagged behind the rising eye and three jumps in a row missed).
     * So the point is chosen from the eye at the height of the click ({@code raised}): straight below it, or a quarter block towards the
     * facing the block needs, and it is accepted only if the SAME look from the standing eye ({@code ground}) is on the face as well:
     * the point the crosshair lands on moves along a straight line between the two, so it is on the face all the way up. The steeper
     * the look (the less the point drifts while the eye rises) the better; among equally steep looks the least turning wins. When the
     * eye is straight above the point the look is straight down and the yaw stays as it is (no turn for nothing).
     */
    public static Click topFaceForJump(int x, int y, int z, Posture ground, Posture raised, double reach, float yaw, float pitch, LiveView v, Face requiredYaw) {
        double[] box = v.box(x, y, z);
        if (box == null) return null;
        double[] eye = raised.eye(raised.sneaking()), low = ground.eye(ground.sneaking());
        Click best = null;
        double bestScore = Double.MAX_VALUE;
        double inset = 0.12;
        double px = Math.max(box[0] + inset, Math.min(box[3] - inset, eye[0])), pz = Math.max(box[2] + inset, Math.min(box[5] - inset, eye[2]));
        double[][] pts = new double[2 + GRID.length * GRID.length][];
        pts[0] = new double[]{px, box[4], pz};
        double qx = requiredYaw == null ? px : Math.max(box[0] + inset, Math.min(box[3] - inset, eye[0] + 0.25 * requiredYaw.dx));
        double qz = requiredYaw == null ? pz : Math.max(box[2] + inset, Math.min(box[5] - inset, eye[2] + 0.25 * requiredYaw.dz));
        pts[1] = new double[]{qx, box[4], qz};
        double[][] grid = facePoints(box, Face.UP);
        System.arraycopy(grid, 0, pts, 2, grid.length);
        for (double[] pt : pts) {
            double vx = pt[0] - eye[0], vy = pt[1] - eye[1], vz = pt[2] - eye[2];
            if (vy >= -1e-6) continue;
            if (requiredYaw != null && !Geometry.facesClearly(requiredYaw, vx, vz)) continue;
            RayHit h = rayTo(eye, pt, reach, v);
            if (h == null || !h.is(x, y, z) || h.face() != Face.UP) continue;
            double dist = dist(eye, h);
            if (dist > reach) continue;
            double hx = h.hx() - eye[0], hy = h.hy() - eye[1], hz = h.hz() - eye[2];
            boolean straightDown = Math.abs(hx) < 1e-4 && Math.abs(hz) < 1e-4;
            float cy = straightDown ? yaw : yawOf(hx, hz), cp = pitchOf(hx, hy, hz);
            if (!steadyRay(eye, cy, cp, reach, x, y, z, Face.UP, v)) continue;
            if (!steadyRay(low, cy, cp, reach, x, y, z, Face.UP, v)) continue; // from the standing eye too
            double drift = (eye[1] - low[1]) / Math.max(1e-6, Math.tan(Math.toRadians(cp)));
            double score = 400 * Math.abs(drift) + angle(yaw, pitch, cy, cp); // a tenth of a block of drift is worth 40 degrees of turning
            if (score < bestScore) {
                bestScore = score;
                best = new Click(x, y, z, Face.UP, h.hx(), h.hy(), h.hz(), cy, cp, raised.sneaking(), dist);
            }
        }
        return best;
    }

    /** Breaking the block the player stands on: straight down at its top (pillaring down). Null if that is not the block below. */
    public static Click below(int x, int y, int z, Posture p, double reach, float yaw, LiveView v) {
        double[] box = v.box(x, y, z);
        if (box == null) return null;
        double[] eye = p.eye(p.sneaking());
        double[] pt = {eye[0], box[4], eye[2]};
        RayHit h = rayTo(eye, pt, reach, v);
        if (h == null || !h.is(x, y, z) || h.face() != Face.UP) return null;
        return new Click(x, y, z, Face.UP, h.hx(), h.hy(), h.hz(), yaw, 90f, p.sneaking(), dist(eye, h));
    }

    /**
     * A click ON the block in cell (x,y,z) (to use it or to break it): first the points across the middle of its faces (the natural
     * aim); only when none of them works, the plan's own grid across the whole face (0.1 / 0.9 near the edges too) and the plan's exact
     * point. WHY: the planner looks for a spot to break a scaffold block from with its 0.1 / 0.9 points as well, and its spot may be the
     * one where ONLY a corner of a face is in reach and in sight (Task C farm run: the player stood on the planned spot, "could not see"
     * the block, waited, and the same plan came back until REPLAN_LOOP). The solver may never refuse a click the plan promised.
     */
    private static Click aimAtBlock(int x, int y, int z, double[] eye, boolean sneak, double reach, float yaw, float pitch, Face avoid,
                                    Planned planned, LiveView v) {
        double[] direction = dir(yaw, pitch);
        RayHit held = v.raycast(eye[0], eye[1], eye[2], eye[0] + direction[0] * reach,
            eye[1] + direction[1] * reach, eye[2] + direction[2] * reach, reach);
        Face facing = Geometry.horizontalLook(direction[0], direction[2]);
        if (held != null && held.is(x, y, z) && (avoid == null || facing != null && facing != avoid)
            && steadyRay(eye, yaw, pitch, reach, x, y, z, null, v)) {
            return new Click(x, y, z, held.face(), held.hx(), held.hy(), held.hz(), yaw, pitch, sneak, dist(eye, held));
        }
        double[] box = v.box(x, y, z);
        if (box == null) return null;
        Click c = bestOnBlock(box, x, y, z, eye, sneak, reach, yaw, pitch, avoid, INNER, null, v);
        return c != null ? c : bestOnBlock(box, x, y, z, eye, sneak, reach, yaw, pitch, avoid, GRID, planned, v);
    }

    private static Click bestOnBlock(double[] box, int x, int y, int z, double[] eye, boolean sneak, double reach, float yaw, float pitch, Face avoid,
                                     double[] fractions, Planned planned, LiveView v) {
        Click best = null;
        double bestScore = Double.MAX_VALUE;
        for (Face side : Face.ALL) {
            double[][] pts = facePoints(box, side, fractions);
            if (planned != null && planned.matches(x, y, z, side)) {
                pts = java.util.Arrays.copyOf(pts, pts.length + 1);
                pts[pts.length - 1] = new double[]{planned.hx(), planned.hy(), planned.hz()};
            }
            for (double[] pt : pts) {
                double vx = pt[0] - eye[0], vy = pt[1] - eye[1], vz = pt[2] - eye[2];
                if (-(vx * side.dx + vy * side.dy + vz * side.dz) <= 1e-6) continue;
                RayHit h = rayTo(eye, pt, reach, v);
                if (h == null || !h.is(x, y, z)) continue;
                double dist = dist(eye, h);
                if (dist > reach) continue;
                double hx = h.hx() - eye[0], hy = h.hy() - eye[1], hz = h.hz() - eye[2];
                if (avoid != null) {
                    Face facing = Geometry.horizontalLook(hx, hz);
                    if (facing == null || facing == avoid) continue;
                }
                if (!steadyRay(eye, yawOf(hx, hz), pitchOf(hx, hy, hz), reach, x, y, z, null, v)) continue;
                Click c = new Click(x, y, z, h.face(), h.hx(), h.hy(), h.hz(), yawOf(hx, hz), pitchOf(hx, hy, hz), sneak, dist);
                double score = angle(yaw, pitch, c.yaw(), c.pitch()) + 3 * dist;
                if (score < bestScore) {
                    bestScore = score;
                    best = c;
                }
            }
        }
        return best;
    }

    // ================================================================== helpers

    /** The sneak states to try: forced sneaking, or the current state first and (if allowed) the other one. */
    private static boolean[] sneakOptions(boolean now, boolean mustSneak, boolean mayChange) {
        if (mustSneak) return now || mayChange ? new boolean[]{true} : new boolean[0];
        return mayChange ? new boolean[]{now, !now} : new boolean[]{now};
    }

    /**
     * Every point worth aiming at on face {@code side} of the block in cell (x,y,z): the plan's own point first (when it is for this
     * face), then a grid across the face of EACH box the outline is made of. The game's ray decides which of them really hit.
     */
    static double[][] aimPoints(LiveView v, int x, int y, int z, Face side, Planned planned) {
        double[][] boxes = v.boxes(x, y, z);
        java.util.List<double[]> out = new java.util.ArrayList<>();
        if (planned != null && planned.matches(x, y, z, side)) out.add(new double[]{planned.hx(), planned.hy(), planned.hz()});
        for (double[] b : boxes) {
            for (double[] pt : facePoints(b, side)) out.add(pt);
        }
        return out.toArray(new double[0][]);
    }

    /** Aim points on the face {@code side} of an outline box (a grid across it, inset from the edges). */
    static double[][] facePoints(double[] box, Face side) {
        return facePoints(box, side, GRID);
    }

    private static double[][] facePoints(double[] box, Face side, double[] fractions) {
        double[][] out = new double[fractions.length * fractions.length][];
        int n = 0;
        for (double a : fractions) {
            for (double b : fractions) {
                double x, y, z;
                if (side.dy != 0) {
                    x = lerp(box[0], box[3], a);
                    z = lerp(box[2], box[5], b);
                    y = side.dy > 0 ? box[4] : box[1];
                } else if (side.dx != 0) {
                    y = lerp(box[1], box[4], a);
                    z = lerp(box[2], box[5], b);
                    x = side.dx > 0 ? box[3] : box[0];
                } else {
                    x = lerp(box[0], box[3], b);
                    y = lerp(box[1], box[4], a);
                    z = side.dz > 0 ? box[5] : box[2];
                }
                out[n++] = new double[]{x, y, z};
            }
        }
        return out;
    }

    private static double lerp(double a, double b, double f) {
        return a + (b - a) * f;
    }

    /**
     * The raycast towards a point on a face, exactly like the game's crosshair: from the eye, along that direction, as far as the reach
     * (the first thing hit wins). Null if the point is further than the reach.
     */
    private static RayHit rayTo(double[] eye, double[] pt, double reach, LiveView v) {
        double vx = pt[0] - eye[0], vy = pt[1] - eye[1], vz = pt[2] - eye[2];
        double len = Math.sqrt(vx * vx + vy * vy + vz * vz);
        if (len < 1e-9 || len > reach + 0.05) return null;
        double k = reach / len;
        return v.raycast(eye[0], eye[1], eye[2], eye[0] + vx * k, eye[1] + vy * k, eye[2] + vz * k, reach);
    }

    /**
     * The crosshair stays on the same block (and face, when {@code side} is not null) when the look is off by {@link #RAY_SHAKE}
     * degrees each way: the click never depends on a ray grazing an edge, so the tiny rounding of the look the game and the server use
     * cannot move it to another face or block.
     */
    private static boolean steadyRay(double[] eye, float yaw, float pitch, double reach, int cx, int cy, int cz, Face side, LiveView v) {
        float[][] looks = {{RAY_SHAKE, 0}, {-RAY_SHAKE, 0}, {0, RAY_SHAKE}, {0, -RAY_SHAKE}};
        for (float[] l : looks) {
            double[] d = dir(yaw + l[0], Math.max(-90f, Math.min(90f, pitch + l[1])));
            RayHit h = v.raycast(eye[0], eye[1], eye[2], eye[0] + d[0] * reach, eye[1] + d[1] * reach, eye[2] + d[2] * reach, reach);
            if (h == null || !h.is(cx, cy, cz) || (side != null && h.face() != side)) return false;
        }
        return true;
    }

    private static double dist(double[] eye, RayHit h) {
        double dx = h.hx() - eye[0], dy = h.hy() - eye[1], dz = h.hz() - eye[2];
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }

    /** Least turning, then no change of sneaking, then close to the middle of the face. */
    private static double score(Click c, boolean sneakingNow, float yaw, float pitch, double[] pt, double[] box, Face side) {
        double s = angle(yaw, pitch, c.yaw(), c.pitch());
        if (c.sneak() != sneakingNow) s += 1000;
        double[] mid = {(box[0] + box[3]) / 2, (box[1] + box[4]) / 2, (box[2] + box[5]) / 2};
        double off = 0;
        if (side.dx == 0) off += Math.abs(pt[0] - mid[0]);
        if (side.dy == 0) off += Math.abs(pt[1] - mid[1]);
        if (side.dz == 0) off += Math.abs(pt[2] - mid[2]);
        return s + 20 * off;
    }

    /** Minecraft yaw of a view vector (0 = south / +z, 90 = west), in degrees. */
    public static float yawOf(double vx, double vz) {
        return (float) Math.toDegrees(Math.atan2(-vx, vz));
    }

    /** Minecraft pitch of a view vector (positive = looking down), in degrees. */
    public static float pitchOf(double vx, double vy, double vz) {
        return (float) -Math.toDegrees(Math.atan2(vy, Math.sqrt(vx * vx + vz * vz)));
    }

    /** Degrees between two looks. */
    public static double angle(float yaw1, float pitch1, float yaw2, float pitch2) {
        double[] a = dir(yaw1, pitch1), b = dir(yaw2, pitch2);
        double dot = a[0] * b[0] + a[1] * b[1] + a[2] * b[2];
        return Math.toDegrees(Math.acos(Math.max(-1, Math.min(1, dot))));
    }

    /** Unit view vector of a look (Minecraft's {@code Entity.getRotationVector}). */
    public static double[] dir(float yaw, float pitch) {
        double p = Math.toRadians(pitch), y = Math.toRadians(-yaw);
        double cp = Math.cos(p);
        return new double[]{Math.sin(y) * cp, -Math.sin(p), Math.cos(y) * cp};
    }
}
