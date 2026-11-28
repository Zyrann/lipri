package com.smartbuilder.execute;

import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.block.enums.SlabType;
import net.minecraft.state.property.Properties;
import net.minecraft.util.math.Direction;

/**
 * A click after placing that sets what placing cannot (Stage 3 "exact states"): a second slab into the first, opening a trapdoor /
 * wooden door / fence gate, one step of a repeater's delay, a comparator's mode, one step of a note block's pitch.
 * It is always worked out from the block's ACTUAL state (read after the server confirmed the last click), one click at a time: so
 * the right number of clicks is made even if the build was interrupted half way, and nothing is ever clicked twice after a relog.
 *
 * @param kind        what to do
 * @param avoidFacing for a fence gate: the player must not face this way when opening it ({@code FenceGateBlock.onUse} turns the gate
 *                    to the player's facing when he faces its back); null otherwise
 */
public record FollowUp(Kind kind, Direction avoidFacing) {
    public enum Kind {
        /** Place a second slab into the first (a double slab). */
        SECOND_SLAB,
        /** Right-click the block (open, delay +1, mode, note +1). */
        USE,
        /** Stage 5: use a WATER BUCKET on the block (the block is placed dry; {@code BucketItem.placeFluid} fills a waterloggable block it is
         * clicked on directly - the same click a USE follow-up makes, only with a water bucket in hand instead of an empty one). */
        FILL_WATER
    }

    /** The next follow-up click that {@code actual} needs to become {@code target}, or null when none is needed. */
    public static FollowUp next(BlockState target, BlockState actual) {
        // Yarn LeverBlock is placed unpowered and toggles on ordinary use.
        if (needsLeverUse(target, actual)) return new FollowUp(Kind.USE, null);
        return duringConstruction(target, actual);
    }

    static boolean needsLeverUse(BlockState target, BlockState actual) {
        return target.isOf(Blocks.LEVER) && actual.isOf(Blocks.LEVER)
            && !target.get(Properties.POWERED).equals(actual.get(Properties.POWERED));
    }

    static FollowUp duringConstruction(BlockState target, BlockState actual) {
        if (target.getBlock() != actual.getBlock()) return null;
        if (StateMatch.doubleSlab(target) && actual.get(Properties.SLAB_TYPE) != SlabType.DOUBLE) return new FollowUp(Kind.SECOND_SLAB, null);
        if (target.contains(Properties.OPEN) && StateMatch.openableByHand(target) && target.get(Properties.OPEN) != actual.get(Properties.OPEN)) {
            boolean gate = target.getBlock() instanceof net.minecraft.block.FenceGateBlock;
            return new FollowUp(Kind.USE, gate ? target.get(Properties.HORIZONTAL_FACING).getOpposite() : null);
        }
        if (target.contains(Properties.DELAY) && StateMatch.followUpProperty(target, Properties.DELAY)
            && !target.get(Properties.DELAY).equals(actual.get(Properties.DELAY))) return new FollowUp(Kind.USE, null);
        if (target.contains(Properties.COMPARATOR_MODE) && StateMatch.followUpProperty(target, Properties.COMPARATOR_MODE)
            && target.get(Properties.COMPARATOR_MODE) != actual.get(Properties.COMPARATOR_MODE)) return new FollowUp(Kind.USE, null);
        if (target.contains(Properties.NOTE) && StateMatch.followUpProperty(target, Properties.NOTE)
            && !target.get(Properties.NOTE).equals(actual.get(Properties.NOTE))) return new FollowUp(Kind.USE, null);
        // last: a waterlogged block is always placed dry (fluids are placed last in the plan; the block itself may need its other
        // follow-ups first, e.g. a waterlogged trapdoor's OPEN state, so this is checked after them)
        if (target.contains(Properties.WATERLOGGED) && target.get(Properties.WATERLOGGED) && !actual.get(Properties.WATERLOGGED)) {
            return new FollowUp(Kind.FILL_WATER, null);
        }
        return null;
    }

    /** A short description for the HUD and the log. */
    public String describe(BlockState target) {
        if (kind == Kind.SECOND_SLAB) return "second slab (double slab)";
        if (kind == Kind.FILL_WATER) return "fill with water (water bucket)";
        if (target.isOf(Blocks.LEVER)) return target.get(Properties.POWERED) ? "switch on lever" : "switch off lever";
        if (target.contains(Properties.OPEN)) return "open it";
        if (target.contains(Properties.DELAY)) return "repeater delay +1 (target " + target.get(Properties.DELAY) + ")";
        if (target.contains(Properties.COMPARATOR_MODE)) return "comparator mode (target " + target.get(Properties.COMPARATOR_MODE).asString() + ")";
        if (target.contains(Properties.NOTE)) return "note +1 (target " + target.get(Properties.NOTE) + ")";
        return "right-click";
    }
}
