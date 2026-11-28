package com.smartbuilder.schematic;

import net.minecraft.util.BlockMirror;
import net.minecraft.util.BlockRotation;
import net.minecraft.util.math.BlockPos;

/**
 * A short description of one Litematica placement that was read (for chat output, the targets file and the log).
 *
 * @param enabledRegions number of enabled sub-regions of the schematic in this placement
 * @param totalRegions   number of sub-regions the schematic has
 * @param selected       true if this is the placement currently selected in Litematica
 */
public record PlacementInfo(String name, String fileName, BlockPos origin, BlockRotation rotation, BlockMirror mirror,
                            int enabledRegions, int totalRegions, boolean selected) {

    /** One line, e.g. {@code "Iron farm" (iron.litematic) origin -45,-60,197 rotation NONE mirror NONE regions 1/1 [selected]}. */
    public String describe() {
        return "\"" + name + "\" (" + (fileName == null ? "no file" : fileName) + ") origin "
            + origin.getX() + "," + origin.getY() + "," + origin.getZ()
            + " rotation " + rotation.name() + " mirror " + mirror.name()
            + " regions " + enabledRegions + "/" + totalRegions + (selected ? " [selected]" : "");
    }
}
