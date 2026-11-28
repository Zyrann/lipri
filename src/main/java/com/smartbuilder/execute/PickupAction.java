package com.smartbuilder.execute;

import com.smartbuilder.planner.Phase;
import com.smartbuilder.planner.Plan.PlanStep;
import com.smartbuilder.planner.Plan.StepType;
import com.smartbuilder.planner.Pos;
import net.minecraft.block.Block;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.entity.ItemEntity;
import net.minecraft.item.Item;
import net.minecraft.util.math.BlockPos;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Picks up the scaffold blocks that dropped when this build broke its scaffold: the drop of a block broken from a distance lands
 * where the block was, up to 4 blocks from the player, and is only collected when the player's hitbox (grown by 1 block sideways)
 * touches it ({@code PlayerEntity.tickMovement}, pickup delay 10 ticks). So the walker goes over to it - but only if that is a small
 * detour (the "pickup-detour" setting, 3 blocks by default), and at the end of the build for every scaffold item left near the build.
 * Items that cannot be reached are logged, never chased for ever.
 */
final class PickupAction extends Action {
    /** Ticks an item is given to stop falling / rolling before it is walked to. */
    private static final int SETTLE_TICKS = 30;
    /** Walks to ONE item are limited (an item on a ledge nobody can reach must not keep the build busy), and so are all the walks of one action. */
    private static final int MAX_WALKS_PER_ITEM = 3, MAX_WALKS = 80;
    /** Ticks an item in reach of the automatic pick-up is waited for when the player is about to leave (its pickup delay is 10 ticks from the moment it spawned). */
    private static final int MAX_DELAY_WAIT = 14;

    private final double radius;
    private final boolean finalSweep;
    /** Where the plan takes the player next (feet position), or null when unknown: the detour is measured against it, and he waits for an item only when he leaves. */
    private final double[] goingTo;
    private final java.util.Map<Integer, Integer> walksFor = new java.util.HashMap<>();
    /** Items in reach that the player takes by himself while he goes on working here: not waited for, not walked to. */
    private final Set<Integer> byItself = new HashSet<>();
    private final Set<Integer> givenUp = new HashSet<>();
    private final Set<Item> kinds = new HashSet<>();
    private int ticks, walks, waitTicks, picked;
    private int pickupStart;
    private ItemEntity target;
    private boolean awaitDropArrival;
    private boolean essentialRepair;
    private java.util.function.BooleanSupplier repairRecovered;
    private java.util.function.BooleanSupplier stockSatisfied;
    private boolean returnRequired;
    private int highestPickupFloor = Integer.MAX_VALUE;
    private final List<String> left = new ArrayList<>();

    PickupAction(BlockPos where, double radius, boolean finalSweep, List<Block> scaffoldBlocks) {
        this(where, radius, finalSweep, scaffoldBlocks, null);
    }

    /** Mining acknowledgement can arrive before its item-spawn packet. Only a
     * reserve recovery waits briefly for that packet; ordinary cleanup stays cheap. */
    PickupAction awaitDropArrival() {
        awaitDropArrival = true;
        return this;
    }

    PickupAction untilStock(java.util.function.BooleanSupplier satisfied) { stockSatisfied = satisfied; return this; }
    PickupAction requireReturn() { returnRequired = true; return this; }
    PickupAction onGroundAtOrBelow(int y) { highestPickupFloor = y; return this; }

    static PickupAction repair(BlockPos where, Block block, java.util.function.BooleanSupplier recovered) {
        PickupAction action = new PickupAction(where, 8, false, List.of(block));
        action.essentialRepair = true;
        action.repairRecovered = recovered;
        return action.awaitDropArrival();
    }

    /** @param goingTo feet position (x, y, z) of the next step's stand, or null: "the pickup-detour setting" is then the most blocks out of HIS WAY (see {@link #detour}) */
    PickupAction(BlockPos where, double radius, boolean finalSweep, List<Block> scaffoldBlocks, double[] goingTo) {
        super(-2, dummyStep(where), where, null);
        this.radius = radius;
        this.finalSweep = finalSweep;
        this.goingTo = goingTo;
        for (Block b : scaffoldBlocks) kinds.add(b.asItem());
    }

    /** Does the player stay where he is after this (the next step is made from here)? Then an item in reach is not waited for: he takes it while he works. */
    private boolean staying(ClientPlayerEntity p) {
        return goingTo != null && Math.hypot(goingTo[0] - p.getX(), goingTo[2] - p.getZ()) < 1.5 && Math.abs(goingTo[1] - p.getY()) < 0.7;
    }

    /**
     * How many blocks out of his way the walk to the item is: there and from there to where the plan takes him, minus the way he would have gone anyway. Without a known
     * next stand it is the distance to the item (the Stage 4 rule). An item beside his path costs nothing.
     */
    private double detour(ClientPlayerEntity p, ItemEntity e) {
        double direct = Math.hypot(e.getX() - p.getX(), e.getZ() - p.getZ());
        if (goingTo == null) return direct;
        double toNext = Math.hypot(goingTo[0] - p.getX(), goingTo[2] - p.getZ());
        double fromItem = Math.hypot(goingTo[0] - e.getX(), goingTo[2] - e.getZ());
        return Math.max(0, direct + fromItem - toNext);
    }

    private static PlanStep dummyStep(BlockPos p) {
        return new PlanStep(StepType.PLACE, new Pos(p.getX(), p.getY(), p.getZ()), -1, Phase.STRUCTURE, null, false, false, null, null, 0, 0, 0, null,
            "pick up dropped scaffold blocks");
    }

    @Override
    String describe() {
        if (essentialRepair) return "Recovering the item from the wrong-state block";
        return finalSweep ? "Picking up the dropped scaffold blocks left near the build" : "Picking up a dropped scaffold block";
    }

    @Override
    Status tick(ExecContext c) {
        rec.ticks++;
        if (ticks == 0) pickupStart = c.scaffoldLedger.pickedCount();
        ticks++;
        picked = c.scaffoldLedger.pickedCount() - pickupStart;
        ClientPlayerEntity p = c.player();
        if (!c.settings.pickupDrops() && !essentialRepair) return Status.done("pickup is switched off");
        if (stockSatisfied != null && stockSatisfied.getAsBoolean()) return Status.done("enough scaffold is back in inventory");
        if (essentialRepair && repairRecovered.getAsBoolean()) return Status.done("the replacement item is back in inventory");
        if (target != null && !target.isAlive() && !givenUp.contains(target.getId())) {
            // An entity also disappears when it merges, despawns or burns. Only the server pickup packet credits the ledger.
            target = null;
            waitTicks = 0;
        }
        ItemEntity e = nearest(c, p);
        if (e == null) {
            if (awaitDropArrival && ticks <= 12 && (essentialRepair || c.scaffoldLedger.uncreditedDrops() > 0))
                return Status.RUNNING;
            if (walks > 0 || picked > 0) rec.extra.add(picked + " dropped block(s) picked up, " + walks + " walk(s)");
            return Status.done(left.isEmpty() ? "nothing left lying around" : "left lying: " + String.join(", ", left));
        }
        target = e;
        double dx = e.getX() - p.getX(), dz = e.getZ() - p.getZ(), dy = e.getY() - p.getY();
        double dist = Math.hypot(dx, dz);
        if (dist <= 0.9 && dy >= -1.0 && dy <= 1.5) { // in range of the automatic pickup
            // He stays (the next step is made from here): he takes it by himself while he works, nothing to wait for. He leaves: wait for the pickup delay to run
            // out (at most a few ticks - measured: 6), cheaper than a walk back to it in the final sweep.
            if (staying(p)) {
                byItself.add(e.getId());
                rec.extra.add("1 item in pickup reach, he stays here while working");
                return Status.RUNNING;
            }
            // (Tried 2026-10-02: not waiting for an item whose pickup delay has almost run out - 231 ticks of pick-ups in the farm instead of 137: the items that were missed
            // were walked to later. The few ticks of waiting at the end of a pillar are cheaper than a walk back.)
            if (++waitTicks > MAX_DELAY_WAIT + 26) giveUp(e, "it was not picked up although the player stands next to it");
            return Status.RUNNING;
        }
        // Too far out of his way: decided AT ONCE, not after the item has landed (measured 2026-10-02: ticks of waiting for items that were left anyway).
        double out = finalSweep ? dist : detour(p, e);
        if (out > radius) {
            giveUp(e, String.format(Locale.ROOT, "%.1f blocks away, %.1f out of his way, more than the detour of %.0f", dist, out, radius));
            return Status.RUNNING;
        }
        // worth a walk: wait until it has stopped falling or rolling
        if ((!e.isOnGround() || e.getVelocity().horizontalLengthSquared() > 1e-4) && ticks < SETTLE_TICKS) return Status.RUNNING;
        if (walks >= MAX_WALKS || walksFor.getOrDefault(e.getId(), 0) >= MAX_WALKS_PER_ITEM) {
            giveUp(e, "gave up after " + walks + " walks");
            return Status.RUNNING;
        }
        StandHint h = hintFor(c, e);
        if (h == null) {
            giveUp(e, "there is no solid spot to stand on next to it");
            return Status.RUNNING;
        }
        if (highestPickupFloor != Integer.MAX_VALUE && (h.floor().getY() > highestPickupFloor || c.temps.contains(h.floor()))) {
            giveUp(e, "it did not fall to the ground");
            return Status.RUNNING;
        }
        // in the middle of the build the way must lead back: a drop of 2 or 3 blocks to a dropped block would leave the plan's next spot
        // unreachable on foot (the block stays for the sweep at the end)
        if ((!finalSweep || returnRequired) && !c.walker.roundTrip(h)) {
            giveUp(e, "reachable only by a one-way drop; it is picked up at the end");
            return Status.RUNNING;
        }
        walks++;
        walksFor.merge(e.getId(), 1, Integer::sum);
        waitTicks = 0;
        return Status.walk(h, String.format(Locale.ROOT, "pick up the dropped %s at %.1f %.1f %.1f", e.getStack().getName().getString(), e.getX(), e.getY(), e.getZ()));
    }

    /**
     * Where to stand to pick the item up, or null: a solid cell next to it ({@link #standNear}), and the whole body inside that cell's
     * column (0.3 .. 0.7): an item lying 0.1 from the edge of its cell must not send the player to a point where his hitbox would be
     * inside the neighbouring column's block (Stage 4 farm test: MOVE_STUCK).
     */
    static StandHint hintFor(ExecContext c, ItemEntity e) {
        BlockPos floor = standNear(c, e);
        if (floor == null) return null;
        double sx = Math.max(floor.getX() + 0.3, Math.min(floor.getX() + 0.7, e.getX())), sz = Math.max(floor.getZ() + 0.3, Math.min(floor.getZ() + 0.7, e.getZ()));
        return new StandHint(sx, floor.getY() + 1.0, sz, floor, false, 0.45);
    }

    /**
     * The floor cell to stand on to pick the item up: the item's own column, or (an item lying on the edge of a platform with its box
     * hanging over the void) the nearest of the 8 around it. It needs a full top face at the item's height and two cells of head room.
     */
    private static BlockPos standNear(ExecContext c, ItemEntity e) {
        var w = c.mc.world;
        int ix = (int) Math.floor(e.getX()), iz = (int) Math.floor(e.getZ()), fy = (int) Math.floor(e.getY() - 0.01);
        BlockPos best = null;
        double bestD = Double.MAX_VALUE;
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                BlockPos floor = new BlockPos(ix + dx, fy, iz + dz);
                if (!w.getBlockState(floor).isSideSolidFullSquare(w, floor, net.minecraft.util.math.Direction.UP)) continue;
                if (!w.getBlockState(floor.up()).getCollisionShape(w, floor.up()).isEmpty() || !w.getBlockState(floor.up(2)).getCollisionShape(w, floor.up(2)).isEmpty()) continue;
                // distance from the item to the nearest point of the middle of that column
                double nx = Math.max(floor.getX() + 0.3, Math.min(floor.getX() + 0.7, e.getX())), nz = Math.max(floor.getZ() + 0.3, Math.min(floor.getZ() + 0.7, e.getZ()));
                double d = Math.hypot(nx - e.getX(), nz - e.getZ());
                if (d < bestD) {
                    bestD = d;
                    best = floor;
                }
            }
        }
        return best;
    }

    /** The walker could not go to the item (no way, not standable): forget that item. */
    @Override
    boolean walkFailed(ExecContext c, String kind, String message) {
        if (target != null) giveUp(target, "the walker cannot get there (" + kind + ")");
        return true;
    }

    private void giveUp(ItemEntity e, String why) {
        if (!givenUp.add(e.getId())) return;
        String line = String.format(Locale.ROOT, "%d x %s at %.1f %.1f %.1f (%s)", e.getStack().getCount(), e.getStack().getName().getString(), e.getX(), e.getY(), e.getZ(), why);
        // during the build a drop that rests on scaffold still to be broken falls to the ground later: only noted here. What is still
        // lying there after the final sweep is reported by the session (it looks at the world, not at this list).
        if (finalSweep) left.add(line);
        rec.extra.add((finalSweep ? "LEFT BEHIND: " : "not reachable now: ") + line);
    }

    private ItemEntity nearest(ExecContext c, ClientPlayerEntity p) {
        double r = radius + 3;
        List<ItemEntity> list = c.mc.world.getEntitiesByClass(ItemEntity.class, p.getBoundingBox().expand(r, 6, r),
            e -> e.isAlive() && kinds.contains(e.getStack().getItem()) && !givenUp.contains(e.getId()) && !byItself.contains(e.getId()));
        ItemEntity best = null;
        double bestD = Double.MAX_VALUE;
        for (ItemEntity e : list) {
            double d = e.squaredDistanceTo(p);
            if (d < bestD) {
                bestD = d;
                best = e;
            }
        }
        return best;
    }

    /** The items this action gave up on (for the final report). */
    List<String> leftBehind() {
        return left;
    }
}
