package com.smartbuilder.dev;

import com.smartbuilder.export.BlockRulesMapper;
import com.smartbuilder.planner.BlockRules;
import com.smartbuilder.planner.Face;
import com.smartbuilder.planner.HitHalf;
import com.smartbuilder.planner.MapWorldView;
import com.smartbuilder.planner.Plan;
import com.smartbuilder.planner.PlanInput;
import com.smartbuilder.planner.Planner;
import com.smartbuilder.planner.PlannerConfig;
import com.smartbuilder.planner.PlayerModel;
import com.smartbuilder.planner.Pos;
import com.smartbuilder.planner.Target;
import com.smartbuilder.planner.validate.PlanValidator;
import net.minecraft.block.Block;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.block.enums.BlockFace;
import net.minecraft.block.enums.BlockHalf;
import net.minecraft.block.enums.Orientation;
import net.minecraft.block.enums.SlabType;
import net.minecraft.item.ItemStack;
import net.minecraft.registry.Registries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.state.property.Properties;
import net.minecraft.state.property.Property;
import net.minecraft.util.Hand;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.Vec3d;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * DEV ONLY (runSelftest). Proves every orientation rule of {@link BlockRulesMapper} with the REAL game: for each block and each
 * valid direction, our planner chooses the click (stand, exact player position, sneak or not, clicked face, hit point) in a tiny
 * scene, and then the block is placed in the running server exactly that way, through the game's own
 * {@code ServerPlayerInteractionManager.interactBlock} with the player's position, yaw, pitch and sneaking set as the plan says.
 * The resulting block state must equal the target in every orientation property (facing, half, axis, face, orientation, type).
 *
 * <p>Scene per case: flat ground (grass top at y=-61), the target cell 2 above it (y=-59), and ONE support block next to the target
 * in the direction the mapper's rules need (the block to attach to, the allowed clicked side, or the side the player must look at).
 */
final class OrientationSelfTest {
    private OrientationSelfTest() {
    }

    record Outcome(String label, boolean ok, String detail) {
    }

    /** Properties that decide the orientation; others (powered, waterlogged, stair shape, delay...) are not about placement direction. */
    private static final Set<Property<?>> COMPARED = Set.of(Properties.FACING, Properties.HORIZONTAL_FACING, Properties.HOPPER_FACING,
        Properties.AXIS, Properties.BLOCK_HALF, Properties.SLAB_TYPE, Properties.BLOCK_FACE, Properties.ORIENTATION, Properties.CHEST_TYPE);

    static List<BlockState> cases() {
        List<BlockState> out = new ArrayList<>();
        for (Direction d : Direction.values()) {
            out.add(Blocks.OBSERVER.getDefaultState().with(Properties.FACING, d));
            out.add(Blocks.PISTON.getDefaultState().with(Properties.FACING, d));
            out.add(Blocks.STICKY_PISTON.getDefaultState().with(Properties.FACING, d));
            out.add(Blocks.DISPENSER.getDefaultState().with(Properties.FACING, d));
            out.add(Blocks.DROPPER.getDefaultState().with(Properties.FACING, d));
            out.add(Blocks.BARREL.getDefaultState().with(Properties.FACING, d));
            if (d != Direction.UP) out.add(Blocks.HOPPER.getDefaultState().with(Properties.HOPPER_FACING, d));
        }
        for (Orientation o : Orientation.values()) out.add(Blocks.CRAFTER.getDefaultState().with(Properties.ORIENTATION, o));
        for (Direction d : Direction.Type.HORIZONTAL) {
            out.add(Blocks.CHEST.getDefaultState().with(Properties.HORIZONTAL_FACING, d));
            out.add(Blocks.REPEATER.getDefaultState().with(Properties.HORIZONTAL_FACING, d));
            out.add(Blocks.COMPARATOR.getDefaultState().with(Properties.HORIZONTAL_FACING, d));
            out.add(Blocks.WALL_TORCH.getDefaultState().with(Properties.HORIZONTAL_FACING, d));
            out.add(Blocks.REDSTONE_WALL_TORCH.getDefaultState().with(Properties.HORIZONTAL_FACING, d));
            for (BlockHalf h : BlockHalf.values()) {
                out.add(Blocks.OAK_STAIRS.getDefaultState().with(Properties.HORIZONTAL_FACING, d).with(Properties.BLOCK_HALF, h));
                out.add(Blocks.OAK_TRAPDOOR.getDefaultState().with(Properties.HORIZONTAL_FACING, d).with(Properties.BLOCK_HALF, h));
            }
            for (BlockFace f : BlockFace.values()) {
                out.add(Blocks.STONE_BUTTON.getDefaultState().with(Properties.BLOCK_FACE, f).with(Properties.HORIZONTAL_FACING, d));
                out.add(Blocks.LEVER.getDefaultState().with(Properties.BLOCK_FACE, f).with(Properties.HORIZONTAL_FACING, d));
            }
        }
        out.add(Blocks.STONE_SLAB.getDefaultState().with(Properties.SLAB_TYPE, SlabType.BOTTOM));
        out.add(Blocks.STONE_SLAB.getDefaultState().with(Properties.SLAB_TYPE, SlabType.TOP));
        for (Direction.Axis a : Direction.Axis.values()) out.add(Blocks.OAK_LOG.getDefaultState().with(Properties.AXIS, a));
        return out;
    }

    /** Runs every case. Must be called on the SERVER thread. */
    static List<Outcome> run(MinecraftServer server) {
        ServerWorld world = server.getOverworld();
        ServerPlayerEntity player = server.getPlayerManager().getPlayerList().get(0);
        List<Outcome> out = new ArrayList<>();
        List<BlockState> cases = cases();
        for (int i = 0; i < cases.size(); i++) {
            BlockPos t = new BlockPos(-40 + 6 * (i % 14), -59, -80 + 6 * (i / 14));
            out.add(one(world, player, cases.get(i), t));
        }
        // Slime run 11 clicked the side of dust without sneaking. Native
        // RedstoneWireBlock.onUse may consume that click by toggling its shape.
        // With no other adjacent face, this proves an actual dust-backed click.
        out.add(wireClick(world, player));
        player.setSneaking(false);
        player.setStackInHand(Hand.MAIN_HAND, ItemStack.EMPTY);
        return out;
    }

    private static Outcome one(ServerWorld world, ServerPlayerEntity player, BlockState target, BlockPos t) {
        String label = BlockStateText.of(target);
        BlockRules r = BlockRulesMapper.rulesFor(target);
        Face sd = supportDirection(r);
        BlockPos s = t.offset(Direction.valueOf(sd.name()));
        // clean site: air above the ground, the one support block
        for (BlockPos p : BlockPos.iterate(t.add(-3, -1, -3), t.add(3, 3, 3))) world.setBlockState(p, Blocks.AIR.getDefaultState(), Block.NOTIFY_LISTENERS | Block.FORCE_STATE);
        world.setBlockState(s, Blocks.STONE.getDefaultState(), Block.NOTIFY_LISTENERS | Block.FORCE_STATE);

        // our planner chooses the click
        MapWorldView view = new MapWorldView(-61, 1, BlockRules.solid()); // the flat test world: ground surface y=-61
        view.put(pos(s), 1, BlockRules.solid());
        PlanInput in = new PlanInput(List.of(new Target(pos(t), 7, r)), view, new Pos(t.getX() - 3, -60, t.getZ()), PlannerConfig.defaults().withMaxMillis(20_000));
        Plan plan = new Planner(in).plan();
        PlanValidator.Result v = PlanValidator.validate(in, plan);
        if (!v.ok()) return new Outcome(label, false, "the validator rejected the planner's click: " + v.errors());
        if (plan.steps().size() != 1 || plan.steps().get(0).type() != Plan.StepType.PLACE) {
            return new Outcome(label, false, "expected one direct PLACE step, the planner made " + plan.steps().stream().map(st -> st.type() + " " + st.pos() + (st.reason() == null ? "" : " " + st.reason() + " " + st.note())).toList());
        }
        Plan.PlanStep st = plan.steps().get(0);

        // ... and the real game places it exactly that way
        double feet = st.stand().y() + 1.0 + (st.jump() ? PlayerModel.PILLAR_FEET_ABOVE_FLOOR : 0);
        double eye = feet + (st.sneak() ? PlayerModel.EYE_SNEAK : PlayerModel.EYE_STAND);
        double dx = st.hx() - st.px(), dy = st.hy() - eye, dz = st.hz() - st.pz();
        float yaw = (float) Math.toDegrees(Math.atan2(-dx, dz));
        float pitch = (float) -Math.toDegrees(Math.atan2(dy, Math.sqrt(dx * dx + dz * dz)));
        player.networkHandler.requestTeleport(st.px(), feet, st.pz(), yaw, pitch);
        player.setYaw(yaw);
        player.setPitch(pitch);
        player.setHeadYaw(yaw);
        player.setSneaking(st.sneak());
        ItemStack stack = new ItemStack(target.getBlock().asItem());
        player.setStackInHand(Hand.MAIN_HAND, stack);
        BlockHitResult hit = new BlockHitResult(new Vec3d(st.hx(), st.hy(), st.hz()), Direction.valueOf(st.face().name()), blockPos(st.neighbor()), false);
        // Yarn ServerPlayerInteractionManager.interactBlock: retain the native
        // result so an absent block is distinguishable from a wrong orientation.
        var placementResult = player.interactionManager.interactBlock(player, world, stack, Hand.MAIN_HAND, hit);
        player.setSneaking(false);

        BlockState got = world.getBlockState(t);
        String how = String.format(java.util.Locale.ROOT, "player at %.2f,%.2f,%.2f%s yaw %.1f pitch %.1f clicking %s face %s at %.2f,%.2f,%.2f",
            st.px(), feet, st.pz(), st.sneak() ? " sneaking" : "", yaw, pitch, st.neighbor(), st.face(), st.hx(), st.hy(), st.hz());
        if (got.getBlock() != target.getBlock()) return new Outcome(label, false, "got " + BlockStateText.of(got) + " (" + how
            + "; result=" + placementResult + "; support=" + BlockStateText.of(world.getBlockState(s)) + "; stack=" + stack + ")");
        for (Property<?> prop : target.getProperties()) {
            if (!COMPARED.contains(prop)) continue;
            if (!got.get(prop).equals(target.get(prop))) return new Outcome(label, false, "got " + BlockStateText.of(got) + " (" + how + ")");
        }
        return new Outcome(label, true, how);
    }

    /** Exercises the native interaction that the live solver can choose even
     * though the planner conservatively excludes dust's tiny collision face. */
    private static Outcome wireClick(ServerWorld world, ServerPlayerEntity player) {
        BlockPos wire = new BlockPos(-41, -59, -100);
        BlockPos target = wire.east();
        world.setBlockState(wire.down(), Blocks.STONE.getDefaultState(), Block.NOTIFY_LISTENERS | Block.FORCE_STATE);
        BlockState dust = Blocks.REDSTONE_WIRE.getDefaultState();
        world.setBlockState(wire, dust, Block.NOTIFY_LISTENERS | Block.FORCE_STATE);
        world.setBlockState(target, Blocks.AIR.getDefaultState(), Block.NOTIFY_LISTENERS | Block.FORCE_STATE);
        // Yarn VoxelShape.getBoundingBox gives an actual outline face. The
        // server receives the same native BlockHitResult as a normal use click.
        var box = dust.getOutlineShape(world, wire).getBoundingBox();
        Vec3d hitPos = new Vec3d(wire.getX() + box.maxX, wire.getY() + (box.minY + box.maxY) / 2, wire.getZ() + 0.5);
        boolean sneak = BlockRulesMapper.isInteractive(dust.getBlock());
        player.networkHandler.requestTeleport(wire.getX() + 2.5, -60, wire.getZ() + 0.5, 90, 30);
        player.setSneaking(sneak);
        ItemStack stack = new ItemStack(Blocks.GRAY_CONCRETE);
        player.setStackInHand(Hand.MAIN_HAND, stack);
        var result = player.interactionManager.interactBlock(player, world, stack, Hand.MAIN_HAND,
            new BlockHitResult(hitPos, Direction.EAST, wire, false));
        player.setSneaking(false);
        BlockState got = world.getBlockState(target);
        return new Outcome("gray_concrete against redstone dust", got.isOf(Blocks.GRAY_CONCRETE)
            && world.getBlockState(wire).equals(dust), "sneak=" + sneak + ", result=" + result
            + ", target=" + BlockStateText.of(got) + ", dust=" + BlockStateText.of(world.getBlockState(wire)));
    }

    /** Where the one support block goes: the block it hangs on, the side it must be clicked on, or the side the player looks at. */
    static Face supportDirection(BlockRules r) {
        if (r.attachTo() != null) return r.attachTo();
        if (!r.allowedClickFaces().isEmpty()) return r.allowedClickFaces().iterator().next();
        if (r.requiredLook() != null) return r.requiredLook(); // the player looks at the support's face through the target cell
        if (r.hitHalf() == HitHalf.TOP) return Face.UP;       // top half: the underside of the block above
        return Face.DOWN;                                      // otherwise: the top of the block below
    }

    private static Pos pos(BlockPos p) {
        return new Pos(p.getX(), p.getY(), p.getZ());
    }

    private static BlockPos blockPos(Pos p) {
        return new BlockPos(p.x(), p.y(), p.z());
    }

    /** "minecraft:observer[facing=down,...]" */
    static final class BlockStateText {
        static String of(BlockState s) {
            return net.minecraft.command.argument.BlockArgumentParser.stringifyBlockState(s).replace(Registries.BLOCK.getId(s.getBlock()).getNamespace() + ":", "");
        }
    }
}
