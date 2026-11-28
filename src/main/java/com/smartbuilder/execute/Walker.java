package com.smartbuilder.execute;

import com.smartbuilder.SmartBuilder;
import com.smartbuilder.export.BlockRulesMapper;
import com.smartbuilder.log.BuildLog;
import com.smartbuilder.planner.PlayerModel;
import com.smartbuilder.walk.Controls;
import com.smartbuilder.walk.Move;
import com.smartbuilder.walk.MoveState;
import com.smartbuilder.walk.MovementProfile;
import com.smartbuilder.walk.Node;
import com.smartbuilder.walk.PathFollower;
import com.smartbuilder.walk.Route;
import com.smartbuilder.walk.RouteBuilder;
import com.smartbuilder.walk.Terrain;
import net.minecraft.block.BlockState;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.entity.Entity;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.Vec3d;
import net.minecraft.util.shape.VoxelShape;

import java.util.List;
import java.util.Locale;
import java.util.Random;
import java.util.function.IntPredicate;

/**
 * Walks the player to a spot BY HIMSELF, with the game's normal inputs only: forward / back / strafe, jump, sprint and sneak through
 * the real key bindings ({@link Keys}), the view turned like a mouse ({@link Aim#look}), never a position or velocity change and
 * never a packet of our own. The route comes from the planner's OWN movement graph over the live world ({@link LiveGrid},
 * {@link RouteBuilder}), so every stand the planner used is one this can reach; the moving is the pure {@link PathFollower}.
 *
 * <p>Trouble on the way (basic; the full recovery system is Stage 6): no progress for 3 seconds -> attempt 1: a jump, attempt 2: a
 * step back, attempt 3: a new route from where the player really is; after that the walk FAILS with MOVE_STUCK, the exact position
 * and what stands in the way. Every attempt and every walk segment is written to the build log.
 */
final class Walker {
    enum Result { IDLE, MOVING, ARRIVED, FAILED }

    private enum Maneuver { NONE, JUMP, BACK }

    /** First try a window this many blocks around start and goal, then a bigger one. */
    private static final int MARGIN_NEAR = 10, MARGIN_FAR = 40;
    /** Attempts (jump, step back, new route) before a walk gives up. */
    private static final int MAX_STUCK_EVENTS = 3;
    private static final int MAX_REROUTES = 8;

    private final ExecContext c;
    private final MinecraftClient mc;
    private final BuildLog log = SmartBuilder.buildLog();
    private final Random rnd = new Random(20260925L);

    private boolean active;
    private StandHint goal;
    private double tolerance = -1;
    private boolean sneakAtGoal;
    /** The look of the click after this walk (NaN: not known). */
    private double previewYaw = Double.NaN, previewPitch = Double.NaN;
    // 'go near' mode: any stand within nearRadius blocks of the box
    private boolean nearMode;
    private BlockPos nearMin, nearMax;
    private int nearRadius;
    // 'come down' mode: any stand whose feet are at most downFeet high, reached by walking (steps, jumps, drops of at most 3)
    private boolean downMode;
    private double downFeet;
    private String label = "";
    private LiveGrid live;
    private PathFollower follower;
    private BlockPos failedJumpLanding;
    private Route route;
    private Maneuver maneuver = Maneuver.NONE;
    private int maneuverTicks;
    private int settleLeft;

    // the current segment, for the log line
    private long segmentStart;
    private double fromX, fromY, fromZ;
    private int stuckEvents, reroutes, jumps, drops;
    private String failKind = "", failMessage = "";
    private double lastRemaining;

    private final Terrain terrain;
    private int clearanceTick = -1;
    private final java.util.List<com.smartbuilder.walk.StepClearance.Box> clearanceBoxes = new java.util.ArrayList<>();

    Walker(ExecContext c) {
        this.c = c;
        this.mc = c.mc;
        this.terrain = new Terrain() {
            @Override
            public boolean supported(double x, double z, double feetY) {
                return Walker.this.supported(x, z, feetY);
            }

            @Override
            public boolean clearMove(MoveState from, double dx, double dz) {
                ClientPlayerEntity player = mc.player;
                if (player == null || mc.world == null) return false;
                // A two-heading correction also asks about its future intermediate
                // body. Yarn Entity.getBoundingBox/Box.offset: preserve dimensions,
                // but sweep from the supplied pose rather than always from "now".
                var body = player.getBoundingBox().offset(from.x() - player.getX(),
                    from.y() - player.getY(), from.z() - player.getZ());
                if (clearanceTick != c.tick) {
                    clearanceTick = c.tick;
                    clearanceBoxes.clear();
                    // Yarn Entity.adjustMovementForCollisions / LivingEntity.getStepHeight:
                    // include headroom above an automatic step, not just the body's current height.
                    var area = body.stretch(0, player.getStepHeight(), 0).expand(2, 1e-7, 2);
                    for (VoxelShape shape : mc.world.getBlockCollisions(player, area)) {
                        shape.forEachBox((x1, y1, z1, x2, y2, z2) -> clearanceBoxes.add(new com.smartbuilder.walk.StepClearance.Box(x1, y1, z1, x2, y2, z2)));
                    }
                }
                return com.smartbuilder.walk.StepClearance.clear(
                    new com.smartbuilder.walk.StepClearance.Box(body.minX, body.minY, body.minZ, body.maxX, body.maxY, body.maxZ),
                    dx, dz, clearanceBoxes, from.onGround(), player.getStepHeight());
            }

            @Override
            public boolean hollow(int cx, int cy, int cz) {
                return Walker.this.isBowl(cx, cy, cz);
            }
        };
    }

    // ================================================================== API

    boolean isActive() {
        return active;
    }

    String failKind() {
        return failKind;
    }

    String failMessage() {
        return failMessage;
    }

    StandHint goal() {
        return goal;
    }

    void goTo(StandHint hint, String why) {
        goTo(hint, why, Double.NaN, Double.NaN);
    }

    /**
     * Walk to the hint's exact point (standing on its floor block). A second call for the same spot does nothing. The look of the click
     * that comes next (NaN = unknown) is where the view turns while he glides to a stop, so the aim is mostly there on arrival.
     */
    void goTo(StandHint hint, String why, double lookYaw, double lookPitch) {
        if (active && !nearMode && !downMode && goal != null && sameSpot(goal, hint)) return;
        if (active) finishLine("changed goal");
        nearMode = false;
        downMode = false;
        previewYaw = lookYaw;
        previewPitch = lookPitch;
        goal = hint;
        tolerance = Double.isNaN(hint.tolerance()) ? c.settings.profile().arrivalTolerance() : hint.tolerance();
        sneakAtGoal = hint.sneak();
        label = why;
        begin();
    }

    /**
     * Walk to ANY stand within {@code radius} blocks (horizontally) of the box [min, max] - the long approach to a build, before
     * planning. The cheapest way over the live world is used; the walk ends on the middle of the stand it reaches.
     */
    void goNear(BlockPos min, BlockPos max, int radius, String why) {
        if (active) finishLine("changed goal");
        downMode = false;
        nearMode = true;
        previewYaw = previewPitch = Double.NaN;
        nearMin = min;
        nearMax = max;
        nearRadius = radius;
        BlockPos mid = new BlockPos((min.getX() + max.getX()) / 2, min.getY(), (min.getZ() + max.getZ()) / 2);
        goal = new StandHint(mid.getX() + 0.5, mid.getY(), mid.getZ() + 0.5, mid.down(), false);
        tolerance = 0.45;
        sneakAtGoal = false;
        label = why;
        begin();
    }

    /**
     * Walk DOWN to the nearest stand whose feet are at most {@code maxFeetY} high, by walking only (the known safe way: steps, one-block
     * jumps, drops of at most 3 blocks - never a fall the player would take damage from). Used when a plan cannot be made from where
     * the player stands high on the build: he comes down by himself, then the build is planned again.
     */
    void goDown(double maxFeetY, String why) {
        if (active) finishLine("changed goal");
        nearMode = false;
        downMode = true;
        previewYaw = previewPitch = Double.NaN;
        downFeet = maxFeetY;
        ClientPlayerEntity p = mc.player;
        goal = new StandHint(p.getX(), p.getY(), p.getZ(), p.getBlockPos().down(), false);
        tolerance = 0.45;
        sneakAtGoal = false;
        label = why;
        begin();
    }

    /**
     * Is there a walking way from where the player stands to {@code to} AND back (no one-way drop in between)? A detour in the middle of
     * a build (picking up a dropped block) must not leave the player where the plan's next spot can no longer be reached on foot.
     * Only asks: nothing is started.
     */
    boolean roundTrip(StandHint to) {
        return routeExists(to, true);
    }

    /** Is there a walking way from where the player stands to {@code to} (a drop on the way is fine)? Only asks. */
    boolean canWalkTo(StandHint to) {
        return routeExists(to, false);
    }

    private boolean routeExists(StandHint to, boolean andBack) {
        return routeExists(to, andBack, null, null);
    }

    /** A current-eye click may replace a walk only if the placed block leaves a way to the plan's certified stand. */
    boolean canReachPlannedStandAfter(StandHint to, BlockPos placed, BlockState state) {
        // Yarn DoorBlock/BedBlock/TallPlantBlock.onPlaced also fill a second cell.
        // This shortcut certifies one cell only; use the planned stand for those.
        if (state.contains(net.minecraft.state.property.Properties.DOUBLE_BLOCK_HALF)
            || state.contains(net.minecraft.state.property.Properties.BED_PART)) return false;
        return routeExists(to, false, placed, state);
    }

    private boolean routeExists(StandHint to, boolean andBack, BlockPos placed, BlockState state) {
        ClientPlayerEntity p = mc.player;
        StandHint savedGoal = goal;
        boolean savedNear = nearMode, savedDown = downMode;
        goal = to;
        nearMode = false;
        downMode = false;
        try {
            LiveGrid lg = window(p, MARGIN_NEAR);
            if (lg == null) return false;
            if (placed != null) {
                if (!lg.grid.in(placed.getX(), placed.getY(), placed.getZ())) return false;
                lg.grid.fill(lg.grid.idx(placed.getX(), placed.getY(), placed.getZ()), net.minecraft.block.Block.getRawIdFromState(state),
                    BlockRulesMapper.rulesFor(state, mc.world, placed));
            }
            int start = startCell(lg, p);
            BlockPos gf = to.floor();
            int goalCell = lg.grid.in(gf.getX(), gf.getY(), gf.getZ()) ? lg.grid.idx(gf.getX(), gf.getY(), gf.getZ()) : -1;
            if (start < 0 || goalCell < 0 || !lg.walk.valid(goalCell)) return false;
            IntPredicate avoid = lg::avoids;
            return RouteBuilder.build(lg.grid, lg.walk, start, goalCell, to.x(), to.z(), avoid) != null
                && (!andBack || RouteBuilder.build(lg.grid, lg.walk, goalCell, start, p.getX(), p.getZ(), avoid) != null);
        } finally {
            goal = savedGoal;
            nearMode = savedNear;
            downMode = savedDown;
        }
    }

    private static boolean sameSpot(StandHint a, StandHint b) {
        return a.floor().equals(b.floor()) && Math.abs(a.x() - b.x()) < 0.02 && Math.abs(a.z() - b.z()) < 0.02 && a.sneak() == b.sneak();
    }

    /** Ticks the walker waits for a player who is in the air before it routes. */
    private static final int MAX_AIR_WAIT = 40;
    private int airWait;

    private void begin() {
        airWait = 0;
        failedJumpLanding = null;
        active = true;
        follower = null;
        route = null;
        maneuver = Maneuver.NONE;
        stuckEvents = 0;
        reroutes = 0;
        jumps = 0;
        drops = 0;
        settleLeft = -1;
        failKind = "";
        failMessage = "";
        segmentStart = c.tick;
        ClientPlayerEntity p = mc.player;
        fromX = p.getX();
        fromY = p.getY();
        fromZ = p.getZ();
    }

    /** Let go of the keys and forget the walk (pause, stop, a new plan). */
    void cancel() {
        if (active) log.info("WALK cancelled after " + (c.tick - segmentStart) + " ticks (" + label + ")");
        active = false;
        follower = null;
        route = null;
        maneuver = Maneuver.NONE;
        c.keys.releaseMovement(mc);
    }

    /** A short line for the movement trace: what the walker is doing this tick (empty when it is not walking). */
    String debugState() {
        if (!active) return "-";
        if (maneuver != Maneuver.NONE) return "maneuver " + maneuver + " " + maneuverTicks;
        if (settleLeft >= 0) return "settle " + settleLeft;
        return follower == null ? "route" : follower.debug() + (follower.note().isEmpty() ? "" : " (" + follower.note() + ")");
    }

    /** Phase, waypoint and steering point for the movement trace (a phase name only when there is no follower). */
    PathFollower.Trace traceState() {
        if (!active) return PathFollower.Trace.none("-");
        if (maneuver != Maneuver.NONE) return PathFollower.Trace.none("maneuver-" + maneuver.name().toLowerCase(Locale.ROOT));
        if (settleLeft >= 0) return PathFollower.Trace.none("settle");
        return follower == null ? PathFollower.Trace.none("route") : follower.trace();
    }

    /** The HUD line: "Walking to 12.5 68 40.5 - 14.2 blocks left (FAST)". */
    String describe() {
        if (!active || goal == null) return "";
        String what = follower != null ? follower.activity() : "Planning the route";
        if (maneuver == Maneuver.JUMP) what = "Hopping over an obstacle";
        if (maneuver == Maneuver.BACK) what = "Stepping back";
        if (settleLeft >= 0) what = "Settling";
        return String.format(Locale.ROOT, "%s to %.1f %.1f %.1f - %.1f blocks left (%s)", what, goal.x(), goal.y(), goal.z(), lastRemaining, c.settings.profile().name());
    }

    // ================================================================== the tick

    Result tick() {
        if (!active) return Result.IDLE;
        ClientPlayerEntity p = mc.player;
        if (settleLeft >= 0) { // arrived: stand still for the profile's settle time
            c.keys.releaseMovement(mc);
            if (goal.edge()) c.keys.sneak(mc, true);
            if (Double.isNaN(previewYaw)) c.aim.hold(p);
            else c.aim.look(p, previewYaw, previewPitch, c.settings.profile());
            if (settleLeft-- <= 0) {
                finishLine("arrived");
                active = false;
                return Result.ARRIVED;
            }
            return Result.MOVING;
        }
        if (maneuver != Maneuver.NONE) return doManeuver(p);
        // In the air (a hop that has not ended, a fall): there is no floor to route from yet. Wait for the landing (at most 2 s) instead of
        // failing NO_START and re-planning from a point in mid-air (Stage 4 brewer test: PLAN_ERROR "no valid stand").
        if (follower == null && !p.isOnGround() && airWait < MAX_AIR_WAIT) {
            airWait++;
            c.keys.releaseMovement(mc);
            c.aim.hold(p);
            return Result.MOVING;
        }
        if (follower == null && !buildFollower(p)) return Result.FAILED;

        MoveState s = state(p);
        lastRemaining = follower.remaining(s);
        String bad = routeProblem(s);
        if (bad != null) {
            if (!reroute("the way changed: " + bad)) return Result.FAILED;
            return Result.MOVING;
        }
        int dropsBefore = follower.dropsMade();
        Controls ctl = follower.tick(s);
        if (follower.dropsMade() > dropsBefore) MoveTrace.drop("landed a planned drop at " + String.format(Locale.ROOT, "%.2f,%.2f,%.2f", p.getX(), p.getY(), p.getZ()));
        switch (follower.status()) {
            case ARRIVED -> {
                c.keys.releaseMovement(mc);
                if (goal.edge()) c.keys.sneak(mc, true);
                settleLeft = Math.max(0, c.settings.profile().settleTicks() - 1);
                return Result.MOVING;
            }
            case OFF_ROUTE -> {
                if (!reroute(follower.stuckReason())) return Result.FAILED;
                return Result.MOVING;
            }
            case STUCK -> {
                return stuck(p, s, follower.stuckReason());
            }
            default -> {
            }
        }
        c.keys.drive(mc, ctl);
        c.aim.look(p, ctl.yaw, ctl.pitch, c.settings.profile());
        return Result.MOVING;
    }

    // ================================================================== route

    private boolean buildFollower(ClientPlayerEntity p) {
        Route r = null;
        String why = "";
        for (int margin : new int[]{MARGIN_NEAR, MARGIN_FAR}) {
            LiveGrid lg = window(p, margin);
            if (lg == null) {
                why = "the area between here and the goal is too big to plan a walk in";
                break;
            }
            int start = startCell(lg, p);
            if (start < 0) {
                fail("NO_START", String.format(Locale.ROOT, "the player at %.2f,%.2f,%.2f does not stand on a walkable spot (%s)", p.getX(), p.getY(), p.getZ(), describeFloor(p)));
                return false;
            }
            int jumpVeto = failedJumpLanding != null
                && lg.grid.in(failedJumpLanding.getX(), failedJumpLanding.getY(), failedJumpLanding.getZ())
                ? lg.grid.idx(failedJumpLanding.getX(), failedJumpLanding.getY(), failedJumpLanding.getZ()) : -1;
            IntPredicate avoid = cell -> cell == jumpVeto || lg.avoids(cell);
            if (downMode) {
                r = RouteBuilder.buildToAny(lg.grid, lg.walk, start, cell -> lg.walk.feet(cell) <= downFeet + 1e-6, avoid);
                if (r != null) {
                    live = lg;
                    break;
                }
                why = "no way down by walking (steps, jumps of one block, drops of at most 3) to feet at " + downFeet + " within " + margin + " blocks";
                continue;
            }
            if (nearMode) {
                r = RouteBuilder.buildToAny(lg.grid, lg.walk, start, cell -> nearBuild(lg.grid, cell), avoid);
                if (r != null) {
                    live = lg;
                    break;
                }
                why = "no walkable way to a spot within " + nearRadius + " blocks of the build (window of " + margin + " blocks, " + lg.unloadedColumns + " chunk(s) not loaded)";
                continue;
            }
            int goalCell = lg.grid.in(goal.floor().getX(), goal.floor().getY(), goal.floor().getZ())
                ? lg.grid.idx(goal.floor().getX(), goal.floor().getY(), goal.floor().getZ()) : -1;
            if (goalCell < 0 || !lg.walk.valid(goalCell)) {
                fail("NO_STAND", "the goal spot " + goal.floor().toShortString() + " cannot be stood on now (" + describeCell(goal.floor()) + ")");
                return false;
            }
            r = RouteBuilder.build(lg.grid, lg.walk, start, goalCell, goal.x(), goal.z(), avoid);
            if (r != null) {
                live = lg;
                break;
            }
            why = "no walkable way within " + margin + " blocks (" + lg.unloadedColumns + " chunk(s) not loaded)";
        }
        if (r == null) {
            log.warn("WALK NO_PATH diagnosis - " + describeSurroundings(p.getBlockPos(), "the player") + " | " + describeSurroundings(goal.floor().up(), "the goal"));
            fail("NO_PATH", "no walkable way from " + p.getBlockPos().toShortString() + " to " + goal.floor().toShortString() + ": " + why);
            return false;
        }
        route = r;
        MovementProfile prof = c.settings.profile();
        MovementProfile forRun = prof.arrivalTolerance() == tolerance ? prof : withTolerance(prof, tolerance);
        follower = new PathFollower(r, forRun, terrain, rnd, sneakAtGoal);
        follower.setFinalLook(previewYaw, previewPitch);
        log.info(String.format(Locale.ROOT, "WALK route from %.2f,%.2f,%.2f to %.2f,%.2f (floor %s): %s%s", p.getX(), p.getY(), p.getZ(), goal.x(), goal.z(),
            goal.floor().toShortString(), r.summary(), reroutes > 0 ? " [route " + (reroutes + 1) + "]" : ""));
        if (r.size() > 1) log.info("WALK route nodes: " + (r.size() > 30 ? r.nodes().subList(0, 30) + " ... (" + r.size() + " in all)" : r.nodes()));
        MoveTrace.event("ROUTE", r.summary() + (reroutes > 0 ? " [route " + (reroutes + 1) + "]" : "") + " | " + label);
        return true;
    }

    private static MovementProfile withTolerance(MovementProfile p, double tol) {
        return p.withArrivalTolerance(tol);
    }

    /** Is this floor cell a spot within the radius of the build box (horizontal distance from its middle to the box)? */
    private boolean nearBuild(com.smartbuilder.planner.Grid g, int cell) {
        double px = g.x(cell) + 0.5, pz = g.z(cell) + 0.5;
        double dx = Math.max(Math.max(nearMin.getX() - px, 0), px - (nearMax.getX() + 1));
        double dz = Math.max(Math.max(nearMin.getZ() - pz, 0), pz - (nearMax.getZ() + 1));
        return Math.hypot(dx, dz) <= nearRadius;
    }

    /** A grid window around the player and the goal (with a margin), covering the heights a route can use. */
    private LiveGrid window(ClientPlayerEntity p, int margin) {
        BlockPos pb = p.getBlockPos(), gb = goal.floor();
        int maxDrop = 3;
        if (downMode) {
            int m = margin;
            return LiveGrid.build(mc.world, new BlockPos(pb.getX() - m, Math.max(mc.world.getBottomY(), (int) Math.floor(downFeet) - maxDrop - 4), pb.getZ() - m),
                new BlockPos(pb.getX() + m, Math.min(mc.world.getBottomY() + mc.world.getHeight() - 1, pb.getY() + 8), pb.getZ() + m), maxDrop);
        }
        int gx0 = nearMode ? nearMin.getX() - nearRadius : gb.getX(), gx1 = nearMode ? nearMax.getX() + nearRadius : gb.getX();
        int gz0 = nearMode ? nearMin.getZ() - nearRadius : gb.getZ(), gz1 = nearMode ? nearMax.getZ() + nearRadius : gb.getZ();
        int gy0 = nearMode ? nearMin.getY() : gb.getY(), gy1 = nearMode ? nearMax.getY() : gb.getY();
        int x0 = Math.min(pb.getX(), gx0) - margin, x1 = Math.max(pb.getX(), gx1) + margin;
        int z0 = Math.min(pb.getZ(), gz0) - margin, z1 = Math.max(pb.getZ(), gz1) + margin;
        int y0 = Math.min(pb.getY(), gy0) - maxDrop - 4, y1 = Math.max(pb.getY(), gy1) + 8;
        y0 = Math.max(y0, mc.world.getBottomY());
        y1 = Math.min(y1, mc.world.getBottomY() + mc.world.getHeight() - 1);
        return LiveGrid.build(mc.world, new BlockPos(x0, y0, z0), new BlockPos(x1, y1, z1), maxDrop);
    }

    /** The floor cell under the player (his feet rest on it): the block under the centre, else a neighbour the hitbox overlaps. */
    private int startCell(LiveGrid lg, ClientPlayerEntity p) {
        double x = p.getX(), y = p.getY(), z = p.getZ();
        int cx = (int) Math.floor(x), cz = (int) Math.floor(z);
        int best = -1;
        double bestScore = Double.MAX_VALUE;
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                int nx = cx + dx, nz = cz + dz;
                // the hitbox must overlap that column
                if (nx + 1 < x - 0.3 || nx > x + 0.3 || nz + 1 < z - 0.3 || nz > z + 0.3) continue;
                for (int dy = 0; dy >= -3; dy--) {
                    int ny = (int) Math.floor(y - 0.001) + dy;
                    if (!lg.grid.in(nx, ny, nz)) continue;
                    int cell = lg.grid.idx(nx, ny, nz);
                    if (!lg.walk.valid(cell)) continue;
                    double feet = lg.walk.feet(cell);
                    // a player standing on the RIM of a bowl (a composter: its inside is 0.75 wide and the body, off the middle by more than 0.075, rests on the rim 0.875
                    // above the bowl's floor) is on that cell: the route leaves the bowl sideways at the rim's height anyway (Walk: a bowl is left onto a surface at the
                    // rim's height or above). Without this the walk failed NO_START on Bone Bottem's composters.
                    boolean onRim = lg.grid.rulesOf(cell).hollow() && Math.abs(ny + 1.0 - y) <= 0.15;
                    if (Math.abs(feet - y) > 0.36 && !onRim) continue;
                    double score = Math.hypot(nx + 0.5 - x, nz + 0.5 - z) + (onRim ? 0.35 : Math.abs(feet - y) * 2);
                    if (score < bestScore) {
                        bestScore = score;
                        best = cell;
                    }
                }
            }
        }
        return best;
    }

    private boolean reroute(String why) {
        reroutes++;
        if (reroutes > MAX_REROUTES) {
            fail("MOVE_STUCK", "the route had to be changed " + (reroutes - 1) + " times and still does not work; last reason: " + why);
            return false;
        }
        log.warn("WALK re-route (" + reroutes + "): " + why);
        MoveTrace.event("REROUTE", why);
        jumps += follower == null ? 0 : follower.jumpsMade();
        drops += follower == null ? 0 : follower.dropsMade();
        follower = null;
        c.keys.releaseMovement(mc);
        return true;
    }

    /** The next nodes still stand and can be walked (blocks placed / broken / grown since the route was made). Null if fine. */
    private String routeProblem(MoveState s) {
        int from = Math.max(1, follower.index()), to = Math.min(route.size() - 1, from + 2);
        for (int i = from; i <= to; i++) {
            Node n = route.get(i);
            BlockPos floor = new BlockPos(n.cx(), n.cy(), n.cz());
            BlockState fs = mc.world.getBlockState(floor);
            VoxelShape shape = fs.getCollisionShape(mc.world, floor);
            // the height he stands at is the planner's own rule (a hopper's bowl is 0.6875, its rim 1.0), the same one the route was made with
            double top = LiveGrid.rules(fs).standableTop();
            if (shape.isEmpty() || top <= 0 || Math.abs(n.cy() + top - n.feetY()) > 0.02) {
                return "the floor at " + floor.toShortString() + " is now " + describeState(fs);
            }
            BlockPos feetCell = BlockPos.ofFloored(n.x(), n.feetY() + 0.01, n.z());
            for (int k = 0; k < 2; k++) {
                BlockPos up = feetCell.up(k);
                BlockState us = mc.world.getBlockState(up);
                if (BlockRulesMapper.hazard(us)) return describeState(us) + " appeared at " + up.toShortString();
            }
            Box body = routeBody(n);
            if (!mc.world.isSpaceEmpty(body)) return "something now fills the space at " + feetCell.toShortString();
        }
        return null;
    }

    static Box routeBody(Node node) {
        // Use the pose the route follower requests before entering this stand.
        double height = node.crouch() ? PlayerModel.HEIGHT_SNEAK : PlayerModel.HEIGHT;
        return new Box(node.x() - 0.29, node.feetY() + 0.001, node.z() - 0.29,
            node.x() + 0.29, node.feetY() + height - 0.01, node.z() + 0.29);
    }

    // ================================================================== the player and the world as the follower sees them

    private MoveState state(ClientPlayerEntity p) {
        Vec3d v = p.getVelocity();
        BlockPos under = p.getVelocityAffectingPos();
        float slip = mc.world.getBlockState(under).getBlock().getSlipperiness();
        float mul = mc.world.getBlockState(p.getBlockPos()).getBlock().getVelocityMultiplier();
        if (mul == 1.0f) mul = mc.world.getBlockState(under).getBlock().getVelocityMultiplier();
        boolean canSprint = p.getHungerManager().getFoodLevel() > 6 || p.getAbilities().allowFlying;
        return new MoveState(p.getX(), p.getY(), p.getZ(), v.x, v.z, p.isOnGround(), p.isSneaking(), p.isSprinting(), p.horizontalCollision,
            p.getYaw(), p.getPitch(), slip, mul, canSprint);
    }

    /** Is the floor cell a bowl (a composter, a hopper, a cauldron: the surface lies below the rim)? A drop into it goes on to the middle of the cell. */
    private boolean isBowl(int cx, int cy, int cz) {
        BlockState st = mc.world.getBlockState(new BlockPos(cx, cy, cz));
        return !st.isAir() && LiveGrid.rules(st).hollow();
    }

    /** Is there something to stand on under a point, at most a step below the feet? (the follower's edge guard) */
    private boolean supported(double x, double z, double feetY) {
        int bx = (int) Math.floor(x), bz = (int) Math.floor(z);
        int top = (int) Math.floor(feetY + 0.6 + 1e-6), bottom = (int) Math.floor(feetY - 0.6 - 1e-6);
        BlockPos.Mutable pos = new BlockPos.Mutable();
        for (int y = top; y >= bottom; y--) {
            pos.set(bx, y, bz);
            BlockState st = mc.world.getBlockState(pos);
            VoxelShape shape = st.getCollisionShape(mc.world, pos);
            if (shape.isEmpty()) continue;
            double t = y + shape.getMax(Direction.Axis.Y);
            if (t >= feetY - 0.6 - 1e-6 && t <= feetY + 0.6 + 1e-6) return true;
        }
        // Yarn PlayerEntity.adjustMovementForSneaking tests the foot box,
        // not its centre. An explicit edge approach and return may use a
        // narrow overhang with at least 0.12 blocks on the original full floor.
        if (goal == null || !goal.edge() || !mc.player.isSneaking()) return false;
        BlockPos floor = goal.floor();
        if (Math.abs(feetY - floor.getY() - 1) > 1e-5) return false;
        double dx = Math.abs(x - floor.getX() - .5), dz = Math.abs(z - floor.getZ() - .5);
        return Math.max(dx, dz) <= .68 && Math.min(dx, dz) <= .16
            && LiveGrid.rules(mc.world.getBlockState(floor)).fullSolid();
    }

    // ================================================================== trouble

    private Result stuck(ClientPlayerEntity p, MoveState s, String reason) {
        stuckEvents++;
        Node blocked = follower.index() < route.size() ? route.get(follower.index()) : null;
        if (follower.atPreciseStop() && blocked != null) {
            // The follower already exhausted its supported corrections. A
            // forward jump here can land on an adjacent hopper rim and strand
            // the player above the stand that the planner chose.
            fail("PRECISE_STOP", reason + " | " + follower.debug());
            return Result.FAILED;
        }
        if (blocked != null && blocked.overhang()) {
            // The generic recovery jumps forward with sneak released. On an
            // overhang this can launch off the tread instead of freeing the body.
            if (stuckEvents > MAX_STUCK_EVENTS) {
                fail("MOVE_STUCK", "the crouched approach still cannot reach the edge after " + MAX_STUCK_EVENTS + " attempts: " + reason);
                return Result.FAILED;
            }
            if (!reroute("crouched overhang: " + reason)) return Result.FAILED;
            c.keys.sneak(mc, true);
            return Result.MOVING;
        }
        c.keys.releaseMovement(mc);
        String where = String.format(Locale.ROOT, "%.2f,%.2f,%.2f", p.getX(), p.getY(), p.getZ());
        String blocker = whatIsInTheWay(p);
        if (stuckEvents > MAX_STUCK_EVENTS) {
            fail("MOVE_STUCK", String.format(Locale.ROOT, "the walk to %.1f %.1f %.1f is stuck at %s after %d attempts (jump, step back, new route): %s. In the way: %s",
                goal.x(), goal.y(), goal.z(), where, MAX_STUCK_EVENTS, reason, blocker));
            return Result.FAILED;
        }
        if (stuckEvents == 1 && blocked != null && blocked.move() == Move.JUMP) {
            failedJumpLanding = new BlockPos(blocked.cx(), blocked.cy(), blocked.cz());
            return reroute("prefer another landing after a failed jump at " + failedJumpLanding.toShortString() + ": " + reason)
                ? Result.MOVING : Result.FAILED;
        }
        String attempt = stuckEvents == 1 ? "a jump" : stuckEvents == 2 ? "one step back" : "a new route from here";
        log.warn(String.format(Locale.ROOT, "WALK STUCK (attempt %d of %d: %s) at %s heading for %.1f %.1f %.1f: %s. In the way: %s", stuckEvents, MAX_STUCK_EVENTS, attempt,
            where, goal.x(), goal.y(), goal.z(), reason, blocker));
        MoveTrace.event("STUCK", "attempt " + stuckEvents + " (" + attempt + "): " + reason);
        jumps += follower.jumpsMade();
        drops += follower.dropsMade();
        follower = null;
        if (stuckEvents == 1) {
            maneuver = Maneuver.JUMP;
            maneuverTicks = 3;
        } else if (stuckEvents == 2) {
            maneuver = Maneuver.BACK;
            maneuverTicks = 8;
        }
        return Result.MOVING;
    }

    private Result doManeuver(ClientPlayerEntity p) {
        Controls ctl = new Controls();
        if (maneuver == Maneuver.JUMP) {
            ctl.forward = true;
            ctl.jump = maneuverTicks == 3;
            ctl.jumpReason = "stuck handler attempt 1: no progress";
        } else {
            // Yarn PlayerEntity.adjustMovementForSneaking also clips ledges
            // against the live foot box while the forecasted backstep runs.
            if (!terrain.canBackstep(state(p))) {
                maneuver = Maneuver.NONE;
                c.keys.releaseMovement(mc);
                c.keys.sneak(mc, true);
                c.aim.hold(p);
                log.info("WALK recovery: skipped an unsupported or obstructed backstep");
                return Result.MOVING;
            }
            ctl.back = true;
            ctl.sneak = true;
        }
        c.keys.drive(mc, ctl);
        c.aim.hold(p);
        if (--maneuverTicks <= 0) {
            maneuver = Maneuver.NONE;
            c.keys.releaseMovement(mc);
        }
        return Result.MOVING;
    }

    /** The blocks and mobs right in front of the player (for the MOVE_STUCK message). */
    private String whatIsInTheWay(ClientPlayerEntity p) {
        Direction d = Direction.fromRotation(p.getYaw());
        BlockPos ahead = p.getBlockPos().offset(d);
        StringBuilder sb = new StringBuilder();
        for (int k = 0; k < 3; k++) {
            BlockPos q = ahead.up(k);
            BlockState st = mc.world.getBlockState(q);
            if (!st.getCollisionShape(mc.world, q).isEmpty() || BlockRulesMapper.hazard(st)) sb.append(describeState(st)).append(" at ").append(q.toShortString()).append("; ");
        }
        List<Entity> es = mc.world.getOtherEntities(p, p.getBoundingBox().expand(1.5), e -> e.isAlive() && !e.isSpectator() && !(e instanceof net.minecraft.entity.ItemEntity));
        for (Entity e : es) sb.append(e.getName().getString()).append(" nearby; ");
        if (sb.length() == 0) return "nothing solid straight ahead (" + d.getName() + ") - " + describeFloor(p);
        return sb.toString().trim();
    }

    private String describeFloor(ClientPlayerEntity p) {
        BlockPos b = BlockPos.ofFloored(p.getX(), p.getY() - 0.01, p.getZ());
        return "standing on " + describeState(mc.world.getBlockState(b)) + " at " + b.toShortString();
    }

    /**
     * The blocks around a cell as the walker sees them (the 3 x 3 cells of the layer below, at and above it): for the log when no way is found, so the next
     * report says WHAT blocks the way instead of only that nothing does. Standable height and rim flag are the planner's own.
     */
    private String describeSurroundings(BlockPos at, String who) {
        StringBuilder b = new StringBuilder(who).append(" at ").append(at.toShortString()).append(':');
        for (int dy = -1; dy <= 1; dy++) {
            b.append(" [y").append(at.getY() + dy).append(':');
            for (int dz = -1; dz <= 1; dz++) {
                for (int dx = -1; dx <= 1; dx++) {
                    BlockPos q = at.add(dx, dy, dz);
                    BlockState st = mc.world.getBlockState(q);
                    var rules = LiveGrid.rules(st);
                    b.append(st.isAir() ? "." : net.minecraft.registry.Registries.BLOCK.getId(st.getBlock()).getPath())
                        .append(st.isAir() ? "" : "(" + String.format(Locale.ROOT, "%.2f", rules.standableTop()) + (rules.hollow() ? "h" : "") + (rules.passable() ? "p" : "") + ")")
                        .append(dx == 1 && dz == 1 ? "" : dz == 1 && dx == -1 ? "" : " ");
                }
                b.append(dz < 1 ? "/ " : "");
            }
            b.append(']');
        }
        return b.toString();
    }

    private String describeCell(BlockPos b) {
        return describeState(mc.world.getBlockState(b)) + " below " + describeState(mc.world.getBlockState(b.up())) + " and " + describeState(mc.world.getBlockState(b.up(2)));
    }

    private static String describeState(BlockState s) {
        return net.minecraft.registry.Registries.BLOCK.getId(s.getBlock()).getPath();
    }

    private void fail(String kind, String message) {
        failKind = kind;
        failMessage = message;
        c.keys.releaseMovement(mc);
        log.error("WALK FAILED " + kind + ": " + message);
        finishLine("FAILED " + kind);
        active = false;
    }

    private void finishLine(String result) {
        ClientPlayerEntity p = mc.player;
        int j = jumps + (follower == null ? 0 : follower.jumpsMade()), d = drops + (follower == null ? 0 : follower.dropsMade());
        log.info(String.format(Locale.ROOT, "WALK %s: from %.2f,%.2f,%.2f to %.2f,%.2f,%.2f (goal %.2f,%.2f) | path %s | %d ticks | %d jump(s) %d drop(s) | %d stuck event(s), %d re-route(s) | %s",
            result, fromX, fromY, fromZ, p.getX(), p.getY(), p.getZ(), goal == null ? 0 : goal.x(), goal == null ? 0 : goal.z(), route == null ? "-" : route.summary(),
            c.tick - segmentStart, j, d, stuckEvents, reroutes, label));
        MoveTrace.event("LEG-END", result + " | " + (c.tick - segmentStart) + " ticks | " + j + " jump(s) " + d + " drop(s) | " + stuckEvents + " stuck, " + reroutes + " re-route(s)");
    }

    /** Distance the walk still has to go (HUD), or 0. */
    double remaining() {
        return active ? lastRemaining : 0;
    }
}
