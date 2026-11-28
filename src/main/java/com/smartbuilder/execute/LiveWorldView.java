package com.smartbuilder.execute;

import com.smartbuilder.execute.solve.ClickSolver;
import com.smartbuilder.execute.solve.LiveView;
import com.smartbuilder.execute.solve.RayHit;
import com.smartbuilder.export.BlockRulesMapper;
import com.smartbuilder.mixin.BlockItemAccessor;
import com.smartbuilder.planner.Face;
import net.minecraft.block.BlockState;
import net.minecraft.block.AbstractCauldronBlock;
import net.minecraft.block.FluidFillable;
import net.minecraft.block.ShapeContext;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.item.BlockItem;
import net.minecraft.item.Item;
import net.minecraft.item.ItemPlacementContext;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.fluid.Fluids;
import net.minecraft.util.Hand;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.Vec3d;
import net.minecraft.util.shape.VoxelShape;
import net.minecraft.world.RaycastContext;
import net.minecraft.world.World;

import java.util.function.Predicate;

/**
 * The live world for the click re-solver, answered by Minecraft itself:
 * <ul>
 * <li>outline shapes and clickability from the client world's real block states;</li>
 * <li>line of sight with the game's own raycast ({@code World.raycast} with {@code RaycastContext.ShapeType.OUTLINE}, the same
 *     kind of ray the crosshair uses);</li>
 * <li>"what would this click place?" with the game's own placement code: an {@code ItemPlacementContext} for the clicked face and
 *     hit point, the item's {@code getPlacementContext}, the block's {@code getPlacementState} and the same {@code canPlace} checks as
 *     {@code BlockItem} (state survives there, and no entity - the player included - is in the way). The player's yaw, pitch and
 *     sneak input are set to the candidate look for the call and restored at once (no tick passes, nothing is sent).</li>
 * </ul>
 */
final class LiveWorldView implements LiveView, ClickSolver.Interactive {
    private final MinecraftClient mc;
    private Item item;
    private Predicate<BlockState> wanted;

    LiveWorldView(MinecraftClient mc) {
        this.mc = mc;
    }

    /** What the next {@link #placesWanted} calls are about: placing {@code item}, and which resulting states count as right. */
    LiveWorldView wanting(Item item, Predicate<BlockState> wanted) {
        this.item = item;
        this.wanted = wanted;
        return this;
    }

    @Override
    public boolean clickable(int x, int y, int z) {
        BlockState s = mc.world.getBlockState(new BlockPos(x, y, z));
        // Yarn AbstractPlantBlock.canReplace refuses its own stem item, so a
        // kelp-on-kelp click extends upward instead of replacing the lower plant.
        if (item == Items.KELP && (s.isOf(net.minecraft.block.Blocks.KELP) || s.isOf(net.minecraft.block.Blocks.KELP_PLANT))) return true;
        return !s.isAir() && !s.isReplaceable() && !s.getOutlineShape(mc.world, new BlockPos(x, y, z)).isEmpty();
    }

    @Override
    public double[] box(int x, int y, int z) {
        BlockPos p = new BlockPos(x, y, z);
        VoxelShape shape = mc.world.getBlockState(p).getOutlineShape(mc.world, p, ShapeContext.of(mc.player));
        if (shape.isEmpty()) return null;
        Box b = shape.getBoundingBox();
        return new double[]{x + b.minX, y + b.minY, z + b.minZ, x + b.maxX, y + b.maxY, z + b.maxZ};
    }

    /** Cap on the parts of a shape used as aim targets: more than this and the bounding box is used (nothing in vanilla comes near it). */
    private static final int MAX_BOXES = 12;

    @Override
    public double[][] boxes(int x, int y, int z) {
        BlockPos p = new BlockPos(x, y, z);
        VoxelShape shape = mc.world.getBlockState(p).getOutlineShape(mc.world, p, ShapeContext.of(mc.player));
        if (shape.isEmpty()) return new double[0][];
        java.util.List<Box> parts = shape.getBoundingBoxes();
        if (parts.size() > MAX_BOXES) parts = java.util.List.of(shape.getBoundingBox());
        double[][] out = new double[parts.size()][];
        for (int i = 0; i < out.length; i++) {
            Box b = parts.get(i);
            out[i] = new double[]{x + b.minX, y + b.minY, z + b.minZ, x + b.maxX, y + b.maxY, z + b.maxZ};
        }
        return out;
    }

    @Override
    public boolean opensWhenClicked(int x, int y, int z) {
        BlockState s = mc.world.getBlockState(new BlockPos(x, y, z));
        // Yarn AbstractCauldronBlock.onUseWithItem accepts a bucket even though
        // a cauldron does not open a screen. ClientPlayerInteractionManager skips
        // that interaction when sneaking, leaving BucketItem.use to place outside it.
        if ((item == Items.WATER_BUCKET || item == Items.LAVA_BUCKET) && s.getBlock() instanceof AbstractCauldronBlock) return true;
        return !s.isAir() && BlockRulesMapper.isInteractive(s.getBlock());
    }

    @Override
    public RayHit raycast(double ex, double ey, double ez, double px, double py, double pz, double maxDistance) {
        Vec3d eye = new Vec3d(ex, ey, ez);
        Vec3d dir = new Vec3d(px - ex, py - ey, pz - ez).normalize();
        Vec3d end = eye.add(dir.multiply(maxDistance));
        BlockHitResult hit = mc.world.raycast(new RaycastContext(eye, end, RaycastContext.ShapeType.OUTLINE, RaycastContext.FluidHandling.NONE, mc.player));
        if (hit == null || hit.getType() != HitResult.Type.BLOCK) return null;
        BlockPos b = hit.getBlockPos();
        Vec3d h = hit.getPos();
        return new RayHit(b.getX(), b.getY(), b.getZ(), face(hit.getSide()), h.x, h.y, h.z);
    }

    @Override
    public boolean placesWanted(int tx, int ty, int tz, int cx, int cy, int cz, Face side, double hx, double hy, double hz,
                                float yaw, float pitch, boolean sneak) {
        BlockState st = predict(new BlockPos(tx, ty, tz), new BlockPos(cx, cy, cz), side, new Vec3d(hx, hy, hz), yaw, pitch, sneak);
        return st != null && wanted.test(st);
    }

    /**
     * The state a click would put into {@code target}, or null if the click would place nothing there (another cell, not allowed,
     * something in the way). The game's own code, with the player's look / sneak set to the candidate for the moment of the call.
     */
    BlockState predict(BlockPos target, BlockPos clicked, Face side, Vec3d hit, float yaw, float pitch, boolean sneak) {
        if (item == Items.WATER_BUCKET || item == Items.LAVA_BUCKET) return predictSource(target, clicked, side);
        if (!(item instanceof BlockItem blockItem)) return null;
        ClientPlayerEntity p = mc.player;
        float oldYaw = p.getYaw(), oldPitch = p.getPitch();
        boolean oldSneak = p.input.sneaking;
        try {
            p.setYaw(yaw);
            p.setPitch(pitch);
            p.input.sneaking = sneak;
            ItemPlacementContext ctx = new ItemPlacementContext(p, Hand.MAIN_HAND, new ItemStack(item), new BlockHitResult(hit, dir(side), clicked, false));
            if (!ctx.canPlace()) return null;
            ItemPlacementContext ctx2 = blockItem.getPlacementContext(ctx);
            if (ctx2 == null || !ctx2.getBlockPos().equals(target)) return null;
            // The ITEM's own choice (BlockItem.getPlacementState, the very call BlockItem.place makes): it already asks the block, checks
            // that the state can stay and that no entity (the player included) is in the way - and for a torch, sign or banner it picks
            // the wall block or the standing block (VerticallyAttachableBlockItem). Asking only item.getBlock() predicted a standing torch
            // for every wall-torch click.
            return ((BlockItemAccessor) blockItem).smartbuilder$placementState(ctx2);
        } finally {
            p.setYaw(oldYaw);
            p.setPitch(oldPitch);
            p.input.sneaking = oldSneak;
        }
    }

    /** Pure prediction only; BucketItem.placeFluid mutates the world and must never be called by the solver. */
    private BlockState predictSource(BlockPos target, BlockPos clicked, Face side) {
        // Yarn 1.21.1 BucketItem.use first tries a clicked FluidFillable for water;
        // placeFluid falls back to the adjacent cell only when that attempt is refused.
        var fluid = item == Items.WATER_BUCKET ? Fluids.WATER : Fluids.LAVA;
        if (fluid == Fluids.WATER && mc.world.getDimension().ultrawarm()) return null;
        BlockState clickedState = mc.world.getBlockState(clicked);
        if (fluid == Fluids.WATER && clickedState.getBlock() instanceof FluidFillable fillable
            && (clickedState.canBucketPlace(fluid)
                || fillable.canFillWithFluid(mc.player, mc.world, clicked, clickedState, fluid))) return null;
        BlockPos actual = clicked.offset(dir(side));
        if (!mc.world.canPlayerModifyAt(mc.player, clicked)
            || !mc.player.canPlaceOn(actual, dir(side), new ItemStack(item))) return null;
        if (!actual.equals(target)) return null;
        BlockState now = mc.world.getBlockState(actual);
        if (!now.isAir() && !now.canBucketPlace(fluid)) return null;
        return fluid.getDefaultState().getBlockState();
    }

    static Direction dir(Face f) {
        return Direction.valueOf(f.name());
    }

    static Face face(Direction d) {
        return Face.valueOf(d.name());
    }
}
