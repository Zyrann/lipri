package com.smartbuilder.render;

import com.smartbuilder.SmartBuilder;
import com.smartbuilder.compare.TargetStatus;
import com.smartbuilder.compare.WorldComparison;
import com.smartbuilder.compare.WorldComparison.Mismatch;
import com.smartbuilder.config.Rgba;
import com.smartbuilder.config.SbConfig;
import com.smartbuilder.event.Ev;
import com.smartbuilder.filter.FilteredTargets;
import com.smartbuilder.schematic.LitematicaReader;
import com.smartbuilder.schematic.SchematicReadException;
import com.smartbuilder.schematic.TargetSet;
import com.smartbuilder.ui.Chat;
import net.minecraft.client.MinecraftClient;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * The debug render: an outline around every target block of the Litematica placement that is not correct in the world yet (cyan = empty, red = wrong block, orange =
 * wrong state), switched on and off by the setting {@code debug-render}. It was the render half of the "SmartBuilder" Meteor module (MIGRATION.md section 2.1); the
 * build itself ({@code /sb start}) runs whether the outlines are on or not.
 *
 * <p>WHY a cache: reading the placement walks every block of the schematic world, which is noticeable for big builds; doing it only when its fingerprint changes
 * keeps the game smooth. All of it is touched only on the game's main thread.
 */
public final class DebugRender {
    private DebugRender() {
    }

    /** One outline ready to draw. */
    private record Outline(BlockPos pos, Rgba side, Rgba line) {
    }

    private static final int SIGNATURE_CHECK_TICKS = 10;      // ask "did the placement change?" every 0.5 s (cheap)
    private static final int FORCED_REREAD_TICKS = 600;       // re-read anyway every 30 s, in case a change was not visible in the signature
    private static final int NO_PLACEMENT_RETRY_TICKS = 20;   // when there is nothing to read, look again every second
    private static final int COMPARE_REFRESH_MIN_TICKS = 10;  // re-compare with the world at most every 0.5 s

    private static TargetSet targets;
    private static long lastSignature;
    /** {@link FilteredTargets#version()} when the targets were read: a rule that changed since means read again. */
    private static long lastFilterVersion = -1;
    private static List<Outline> outlines = List.of();
    private static String infoText = "";
    private static int tick;
    private static int nextTargetCheck;
    private static int nextForcedRead;
    private static int nextCompare;
    private static String lastReadError;
    private static boolean started;

    /** Hooks into the tick and the world drawing (once). */
    public static synchronized void init() {
        if (started) return;
        started = true;
        Ev.POST_TICK.add(DebugRender::onTick);
        Ev.WORLD_BOXES.add(DebugRender::onBoxes);
    }

    /** The setting {@code debug-render} changed: start from nothing (a fresh read), and say what the colours mean when it was switched on in a world. */
    public static void switched() {
        targets = null;
        lastSignature = 0L;
        lastFilterVersion = -1;
        outlines = List.of();
        infoText = "";
        lastReadError = null;
        tick = 0;
        nextTargetCheck = 0;
        nextForcedRead = 0;
        nextCompare = 0;
        if (SbConfig.get().debugRender.get() && MinecraftClient.getInstance().world != null) {
            Chat.say(Chat.Level.INFO, "Outlines are on: cyan = empty, red = wrong block, orange = wrong state. Build with /sb start (/sb pause, /sb resume, /sb stop).");
        }
    }

    /** "28 blocks, 3 to do" while the outlines are on (the self-test reads it), "" when they are off. */
    public static String infoText() {
        return infoText;
    }

    private static void onTick() {
        MinecraftClient mc = MinecraftClient.getInstance();
        SbConfig cfg = SbConfig.get();
        if (!cfg.debugRender.get() || mc.world == null || mc.player == null) return;
        tick++;

        if (tick >= nextTargetCheck) {
            refreshTargets(cfg);
        }
        if (targets != null && tick >= nextCompare) {
            refreshOutlines(cfg, mc);
        }
    }

    private static void onBoxes(Boxes boxes) {
        SbConfig cfg = SbConfig.get();
        if (!cfg.debugRender.get()) return;
        com.smartbuilder.config.ShapeMode mode = cfg.shapeMode.get();
        for (Outline outline : outlines) {
            boxes.box(outline.pos(), outline.side(), outline.line(), mode);
        }
    }

    /** Re-reads the placement from Litematica, but only when its fingerprint changed (or every 30 s regardless). */
    private static void refreshTargets(SbConfig cfg) {
        nextTargetCheck = tick + SIGNATURE_CHECK_TICKS;
        long signature = LitematicaReader.signature(cfg.placements.get());
        long filterVersion = FilteredTargets.version();
        if (targets != null && signature == lastSignature && filterVersion == lastFilterVersion && tick < nextForcedRead) {
            return; // nothing changed
        }

        try {
            targets = FilteredTargets.read(cfg.placements.get()).targets(); // with the player's ignore / replace rules applied
            lastSignature = signature;
            lastFilterVersion = filterVersion;
            lastReadError = null;
            nextForcedRead = tick + FORCED_REREAD_TICKS;
            nextCompare = 0; // compare again right away with the fresh targets
        } catch (SchematicReadException e) {
            targets = null;
            outlines = List.of();
            infoText = "no placement";
            nextTargetCheck = tick + NO_PLACEMENT_RETRY_TICKS;
            if (!e.getMessage().equals(lastReadError)) {
                lastReadError = e.getMessage();
                SmartBuilder.LOG.info("Debug render: {}", e.getMessage());
            }
        }
    }

    /** Compares the targets with the world and prepares the nearest outlines for drawing. */
    private static void refreshOutlines(SbConfig cfg, MinecraftClient mc) {
        long start = System.nanoTime();
        WorldComparison comparison = WorldComparison.compare(targets, mc.world);

        Vec3d eyes = mc.player.getPos();
        double maxDistSq = (double) cfg.renderDistance.get() * cfg.renderDistance.get();
        List<Mismatch> near = new ArrayList<>();
        for (Mismatch mismatch : comparison.mismatches()) {
            if (distanceSq(mismatch.pos(), eyes) <= maxDistSq) near.add(mismatch);
        }
        int maxBoxes = cfg.maxBoxes.get();
        if (near.size() > maxBoxes) {
            near.sort(Comparator.comparingDouble(m -> distanceSq(m.pos(), eyes)));
            near = near.subList(0, maxBoxes);
        }

        List<Outline> fresh = new ArrayList<>(near.size());
        for (Mismatch mismatch : near) {
            Rgba color = colorFor(cfg, mismatch.status());
            fresh.add(new Outline(mismatch.pos(), color.withAlpha(Math.min(color.a(), 40)), color));
        }
        outlines = fresh;

        int todo = comparison.mismatches().size();
        infoText = targets.size() + " blocks, " + todo + " to do";

        // Back off for very large schematics: a comparison that took N ms waits about N*2 ticks before the next one.
        long millis = (System.nanoTime() - start) / 1_000_000L;
        nextCompare = tick + Math.max(COMPARE_REFRESH_MIN_TICKS, (int) (millis * 2));
    }

    private static Rgba colorFor(SbConfig cfg, TargetStatus status) {
        return switch (status) {
            case EMPTY -> cfg.emptyColor.get();
            case WRONG_BLOCK -> cfg.wrongBlockColor.get();
            default -> cfg.wrongStateColor.get();
        };
    }

    private static double distanceSq(BlockPos pos, Vec3d from) {
        double dx = pos.getX() + 0.5 - from.x;
        double dy = pos.getY() + 0.5 - from.y;
        double dz = pos.getZ() + 0.5 - from.z;
        return dx * dx + dy * dy + dz * dz;
    }
}
