package com.smartbuilder.compare;

import net.minecraft.block.BlockState;
import net.minecraft.state.property.Property;

import java.util.Set;

/**
 * Compares a target state with the state found in the world.
 *
 * WHY full-state comparison: redstone farms depend on the facing/half/delay/mode of every part, so "same block type"
 * is not "correct" (the old attempt counted such blocks as done - see LESSONS.md).
 *
 * Two small groups of properties are treated as "settling" rather than wrong, because the game computes them itself
 * and they legitimately differ while a build is in progress:
 * <ul>
 *   <li>transient: {@code powered, lit, triggered, power, distance, snowy} (redstone activity, leaf distance, snow cover)</li>
 *   <li>derived from neighbours: {@code north, east, south, west, up, down, shape, in_wall} (fence/wall/pane/wire
 *       connections, stair and rail shape)</li>
 * </ul>
 * A block that differs ONLY in these is {@link TargetStatus#SETTLING_ONLY}: reported, not drawn. This list is
 * provisional for Stage 1; the final verification policy is decided with the verification sweep (Stage 6).
 */
public final class TargetComparator {
    private TargetComparator() {
    }

    private static final Set<String> TRANSIENT = Set.of("powered", "lit", "triggered", "power", "distance", "snowy", "enabled", "crafting",
        "has_bottle_0", "has_bottle_1", "has_bottle_2", "has_record", "has_book", "slot_0_occupied", "slot_1_occupied", "slot_2_occupied",
        "slot_3_occupied", "slot_4_occupied", "slot_5_occupied");
    private static final Set<String> NEIGHBOR_DERIVED = Set.of("north", "east", "south", "west", "up", "down", "shape", "in_wall");

    public static TargetStatus compare(BlockState target, BlockState actual) {
        if (target == actual) {
            return TargetStatus.CORRECT; // BlockStates are interned: same object = same block and same properties
        }
        if (actual.getBlock() != target.getBlock()) {
            return actual.isAir() || actual.isReplaceable() ? TargetStatus.EMPTY : TargetStatus.WRONG_BLOCK;
        }
        for (Property<?> property : target.getProperties()) {
            if (target.get(property).equals(actual.get(property))) continue;
            String name = property.getName();
            if (!TRANSIENT.contains(name) && !NEIGHBOR_DERIVED.contains(name)) {
                return TargetStatus.WRONG_STATE;
            }
        }
        return TargetStatus.SETTLING_ONLY;
    }
}
