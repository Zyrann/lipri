package com.smartbuilder.execute;

import net.minecraft.block.BambooBlock;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.block.ChestBlock;
import net.minecraft.block.ComparatorBlock;
import net.minecraft.block.DoorBlock;
import net.minecraft.block.FenceGateBlock;
import net.minecraft.block.NoteBlock;
import net.minecraft.block.RepeaterBlock;
import net.minecraft.block.SlabBlock;
import net.minecraft.block.TrapdoorBlock;
import net.minecraft.block.enums.ChestType;
import net.minecraft.block.enums.SlabType;
import net.minecraft.state.property.Properties;
import net.minecraft.state.property.Property;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.BlockView;

import java.util.Set;

/**
 * When is a block "right"? The Stage 3 comparison rule (written down in PLANNER.md, "Exact states"), built on the Stage 1 rule of
 * {@code TargetComparator}:
 * <ul>
 * <li><b>Transient</b> properties are never "wrong": the game changes them by itself ({@code powered, lit, triggered, power, distance,
 *     snowy, enabled, crafting}).</li>
 * <li><b>Growth</b> of plants is never "wrong" ({@code age, leaves, stage} of bamboo; a bamboo shoot counts as bamboo): a placed
 *     plant starts young and grows by itself. Dirt and grass block are never "wrong" for each other: the game turns one into the
 *     other by itself ({@link #naturalSwap}). A missing upper segment of bamboo / sugar cane / cactus whose segment below is there
 *     grows back by itself ({@link #regrowingSegment}).</li>
 * <li><b>Connections</b> ({@code north, east, south, west, up, down, in_wall}, a note block's {@code instrument}) follow the
 *     neighbours: not "wrong", reported only.</li>
 * <li><b>Shape</b> of stairs and rails follows the neighbours too, but it IS checked at the end, when every neighbour exists.</li>
 * <li>Right after the click, properties that a follow-up click sets are not yet expected: {@code open} (trapdoor, wooden door,
 *     fence gate), {@code delay} (repeater), {@code mode} (comparator), {@code note} (note block), a double slab's second half,
 *     and a chest's {@code type} while its partner does not exist yet (then it must be single).</li>
 * </ul>
 */
public final class StateMatch {
    private StateMatch() {
    }

    // "extended": a piston moves by itself the moment a working structure gets power (Stage 6: the observer-and-piston clock starts by itself the
    // moment its last block is placed), like "powered" of an observer or "triggered" of a dropper - never something a placement sets
    static final Set<String> TRANSIENT = Set.of("powered", "lit", "triggered", "power", "distance", "snowy", "enabled", "crafting", "extended");
    /**
     * State properties that only SHOW what is inside a block (bottles in a brewing stand, a record in a jukebox, a book on a lectern, the
     * books of a chiseled bookshelf): they follow the items in the container, which nobody can set by placing the block. Never "wrong";
     * the final report says that the contents are not built ({@link #CONTENT_NOTE}).
     */
    static final Set<String> CONTENT = Set.of("has_bottle_0", "has_bottle_1", "has_bottle_2", "has_record", "has_book",
        "slot_0_occupied", "slot_1_occupied", "slot_2_occupied", "slot_3_occupied", "slot_4_occupied", "slot_5_occupied");
    public static final String CONTENT_NOTE = "items inside containers (and the bottles / record / book states that show them) are not built: "
        + "SmartBuilder places blocks, it does not put items into chests, hoppers, droppers, brewing stands or item frames";

    /**
     * A composter's fill level is what is INSIDE it (compost from items thrown in), like the items of a chest: placing gives an empty one (level 0), nobody can place
     * level 3. Bone Bottem's two composters at level 3 and 1 were "NO_FACE" for ever - every click "predicted another state" - until the level counted as contents.
     */
    static boolean contentLevel(BlockState target, String name) {
        return name.equals("level") && target.getBlock() instanceof net.minecraft.block.ComposterBlock;
    }

    static final Set<String> GROWTH = Set.of("age", "leaves", "stage");
    static final Set<String> CONNECTIONS = Set.of("north", "east", "south", "west", "up", "down", "in_wall", "instrument");

    /** Right block (a bamboo shoot counts as bamboo: it turns into bamboo by itself / when bamboo is placed on it). */
    static boolean sameBlock(BlockState target, BlockState actual) {
        if (actual.getBlock() == target.getBlock()) return true;
        if (target.getBlock() instanceof BambooBlock && actual.isOf(Blocks.BAMBOO_SAPLING)) return true;
        return naturalSwap(target, actual);
    }

    /**
     * Dirt and grass block turn into each other by themselves ({@code SpreadableBlock.randomTick}: grass spreads onto dirt that has
     * light above, and grass under an opaque block dies back to dirt), so one is never "wrong" for the other: it is reported as
     * NATURAL in the final report.
     */
    public static boolean naturalSwap(BlockState target, BlockState actual) {
        return (target.isOf(Blocks.DIRT) && actual.isOf(Blocks.GRASS_BLOCK)) || (target.isOf(Blocks.GRASS_BLOCK) && actual.isOf(Blocks.DIRT));
    }

    /**
     * Is {@code placed} (what a click puts into {@code pos}, or what is there right after it) a correct first step towards
     * {@code target}? Follow-up properties may still differ; everything else must match.
     */
    public static boolean acceptsPlacement(BlockState target, BlockState placed, BlockView world, BlockPos pos) {
        // Yarn AbstractPlantStemBlock.getStateForNeighborUpdate: placing above a
        // kelp tip converts it into its body. A lower body starts as a tip until then.
        if (target.isOf(Blocks.KELP_PLANT) && placed.isOf(Blocks.KELP)) return true;
        if (NaturalFluids.generated(target) && world instanceof net.minecraft.world.World actualWorld)
            return NaturalFluids.matches(target, placed, actualWorld, pos);
        if (!sameBlock(target, placed)) return false;
        if (placed.getBlock() != target.getBlock()) return true; // a bamboo shoot: nothing more to compare
        for (Property<?> p : target.getProperties()) {
            if (target.get(p).equals(placed.get(p))) continue;
            String name = p.getName();
            if (TRANSIENT.contains(name) || CONTENT.contains(name) || contentLevel(target, name) || GROWTH.contains(name) || CONNECTIONS.contains(name) || name.equals("shape")) continue;
            if (followUpProperty(target, p)) continue;
            if (p == Properties.WATERLOGGED && target.get(Properties.WATERLOGGED) && !placed.get(Properties.WATERLOGGED)) continue; // placed dry: the water is a later stage
            if (p == Properties.CHEST_TYPE && placed.get(Properties.CHEST_TYPE) == ChestType.SINGLE && !partnerThere(target, world, pos)) continue;
            if (p == Properties.SLAB_TYPE && target.get(Properties.SLAB_TYPE) == SlabType.DOUBLE) continue; // the first half of a double slab
            return false;
        }
        return true;
    }

    /** The final check: right block, and every property except transient ones, growth and connections (shape included). */
    public static boolean finalMatch(BlockState target, BlockState actual) {
        return finalDifference(target, actual) == null;
    }

    /** What differs in the final check ("block", or the property name), or null when it matches. */
    public static String finalDifference(BlockState target, BlockState actual) {
        if (!sameBlock(target, actual)) return "block";
        if (actual.getBlock() != target.getBlock()) return null;
        for (Property<?> p : target.getProperties()) {
            if (target.get(p).equals(actual.get(p))) continue;
            String name = p.getName();
            if (p == Properties.POWERED && target.isOf(Blocks.LEVER)) return name;
            if (TRANSIENT.contains(name) || CONTENT.contains(name) || contentLevel(target, name) || GROWTH.contains(name) || CONNECTIONS.contains(name)) continue;
            return name;
        }
        return null;
    }

    /** A generated fluid needs an actual upstream source, even when its block state already matches. */
    public static String finalDifference(BlockState target, BlockState actual, net.minecraft.world.World world, BlockPos pos) {
        if (NaturalFluids.generated(target)) return NaturalFluids.matches(target, actual, world, pos) ? null : "unfed fluid";
        return finalDifference(target, actual);
    }

    /** Native flow may occupy an unfinished source/plant cell before its final placement. */
    public static boolean expectedFluidBeforePlacement(BlockState target, BlockState actual) {
        if (!(actual.getBlock() instanceof net.minecraft.block.FluidBlock)) return false;
        var wanted = target.getFluidState();
        var present = actual.getFluidState();
        return !wanted.isEmpty() && !present.isEmpty() && wanted.getFluid().matchesType(present.getFluid());
    }

    /** A grown aquatic plant can already contain the full water a preparation step supplies. */
    public static boolean preparedWater(BlockState actual) {
        // Yarn KelpBlock/KelpPlantBlock.getFluidState return still water;
        // FluidState.getLevel is eight for a full cell, including contained water.
        var fluid = actual.getFluidState();
        return !fluid.isEmpty() && net.minecraft.fluid.Fluids.WATER.matchesType(fluid.getFluid())
            && fluid.getLevel() >= 8;
    }

    /**
     * Why a block that differs from its target is not something SmartBuilder can put right YET (a later stage), or null when it is a real
     * difference. Stage 5 removed the last one (a waterlogged block being dry): it is built now (a water bucket follow-up,
     * {@link com.smartbuilder.execute.FollowUp.Kind#FILL_WATER}), so a block still dry at the very end is a genuine failure, not a documented
     * limit - never silently accepted. Kept as a method (not deleted) so a future limit has one place to add its reason.
     */
    public static String laterStageReason(BlockState target, BlockState actual) {
        return null;
    }

    /**
     * A plant that grows upward by itself (bamboo, sugar cane, cactus): an upper segment of it regrows as long as the segment below is
     * there, so a missing upper segment is growth, never "wrong" (a bamboo farm's piston breaks it during the build on purpose).
     *
     * @param target      the target at the cell
     * @param targetBelow the target one cell lower (null if none)
     * @param actualBelow what is in the world one cell lower
     */
    public static boolean regrowingSegment(BlockState target, BlockState targetBelow, BlockState actualBelow) {
        if (targetBelow == null || !growsUpward(target) || !sameBlock(target, targetBelow)) return false;
        return sameBlock(targetBelow, actualBelow);
    }

    private static boolean growsUpward(BlockState s) {
        return s.getBlock() instanceof BambooBlock || s.isOf(Blocks.SUGAR_CANE) || s.isOf(Blocks.CACTUS);
    }

    /** Only connections differ (reported as "settling", never as wrong). */
    public static boolean onlyConnectionsDiffer(BlockState target, BlockState actual) {
        if (target == actual || !sameBlock(target, actual) || target.getBlock() != actual.getBlock()) return false;
        boolean any = false;
        for (Property<?> p : target.getProperties()) {
            if (target.get(p).equals(actual.get(p))) continue;
            if (!CONNECTIONS.contains(p.getName())) return false;
            any = true;
        }
        return any;
    }

    /** A property that a follow-up click sets after placing (see {@link FollowUp}). */
    static boolean followUpProperty(BlockState target, Property<?> p) {
        if (p == Properties.OPEN) return openableByHand(target);
        if (p == Properties.DELAY) return target.getBlock() instanceof RepeaterBlock;
        if (p == Properties.COMPARATOR_MODE) return target.getBlock() instanceof ComparatorBlock;
        if (p == Properties.NOTE) return target.getBlock() instanceof NoteBlock;
        return false;
    }

    /** Wooden doors / trapdoors and fence gates open with a right-click; iron ones only with redstone. */
    static boolean openableByHand(BlockState s) {
        if (s.getBlock() instanceof FenceGateBlock) return true;
        if (s.getBlock() instanceof DoorBlock door) return door.getBlockSetType().canOpenByHand();
        if (s.getBlock() instanceof TrapdoorBlock) return !s.isOf(Blocks.IRON_TRAPDOOR); // TrapdoorBlock.getBlockSetType() is protected
        return false;
    }

    /** Does the other half of a double chest already exist (a chest with the same facing in the partner's cell)? */
    static boolean partnerThere(BlockState target, BlockView world, BlockPos pos) {
        if (!target.contains(Properties.CHEST_TYPE) || target.get(Properties.CHEST_TYPE) == ChestType.SINGLE) return false;
        BlockState partner = world.getBlockState(pos.offset(ChestBlock.getFacing(target)));
        return partner.getBlock() instanceof ChestBlock && partner.get(Properties.HORIZONTAL_FACING) == target.get(Properties.HORIZONTAL_FACING);
    }

    /** A double-slab target (placed as one slab, then a second one into it). */
    static boolean doubleSlab(BlockState target) {
        return target.getBlock() instanceof SlabBlock && target.get(Properties.SLAB_TYPE) == SlabType.DOUBLE;
    }
}
