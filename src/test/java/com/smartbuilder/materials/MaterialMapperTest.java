package com.smartbuilder.materials;

import com.smartbuilder.McBootstrap;
import com.smartbuilder.materials.BlockMaterials.ItemNeed;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.block.FluidBlock;
import net.minecraft.block.LeveledCauldronBlock;
import net.minecraft.block.SlabBlock;
import net.minecraft.block.enums.BedPart;
import net.minecraft.block.enums.DoubleBlockHalf;
import net.minecraft.block.enums.SlabType;
import net.minecraft.item.Item;
import net.minecraft.item.Items;
import net.minecraft.state.property.Properties;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MaterialMapperTest {
    @BeforeAll
    static void boot() {
        McBootstrap.init();
    }

    private static void assertNeeds(BlockState state, Item item, int count) {
        BlockMaterials m = MaterialMapper.forState(state);
        assertFalse(m.needsManual(), () -> state + " should not need manual: " + m.manualReason());
        assertEquals(1, m.items().size(), () -> state + " items: " + m.items());
        ItemNeed need = m.items().get(0);
        assertEquals(item, need.item(), state.toString());
        assertEquals(count, need.count(), state.toString());
    }

    private static void assertNoItem(BlockState state) {
        BlockMaterials m = MaterialMapper.forState(state);
        assertFalse(m.needsManual(), state + " should not need manual: " + m.manualReason());
        assertTrue(m.items().isEmpty(), state + " should need no item, got " + m.items());
    }

    private static void assertManual(BlockState state) {
        assertTrue(MaterialMapper.forState(state).needsManual(), state + " should need manual");
    }

    @Test
    void plainBlockIsOneItem() {
        assertNeeds(Blocks.STONE.getDefaultState(), Items.STONE, 1);
        assertNeeds(Blocks.CHEST.getDefaultState(), Items.CHEST, 1);
    }

    @Test
    void slabs() {
        BlockState bottom = Blocks.OAK_SLAB.getDefaultState().with(SlabBlock.TYPE, SlabType.BOTTOM);
        BlockState top = Blocks.OAK_SLAB.getDefaultState().with(SlabBlock.TYPE, SlabType.TOP);
        BlockState twin = Blocks.OAK_SLAB.getDefaultState().with(SlabBlock.TYPE, SlabType.DOUBLE);
        assertNeeds(bottom, Items.OAK_SLAB, 1);
        assertNeeds(top, Items.OAK_SLAB, 1);
        assertNeeds(twin, Items.OAK_SLAB, 2); // a double slab is TWO slabs
    }

    @Test
    void redstoneWireIsRedstoneDust() {
        assertNeeds(Blocks.REDSTONE_WIRE.getDefaultState(), Items.REDSTONE, 1);
    }

    @Test
    void wallTorchesAreTorchItems() {
        assertNeeds(Blocks.WALL_TORCH.getDefaultState(), Items.TORCH, 1);
        assertNeeds(Blocks.REDSTONE_WALL_TORCH.getDefaultState(), Items.REDSTONE_TORCH, 1);
        assertNeeds(Blocks.SOUL_WALL_TORCH.getDefaultState(), Items.SOUL_TORCH, 1);
    }

    @Test
    void waterAndLavaSourcesNeedBuckets() {
        assertNeeds(Blocks.WATER.getDefaultState(), Items.WATER_BUCKET, 1);
        assertNeeds(Blocks.LAVA.getDefaultState(), Items.LAVA_BUCKET, 1);
        assertNeeds(Blocks.BUBBLE_COLUMN.getDefaultState(), Items.WATER_BUCKET, 1);
    }

    @Test
    void flowingCellsCostNothingBecauseTheyAreGeneratedBySources() {
        assertNoItem(Blocks.WATER.getDefaultState().with(FluidBlock.LEVEL, 3));
        assertNoItem(Blocks.LAVA.getDefaultState().with(FluidBlock.LEVEL, 2));
    }

    @Test
    void waterloggedBlockNeedsABucketTooAndItIsBuilt() {
        // Stage 5: the block is placed dry, then a water bucket follow-up fills it (FollowUp.Kind.FILL_WATER) - no later-stage exception any more.
        BlockState stairs = Blocks.OAK_STAIRS.getDefaultState().with(Properties.WATERLOGGED, true);
        BlockMaterials m = MaterialMapper.forState(stairs);
        assertFalse(m.needsManual());
        assertEquals(List.of(new ItemNeed(Items.OAK_STAIRS, 1), new ItemNeed(Items.WATER_BUCKET, 1)), m.items());
        assertNull(m.laterStage());
        // and a dry one has nothing outstanding
        assertNeeds(Blocks.OAK_STAIRS.getDefaultState().with(Properties.WATERLOGGED, false), Items.OAK_STAIRS, 1);
        assertNull(MaterialMapper.forState(Blocks.OAK_STAIRS.getDefaultState().with(Properties.WATERLOGGED, false)).laterStage());
    }

    @Test
    void creativeOnlyBlocksAreManual() {
        assertManual(Blocks.LIGHT.getDefaultState());
        assertManual(Blocks.BARRIER.getDefaultState());
    }

    @Test
    void everyIllegalBlockIsManualWithItsReasonAndFarmlandIsNotIllegal() {
        for (String id : com.smartbuilder.filter.IllegalBlocks.ids()) {
            if (id.equals(com.smartbuilder.filter.IllegalBlocks.PISTON_HEAD)) continue; // the head of a real piston costs nothing (its piston counts)
            net.minecraft.block.Block b = net.minecraft.registry.Registries.BLOCK.get(net.minecraft.util.Identifier.of(id));
            BlockMaterials m = MaterialMapper.forState(b.getDefaultState());
            assertTrue(m.needsManual(), id + " should be manual");
            assertTrue(m.manualReason().contains("illegal in survival"), id + ": " + m.manualReason());
        }
        // survival CAN make these (a hoe / a shovel): manual for now, but never "illegal"
        for (net.minecraft.block.Block b : List.of(Blocks.FARMLAND, Blocks.DIRT_PATH)) {
            BlockMaterials m = MaterialMapper.forState(b.getDefaultState());
            assertTrue(m.needsManual() && m.manualReason().contains("hoe / shovel") && !m.manualReason().contains("illegal"), m.manualReason());
        }
    }

    @Test
    void twoHalfBlocksCountOnce() {
        assertNeeds(Blocks.OAK_DOOR.getDefaultState().with(Properties.DOUBLE_BLOCK_HALF, DoubleBlockHalf.LOWER), Items.OAK_DOOR, 1);
        assertNoItem(Blocks.OAK_DOOR.getDefaultState().with(Properties.DOUBLE_BLOCK_HALF, DoubleBlockHalf.UPPER));
        assertNeeds(Blocks.TALL_GRASS.getDefaultState().with(Properties.DOUBLE_BLOCK_HALF, DoubleBlockHalf.LOWER), Items.TALL_GRASS, 1);
        assertNoItem(Blocks.TALL_GRASS.getDefaultState().with(Properties.DOUBLE_BLOCK_HALF, DoubleBlockHalf.UPPER));
        assertNeeds(Blocks.RED_BED.getDefaultState().with(Properties.BED_PART, BedPart.FOOT), Items.RED_BED, 1);
        assertNoItem(Blocks.RED_BED.getDefaultState().with(Properties.BED_PART, BedPart.HEAD));
    }

    @Test
    void countedByProperty() {
        assertNeeds(Blocks.CANDLE.getDefaultState().with(Properties.CANDLES, 3), Items.CANDLE, 3);
        // (a sea pickle is waterlogged by default, which would add a water bucket; dry it for this check)
        assertNeeds(Blocks.SEA_PICKLE.getDefaultState().with(Properties.PICKLES, 2).with(Properties.WATERLOGGED, false), Items.SEA_PICKLE, 2);
        assertNeeds(Blocks.SNOW.getDefaultState().with(Properties.LAYERS, 5), Items.SNOW, 5);
        assertNeeds(Blocks.TURTLE_EGG.getDefaultState().with(Properties.EGGS, 4), Items.TURTLE_EGG, 4);
        assertNeeds(Blocks.PINK_PETALS.getDefaultState().with(Properties.FLOWER_AMOUNT, 3), Items.PINK_PETALS, 3);
    }

    @Test
    void pistons() {
        assertNeeds(Blocks.PISTON.getDefaultState(), Items.PISTON, 1);
        assertNeeds(Blocks.STICKY_PISTON.getDefaultState(), Items.STICKY_PISTON, 1);
        assertNoItem(Blocks.PISTON_HEAD.getDefaultState()); // part of an extended piston
        assertManual(Blocks.MOVING_PISTON.getDefaultState());
    }

    @Test
    void thingsWithoutAnItemAreManual() {
        assertManual(Blocks.FIRE.getDefaultState());
        assertManual(Blocks.NETHER_PORTAL.getDefaultState());
        var kelp = MaterialMapper.forState(Blocks.KELP_PLANT.getDefaultState());
        assertEquals(2, kelp.items().size());
        assertTrue(kelp.items().stream().anyMatch(n -> n.item() == Items.KELP && n.count() == 1));
        assertTrue(kelp.items().stream().anyMatch(n -> n.item() == Items.WATER_BUCKET && n.count() == 1));
    }

    @Test
    void cauldronsNeedTheirBucketToo() {
        assertNeeds(Blocks.CAULDRON.getDefaultState(), Items.CAULDRON, 1);

        BlockMaterials lava = MaterialMapper.forState(Blocks.LAVA_CAULDRON.getDefaultState());
        assertEquals(List.of(new ItemNeed(Items.CAULDRON, 1), new ItemNeed(Items.LAVA_BUCKET, 1)), lava.items());

        BlockMaterials full = MaterialMapper.forState(Blocks.WATER_CAULDRON.getDefaultState().with(LeveledCauldronBlock.LEVEL, 3));
        assertEquals(List.of(new ItemNeed(Items.CAULDRON, 1), new ItemNeed(Items.WATER_BUCKET, 1)), full.items());

        // a bucket only makes a full cauldron; partial levels cannot be placed directly
        assertManual(Blocks.WATER_CAULDRON.getDefaultState().with(LeveledCauldronBlock.LEVEL, 1));
    }

    @Test
    void redstoneComponents() {
        assertNeeds(Blocks.REPEATER.getDefaultState(), Items.REPEATER, 1);
        assertNeeds(Blocks.COMPARATOR.getDefaultState(), Items.COMPARATOR, 1);
        assertNeeds(Blocks.OBSERVER.getDefaultState(), Items.OBSERVER, 1);
        assertNeeds(Blocks.HOPPER.getDefaultState(), Items.HOPPER, 1);
        assertNeeds(Blocks.TRIPWIRE.getDefaultState(), Items.STRING, 1); // tripwire block is placed with string
    }
}
