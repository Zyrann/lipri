package com.smartbuilder.command;

import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.smartbuilder.execute.Restocker;
import com.smartbuilder.filter.FilteredTargets;
import com.smartbuilder.config.SbConfig;
import com.smartbuilder.restock.ContainerKind;
import com.smartbuilder.restock.ShulkerLedger;
import com.smartbuilder.restock.Source;
import com.smartbuilder.restock.SourceBook;
import com.smartbuilder.schematic.SchematicReadException;
import com.smartbuilder.schematic.TargetBlock;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.minecraft.client.MinecraftClient;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.BlockPos;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * {@code /sb source ...} (Stage 7): the containers the builder may take materials from.
 *
 * <pre>
 * /sb source add       mark the chest, barrel, ender chest, shulker box or trapped chest you are looking at
 * /sb source remove    forget the one you are looking at
 * /sb source list      every marked container, what it held when the builder last looked, and what else would be used
 * /sb source clear     forget them all
 * </pre>
 * Saved per world. A container that belongs to the schematic (the chest the build itself places, anything the placement contains) cannot be marked.
 */
final class SourceCommands {
    private static final double LOOK_RANGE = 64;
    private static final int OK = com.mojang.brigadier.Command.SINGLE_SUCCESS;

    private final CommandOut out;

    private SourceCommands(SmartBuilderCommand owner) {
        this.out = owner;
    }

    static void attach(LiteralArgumentBuilder<FabricClientCommandSource> root, SmartBuilderCommand owner) {
        new SourceCommands(owner).build(root);
    }

    private static LiteralArgumentBuilder<FabricClientCommandSource> lit(String name) {
        return LiteralArgumentBuilder.literal(name);
    }

    private void build(LiteralArgumentBuilder<FabricClientCommandSource> root) {
        LiteralArgumentBuilder<FabricClientCommandSource> source = lit("source");
        source.executes(c -> {
            help();
            return OK;
        });
        source.then(lit("add").executes(c -> {
            add();
            return OK;
        }));
        source.then(lit("remove").executes(c -> {
            remove();
            return OK;
        }));
        source.then(lit("list").executes(c -> {
            list();
            return OK;
        }));
        source.then(lit("clear").executes(c -> {
            clear();
            return OK;
        }));
        root.then(source);
    }

    private void help() {
        out.info("/sb source add - mark the container you are looking at (chest, barrel, ender chest, shulker box, trapped chest): the build takes materials from it");
        out.info("/sb source remove - forget the container you are looking at");
        out.info("/sb source list - every marked container, what it held when it was last looked into, and what else is used");
        out.info("/sb source clear - forget them all");
        out.info("Also settings of the module: use-nearby-containers (any chest / barrel / shulker box within nearby-container-radius), use-shulkers-in-inventory.");
        out.info("Never used: a container of the schematic, a cell you ignored, a trapped chest you did not mark.");
    }

    private static MinecraftClient mc() {
        return MinecraftClient.getInstance();
    }

    /** The block the player looks at (up to 64 blocks), or null. */
    private BlockPos looking() {
        MinecraftClient mc = mc();
        if (mc.player == null || mc.world == null) {
            out.error("You are not in a world.");
            return null;
        }
        HitResult h = mc.player.raycast(LOOK_RANGE, 1.0f, false);
        if (!(h instanceof BlockHitResult b) || h.getType() != HitResult.Type.BLOCK) {
            out.warning("Look at the container first (it has to be within %d blocks).", (int) LOOK_RANGE);
            return null;
        }
        return b.getBlockPos();
    }

    /** Every position of the placement (the unfiltered one: ignored blocks are still the schematic's), or an empty set when none is loaded. */
    private Set<BlockPos> schematicCells() {
        Set<BlockPos> cells = new HashSet<>();
        try {
            for (TargetBlock tb : FilteredTargets.read(SmartBuilderCommand.choice()).raw().blocks()) cells.add(tb.pos());
        } catch (SchematicReadException e) {
            // no placement loaded: nothing to protect yet (the build checks again when it starts)
        }
        return cells;
    }

    private void add() {
        BlockPos pos = looking();
        if (pos == null) return;
        MinecraftClient mc = mc();
        SourceBook.AddResult r = SourceBook.get(mc).add(mc, pos, schematicCells());
        switch (r) {
            case ADDED -> {
                ContainerKind kind = ContainerKind.of(mc.world.getBlockState(pos));
                out.info("Marked the %s at %d, %d, %d: the build takes materials from it (it is looked into when the build starts).", kind == null ? "container" : kind.id.replace('_', ' '),
                    pos.getX(), pos.getY(), pos.getZ());
            }
            case ALREADY -> out.info("That container is marked already.");
            case NOT_A_CONTAINER -> out.warning("That is not a chest, barrel, ender chest, shulker box or trapped chest.");
            case PART_OF_SCHEMATIC -> out.warning("That container is part of the schematic (the build places it itself): it is never used as a source.");
        }
    }

    private void remove() {
        BlockPos pos = looking();
        if (pos == null) return;
        MinecraftClient mc = mc();
        if (SourceBook.get(mc).remove(mc, pos)) out.info("Forgot the container at %d, %d, %d.", pos.getX(), pos.getY(), pos.getZ());
        else out.warning("That container is not marked.");
    }

    private void clear() {
        MinecraftClient mc = mc();
        if (mc.world == null) return;
        int n = SourceBook.get(mc).clear();
        out.info("Forgot %d marked container(s).", n);
    }

    private void list() {
        MinecraftClient mc = mc();
        if (mc.world == null || mc.player == null) {
            out.error("You are not in a world.");
            return;
        }
        SourceBook book = SourceBook.get(mc);
        List<Source> marked = book.marked();
        String dim = SourceBook.dimension(mc);
        if (marked.isEmpty()) out.info("No container is marked (/sb source add while you look at one).");
        for (Source s : marked) {
            StringBuilder b = new StringBuilder(s.kind().replace('_', ' ')).append(" at ").append(s.where());
            if (!s.dim().equals(dim)) b.append(" (in ").append(s.dim()).append(", not this dimension)");
            else {
                BlockPos pos = new BlockPos(s.x(), s.y(), s.z());
                boolean loaded = mc.world.getChunkManager().isChunkLoaded(pos.getX() >> 4, pos.getZ() >> 4);
                if (loaded && ContainerKind.of(mc.world.getBlockState(pos)) == null) b.append(" - GONE (no container there any more: /sb source remove it)");
            }
            b.append(": ");
            if (!s.looked()) b.append("never looked into yet");
            else if (s.seen().isEmpty()) b.append("empty (looked ").append(s.seenAt()).append(")");
            else {
                int n = 0;
                for (Map.Entry<String, Integer> e : s.seen().entrySet()) {
                    if (n++ > 0) b.append(", ");
                    b.append(e.getValue()).append(" x ").append(e.getKey().replace("minecraft:", ""));
                }
                b.append(" (looked ").append(s.seenAt()).append(")");
            }
            out.info("%s", b.toString());
        }
        SbConfig module = SbConfig.get();
        if (module != null) {
            out.info("use-nearby-containers: %s (radius %d), use-shulkers-in-inventory: %s", module.useNearbyContainers.get() ? "on" : "off", module.nearbyContainerRadius.get(),
                module.useInventoryShulkers.get() ? "on" : "off");
            Restocker r = new Restocker(mc, module.execSettings());
            Set<BlockPos> cells = schematicCells();
            BlockPos min = BlockPos.ORIGIN, max = BlockPos.ORIGIN;
            if (!cells.isEmpty()) {
                int x0 = Integer.MAX_VALUE, y0 = Integer.MAX_VALUE, z0 = Integer.MAX_VALUE, x1 = Integer.MIN_VALUE, y1 = Integer.MIN_VALUE, z1 = Integer.MIN_VALUE;
                for (BlockPos c : cells) {
                    x0 = Math.min(x0, c.getX());
                    y0 = Math.min(y0, c.getY());
                    z0 = Math.min(z0, c.getZ());
                    x1 = Math.max(x1, c.getX());
                    y1 = Math.max(y1, c.getY());
                    z1 = Math.max(z1, c.getZ());
                }
                min = new BlockPos(x0, y0, z0);
                max = new BlockPos(x1, y1, z1);
            }
            r.setSchematic(cells, min, max);
            for (String line : r.describeSources()) out.info("  usable now: %s", line);
        }
        for (ShulkerLedger.Entry e : ShulkerLedger.get(mc).all()) {
            out.warning("A shulker box SmartBuilder put down at %s (%s, %s) is not back in your inventory: the next /sb start picks it up first.", e.where(), e.item(), e.placedAt());
        }
    }
}
