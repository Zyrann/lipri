package com.smartbuilder.report;

import com.smartbuilder.compare.TargetStatus;
import com.smartbuilder.compare.WorldComparison;
import com.smartbuilder.schematic.PlacementInfo;
import com.smartbuilder.schematic.TargetBlock;
import com.smartbuilder.schematic.TargetSet;
import net.minecraft.block.BlockState;
import net.minecraft.command.argument.BlockArgumentParser;

import java.io.IOException;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;

/** Text for {@code /sb plan}: the short summary shown in chat / log and the full {@code targets-<timestamp>.txt} file. */
public final class PlanReport {
    private PlanReport() {
    }

    private static final DateTimeFormatter HEADER_STAMP = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    /** The block state as text, e.g. {@code minecraft:oak_stairs[facing=north,half=bottom,shape=straight,waterlogged=false]}. */
    public static String stateText(BlockState state) {
        return BlockArgumentParser.stringifyBlockState(state);
    }

    /** Short summary lines (chat and log). {@code comparison} may be null when the world is not available. */
    public static List<String> summary(TargetSet targets, WorldComparison comparison) {
        List<String> lines = new ArrayList<>();
        lines.add("Placements read: " + targets.placements().size());
        for (PlacementInfo placement : targets.placements()) {
            lines.add("  " + placement.describe());
        }
        lines.add("Target blocks (air ignored): " + targets.size());
        lines.add("Bounding box: " + targets.boxText() + "  (size " + targets.sizeText() + ")");
        lines.addAll(completenessWarnings(targets));
        if (comparison != null) {
            lines.add("In the world now: "
                + comparison.get(TargetStatus.CORRECT) + " correct, "
                + comparison.get(TargetStatus.EMPTY) + " empty, "
                + comparison.get(TargetStatus.WRONG_BLOCK) + " wrong block, "
                + comparison.get(TargetStatus.WRONG_STATE) + " wrong state, "
                + comparison.get(TargetStatus.SETTLING_ONLY) + " differ only in self-updating properties, "
                + comparison.get(TargetStatus.UNKNOWN) + " unknown (chunk not loaded)");
        }
        return lines;
    }

    /** Warnings when the reading may be incomplete. Empty when everything is fine. */
    public static List<String> completenessWarnings(TargetSet targets) {
        List<String> lines = new ArrayList<>();
        if (targets.unloadedChunks() > 0) {
            lines.add("WARNING: " + targets.unloadedChunks() + " of " + targets.touchedChunks()
                + " schematic chunks are NOT loaded in Litematica's schematic world (too far from you), so their blocks are missing from these numbers.");
            lines.add("  Fix: walk closer, or in Litematica's config (Generic tab) set 'loadEntireSchematics' to True"
                + (targets.loadEntireSchematics() ? " (it is already True: wait a moment and run the command again)." : "."));
        }
        if (targets.litematicaBusy()) {
            lines.add("WARNING: Litematica is still loading schematic chunks. Run the command again in a few seconds.");
        }
        return lines;
    }

    /**
     * Writes {@code targets-<timestamp>.txt}: a commented header, then one line per target block
     * ({@code x y z <blockstate>}), bottom layer first.
     */
    public static Path writeTargetsFile(Path dir, TargetSet targets) throws IOException {
        Files.createDirectories(dir);
        Path file = com.smartbuilder.log.SmartBuilderFiles.uniqueFile(dir, "targets", ".txt");
        try (Writer out = Files.newBufferedWriter(file, StandardCharsets.UTF_8)) {
            out.write("# SmartBuilder target blocks\n");
            out.write("# written: " + HEADER_STAMP.format(LocalDateTime.now()) + "\n");
            for (PlacementInfo placement : targets.placements()) {
                out.write("# placement: " + placement.describe() + "\n");
            }
            out.write("# target blocks (air ignored): " + targets.size() + "\n");
            out.write("# bounding box: " + targets.boxText() + " (size " + targets.sizeText() + ")\n");
            out.write("# schematic chunks not loaded: " + targets.unloadedChunks() + " of " + targets.touchedChunks() + "\n");
            out.write("# format: x y z blockstate   (sorted bottom layer first, then z, then x)\n");
            for (TargetBlock target : targets.blocks()) {
                out.write(target.pos().getX() + " " + target.pos().getY() + " " + target.pos().getZ() + " " + stateText(target.state()) + "\n");
            }
        }
        return file;
    }
}
