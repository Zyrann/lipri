package com.smartbuilder.execute;

import com.smartbuilder.execute.solve.Posture;
import net.minecraft.block.Block;
import net.minecraft.block.BlockState;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.entity.Entity;
import net.minecraft.entity.ExperienceOrbEntity;
import net.minecraft.entity.ItemEntity;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Vec3d;

import java.util.List;
import java.util.Random;
import java.util.Set;

/**
 * What every action shares: the game, the settings, the input helpers (aim, keys, hands), the server acknowledgements, the live world
 * for the re-solver, the temporary blocks this build owns, the scaffold block in use and the pause between clicks.
 */
final class ExecContext {
    final com.smartbuilder.watch.ScaffoldLedger scaffoldLedger = new com.smartbuilder.watch.ScaffoldLedger(
        line -> com.smartbuilder.SmartBuilder.buildLog().info(line));

    void scaffoldPlaced(BlockPos pos) {
        temps.add(pos.toImmutable());
        // Yarn Item.toString returns the registry id; the pure-Java ledger stores ids, never Item identity.
        scaffoldLedger.placed(plannerPos(pos), scaffold.asItem().toString());
    }

    void scaffoldRejected(BlockPos pos) {
        temps.remove(pos);
        scaffoldLedger.rejected(plannerPos(pos));
    }

    void scaffoldBroken(BlockPos pos) {
        temps.remove(pos);
        scaffoldLedger.broken(plannerPos(pos));
    }

    void scaffoldRecovered(BlockPos pos) {
        temps.add(pos.toImmutable());
        scaffoldLedger.recovered(plannerPos(pos), mc.world.getBlockState(pos).getBlock().asItem().toString());
    }

    private static com.smartbuilder.planner.Pos plannerPos(BlockPos pos) {
        return new com.smartbuilder.planner.Pos(pos.getX(), pos.getY(), pos.getZ());
    }
    /** How far (horizontally) from the planned exact point the player may stand and still count as "at the spot". */
    static final double NEAR_SPOT = 1.0;

    final MinecraftClient mc;
    final ExecSettings settings;
    final Random rnd;
    final Aim aim;
    final Keys keys = new Keys();
    final Hands hands = new Hands();
    final Acks acks;
    final LiveWorldView view;
    /** Walks the player to where the plan wants him (Stage 4). */
    final Walker walker;
    /** The temporary blocks this build has placed and not yet removed (only these may ever be broken). */
    final Set<BlockPos> temps;
    /** Full schematic states, including naturally flowing cells, for the bucket safety guard. */
    java.util.Map<BlockPos, BlockState> fluidTargets = java.util.Map.of();
    final java.util.Map<BlockPos, BlockState> auxiliaryFluidTargets = new java.util.LinkedHashMap<>();
    Block scaffold;
    int tick;
    /**
     * What the executor saw when it opened a container to look inside before mining it (LESSONS.md S5-18: the client is never told a chest's
     * contents until the chest is opened, so the block entity on the client always looks empty - the only honest way to know is to open it,
     * as a player does). {@code holdsItems} is also true when the look failed: an unknown is never treated as "empty".
     */
    record Look(int tick, boolean holdsItems, String note) {
    }

    final java.util.Map<BlockPos, Look> looked = new java.util.HashMap<>();
    /** The container screen the executor itself opened is not "a screen the player opened": the session does not pause for it until this tick. */
    int expectScreenUntil = -1;
    /** A restock trip has a container screen open that it opened itself (Stage 7): the session does not pause for it and keeps ticking the action. */
    boolean ownScreen;
    /** No click before this tick (the random pause between clicks). */
    int nextClickTick;

    /**
     * A block the client shows as broken whose server answer nobody waited for (the next step went on at once). The session looks at the answer every tick:
     * when the block is back (the server turned the break down) it is a scaffold block of this build again and the plan is made anew.
     */
    record PendingBreak(BlockPos pos, AckWait answer, BlockState was, boolean scaffold) {
    }

    final java.util.List<PendingBreak> pendingBreaks = new java.util.ArrayList<>();

    ExecContext(MinecraftClient mc, ExecSettings settings, Random rnd, Acks acks, Set<BlockPos> temps, Block scaffold) {
        this.mc = mc;
        this.settings = settings;
        this.rnd = rnd;
        this.aim = new Aim(rnd);
        this.acks = acks;
        this.view = new LiveWorldView(mc);
        this.walker = new Walker(this);
        this.temps = temps;
        this.scaffold = scaffold;
    }

    ClientPlayerEntity player() {
        return mc.player;
    }

    /** The player right now: feet, sneaking, and the REAL eye height (it moves over a tick or two when sneaking starts / ends). */
    Posture posture() {
        ClientPlayerEntity p = mc.player;
        return new Posture(p.getX(), p.getY(), p.getZ(), p.isSneaking(), p.getEyeY());
    }

    boolean mayClick() {
        return tick >= nextClickTick;
    }

    /** A random pause (min..max delay ticks) before the next click. */
    void clicked() {
        int min = settings.minDelayTicks(), max = Math.max(min, settings.maxDelayTicks());
        nextClickTick = tick + min + (max > min ? rnd.nextInt(max - min + 1) : 0);
    }

    BlockPos planningFeet() {
        BlockPos feet = player().getBlockPos();
        // Yarn Entity.updateSupportingBlockPos measures the whole foot box.
        // A crouched overhang can be grounded with its centre over air.
        return planningFeet(feet, player().supportingBlockPos, state(feet.down()).isAir());
    }

    static BlockPos planningFeet(BlockPos feet, java.util.Optional<BlockPos> support, boolean airBelowCentre) {
        if (!airBelowCentre || support.isEmpty()) return feet;
        BlockPos floor = support.get();
        return floor.getY() == feet.getY() - 1 ? floor.up() : feet;
    }

    /** The block the player stands on (null while in the air). */
    BlockPos floor() {
        ClientPlayerEntity p = mc.player;
        if (!p.isOnGround()) return null;
        BlockPos under = BlockPos.ofFloored(p.getX(), p.getY() - 0.01, p.getZ());
        if (!mc.world.getBlockState(under).getCollisionShape(mc.world, under).isEmpty()) return under;
        // standing on the edge of a neighbour block: the block the hitbox rests on
        Box feet = p.getBoundingBox().withMinY(p.getY() - 0.01).withMaxY(p.getY());
        for (BlockPos b : BlockPos.iterate(BlockPos.ofFloored(feet.minX, feet.minY, feet.minZ), BlockPos.ofFloored(feet.maxX, feet.minY, feet.maxZ))) {
            if (!mc.world.getBlockState(b).getCollisionShape(mc.world, b).isEmpty()) return b.toImmutable();
        }
        return under;
    }

    /** Is the player standing still (on the ground, not walking)? Clicks are made only then (except while jumping on a pillar). */
    boolean still() {
        ClientPlayerEntity p = mc.player;
        Vec3d v = p.getVelocity();
        return p.isOnGround() && v.x * v.x + v.z * v.z < 1e-4 && Math.abs(p.getX() - p.prevX) < 1e-3 && Math.abs(p.getZ() - p.prevZ) < 1e-3;
    }

    /**
     * Is the player at (or right next to) the planned spot: same floor height, at most {@link #NEAR_SPOT} from the exact point, and
     * nothing solid between him and it (so he is on the same side of a wall as the plan expects - a click from the other side of a
     * wall could seal him in).
     */
    boolean nearSpot(StandHint h) {
        ClientPlayerEntity p = mc.player;
        if (!p.isOnGround()) return false;
        if (Math.abs(p.getY() - h.y()) > 0.6) return false;
        double dx = p.getX() - h.x(), dz = p.getZ() - h.z();
        if (dx * dx + dz * dz > NEAR_SPOT * NEAR_SPOT) return false;
        Box body = p.getBoundingBox();
        for (int i = 1; i <= 4; i++) {
            double f = i / 4.0;
            Box b = body.offset(-dx * f, 0.02, -dz * f);
            if (!mc.world.isSpaceEmpty(p, b)) return false;
        }
        return true;
    }

    /** Something other than the player (a mob, another player, a minecart...) inside the cell, or null. Items and XP don't count. */
    Entity entityIn(BlockPos pos) {
        List<Entity> list = mc.world.getOtherEntities(mc.player, new Box(pos),
            e -> !(e instanceof ItemEntity) && !(e instanceof ExperienceOrbEntity) && !e.isSpectator() && e.isAlive());
        return list.isEmpty() ? null : list.get(0);
    }

    /** Is the player's body inside the cell (placing there would put the block into him)? */
    boolean playerIn(BlockPos pos) {
        return mc.player.getBoundingBox().intersects(new Box(pos).contract(1e-4));
    }

    /** Is the block at pos holding the player up (breaking it would drop him)? */
    boolean supportsPlayer(BlockPos pos) {
        Box feet = mc.player.getBoundingBox().withMaxY(mc.player.getY()).withMinY(mc.player.getY() - 0.05);
        return mc.player.isOnGround() && feet.intersects(new Box(pos));
    }

    BlockState state(BlockPos pos) {
        return mc.world.getBlockState(pos);
    }
}
