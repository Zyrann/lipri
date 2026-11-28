package com.smartbuilder.planner.validate;

import com.smartbuilder.planner.BlockRules;
import com.smartbuilder.planner.Face;
import com.smartbuilder.planner.Fluid;
import com.smartbuilder.planner.FluidFlow;
import com.smartbuilder.planner.FlowHazards;
import com.smartbuilder.planner.HitHalf;
import com.smartbuilder.planner.Outline;
import com.smartbuilder.planner.Plan;
import com.smartbuilder.planner.Plan.BreakKind;
import com.smartbuilder.planner.Plan.ManualReason;
import com.smartbuilder.planner.Plan.PlanStep;
import com.smartbuilder.planner.Plan.StepType;
import com.smartbuilder.planner.PlanInput;
import com.smartbuilder.planner.PlayerModel;
import com.smartbuilder.planner.Pos;
import com.smartbuilder.planner.Target;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The independent referee. It replays a {@link Plan} in a FRESH simulator (own world storage, own collision physics,
 * own sampled line of sight; it shares only data types and the player constants with the planner) and fails on every
 * illegal step. A plan that only the planner believes in does not pass.
 */
public final class PlanValidator {
    private PlanValidator() {
    }

    /** Result of a validation. {@code errors} is empty when {@code ok}. */
    public record Result(boolean ok, List<String> errors, int steps, int manualJustified, long millis) {
    }

    private static final BlockRules SCAFFOLD = BlockRules.solid();
    private static final double EPS = 1e-6;

    public static Result validate(PlanInput in, Plan plan) {
        return validate(in, plan, false);
    }

    /** @param allowBudgetManual accept MANUAL(BUDGET_EXCEEDED) steps (normally a failure: the planner ran out of budget) */
    public static Result validate(PlanInput in, Plan plan, boolean allowBudgetManual) {
        long t0 = System.nanoTime();
        Run run = new Run(in, plan);
        run.replay();
        run.finalChecks(allowBudgetManual);
        long ms = (System.nanoTime() - t0) / 1_000_000L;
        return new Result(run.errors.isEmpty(), run.errors, plan.steps().size(), run.justified, ms);
    }

    /** A cell a pit step dug: the block that was there (state and rules), which its RESTORE step must put back. */
    private record Opened(int state, BlockRules rules) {
    }

    /**
     * Whole-build power diagnostics for the final-order replay. The same replay in {@link #validate}
     * also enforces the hard machine-neighborhood rule at each step.
     */
    public static List<String> earlyFirings(PlanInput in, Plan plan) {
        Run run = new Run(in, plan);
        run.replay();
        return run.rc == null ? List.of() : run.rc.earlyFirings();
    }

    /** Applies the existing TNT power model to a fresh pre-activation snapshot. */
    public static Pos poweredStandingTnt(PlanInput in) {
        Plan empty = new Plan(List.of(), new Plan.Stats(0, 0, 0, 0, 0, 0, 0, 0), List.of(), in.playerFeet().offset(Face.DOWN));
        Run run = new Run(in, empty);
        run.setup();
        return run.rc.poweredStandingTnt();
    }

    public enum PlacementAccess {
        LEGAL_CLICK, NO_CLICK_FACE, NO_REACHABLE_STAND, NO_LINE_OF_SIGHT, WRONG_ORIENTATION, MISSING_SUPPORT
    }

    /** Inspect one missing target with the rest of the schematic installed and no owned scaffold. */
    public static Map<Face, PlacementAccess> finalGeometry(PlanInput in, Pos missing) {
        Plan empty = new Plan(List.of(), new Plan.Stats(0, 0, 0, 0, 0, 0, 0, 0), List.of(),
            in.playerFeet().offset(Face.DOWN));
        Run run = new Run(in, empty);
        Target target = run.targets.get(missing);
        if (target == null) throw new IllegalArgumentException("No target at " + missing);
        run.setup();
        for (Pos temp : in.temps()) run.w.clear(temp.x(), temp.y(), temp.z());
        for (Pos clear : in.clear()) run.w.clear(clear.x(), clear.y(), clear.z());
        for (Target other : run.targets.values()) {
            Pos p = other.pos();
            if (!p.equals(missing)) run.w.set(p.x(), p.y(), p.z(), other.stateId(), other.rules(), false);
        }
        run.w.clear(missing.x(), missing.y(), missing.z());
        Oracle oracle = new Oracle(run.w, run.m, run.start, run.groundY, run.reach,
            run.targets.keySet(), in.config().maxPillar());
        return oracle.placementAccess(missing, target.rules());
    }

    private static final class Run {
        final PlanInput in;
        final Plan plan;
        final List<String> errors = new ArrayList<>();
        final Map<Pos, Target> targets = new HashMap<>();
        /** Stage 5: the cells the plan was asked to empty ("Clear area"). */
        final Set<Pos> clearSet = new java.util.HashSet<>();
        /** Stage 5: finished parts of the build (the right block, never broken). */
        final Set<Pos> keep = new java.util.HashSet<>();
        /** Cells a legal BREAK_WORLD step has emptied so far (a gravity block or a hanging block may follow them: COLLATERAL). */
        final Set<Pos> brokenWorld = new java.util.HashSet<>();
        /** Every cell of the schematic - a target, a cell to clear, a finished block: a temporary pit never digs one (Stage 6). */
        final Set<Pos> schematicCells = new java.util.HashSet<>();
        /** Stage 6: the cells a pit step has opened and no RESTORE has filled yet (what has to go back into each), and every cell that was ever opened. */
        final Map<Pos, Opened> opened = new java.util.LinkedHashMap<>();
        final Set<Pos> everOpened = new java.util.LinkedHashSet<>();
        final List<PlanStep> manuals = new ArrayList<>();
        final double reach;
        VWorld w;
        Motion m;
        /** Stage 6: the hard redstone rules, checked with the validator's own power model (see {@link RedstoneCheck}). */
        RedstoneCheck rc;
        int[] floor; // the floor cell the player stands on
        int[] start; // the floor cell the player started on
        /**
         * The ground the player must be able to get back to: the start's height, or - when he starts above the ground (a re-plan while
         * standing on the half-built build) - the lowest level with at least 9 reachable stands. The same rule as the planner's home
         * ({@code Planner.groundAnchor}), written again here on this checker's own movement code.
         */
        int groundY;
        int justified;
        /** The cells where the schematic wants FLOWING fluid (no targets): reaching one is not an escape (PlanInput#fluid). */
        final Set<Pos> flowingFluid = new java.util.HashSet<>();

        Run(PlanInput in, Plan plan) {
            this.in = in;
            this.plan = plan;
            this.reach = PlayerModel.REACH - in.config().reachMargin();
            for (Target t : in.targets()) targets.putIfAbsent(t.pos(), t);
            clearSet.addAll(in.clear());
            keep.addAll(in.keep());
            flowingFluid.addAll(in.fluid());
            schematicCells.addAll(targets.keySet());
            schematicCells.addAll(in.clear());
            schematicCells.addAll(in.clearable());
            schematicCells.addAll(in.keep());
        }

        private Pos missingWater() {
            for (Target target : targets.values()) {
                var traits = target.rules().traits();
                if (traits.fluid() != Fluid.WATER && !traits.waterlogged()) continue;
                Pos cell = target.pos();
                if (w.state(cell.x(), cell.y(), cell.z()) != target.stateId()) return cell;
            }
            return null;
        }

        void err(int i, String msg) {
            if (errors.size() < 30) errors.add("step " + i + ": " + msg);
        }

        void setup() {
            int m0 = in.config().margin() + in.config().maxPillar() + 8;
            int x0 = in.playerFeet().x(), x1 = x0, y0 = in.playerFeet().y(), y1 = y0, z0 = in.playerFeet().z(), z1 = z0;
            for (Target t : in.targets()) {
                x0 = Math.min(x0, t.pos().x()); x1 = Math.max(x1, t.pos().x());
                y0 = Math.min(y0, t.pos().y()); y1 = Math.max(y1, t.pos().y());
                z0 = Math.min(z0, t.pos().z()); z1 = Math.max(z1, t.pos().z());
            }
            for (Pos t : in.temps()) {
                x0 = Math.min(x0, t.x()); x1 = Math.max(x1, t.x());
                y0 = Math.min(y0, t.y()); y1 = Math.max(y1, t.y());
                z0 = Math.min(z0, t.z()); z1 = Math.max(z1, t.z());
            }
            for (Pos t : in.clear()) {
                x0 = Math.min(x0, t.x()); x1 = Math.max(x1, t.x());
                y0 = Math.min(y0, t.y()); y1 = Math.max(y1, t.y());
                z0 = Math.min(z0, t.z()); z1 = Math.max(z1, t.z());
            }
            if (in.refillHome() != null) {
                Pos t = in.refillHome();
                x0 = Math.min(x0, t.x()); x1 = Math.max(x1, t.x());
                y0 = Math.min(y0, t.y()); y1 = Math.max(y1, t.y());
                z0 = Math.min(z0, t.z()); z1 = Math.max(z1, t.z());
            }
            for (PlanStep s : plan.steps()) {
                if (s.stand() == null) continue;
                x0 = Math.min(x0, s.stand().x()); x1 = Math.max(x1, s.stand().x());
                y0 = Math.min(y0, s.stand().y()); y1 = Math.max(y1, s.stand().y());
                z0 = Math.min(z0, s.stand().z()); z1 = Math.max(z1, s.stand().z());
            }
            w = new VWorld(x0 - m0, y0 - m0, z0 - m0, x1 + m0, y1 + m0, z1 + m0, in.world());
            // our scaffold from an earlier plan of this build: temporary blocks that must be gone at the end
            for (Pos t : in.temps()) {
                if (w.inside(t.x(), t.y(), t.z()) && !w.isEmpty(t.x(), t.y(), t.z())) w.set(t.x(), t.y(), t.z(), -1, SCAFFOLD, true);
            }
            // a replaceable block (grass, a flower, snow) in a target cell is placed straight into: the plan treats the cell as free
            for (Target t : targets.values()) {
                Pos tp = t.pos();
                if (t.dryStateId() > 0 && w.state(tp.x(), tp.y(), tp.z()) == t.dryStateId()
                    && t.rules().traits().dryPlacement() != null) {
                    w.set(tp.x(), tp.y(), tp.z(), com.smartbuilder.planner.Grid.DRY, t.rules().traits().dryPlacement(), false);
                    continue;
                }
                if (w.inside(tp.x(), tp.y(), tp.z()) && w.rules(tp.x(), tp.y(), tp.z()).isFluid()
                    && w.state(tp.x(), tp.y(), tp.z()) != t.stateId()) {
                    w.set(tp.x(), tp.y(), tp.z(), -3, w.rules(tp.x(), tp.y(), tp.z()), false);
                    continue;
                }
                if (w.inside(tp.x(), tp.y(), tp.z()) && !w.isEmpty(tp.x(), tp.y(), tp.z()) && w.rules(tp.x(), tp.y(), tp.z()).replaceable()
                    && w.state(tp.x(), tp.y(), tp.z()) != t.stateId()) {
                    w.clear(tp.x(), tp.y(), tp.z());
                }
            }
            m = new Motion(w, in.config().maxDrop());
            Set<Pos> manualAll = new java.util.HashSet<>();
            for (PlanStep s : plan.steps()) if (s.type() == StepType.MANUAL) manualAll.add(s.pos());
            rc = new RedstoneCheck(w, targets, manualAll, in.deferredConstruction(), in.config().confirmTnt(), in.config().redstoneGuard(), (i, msg) -> {
                if (i >= 0) err(i, msg);
                else if (errors.size() < 30) errors.add("end: " + msg);
            });
            Pos f = in.playerFeet();
            for (int dy = 0; dy <= in.config().maxDrop() + 3; dy++) { // dy 0: standing on a low block in the feet cell (see Planner.findStartStand)
                if (m.standOk(f.x(), f.y() - dy, f.z())) {
                    floor = new int[]{f.x(), f.y() - dy, f.z()};
                    start = floor;
                    groundY = groundLevel(start);
                    break;
                }
            }
            if (floor == null) errors.add("the player start has no valid stand");
        }

        void replay() {
            setup();
            if (floor == null) return;
            for (int i = 0; i < plan.steps().size() && errors.size() < 30; i++) {
                PlanStep s = plan.steps().get(i);
                switch (s.type()) {
                    case MANUAL -> manuals.add(s);
                    case PLACE, PLACE_TEMP, PREPARE_WATER, PLACE_DRY, WATERLOG -> place(i, s);
                    case BREAK_TEMP -> breakTemp(i, s);
                    case BREAK_WORLD -> breakWorld(i, s);
                    case RESTORE -> place(i, s);
                }
            }
        }

        // ------------------------------------------------------------------ helpers

        boolean walkTo(int i, PlanStep s) {
            if (in.moveVetoes().contains(new com.smartbuilder.planner.MoveVeto(s.pos(), s.stand()))) {
                err(i, "movement to " + s.stand() + " for " + s.pos() + " was vetoed");
                return false;
            }
            int[] want = {s.stand().x(), s.stand().y(), s.stand().z()};
            if (!m.standOk(want[0], want[1], want[2])) {
                err(i, "stand " + s.stand() + " cannot be stood on (no floor or the body would collide)");
                return false;
            }
            if (!m.reachable(floor, want)) {
                err(i, "stand " + s.stand() + " is not reachable on foot from the previous stand " + new Pos(floor[0], floor[1], floor[2]));
                return false;
            }
            floor = want;
            return true;
        }

        boolean solidBelow(int x, int y, int z) {
            return !w.isEmpty(x, y, z) && w.rules(x, y, z).fullSolid();
        }

        /** Exact line of sight (see {@link Sight}): the segment must not touch any non-passable cell. */
        boolean sight(double ex, double ey, double ez, double hx, double hy, double hz) {
            return sight(ex, ey, ez, hx, hy, hz, null);
        }

        /** {@code exempt}: the clicked block's cell when the hit point lies inside it (a block that is not a cube), else null. */
        boolean sight(double ex, double ey, double ez, double hx, double hy, double hz, int[] exempt) {
            return Sight.clear((x, y, z) -> Sight.shapeOf(w.rules(x, y, z)), ex, ey, ez, hx, hy, hz, exempt);
        }

        static Face look(double dx, double dy, double dz) {
            Face best = Face.DOWN;
            double bd = -1e18;
            for (Face f : Face.values()) {
                double dot = dx * f.dx + dy * f.dy + dz * f.dz;
                if (dot > bd + 1e-12) {
                    bd = dot;
                    best = f;
                }
            }
            return best;
        }


        /** Is the player's centre inside the stand's column with the whole 0.6 wide body over that cell? */
        boolean poseInside(Pos stand, double px, double pz) {
            if (Double.isNaN(px) || Double.isNaN(pz)) return false;
            double fx = px - stand.x(), fz = pz - stand.z();
            // a hopper's bowl (hollow): the 0.6 wide body only fits inside its rim, in the middle of the cell
            if (w.rules(stand.x(), stand.y(), stand.z()).hollow() && (Math.abs(fx - 0.5) > 0.08 || Math.abs(fz - 0.5) > 0.08)) return false;
            return fx >= PlayerModel.POSE_MIN - EPS && fx <= PlayerModel.POSE_MAX + EPS && fz >= PlayerModel.POSE_MIN - EPS && fz <= PlayerModel.POSE_MAX + EPS;
        }
        /** Replay a supported crouched approach from the centre of the tread. */
        boolean edgePose(PlanStep s, Pos stand, double feet) {
            if (!s.sneak() || s.jump() || !s.face().horizontal()
                || !w.rules(stand.x(), stand.y(), stand.z()).fullSolid()) return false;
            if (s.type() == StepType.PLACE_TEMP) {
                if (!stand.equals(s.neighbor()) || !stand.offset(s.face()).equals(s.pos())) return false;
            } else if (s.type() == StepType.BREAK_TEMP) {
                int x = s.pos().x() - stand.x(), z = s.pos().z() - stand.z();
                if (stand.y() != s.pos().y() || Math.abs(x) + Math.abs(z) != 1 || x * s.face().dx + z * s.face().dz != 0) return false;
            } else return false;
            double dx = s.px() - stand.x() - .5, dz = s.pz() - stand.z() - .5;
            double outward = dx * s.face().dx + dz * s.face().dz;
            double cross = dx * s.face().dz - dz * s.face().dx;
            // The 0.6-wide body still overlaps at least 0.12 of the support.
            if (!(outward >= .56 && outward <= .68 && Math.abs(cross) <= .08)) return false;
            for (int sample = 0; sample <= 8; sample++) {
                double fraction = sample / 8.0;
                if (m.collides(stand.x() + .5 + fraction * dx, feet, stand.z() + .5 + fraction * dz, true)) return false;
            }
            return true;
        }

        /** Is (hx,hy,hz) on face f of block n? */
        static boolean onFace(Pos n, Face f, double hx, double hy, double hz) {
            double px = f.dx > 0 ? n.x() + 1 : n.x(), py = f.dy > 0 ? n.y() + 1 : n.y(), pz = f.dz > 0 ? n.z() + 1 : n.z();
            boolean planeOk = (f.dx != 0 ? Math.abs(hx - px) < EPS : hx >= n.x() - EPS && hx <= n.x() + 1 + EPS)
                && (f.dy != 0 ? Math.abs(hy - py) < EPS : hy >= n.y() - EPS && hy <= n.y() + 1 + EPS)
                && (f.dz != 0 ? Math.abs(hz - pz) < EPS : hz >= n.z() - EPS && hz <= n.z() + 1 + EPS);
            return planeOk;
        }

        // ------------------------------------------------------------------ PLACE / PLACE_TEMP

        void place(int i, PlanStep s) {
            boolean temp = s.type() == StepType.PLACE_TEMP;
            boolean restore = s.type() == StepType.RESTORE;
            boolean prepare = s.type() == StepType.PREPARE_WATER;
            boolean dry = s.type() == StepType.PLACE_DRY;
            boolean waterlog = s.type() == StepType.WATERLOG;
            Pos t = s.pos();
            Target tg = targets.get(t);
            Opened op = restore ? opened.get(t) : null;
            if (restore) {
                // Stage 6: the block a pit step took out goes back - the same block, into a cell that no target owns
                if (op == null) { err(i, "RESTORE at " + t + " which no pit step opened (or that was filled already)"); return; }
                if (s.stateId() != op.state()) { err(i, "RESTORE at " + t + " puts back another block than the one that was dug"); return; }
            } else if (!temp) {
                if (tg == null) { err(i, "PLACE at " + t + " which is not a target"); return; }
                if (s.stateId() != tg.stateId()) { err(i, "wrong state placed at " + t); return; }
            }
            // (Stage 6: a temporary block may stand for a while in a cell of the build that is still empty - a helper for the first of two hoppers that
            // face each other - as long as it is gone again before that block is placed: a PLACE into a cell that is not empty is an error below, and a
            // temporary block left at the end is one too)
            // a scaffold block may be sealed INTO a fluid (the clear phase does that to remove a pond: the crosshair ray passes through water)
            if (waterlog && (w.state(t.x(), t.y(), t.z()) != com.smartbuilder.planner.Grid.DRY
                || !tg.rules().traits().waterlogged())) { err(i, "waterlogging without an installed dry target at " + t); return; }
            if (!waterlog && !w.isEmpty(t.x(), t.y(), t.z()) && !(temp && w.rules(t.x(), t.y(), t.z()).isFluid())) { err(i, "cell " + t + " is not empty"); return; }
            BlockRules tr = restore ? op.rules() : temp ? SCAFFOLD : tg.rules();
            if (dry) {
                tr = tr.traits().dryPlacement();
                if (tr == null || tr.traits().waterlogged() || tr.traits().fluid() != Fluid.NONE) {
                    err(i, "dry installation has no dry native rules"); return;
                }
            }
            if (prepare) {
                if (tr.traits().waterNeed() != com.smartbuilder.planner.WaterNeed.FULL_CELL
                    && tr.traits().waterNeed() != com.smartbuilder.planner.WaterNeed.SOURCE) {
                    err(i, "water preparation for a target which does not need water first"); return;
                }
                tr = FlowHazards.rules(Fluid.WATER).withTraits(FlowHazards.rules(Fluid.WATER).traits().withFluid(Fluid.WATER, 0));
            }
            if (!temp && !restore && tr.traits().fluid() == Fluid.LAVA && missingWater() != null)
                err(i, "lava source placed before the water at " + missingWater());
            if (!temp && !restore && tr.redstone().isSource()) {
                for (Target fluid : targets.values()) {
                    var traits = fluid.rules().traits();
                    if (traits.fluid() == Fluid.NONE && !traits.waterlogged()) continue;
                    Pos cell = fluid.pos();
                    if (!cell.equals(t) && w.state(cell.x(), cell.y(), cell.z()) != fluid.stateId()) {
                        err(i, "power source placed before the fluid at " + cell);
                        break;
                    }
                }
            }
            if (s.stand() == null || s.neighbor() == null || s.face() == null) { err(i, "step is missing stand / neighbour / face"); return; }

            // where the player is
            Pos sp = s.stand();
            if (!walkTo(i, s)) return;
            double feet = m.surface(sp.x(), sp.y(), sp.z()) + (s.jump() ? PlayerModel.PILLAR_FEET_ABOVE_FLOOR : 0);
            double px = s.px(), pz = s.pz();
            if (s.edge()) {
                if (!edgePose(s, sp, feet)) { err(i, "unsafe crouched edge placement at " + sp); return; }
                if (temp && w.rules(sp.x(), sp.y(), sp.z()).traits().unusualSlipperiness()) {
                    err(i, "crouched scaffold placement changes the supporting surface at " + sp);
                    return;
                }
            } else if (!poseInside(sp, px, pz)) { err(i, String.format(java.util.Locale.ROOT, "player position %.3f, %.3f is not inside the stand cell %s (the centre must be 0.3 to 0.7 into it)", px, pz, sp)); return; }
            if (m.collides(px, feet, pz, s.sneak())) { err(i, s.jump() ? "no head room to jump at " + sp : "the player's body does not fit at " + sp); return; }
            if (s.jump() && !(t.x() == sp.x() && t.z() == sp.z() && t.y() == sp.y() + 1)) { err(i, "a jump placement must be directly above the floor cell"); return; }
            if (s.jump() && (feet < t.y() + 1 - EPS || feet - m.surface(sp.x(), sp.y(), sp.z()) > PlayerModel.JUMP_APEX + EPS)) { err(i, "a jump placement must happen with the feet above the new block's top and below the top of the jump"); return; }

            // the click
            Pos n = s.neighbor();
            Face face = s.face();
            if (waterlog ? !n.equals(t) : !n.offset(face).equals(t)) { err(i, "clicked face " + face + " of " + n + " does not touch " + t); return; }
            BlockRules nr = w.rules(n.x(), n.y(), n.z());
            if (w.isEmpty(n.x(), n.y(), n.z()) || (!waterlog && !com.smartbuilder.planner.AquaticPlacement.clickableFor(tr, nr))) { err(i, "clicked neighbour " + n + " is not a present, clickable block"); return; }
            nr = com.smartbuilder.planner.AquaticPlacement.placementNeighbor(tr, nr);
            Face dir = face.opposite(); // from the target towards the neighbour
            if (!waterlog && !Oracle.acceptsNeighbor(tr, dir)) { err(i, "wrong face for the state: click direction " + dir + " not allowed"); return; }
            if (nr.interactive() && !s.sneak()) { err(i, "neighbour " + n + " is interactive: the player must sneak"); return; }
            // a cube: anywhere on the cell's face; a block with real surfaces (ClickFaces): on one of them
            boolean hitOk = nr.faces() != null ? nr.faces().contains(n.x(), n.y(), n.z(), face, s.hx(), s.hy(), s.hz(), EPS)
                : onFace(n, face, s.hx(), s.hy(), s.hz());
            if (!hitOk) { err(i, "hit point is not on the clicked face"); return; }
            if (!waterlog && tr.hitHalf() == HitHalf.TOP && (dir == Face.DOWN || (dir.horizontal() && s.hy() <= t.y() + 0.5 + EPS))) { err(i, "hit point is not in the top half"); return; }
            if (!waterlog && tr.hitHalf() == HitHalf.BOTTOM && (dir == Face.UP || (dir.horizontal() && s.hy() >= t.y() + 0.5 - EPS))) { err(i, "hit point is not in the bottom half"); return; }

            double ex = px, ez = pz;
            double ey = feet + (s.sneak() ? PlayerModel.EYE_SNEAK : PlayerModel.EYE_STAND);
            double vx = ex - s.hx(), vy = ey - s.hy(), vz = ez - s.hz();
            if (vx * face.dx + vy * face.dy + vz * face.dz <= EPS) { err(i, "the clicked face does not face the player's eye"); return; }
            if (Math.sqrt(vx * vx + vy * vy + vz * vz) > reach + EPS) { err(i, String.format("reach exceeded: %.3f > %.3f", Math.sqrt(vx * vx + vy * vy + vz * vz), reach)); return; }
            if (!waterlog && tr.requiredLook() != null && !Oracle.Run2.look(tr.requiredLook(), -vx, -vy, -vz, Oracle.Run2.REPLAY_MARGIN)) { err(i, "the player would look " + look(-vx, -vy, -vz) + " but the state needs a clear look " + tr.requiredLook()); return; }
            Face partner = Oracle.chestPartner(w, t, tr);
            if (!waterlog && partner != null && s.sneak() && dir != partner) {
                err(i, "sneaking against another block cannot join the existing chest half"); return;
            }
            Face clickYaw = waterlog || partner == dir && s.sneak() ? null : Oracle.yawForNeighbor(tr, dir);
            if (clickYaw != null && !Oracle.Run2.yaw(clickYaw, -vx, -vz, Oracle.Run2.REPLAY_YAW_LIMIT)) { err(i, "the player would face " + Oracle.Run2.nearestYaw(-vx, -vz) + " but the state needs the player to face " + clickYaw); return; }
            if (!sight(ex, ey, ez, s.hx(), s.hy(), s.hz(), nr.faces() != null ? new int[]{n.x(), n.y(), n.z()} : null)) { err(i, "no line of sight to the hit point"); return; }

            // prerequisites at the moment of placement
            if (tr.needsSupport() && !solidBelow(t.x(), t.y() - 1, t.z())) { err(i, "gravity block at " + t + " has no solid block below"); return; }
            if (!com.smartbuilder.planner.AquaticPlacement.ready(tr, t, at -> w.rules(at.x(), at.y(), at.z()))) {
                err(i, "aquatic block placed before its required water or soil at " + t); return;
            }
            if (tr.attachTo() != null && tr.traits().aquatic().soil() == com.smartbuilder.planner.AquaticPlacement.Soil.NONE) {
                Pos a = t.offset(tr.attachTo());
                if (w.isEmpty(a.x(), a.y(), a.z()) || !w.rules(a.x(), a.y(), a.z()).clickable()) { err(i, "attached block placed before its attachment " + a); return; }
            }

            // apply
            w.set(t.x(), t.y(), t.z(), dry ? com.smartbuilder.planner.Grid.DRY : prepare ? -3 : restore ? op.state() : temp ? -1 : tg.stateId(), tr, temp);
            if (!temp && (tr.traits().fluid() != Fluid.NONE || tr.traits().waterlogged())) {
                Fluid kind = tr.traits().waterlogged() ? Fluid.WATER : tr.traits().fluid();
                FluidFlow.Result flow = actualFlow(t, tr, kind);
                if (!flow.safe()) { err(i, "fluid escapes before its current enclosure is complete: " + flow.escapes().getFirst().pos()); return; }
                BlockRules hazard = FlowHazards.rules(kind);
                for (long encoded : flow.reached()) {
                    Pos wet = FluidFlow.decode(encoded);
                    if (w.inside(wet.x(), wet.y(), wet.z()) && w.isEmpty(wet.x(), wet.y(), wet.z())
                        && w.rules(wet.x(), wet.y(), wet.z()).traits().fluid() == Fluid.NONE)
                        w.set(wet.x(), wet.y(), wet.z(), -3, hazard, false);
                    rc.changed(i, wet, null); // source-driven updates must obey observer freezing too
                }
            }
            if (restore) opened.remove(t);
            if (!s.jump() && !tr.passable() && m.collides(px, feet, pz, s.sneak())) { err(i, "the placed block overlaps the player's hitbox"); return; }
            if (s.jump()) {
                if (!m.standOk(t.x(), t.y(), t.z())) { err(i, "after the jump the player cannot stand on the new block"); return; }
                floor = new int[]{t.x(), t.y(), t.z()};
            }
            if (!temp && in.refillHome() != null && (tr.traits().waterlogged() || tr.traits().fluid() == Fluid.WATER)) {
                Pos home = in.refillHome();
                int[] refill = {home.x(), home.y(), home.z()};
                if (!m.standOk(home.x(), home.y(), home.z()) || !m.reachable(floor, refill) || !m.reachable(refill, floor))
                    err(i, "water placement loses the dry round trip to refill stand " + home);
            }
            dependents(i, t);
            rc.changed(i, t, s.neighbor());
        }

        // ------------------------------------------------------------------ BREAK_WORLD (Stage 5)

        /**
         * Mining a block of the REAL world. Legal only if the plan has a reason for it (a wrong block in a target cell, a cell it was asked to
         * empty, or a block that falls / hangs off one of those), the block can be broken, the player can stand, reach it and see an exposed face,
         * and nothing else is hurt by it: no gravity block above loses its support, nothing attached loses what it hangs on, no fluid is let in.
         */
        void breakWorld(int i, PlanStep s) {
            Pos c = s.pos();
            BreakKind kind = s.breakKind();
            if (kind == null) { err(i, "BREAK_WORLD at " + c + " without a reason"); return; }
            if (s.stand() == null || s.face() == null) { err(i, "break step is missing stand / face"); return; }
            if (w.isEmpty(c.x(), c.y(), c.z())) { err(i, "BREAK_WORLD at " + c + " which is empty"); return; }
            if (w.isTemp(c.x(), c.y(), c.z())) { err(i, "BREAK_WORLD at " + c + " which is a temporary block (that is BREAK_TEMP)"); return; }
            BlockRules r = w.rules(c.x(), c.y(), c.z());
            if (!r.breakable()) { err(i, "BREAK_WORLD at " + c + ": the block cannot be broken (unbreakable, no tool, or a protected container)"); return; }
            Target tg = targets.get(c);
            if (keep.contains(c)) { err(i, "BREAK_WORLD at " + c + ": that block is a finished part of the build"); return; }
            switch (kind) {
                case WRONG -> {
                    if (tg == null) { err(i, "BREAK_WORLD(WRONG) at " + c + " which is not a target cell"); return; }
                    if (w.state(c.x(), c.y(), c.z()) == tg.stateId()) { err(i, "BREAK_WORLD(WRONG) at " + c + ": that is the right block already"); return; }
                }
                case CLEAR -> {
                    if (tg != null) { err(i, "BREAK_WORLD(CLEAR) at " + c + " which is a target cell"); return; }
                    if (!clearSet.contains(c)) { err(i, "BREAK_WORLD(CLEAR) at " + c + " which the plan was not asked to clear"); return; }
                }
                case COLLATERAL -> {
                    if (!collateral(c)) { err(i, "BREAK_WORLD(COLLATERAL) at " + c + ": it does not rest on or hang on a block that goes"); return; }
                }
                case OPEN -> {
                    String why = pitRefusal(c, r);
                    if (why != null) { err(i, "BREAK_WORLD(OPEN) at " + c + ": " + why); return; }
                }
            }
            if (!walkTo(i, s)) return;
            Face face = s.face();
            if (!onFace(c, face, s.hx(), s.hy(), s.hz())) { err(i, "hit point is not on the face of the block being broken"); return; }
            double feet = m.surface(s.stand().x(), s.stand().y(), s.stand().z());
            double bx = s.px(), bz = s.pz();
            if (!poseInside(s.stand(), bx, bz)) { err(i, "player position is not inside the stand cell " + s.stand()); return; }
            if (m.collides(bx, feet, bz, s.sneak())) { err(i, "the player's body does not fit at " + s.stand()); return; }
            if (s.stand().equals(c)) { err(i, "the block under the player's feet is never broken (only scaffold: BREAK_TEMP)"); return; }
            double ex = bx, ez = bz, ey = feet + (s.sneak() ? PlayerModel.EYE_SNEAK : PlayerModel.EYE_STAND);
            double vx = ex - s.hx(), vy = ey - s.hy(), vz = ez - s.hz();
            if (vx * face.dx + vy * face.dy + vz * face.dz <= EPS) { err(i, "the face being broken does not face the eye"); return; }
            if (Math.sqrt(vx * vx + vy * vy + vz * vz) > reach + EPS) { err(i, "reach exceeded while breaking " + c); return; }
            if (!sight(ex, ey, ez, s.hx(), s.hy(), s.hz())) { err(i, "no line of sight to the block being broken at " + c); return; }
            // what breaking it does to the others: a fluid next to it (not below it: a fluid under a cell never flows up into it) would flow in
            for (Face f : Face.values()) {
                if (f == Face.DOWN) continue;
                Pos n = c.offset(f);
                if (!w.isEmpty(n.x(), n.y(), n.z()) && w.rules(n.x(), n.y(), n.z()).isFluid()) {
                    err(i, "breaking " + c + " would let the " + w.rules(n.x(), n.y(), n.z()).fluid() + " at " + n + " flow in");
                    return;
                }
            }
            Opened before = kind == BreakKind.OPEN ? new Opened(w.state(c.x(), c.y(), c.z()), r) : null;
            w.clear(c.x(), c.y(), c.z());
            brokenWorld.add(c);
            if (before != null) {
                opened.put(c, before);
                everOpened.add(c);
            }
            if (!m.standOk(floor[0], floor[1], floor[2])) { err(i, "breaking the block left the player in an invalid spot"); return; }
            dependents(i, c);
            rc.changed(i, c);
        }

        /**
         * Stage 6: may a temporary pit dig this cell? Written again here, against THIS world (the planner's own {@code Pits} is not consulted): ordinary
         * ground only, never a cell of the schematic, never a cell an observer watches, never next to water or lava (all 26 neighbours: it would flow in),
         * never next to a redstone part that stands there (a block update could start a machine). A gravity block above it or a block hanging on it is refused by
         * {@link #dependents} right after the break, like for every other break. Null = allowed.
         */
        String pitRefusal(Pos c, BlockRules r) {
            if (schematicCells.contains(c)) return "that is a cell of the schematic (a target, a cell to clear or a finished block): a pit never digs one";
            if (!r.diggable() || !r.fullSolid() || r.interactive() || r.container() || r.needsSupport() || r.isFluid()) return "that is not plain ground (only dirt, grass, stone... can be dug and put back)";
            if (rc.watchedByAnyObserver(c)) return "an observer watches that cell: changing it would make the observer fire";
            for (int dy = -1; dy <= 1; dy++) {
                for (int dz = -1; dz <= 1; dz++) {
                    for (int dx = -1; dx <= 1; dx++) {
                        if (dx == 0 && dy == 0 && dz == 0) continue;
                        Pos n = new Pos(c.x() + dx, c.y() + dy, c.z() + dz);
                        BlockRules nr = w.rules(n.x(), n.y(), n.z());
                        if (w.isEmpty(n.x(), n.y(), n.z())) continue;
                        if (nr.isFluid() || nr.traits().waterlogged()) return "there is " + (nr.traits().waterlogged() ? "a waterlogged block" : nr.fluid().toString().toLowerCase(java.util.Locale.ROOT)) + " next to it (at " + n + "): it would flow into the hole";
                        if (Math.abs(dx) + Math.abs(dy) + Math.abs(dz) == 1 && nr.redstone().updatesMatter()) return "a redstone part stands next to it (" + n + ")";
                    }
                }
            }
            return null;
        }

        /** A block that falls or hangs off a cell that a legal break has emptied (or is still to be emptied by the plan). */
        boolean collateral(Pos c) {
            BlockRules r = w.rules(c.x(), c.y(), c.z());
            Pos below = c.offset(Face.DOWN);
            if (r.needsSupport() && (brokenWorld.contains(below) || clearSet.contains(below) || targets.containsKey(below))) return true;
            if (r.attachTo() != null) {
                Pos a = c.offset(r.attachTo());
                if (brokenWorld.contains(a) || clearSet.contains(a) || targets.containsKey(a)) return true;
            }
            // a chain: a gravity block on a gravity block that is itself collateral
            return r.needsSupport() && !w.isEmpty(below.x(), below.y(), below.z()) && w.rules(below.x(), below.y(), below.z()).needsSupport() && collateral(below);
        }

        // ------------------------------------------------------------------ BREAK_TEMP

        void breakTemp(int i, PlanStep s) {
            Pos c = s.pos();
            if (!w.isTemp(c.x(), c.y(), c.z())) { err(i, "BREAK_TEMP at " + c + " which is not a temporary block"); return; }
            if (s.stand() == null || s.face() == null) { err(i, "break step is missing stand / face"); return; }
            if (!walkTo(i, s)) return;
            Face face = s.face();
            if (!onFace(c, face, s.hx(), s.hy(), s.hz())) { err(i, "hit point is not on the face of the block being broken"); return; }
            double feet = m.surface(s.stand().x(), s.stand().y(), s.stand().z());
            double bx = s.px(), bz = s.pz();
            if (s.edge()) {
                if (!edgePose(s, s.stand(), feet)) { err(i, "unsafe crouched edge break at " + s.stand()); return; }
            } else if (!poseInside(s.stand(), bx, bz)) { err(i, "player position is not inside the stand cell " + s.stand()); return; }
            if (m.collides(bx, feet, bz, s.sneak())) { err(i, "the player's body does not fit at " + s.stand()); return; }
            double ex = bx, ez = bz, ey = feet + (s.sneak() ? PlayerModel.EYE_SNEAK : PlayerModel.EYE_STAND);
            double vx = ex - s.hx(), vy = ey - s.hy(), vz = ez - s.hz();
            if (vx * face.dx + vy * face.dy + vz * face.dz <= EPS) { err(i, "the face being broken does not face the eye"); return; }
            if (Math.sqrt(vx * vx + vy * vy + vz * vz) > reach + EPS) { err(i, "reach exceeded while breaking"); return; }
            if (!sight(ex, ey, ez, s.hx(), s.hy(), s.hz())) { err(i, "no line of sight to the block being broken"); return; }
            boolean underfoot = s.stand().equals(c);
            w.clear(c.x(), c.y(), c.z());
            if (underfoot) {
                int[] land = m.landing(c.x(), c.y(), c.z());
                if (land == null) { err(i, "the player has nowhere to land after breaking the block underfoot"); return; }
                floor = land;
            } else if (!m.standOk(floor[0], floor[1], floor[2])) {
                err(i, "breaking the block left the player in an invalid spot");
                return;
            }
            dependents(i, c);
            rc.changed(i, c);
        }

        /** After a cell changed: gravity blocks above it and attached neighbours must still have their support. */
        void dependents(int i, Pos c) {
            for (Face f : Face.values()) {
                Pos n = c.offset(f);
                if (w.isEmpty(n.x(), n.y(), n.z())) continue;
                BlockRules r = w.rules(n.x(), n.y(), n.z());
                if (r.needsSupport() && !solidBelow(n.x(), n.y() - 1, n.z())) err(i, "gravity block at " + n + " lost its support");
                if (r.traits().aquatic().soil() != com.smartbuilder.planner.AquaticPlacement.Soil.NONE
                    && !com.smartbuilder.planner.AquaticPlacement.ready(r, n, at -> w.rules(at.x(), at.y(), at.z())))
                    err(i, "aquatic block at " + n + " lost its water or soil");
                if (r.attachTo() != null && r.traits().aquatic().soil() == com.smartbuilder.planner.AquaticPlacement.Soil.NONE && n.offset(r.attachTo()).equals(c)
                    && (w.isEmpty(c.x(), c.y(), c.z()) || !w.rules(c.x(), c.y(), c.z()).clickable())) {
                    err(i, "block at " + n + " lost the block it is attached to");
                }
            }
        }

        // ------------------------------------------------------------------ end of plan


        /** Can the player walk (no pillaring: all temporary blocks are gone at the end) from where he is to a stand on the ground or lower? */
        boolean strandedCheck() {
            if (start == null) return true;
            if (floor[1] <= groundY) return true;
            for (long k : m.reachableSet(floor, 200_000)) {
                int[] s = Motion.unkey(k);
                if (s[1] <= groundY) return true;
            }
            return false;
        }

        private int groundLevel(int[] from) {
            // the same two candidates as Planner.groundAnchor, the lower one wins: the floor under the scaffold column he stands on, and the
            // lowest level with at least 9 reachable stands that are not scaffold
            int chain = Integer.MAX_VALUE;
            int uy = from[1];
            while (w.isTemp(from[0], uy, from[2]) && uy > w.minY && solidBelow(from[0], uy - 1, from[2])) uy--;
            if (uy != from[1] && !w.isTemp(from[0], uy, from[2])) chain = uy;
            java.util.Map<Integer, Integer> perLevel = new java.util.HashMap<>();
            for (long k : m.reachableSet(from, 200_000)) {
                int[] c = Motion.unkey(k);
                if (!w.isTemp(c[0], c[1], c[2])) perLevel.merge(c[1], 1, Integer::sum);
            }
            int ground = Integer.MAX_VALUE;
            for (java.util.Map.Entry<Integer, Integer> e : perLevel.entrySet()) {
                if (e.getValue() >= 9 && e.getKey() < ground) ground = e.getKey();
            }
            int level = Math.min(Math.min(ground, chain), from[1]);
            return level;
        }
        /**
         * A cell the plan was asked to empty but left as it is (Stage 5): the reason must be true in the final world - the block really cannot be
         * broken, something that stays really rests on it, water or lava really would flow in, or no legal break exists from anywhere reachable.
         */
        void justifyClearStay(PlanStep s, Oracle oracle) {
            Pos c = s.pos();
            if (!clearSet.contains(c) && !targets.containsKey(c)) { errors.add("end: MANUAL step at " + c + " which is not a target and was not to be cleared"); return; }
            if (w.isEmpty(c.x(), c.y(), c.z())) { errors.add("end: MANUAL(" + s.reason() + ") at " + c + " but the cell is empty"); return; }
            BlockRules r = w.rules(c.x(), c.y(), c.z());
            switch (s.reason()) {
                case UNBREAKABLE -> {
                    if (r.breakable()) errors.add("end: MANUAL(UNBREAKABLE) at " + c + " but the block can be broken");
                    else justified++;
                }
                case HOLDS_UP -> {
                    boolean held = false;
                    for (Face f : Face.values()) {
                        Pos n = c.offset(f);
                        if (w.isEmpty(n.x(), n.y(), n.z())) continue;
                        BlockRules nr = w.rules(n.x(), n.y(), n.z());
                        boolean rests = f == Face.UP && nr.needsSupport();
                        boolean hangs = nr.attachTo() != null && n.offset(nr.attachTo()).equals(c);
                        Target nt = targets.get(n);
                        if ((rests || hangs) && ((nt != null && w.state(n.x(), n.y(), n.z()) == nt.stateId()) || keep.contains(n) || !nr.breakable())) held = true;
                    }
                    if (!held) errors.add("end: MANUAL(HOLDS_UP) at " + c + " but no block that stays rests on it or hangs on it");
                    else justified++;
                }
                case WOULD_FLOOD -> {
                    boolean floods = r.isFluid();
                    // LESSONS.md S5-17: a fluid neighbour counts when it is not going away - a cell outside the set to clear, OR a cell of the
                    // set that the plan itself left alone (a pond that leaks outside the box is left in full: its own water cells inside the
                    // box are MANUAL stays too, and the dirt that holds them in touches exactly those)
                    Set<Pos> stays = new java.util.HashSet<>();
                    for (PlanStep m : manuals) stays.add(m.pos());
                    for (Face f : Face.values()) {
                        if (f == Face.DOWN) continue;
                        Pos n = c.offset(f);
                        if (!w.isEmpty(n.x(), n.y(), n.z()) && w.rules(n.x(), n.y(), n.z()).isFluid() && (!clearSet.contains(n) || stays.contains(n))) floods = true;
                    }
                    if (!floods) errors.add("end: MANUAL(WOULD_FLOOD) at " + c + " but no fluid would flow in");
                    else justified++;
                }
                case CLEAR_UNREACHABLE -> {
                    if (s.note().contains("limit of")) justified++;
                    else if (oracle.couldBreak(c)) errors.add("end: MANUAL(CLEAR_UNREACHABLE) at " + c + " is not justified: a legal break exists");
                    else justified++;
                }
                default -> errors.add("end: MANUAL step at " + c + " (a cell to clear) with the reason " + s.reason());
            }
        }

        /**
         * CLAUDE.md Stage 5 task 4, checked the way this class checks everything: from the plan's own end state, not from what the planner
         * believed. The refused fluid is simulated in THIS world as the plan left it (every step replayed, every block that was placed
         * standing, every block that was given up on absent) with the refused block's own shape in its own cell; the refusal is justified
         * only if that flow really does reach a cell the schematic did not put fluid in. That catches both a fluid refused too early
         * (judged against walls the plan then built) and one refused for a block the plan never modelled. (The flow rules themselves,
         * {@code FluidFlow}, are shared with the planner and proven on their own by FluidFlowTest.) Null = justified.
         */
        FluidFlow.Result actualFlow(Pos origin, BlockRules sourceRules, Fluid kind) {
            FluidFlow.Cells cells = new FluidFlow.Cells() {
                private BlockRules rules(int x, int y, int z) {
                    if (origin.equals(new Pos(x, y, z))) return sourceRules;
                    // Independently refuse enclosure supplied only by removable scaffold.
                    return w.isTemp(x, y, z) ? BlockRules.AIR : w.rules(x, y, z);
                }
                public boolean in(int x, int y, int z) { return w.inside(x, y, z); }
                public Outline outlineAt(int x, int y, int z) {
                    return rules(x, y, z).fluidShape();
                }
                public boolean fillable(int x, int y, int z) { return FluidFlow.flowCanEnter(rules(x, y, z)); }
                public boolean fluidExpected(int x, int y, int z) {
                    Pos at = new Pos(x, y, z);
                    var expected = in.expectedFluids().get(at);
                    if (expected != null) return expected.permits(kind);
                    if (flowingFluid.contains(at)) return true; // legacy exports do not store the fluid kind
                    Target target = targets.get(at);
                    var traits = target == null ? w.rules(x, y, z).traits() : target.rules().traits();
                    return traits.fluid() == kind || kind == Fluid.WATER && traits.waterlogged();
                }
            };
            return FluidFlow.simulate(cells, kind, origin.x(), origin.y(), origin.z(), p -> false);
        }

        String fluidEscapeJustification(PlanStep s, Target tg) {
            Pos origin = s.pos();
            var traits = tg.rules().traits();
            if (traits.fluid() == Fluid.NONE && !traits.waterlogged()) return "the block holds no fluid at all";
            Fluid kind = traits.waterlogged() ? Fluid.WATER : traits.fluid();
            FluidFlow.Result r = actualFlow(origin, tg.rules(), kind);
            return r.safe() ? "the " + kind + " does not reach any cell the schematic left without fluid in the finished world" : null;
        }

        void finalChecks(boolean allowBudgetManual) {
            if (floor == null || errors.size() >= 30) return;
            var remainingTemps = w.tempPositions(16);
            if (!remainingTemps.isEmpty()) errors.add("end: a temporary block is still in the world; first remaining cells: " + remainingTemps);
            // Stage 6: every pit cell was filled again, with exactly the block that was there (checked against the world the plan started from)
            if (!opened.isEmpty()) errors.add("end: " + opened.size() + " pit cell(s) were dug and never restored, first at " + opened.keySet().iterator().next());
            for (Pos c : everOpened) {
                if (w.state(c.x(), c.y(), c.z()) != in.world().stateAt(c.x(), c.y(), c.z()) || !w.rules(c.x(), c.y(), c.z()).equals(in.world().rulesAt(c.x(), c.y(), c.z()))) {
                    errors.add("end: the pit cell at " + c + " does not hold what it held before the plan");
                }
            }
            // never stranded: from where the plan ends, the player can walk back down to the ground he started on
            if (!strandedCheck()) errors.add("end: the player is stranded at " + new Pos(floor[0], floor[1], floor[2]) + ": no walking way back to the ground he started on");
            Set<Pos> manualCells = new java.util.HashSet<>();
            for (PlanStep s : manuals) manualCells.add(s.pos());
            // Stage 5: every cell the plan was asked to empty is empty (or is a MANUAL stay with a reason that is checked below). A `keep` cell
            // (a finished part of an earlier plan of this build) is never required to be empty even if it is also, confusingly, in `clearSet` -
            // this checker does not just trust the exporter got that exclusion right (see the PlanExporter fix from the same day this was found).
            for (Pos c : clearSet) {
                if (manualCells.contains(c) || targets.containsKey(c) || keep.contains(c)) continue;
                if (!w.isEmpty(c.x(), c.y(), c.z())) errors.add("end: " + c + " should be empty (Clear area) but holds a block");
                if (errors.size() >= 30) return;
            }
            for (Target t : targets.values()) {
                if (manualCells.contains(t.pos())) continue;
                int st = w.state(t.pos().x(), t.pos().y(), t.pos().z());
                if (st != t.stateId()) errors.add("end: world differs from the schematic at " + t.pos() + " (want " + t.stateId() + ", have " + st + ")");
                if (errors.size() >= 30) return;
            }
            rc.finish(); // Stage 6: observers, sources last, TNT (the per-step firing rule ran during the replay)
            if (errors.size() >= 30) return;
            Oracle oracle = new Oracle(w, m, floor, start == null ? floor[1] : groundY, reach, targets.keySet(), in.config().maxPillar(), rc::watchedByAnyObserver);
            for (PlanStep s : manuals) {
                Target tg = targets.get(s.pos());
                if (tg == null || s.reason() == ManualReason.UNBREAKABLE || s.reason() == ManualReason.HOLDS_UP || s.reason() == ManualReason.WOULD_FLOOD
                    || s.reason() == ManualReason.CLEAR_UNREACHABLE) {
                    justifyClearStay(s, oracle); // a cell to clear, or a wrong block in a target cell that stays
                    continue;
                }
                if (s.reason() == ManualReason.BUDGET_EXCEEDED) {
                    if (!allowBudgetManual) errors.add("end: planner ran out of budget at " + s.pos());
                    continue;
                }
                if (s.reason() == ManualReason.FLUID_ESCAPE) {
                    String why = fluidEscapeJustification(s, tg);
                    if (why != null) errors.add("end: MANUAL(FLUID_ESCAPE) at " + s.pos() + " is not justified: " + why);
                    else justified++;
                    continue;
                }
                if (s.reason() == ManualReason.UNSAFE_REDSTONE) { // Stage 6: the refusal must be true in the finished world
                    boolean missingFluid = tg.rules().redstone().isSource() && targets.values().stream().anyMatch(fluid -> {
                        var traits = fluid.rules().traits();
                        Pos cell = fluid.pos();
                        return (traits.fluid() != Fluid.NONE || traits.waterlogged())
                            && w.state(cell.x(), cell.y(), cell.z()) != fluid.stateId();
                    });
                    if (missingFluid) { justified++; continue; }
                    String why = rc.justifyUnsafe(s.pos());
                    if (why != null) errors.add("end: MANUAL(UNSAFE_REDSTONE) at " + s.pos() + " is not justified: " + why);
                    else justified++;
                    continue;
                }
                if (s.reason() == ManualReason.OCCUPIED) {
                    if (w.isEmpty(s.pos().x(), s.pos().y(), s.pos().z()) || w.state(s.pos().x(), s.pos().y(), s.pos().z()) == tg.stateId()) errors.add("end: MANUAL(OCCUPIED) at " + s.pos() + " but the cell is free or already correct");
                    else justified++;
                    continue;
                }
                if (s.reason() == ManualReason.BLOCKED_BY) {
                    if (s.blockedBy().isEmpty()) errors.add("end: MANUAL(BLOCKED_BY) at " + s.pos() + " does not say which block it waits for");
                    for (Pos b : s.blockedBy()) if (!manualCells.contains(b)) errors.add("end: MANUAL(BLOCKED_BY) at " + s.pos() + " names " + b + ", which is not a MANUAL block");
                }
                if (s.reason() == ManualReason.BLOCKED_BY && tg.rules().traits().fluid() == Fluid.LAVA && missingWater() != null) {
                    justified++; // water remains manual; lava must not close its dry access first
                    continue;
                }
                String why = oracle.couldPlace(s.pos(), tg.rules());
                if (why != null) errors.add("end: MANUAL(" + s.reason() + ") at " + s.pos() + " is not justified: " + why);
                else justified++;
            }
        }
    }
}
