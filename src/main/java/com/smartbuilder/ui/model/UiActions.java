package com.smartbuilder.ui.model;

import com.smartbuilder.execute.BuildSession;
import com.smartbuilder.filter.FilteredTargets;
import com.smartbuilder.config.SbConfig;
import com.smartbuilder.restock.ContainerKind;
import com.smartbuilder.restock.Source;
import com.smartbuilder.restock.SourceBook;
import com.smartbuilder.schematic.PlacementChoice;
import com.smartbuilder.schematic.SchematicReadException;
import com.smartbuilder.schematic.TargetBlock;
import net.minecraft.client.MinecraftClient;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.BlockPos;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Everything the buttons of the screen can do. They call the same code the {@code /sb} commands call (so the two can never differ) and report the
 * outcome as a toast: the screen has no chat window to read the answer in.
 */
public final class UiActions {
    private UiActions() {
    }

    private static final double LOOK_RANGE = 64;

    private static MinecraftClient mc() {
        return MinecraftClient.getInstance();
    }

    // ---- the build

    public static void start() {
        BuildSession.start(false);
        UiModel.get().touch();
    }

    public static void pause() {
        BuildSession.pauseCommand();
    }

    public static void resume() {
        BuildSession.resume(false);
    }

    public static void confirmFluidSeal() { BuildSession.confirmFluidSeal(); }

    public static void stop() {
        BuildSession.stop();
    }

    // ---- the marked containers (the same rules as /sb source add / remove / clear)

    /** Marks the chest, barrel, ender chest or shulker box the player looks at. The answer is shown as a toast. */
    public static void markLookedAtContainer() {
        MinecraftClient mc = mc();
        if (mc.player == null || mc.world == null) return;
        // the screen is open, so the crosshair target is not the world: ask the game where the player is looking
        HitResult h = mc.player.raycast(LOOK_RANGE, 1.0f, false);
        if (!(h instanceof BlockHitResult b) || h.getType() != HitResult.Type.BLOCK) {
            UiEvents.post(Toast.of(Toast.Kind.INFO, "Look at a chest first (within " + (int) LOOK_RANGE + " blocks), then press the button."), null);
            return;
        }
        BlockPos pos = b.getBlockPos();
        SourceBook.AddResult r = SourceBook.get(mc).add(mc, pos, schematicCells());
        switch (r) {
            case ADDED -> {
                ContainerKind kind = ContainerKind.of(mc.world.getBlockState(pos));
                UiEvents.post(Toast.of(Toast.Kind.INFO, "Marked the " + (kind == null ? "container" : kind.id.replace('_', ' ')) + " at " + pos.toShortString()
                    + ". The build takes materials from it."), "Marked a " + (kind == null ? "container" : kind.id.replace('_', ' ')) + " at " + pos.toShortString());
                UiModel.get().sourcesChanged();
            }
            case ALREADY -> UiEvents.post(Toast.of(Toast.Kind.INFO, "That container is marked already."), null);
            case NOT_A_CONTAINER -> UiEvents.post(Toast.of(Toast.Kind.INFO, "That is not a chest, barrel, ender chest or shulker box."), null);
            case PART_OF_SCHEMATIC -> UiEvents.post(Toast.of(Toast.Kind.INFO, "That container is part of the schematic: it cannot be a source."), null);
        }
    }

    public static void removeSource(Source s) {
        MinecraftClient mc = mc();
        if (mc.world == null) return;
        SourceBook.get(mc).remove(s);
        UiModel.get().sourcesChanged();
    }

    public static List<Source> sources() {
        MinecraftClient mc = mc();
        return mc.world == null ? List.of() : SourceBook.get(mc).marked();
    }

    /** Every position of the placement (the unfiltered one: ignored blocks are still the schematic's); empty when none is loaded. */
    private static Set<BlockPos> schematicCells() {
        Set<BlockPos> cells = new HashSet<>();
        try {
            SbConfig m = SbConfig.get();
            PlacementChoice choice = m == null ? PlacementChoice.SELECTED_OR_ALL : m.placementChoice();
            for (TargetBlock tb : FilteredTargets.read(choice).raw().blocks()) cells.add(tb.pos());
        } catch (SchematicReadException e) {
            // no placement loaded: nothing to protect yet (the build checks again when it starts)
        }
        return cells;
    }
}
