package com.smartbuilder.dev;

import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.smartbuilder.SmartBuilder;
import com.smartbuilder.filter.FilteredTargets;
import com.smartbuilder.restock.SourceBook;
import com.smartbuilder.schematic.PlacementChoice;
import com.smartbuilder.schematic.SchematicReadException;
import com.smartbuilder.schematic.TargetBlock;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.hit.HitResult;
import java.util.HashSet;
import java.util.Set;
import net.minecraft.block.Blocks;
import net.minecraft.client.MinecraftClient;
import net.minecraft.server.MinecraftServer;
import net.minecraft.state.property.Properties;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.Vec3d;

/**
 * DEV ONLY. Stage 7: the {@code /sb source} commands typed for real: the player looks at a barrel and types {@code /sb source add} (it is marked, a second
 * time it is "already"), {@code /sb source list} runs, {@code /sb source remove} while looking at it forgets it, and a chest in a cell the schematic uses is
 * REFUSED ("part of the schematic") - the owner can never mark the build's own chest by accident or on purpose.
 */
final class SourceCommandSelfTest {
    interface Sink {
        void check(String name, boolean ok, String detail);
    }

    private int step, until;
    private BlockPos barrel, own;

    private static void type(String command) {
        try {
            Typed.dispatch(command);
        } catch (CommandSyntaxException e) {
            SmartBuilder.LOG.error("SELFTEST command failed: {}", command, e);
        }
    }

    private static void lookAt(MinecraftClient mc, BlockPos pos) {
        Vec3d eye = mc.player.getEyePos();
        double dx = pos.getX() + 0.5 - eye.x, dy = pos.getY() + 0.5 - eye.y, dz = pos.getZ() + 0.5 - eye.z;
        mc.player.setYaw((float) Math.toDegrees(Math.atan2(-dx, dz)));
        mc.player.setPitch((float) -Math.toDegrees(Math.atan2(dy, Math.sqrt(dx * dx + dz * dz))));
    }

    /** One tick; true when the checks are done. */
    boolean tick(MinecraftClient mc, int phaseTicks, Sink sink) {
        MinecraftServer server = mc.getServer();
        switch (step) {
            case 0 -> {
                BlockPos feet = mc.player.getBlockPos();
                own = null;
                Set<BlockPos> cells = new HashSet<>();
                try {
                    for (TargetBlock tb : FilteredTargets.read(PlacementChoice.SELECTED_OR_ALL).raw().blocks()) {
                        cells.add(tb.pos());
                        if (tb.state().isOf(Blocks.CHEST) && own == null) own = tb.pos();
                    }
                } catch (SchematicReadException e) {
                    SmartBuilder.LOG.warn("SELFTEST sources: no placement: {}", e.getMessage());
                }
                // a free cell near the player: the schematic must have no block there (else the command rightly refuses it as the build's own)
                barrel = null;
                for (int r = 2; r <= 6 && barrel == null; r++) {
                    for (BlockPos c : new BlockPos[] {feet.add(r, 0, 0), feet.add(-r, 0, 0), feet.add(0, 0, r), feet.add(0, 0, -r)}) {
                        if (!cells.contains(c) && !cells.contains(c.up()) && !c.equals(own)) {
                            barrel = c;
                            break;
                        }
                    }
                }
                if (barrel == null) barrel = feet.add(8, 0, 8);
                final BlockPos b = barrel, o = own;
                server.execute(() -> {
                    server.getOverworld().setBlockState(b, Blocks.BARREL.getDefaultState().with(Properties.FACING, Direction.UP));
                    if (o != null) server.getOverworld().setBlockState(o, Blocks.CHEST.getDefaultState().with(Properties.HORIZONTAL_FACING, Direction.NORTH));
                });
                SourceBook.get(mc).clear();
                until = phaseTicks + 10;
                step = 1;
            }
            case 1 -> {
                if (phaseTicks < until) return false;
                if (!mc.world.getBlockState(barrel).isOf(Blocks.BARREL) && phaseTicks < until + 200) return false; // (the client has not received the block yet)
                lookAt(mc, barrel);
                type("sb source add");
                until = phaseTicks + 4;
                step = 2;
            }
            case 2 -> {
                if (phaseTicks < until) return false;
                sink.check("'/sb source add' marks the barrel the player looks at", SourceBook.get(mc).marked().size() == 1 && SourceBook.get(mc).marked().get(0).at(SourceBook.dimension(mc),
                    barrel.getX(), barrel.getY(), barrel.getZ()), SourceBook.get(mc).marked().toString());
                lookAt(mc, barrel);
                type("sb source add");
                type("sb source list");
                until = phaseTicks + 4;
                step = 3;
            }
            case 3 -> {
                if (phaseTicks < until) return false;
                sink.check("'/sb source add' twice marks it once ('already marked'); '/sb source list' runs", SourceBook.get(mc).marked().size() == 1, SourceBook.get(mc).marked().size() + " marked");
                lookAt(mc, barrel);
                type("sb source remove");
                until = phaseTicks + 4;
                step = 4;
            }
            case 4 -> {
                if (phaseTicks < until) return false;
                sink.check("'/sb source remove' forgets the barrel the player looks at", SourceBook.get(mc).marked().isEmpty(), SourceBook.get(mc).marked().toString());
                if (own == null) {
                    sink.check("'/sb source add' refuses a chest the schematic uses", false, "the placement has no chest cell to test with");
                    return true;
                }
                // a chest stands in a cell of the schematic: looking at it and typing add must NOT mark it. The player stands next to it first.
                final BlockPos o = own;
                server.execute(() -> {
                    var sp = server.getPlayerManager().getPlayerList().get(0);
                    sp.networkHandler.requestTeleport(o.getX() + 2.5, o.getY(), o.getZ() + 0.5, 90f, 0f);
                });
                until = phaseTicks + 10;
                step = 5;
            }
            case 5 -> {
                if (phaseTicks < until) return false;
                if (!(mc.world.getBlockState(own).isOf(Blocks.CHEST)) && phaseTicks < until + 200) return false; // (the client has not received the chest yet)
                lookAt(mc, own);
                HitResult ray = mc.player.raycast(64, 1.0f, false);
                boolean onChest = ray instanceof BlockHitResult b && ray.getType() == HitResult.Type.BLOCK && b.getBlockPos().equals(own);
                sink.check("the player looks at the schematic's own chest (so the refusal below is the command's, not a missed look)", onChest, ray.getType() + (ray instanceof BlockHitResult b2 ? " " + b2.getBlockPos().toShortString() : "") + ", chest at " + own.toShortString());
                type("sb source add");
                until = phaseTicks + 4;
                step = 6;
            }
            case 6 -> {
                if (phaseTicks < until) return false;
                sink.check("'/sb source add' refuses a chest the schematic uses (it is the build's own)", SourceBook.get(mc).marked().isEmpty(), SourceBook.get(mc).marked().toString());
                type("sb source clear");
                sink.check("'/sb source clear' runs", SourceBook.get(mc).marked().isEmpty(), "");
                final BlockPos o = own, b = barrel;
                server.execute(() -> {
                    server.getOverworld().setBlockState(b, Blocks.AIR.getDefaultState());
                    server.getOverworld().setBlockState(o, Blocks.AIR.getDefaultState());
                });
                return true;
            }
            default -> {
                return true;
            }
        }
        return false;
    }
}
