package com.smartbuilder.materials;

import com.smartbuilder.filter.IllegalBlocks;
import com.smartbuilder.materials.BlockMaterials.ItemNeed;
import net.minecraft.block.Block;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.block.FluidBlock;
import net.minecraft.block.LeveledCauldronBlock;
import net.minecraft.block.SlabBlock;
import net.minecraft.block.enums.BedPart;
import net.minecraft.block.enums.DoubleBlockHalf;
import net.minecraft.block.enums.SlabType;
import net.minecraft.fluid.Fluid;
import net.minecraft.fluid.FluidState;
import net.minecraft.item.Item;
import net.minecraft.item.Items;
import net.minecraft.registry.Registries;
import net.minecraft.state.property.IntProperty;
import net.minecraft.state.property.Properties;
import net.minecraft.state.property.Property;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * Turns a target {@link BlockState} into the items the player must hold to build it.
 *
 * WHY this needs rules and not just {@code block.asItem()}: many states are not "one block = one item".
 * A double slab is two slabs, a door is placed as one item for two block halves, candles/sea pickles/snow layers
 * are counted by a state property, waterlogging needs a water bucket, and water/lava have no block item at all.
 * Anything with no way to obtain it as an item is reported as "needs manual" instead of being silently skipped.
 */
public final class MaterialMapper {
    private MaterialMapper() {
    }

    /** State properties whose value is "how many of the item are in this block" (each is an IntProperty). */
    private static final Set<String> COUNT_PROPERTIES = Set.of(
        "candles",       // candle blocks: 1-4 candles
        "pickles",       // sea pickle: 1-4
        "layers",        // snow layer: 1-8 snowballs' worth of layers
        "eggs",          // turtle egg: 1-4
        "flower_amount"  // pink petals: 1-4
    );

    /**
     * Blocks that survival cannot make (creative-only items, unobtainable, technical): the list is {@link IllegalBlocks}, the same one the
     * filter system uses to leave them out of a build automatically (Stage 5). Here they only matter when that setting is off: then they are
     * "needs manual" and never planned or asked for. The head of a REAL piston is not illegal (the piston creates it, it costs nothing).
     */
    public static boolean creativeOnly(Block block) {
        return block != Blocks.PISTON_HEAD && IllegalBlocks.isIllegal(Registries.BLOCK.getId(block).toString());
    }

    /** Farmland and dirt paths are made by a hoe / shovel used on dirt, an action nothing automates yet (not "illegal": survival CAN make them). */
    private static boolean madeWithATool(Block block) {
        return block == Blocks.FARMLAND || block == Blocks.DIRT_PATH;
    }

    public static BlockMaterials forState(BlockState state) {
        Block block = state.getBlock();
        String blockId = Registries.BLOCK.getId(block).toString();
        if (creativeOnly(block)) {
            return BlockMaterials.manual("illegal in survival (" + IllegalBlocks.reason(blockId) + "): it is left out automatically while the setting "
                + "ignore-illegal-blocks is on, or ignore it yourself (/sb ignore add " + blockId + ")");
        }
        if (madeWithATool(block)) {
            return BlockMaterials.manual("made by using a hoe / shovel on dirt (nothing automates that yet): place it by hand, or ignore it (/sb ignore add " + blockId + ")");
        }

        // ---- parts that are created together with another block: they cost nothing on their own
        if (state.contains(Properties.DOUBLE_BLOCK_HALF) && state.get(Properties.DOUBLE_BLOCK_HALF) == DoubleBlockHalf.UPPER) {
            return BlockMaterials.none(); // door / tall plant: the lower half counts for both
        }
        if (state.contains(Properties.BED_PART) && state.get(Properties.BED_PART) == BedPart.HEAD) {
            return BlockMaterials.none(); // bed: the foot counts for both
        }
        if (block == Blocks.PISTON_HEAD) {
            return BlockMaterials.none(); // created by an extended piston; the piston base counts. (Extended state: see Stage 3.)
        }
        if (block == Blocks.MOVING_PISTON) {
            return BlockMaterials.manual("a piston that is moving right now (" + blockId + ")");
        }

        List<ItemNeed> items = new ArrayList<>(2);
        // Yarn BubbleColumnBlock.update: still water over soul sand/magma creates
        // the column. There is no bubble-column item; each unfilled cell needs water.
        if (block == Blocks.BUBBLE_COLUMN) return BlockMaterials.of(List.of(new ItemNeed(Items.WATER_BUCKET, 1)));

        // ---- the block's own item
        Item item = blockItemForState(state);
        if (item != Items.AIR) {
            items.add(new ItemNeed(item, ownItemCount(state, block)));
            // A filled cauldron is the cauldron item PLUS the bucket that filled it.
            if (block == Blocks.LAVA_CAULDRON) {
                items.add(new ItemNeed(Items.LAVA_BUCKET, 1));
            } else if (block == Blocks.WATER_CAULDRON || block == Blocks.POWDER_SNOW_CAULDRON) {
                int level = state.get(LeveledCauldronBlock.LEVEL);
                if (level != LeveledCauldronBlock.MAX_LEVEL) {
                    return BlockMaterials.manual("partly filled cauldron (" + blockId + " level " + level
                        + "); a bucket only makes a full one (level " + LeveledCauldronBlock.MAX_LEVEL + ")");
                }
                items.add(new ItemNeed(block == Blocks.WATER_CAULDRON ? Items.WATER_BUCKET : Items.POWDER_SNOW_BUCKET, 1));
            }
        } else if (block instanceof FluidBlock) {
            // water / lava: no block item, but a bucket places a source block.
            FluidState fluidState = state.getFluidState();
            if (!fluidState.isStill()) {
                return BlockMaterials.none(); // generated by a source; the runtime verifies its actual feed
            }
            Item bucket = fluidState.getFluid().getBucketItem();
            if (bucket == Items.AIR) {
                return BlockMaterials.manual("no bucket item for " + blockId);
            }
            items.add(new ItemNeed(bucket, 1));
        } else {
            return BlockMaterials.manual("no item form for " + blockId + " (fire, portal, plant body part, cauldron contents...)");
        }

        // ---- water inside the block (waterlogged stairs, slabs, trapdoors, ...): Stage 5 builds it - the block is placed dry, then a water
        // bucket is used on it (FollowUp.Kind.FILL_WATER), so a bucket is counted like any other needed item.
        if (state.contains(Properties.WATERLOGGED) && state.get(Properties.WATERLOGGED)) {
            items.add(new ItemNeed(Items.WATER_BUCKET, 1));
        } else if (block instanceof net.minecraft.block.KelpBlock || block instanceof net.minecraft.block.KelpPlantBlock
            || block instanceof net.minecraft.block.SeagrassBlock || block instanceof net.minecraft.block.TallSeagrassBlock) {
            // Yarn KelpBlock/SeagrassBlock.getPlacementState: the cell must hold
            // full water before the plant item is used. This bucket is preparation.
            items.add(new ItemNeed(Items.WATER_BUCKET, 1));
        }
        return BlockMaterials.of(items);
    }

    /** The body of a kelp column is made with the same item as its growing tip. */
    public static Item blockItemForState(BlockState state) {
        // Yarn 1.21.1 AbstractPlantBlock.getPickStack uses getStem();
        // KelpPlantBlock.getStem returns Blocks.KELP, while asItem() is AIR.
        return state.isOf(Blocks.KELP_PLANT) ? Items.KELP : state.getBlock().asItem();
    }

    /** The plan separates pouring a plant's water from using its item; count it once. */
    public static BlockMaterials forStep(BlockState state, com.smartbuilder.planner.Plan.StepType type) {
        if (type == com.smartbuilder.planner.Plan.StepType.WATERLOG) return BlockMaterials.of(Items.WATER_BUCKET, 1);
        if (type == com.smartbuilder.planner.Plan.StepType.PLACE_DRY)
            return forState(state.contains(Properties.WATERLOGGED) ? state.with(Properties.WATERLOGGED, false) : state);
        if (type == com.smartbuilder.planner.Plan.StepType.PREPARE_WATER) return BlockMaterials.of(Items.WATER_BUCKET, 1);
        BlockMaterials all = forState(state);
        var need = com.smartbuilder.export.BlockRulesMapper.rulesFor(state).traits().waterNeed();
        if (type == com.smartbuilder.planner.Plan.StepType.PLACE
            && (need == com.smartbuilder.planner.WaterNeed.FULL_CELL || need == com.smartbuilder.planner.WaterNeed.SOURCE))
            return BlockMaterials.of(all.items().stream().filter(n -> n.item() != Items.WATER_BUCKET).toList());
        return all;
    }

    /** How many of the block's item this state uses (double slab 2, 3 candles 3, ...). */
    private static int ownItemCount(BlockState state, Block block) {
        if (block instanceof SlabBlock && state.get(SlabBlock.TYPE) == SlabType.DOUBLE) {
            return 2;
        }
        for (Property<?> property : state.getProperties()) {
            if (property instanceof IntProperty intProperty && COUNT_PROPERTIES.contains(property.getName())) {
                return state.get(intProperty);
            }
        }
        return 1;
    }
}
