package com.smartbuilder.schematic;

import net.minecraft.util.math.BlockPos;

import java.util.List;
import java.util.Set;

/**
 * Everything read from Litematica in one go: the target blocks (air ignored), where they are, and how complete the
 * reading is.
 *
 * WHY the "unloaded chunks" numbers are part of the result: Litematica only fills its schematic world for chunks that
 * are loaded near the player (unless its "loadEntireSchematics" option is on). Blocks in the other chunks are simply
 * missing from what we can read. We must never silently plan on an incomplete picture, so the caller can see and report it.
 *
 * @param blocks             target blocks sorted by y, then z, then x (deterministic, so files and logs are reproducible)
 * @param min                lowest corner of the bounding box of the targets, or null when there are none
 * @param max                highest corner of the bounding box, or null when there are none
 * @param placements         the placements that were read
 * @param touchedChunks      number of chunks the read placements cover
 * @param unloadedChunks     how many of those chunks are not loaded in Litematica's schematic world
 * @param loadEntireSchematics Litematica's "loadEntireSchematics" option (Generic tab of its config)
 * @param litematicaBusy     Litematica still has schematic chunks queued to load
 * @param boxes              the boxes of the ENABLED sub-regions of the placements, in world coordinates (inclusive corners): "Clear area
 *                           FULL" makes every cell of them that the schematic marks as air empty. Empty when unknown (a test).
 * @param ignoredCells       cells whose schematic block a filter removed (an ignore rule or the survival-illegal list): whatever the real world
 *                           has there stays, so they are never cleared and never counted
 * @param illegalCells       the part of {@code ignoredCells} that the built-in survival-illegal list removed
 */
public record TargetSet(List<TargetBlock> blocks, BlockPos min, BlockPos max, List<PlacementInfo> placements,
                        int touchedChunks, int unloadedChunks, boolean loadEntireSchematics, boolean litematicaBusy,
                        List<BuildBox> boxes, Set<BlockPos> ignoredCells, Set<BlockPos> illegalCells) {

    /** One enabled sub-region box of a placement, in world coordinates, both corners inclusive. */
    public record BuildBox(BlockPos min, BlockPos max) {
        public boolean contains(BlockPos p) {
            return p.getX() >= min.getX() && p.getX() <= max.getX() && p.getY() >= min.getY() && p.getY() <= max.getY()
                && p.getZ() >= min.getZ() && p.getZ() <= max.getZ();
        }

        public long volume() {
            return (long) (max.getX() - min.getX() + 1) * (max.getY() - min.getY() + 1) * (max.getZ() - min.getZ() + 1);
        }
    }

    public TargetSet {
        boxes = boxes == null ? List.of() : List.copyOf(boxes);
        ignoredCells = ignoredCells == null ? Set.of() : Set.copyOf(ignoredCells);
        illegalCells = illegalCells == null ? Set.of() : Set.copyOf(illegalCells);
    }

    /** A read without boxes or filter bookkeeping (tests). */
    public TargetSet(List<TargetBlock> blocks, BlockPos min, BlockPos max, List<PlacementInfo> placements,
                     int touchedChunks, int unloadedChunks, boolean loadEntireSchematics, boolean litematicaBusy) {
        this(blocks, min, max, placements, touchedChunks, unloadedChunks, loadEntireSchematics, litematicaBusy, List.of(), Set.of(), Set.of());
    }

    /** The same read with other blocks (the boxes and the filter bookkeeping are kept). */
    public TargetSet withBlocks(List<TargetBlock> b, BlockPos newMin, BlockPos newMax) {
        return new TargetSet(b, newMin, newMax, placements, touchedChunks, unloadedChunks, loadEntireSchematics, litematicaBusy, boxes, ignoredCells, illegalCells);
    }

    public int size() {
        return blocks.size();
    }

    public boolean isEmpty() {
        return blocks.isEmpty();
    }

    public boolean isComplete() {
        return unloadedChunks == 0 && !litematicaBusy;
    }

    /** "7 x 16 x 7", or "-" when empty. */
    public String sizeText() {
        if (min == null || max == null) return "-";
        return (max.getX() - min.getX() + 1) + " x " + (max.getY() - min.getY() + 1) + " x " + (max.getZ() - min.getZ() + 1);
    }

    /** "-45,-59,197 to -39,-44,203", or "-" when empty. */
    public String boxText() {
        if (min == null || max == null) return "-";
        return min.getX() + "," + min.getY() + "," + min.getZ() + " to " + max.getX() + "," + max.getY() + "," + max.getZ();
    }
}
