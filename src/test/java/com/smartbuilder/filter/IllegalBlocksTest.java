package com.smartbuilder.filter;

import com.smartbuilder.McBootstrap;
import com.smartbuilder.schematic.PlacementInfo;
import com.smartbuilder.schematic.TargetBlock;
import com.smartbuilder.schematic.TargetSet;
import net.minecraft.block.Block;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.block.InfestedBlock;
import net.minecraft.registry.Registries;
import net.minecraft.state.property.Properties;
import net.minecraft.util.BlockMirror;
import net.minecraft.util.BlockRotation;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The built-in list of blocks survival cannot make (Stage 5): what is on it, what is deliberately NOT on it, and what the filter does with it.
 */
class IllegalBlocksTest {
    private static final BlockPos ORIGIN = new BlockPos(0, -60, 0);

    @BeforeAll
    static void boot() {
        McBootstrap.init();
    }

    @Test
    void everyBlockTheTaskNamesIsOnTheList() {
        for (String id : List.of("light", "barrier", "structure_void", "structure_block", "jigsaw", "command_block", "chain_command_block",
            "repeating_command_block", "bedrock", "end_portal_frame", "reinforced_deepslate", "spawner", "trial_spawner", "vault", "budding_amethyst",
            "petrified_oak_slab", "moving_piston", "piston_head", "end_portal", "end_gateway", "frosted_ice")) {
            assertTrue(IllegalBlocks.isIllegal("minecraft:" + id), id + " must be on the list");
            assertTrue(IllegalBlocks.isIllegal(id), "ids without the namespace work too: " + id);
        }
    }

    @Test
    void everyInfestedBlockOfTheGameIsOnTheList() {
        int found = 0;
        for (Block b : Registries.BLOCK) {
            if (b instanceof InfestedBlock) {
                found++;
                assertTrue(IllegalBlocks.isIllegal(Registries.BLOCK.getId(b).toString()), Registries.BLOCK.getId(b) + " is an infested block");
            }
        }
        assertEquals(7, found, "1.21.1 has seven infested blocks; a new one must be looked at");
    }

    @Test
    void everyEntryIsARealBlockWithAReason() {
        for (Map.Entry<String, String> e : IllegalBlocks.all().entrySet()) {
            Identifier id = Identifier.tryParse(e.getKey());
            assertNotNull(id, e.getKey());
            assertTrue(Registries.BLOCK.containsId(id), e.getKey() + " does not exist in 1.21.1");
            assertFalse(e.getValue().isBlank(), e.getKey() + " needs a reason");
        }
    }

    @Test
    void whatSurvivalCanMakeByAnActionIsNotOnTheList() {
        for (String id : List.of("fire", "soul_fire", "nether_portal", "farmland", "dirt_path", "water", "lava", "cauldron", "water_cauldron", "lava_cauldron",
            "powder_snow_cauldron", "stone", "piston", "sticky_piston", "observer", "hopper", "redstone_wire", "tnt", "sculk_sensor", "ender_chest")) {
            assertFalse(IllegalBlocks.isIllegal(id), id + " can be made in survival: it has its own rule");
        }
    }

    // ---------------------------------------------------------------------------------------------------- the filter

    private static TargetSet set(Map<BlockPos, BlockState> blocks) {
        List<TargetBlock> list = new ArrayList<>();
        for (Map.Entry<BlockPos, BlockState> e : blocks.entrySet()) list.add(new TargetBlock(ORIGIN.add(e.getKey()), e.getValue()));
        PlacementInfo p = new PlacementInfo("x", "x.litematic", ORIGIN, BlockRotation.NONE, BlockMirror.NONE, 1, 1, true);
        return new TargetSet(list, ORIGIN, ORIGIN.add(9, 9, 9), List.of(p), 1, 0, false, false);
    }

    private static Map<BlockPos, BlockState> sample() {
        Map<BlockPos, BlockState> m = new java.util.LinkedHashMap<>();
        m.put(new BlockPos(0, 0, 0), Blocks.STONE.getDefaultState());
        m.put(new BlockPos(1, 0, 0), Blocks.LIGHT.getDefaultState());
        m.put(new BlockPos(2, 0, 0), Blocks.BARRIER.getDefaultState());
        m.put(new BlockPos(3, 0, 0), Blocks.BARRIER.getDefaultState());
        m.put(new BlockPos(4, 0, 0), Blocks.BEDROCK.getDefaultState());
        m.put(new BlockPos(5, 0, 0), Blocks.FARMLAND.getDefaultState()); // survival can make it: not illegal
        return m;
    }

    @Test
    void theFilterIgnoresIllegalBlocksAndSaysHowMany() {
        FilterApplier.Applied a = FilterApplier.apply(set(sample()), new FilterRules(), ORIGIN, Map.of(), true);
        assertEquals(4, a.ignored());
        assertEquals(4, a.illegalCount());
        assertEquals(2, a.targets().size(), "stone and farmland stay");
        assertEquals(1, a.lines().size());
        String line = a.lines().get(0);
        assertTrue(line.startsWith("ignored: illegal in survival (4):"), line);
        assertTrue(line.contains("barrier x2") && line.contains("light x1") && line.contains("bedrock x1"), line);
        assertEquals(Map.of("minecraft:light", 1, "minecraft:barrier", 2, "minecraft:bedrock", 1), a.illegal());
    }

    @Test
    void theirCellsAreRememberedSoNothingClearsThemAndTheyAreNeverCounted() {
        FilterApplier.Applied a = FilterApplier.apply(set(sample()), new FilterRules(), ORIGIN, Map.of(), true);
        Set<BlockPos> cells = a.targets().ignoredCells();
        assertEquals(4, cells.size());
        assertTrue(cells.contains(ORIGIN.add(1, 0, 0)) && cells.contains(ORIGIN.add(4, 0, 0)));
        assertEquals(cells, a.targets().illegalCells());
        assertFalse(cells.contains(ORIGIN.add(5, 0, 0)));
    }

    @Test
    void switchedOffTheyAreTargetsAgain() {
        TargetSet in = set(sample());
        FilterApplier.Applied a = FilterApplier.apply(in, new FilterRules(), ORIGIN, Map.of(), false);
        assertSame(in, a.targets());
        assertEquals(0, a.ignored());
    }

    @Test
    void anIgnoreRuleOfThePlayerIsNotCountedAsIllegalToo() {
        FilterRules r = new FilterRules();
        r.addIgnoredBlock("barrier");
        FilterApplier.Applied a = FilterApplier.apply(set(sample()), r, ORIGIN, Map.of(), true);
        assertEquals(4, a.ignored());
        assertEquals(2, a.illegalCount(), "the two barriers were the player's own rule; only light and bedrock are illegal");
        assertEquals(2, a.targets().size());
        assertEquals(0, a.targets().illegalCells().stream().filter(p -> p.equals(ORIGIN.add(2, 0, 0))).count());
    }

    @Test
    void theHeadOfARealPistonIsKeptButAnOrphanHeadIsIgnored() {
        Map<BlockPos, BlockState> m = new java.util.LinkedHashMap<>();
        BlockState piston = Blocks.PISTON.getDefaultState().with(Properties.FACING, Direction.EAST).with(Properties.EXTENDED, true);
        BlockState head = Blocks.PISTON_HEAD.getDefaultState().with(Properties.FACING, Direction.EAST);
        m.put(new BlockPos(0, 0, 0), piston);
        m.put(new BlockPos(1, 0, 0), head);                 // its head: the piston creates it
        m.put(new BlockPos(5, 0, 0), head);                 // nothing behind it
        m.put(new BlockPos(7, 0, 0), head.with(Properties.FACING, Direction.NORTH)); // a piston behind it, but facing another way
        m.put(new BlockPos(7, 0, 1), Blocks.PISTON.getDefaultState().with(Properties.FACING, Direction.EAST).with(Properties.EXTENDED, true));
        FilterApplier.Applied a = FilterApplier.apply(set(m), new FilterRules(), ORIGIN, Map.of(), true);
        assertEquals(2, a.illegalCount(), a.lines().toString());
        List<BlockPos> kept = a.targets().blocks().stream().map(TargetBlock::pos).toList();
        assertTrue(kept.contains(ORIGIN.add(1, 0, 0)), "the head of a real piston is not illegal");
        assertFalse(kept.contains(ORIGIN.add(5, 0, 0)));
        assertFalse(kept.contains(ORIGIN.add(7, 0, 0)));
    }
}
