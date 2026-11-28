package com.smartbuilder.filter;

import com.smartbuilder.McBootstrap;
import com.smartbuilder.schematic.PlacementInfo;
import com.smartbuilder.schematic.TargetBlock;
import com.smartbuilder.schematic.TargetSet;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.state.property.Properties;
import net.minecraft.util.BlockMirror;
import net.minecraft.util.BlockRotation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The filters applied to a schematic: ignore (a type, a cell), replace (with the property mapping), the counts and the lines. */
class FilterApplierTest {
    private static final BlockPos ORIGIN = new BlockPos(100, -60, 200);

    @BeforeAll
    static void boot() {
        McBootstrap.init();
    }

    /** A schematic whose blocks are given relative to ORIGIN. */
    private static TargetSet set(Map<BlockPos, BlockState> blocks) {
        List<TargetBlock> list = new ArrayList<>();
        for (Map.Entry<BlockPos, BlockState> e : blocks.entrySet()) list.add(new TargetBlock(ORIGIN.add(e.getKey()), e.getValue()));
        BlockPos min = null, max = null;
        for (TargetBlock t : list) {
            BlockPos p = t.pos();
            min = min == null ? p : new BlockPos(Math.min(min.getX(), p.getX()), Math.min(min.getY(), p.getY()), Math.min(min.getZ(), p.getZ()));
            max = max == null ? p : new BlockPos(Math.max(max.getX(), p.getX()), Math.max(max.getY(), p.getY()), Math.max(max.getZ(), p.getZ()));
        }
        PlacementInfo p = new PlacementInfo("farm", "farm.litematic", ORIGIN, BlockRotation.NONE, BlockMirror.NONE, 1, 1, true);
        return new TargetSet(list, min, max, List.of(p), 1, 0, false, false);
    }

    private static TargetSet farm() {
        Map<BlockPos, BlockState> m = new LinkedHashMap<>();
        m.put(new BlockPos(0, 0, 0), Blocks.COBBLESTONE.getDefaultState());
        m.put(new BlockPos(1, 0, 0), Blocks.COBBLESTONE.getDefaultState());
        m.put(new BlockPos(2, 0, 0), Blocks.STONE.getDefaultState());
        m.put(new BlockPos(0, 1, 0), Blocks.BAMBOO.getDefaultState());
        m.put(new BlockPos(0, 2, 0), Blocks.BAMBOO.getDefaultState());
        m.put(new BlockPos(1, 1, 0), Blocks.OAK_STAIRS.getDefaultState().with(Properties.HORIZONTAL_FACING, Direction.EAST));
        m.put(new BlockPos(5, 5, 5), Blocks.HOPPER.getDefaultState());
        return set(m);
    }

    private static BlockState at(TargetSet s, int x, int y, int z) {
        for (TargetBlock t : s.blocks()) if (t.pos().equals(ORIGIN.add(x, y, z))) return t.state();
        return null;
    }

    @Test
    void noRulesChangeNothingAndSayNothing() {
        TargetSet in = farm();
        FilterApplier.Applied a = FilterApplier.apply(in, new FilterRules(), ORIGIN, Map.of());
        assertSame(in, a.targets());
        assertTrue(a.lines().isEmpty());
    }

    @Test
    void ignoringABlockTypeRemovesEveryBlockOfIt() {
        FilterRules r = new FilterRules();
        r.addIgnoredBlock("bamboo");
        FilterApplier.Applied a = FilterApplier.apply(farm(), r, ORIGIN, Map.of());
        assertEquals(2, a.ignored());
        assertEquals(5, a.targets().size());
        assertNull(at(a.targets(), 0, 1, 0));
        assertNull(at(a.targets(), 0, 2, 0));
        assertEquals(1, a.lines().size());
        assertTrue(a.lines().get(0).contains("minecraft:bamboo") && a.lines().get(0).contains("2 block"), a.lines().toString());
    }

    @Test
    void ignoringOneCellRemovesOnlyThatBlock() {
        FilterRules r = new FilterRules();
        r.addIgnoredCell(1, 1, 0); // the stairs
        FilterApplier.Applied a = FilterApplier.apply(farm(), r, ORIGIN, Map.of());
        assertEquals(1, a.ignored());
        assertNull(at(a.targets(), 1, 1, 0));
        assertEquals(6, a.targets().size());
        assertTrue(a.lines().get(0).contains("1,1,0") && a.lines().get(0).contains("oak_stairs"), a.lines().toString());
        // a cell where nothing is: said, changes nothing
        FilterRules r2 = new FilterRules();
        r2.addIgnoredCell(9, 9, 9);
        FilterApplier.Applied b = FilterApplier.apply(farm(), r2, ORIGIN, Map.of());
        assertEquals(0, b.ignored());
        assertTrue(b.lines().get(0).contains("no block of the schematic is there"), b.lines().toString());
    }

    @Test
    void replacingKeepsThePropertiesAndCountsTheBlocks() {
        FilterRules r = new FilterRules();
        r.putReplacement("cobblestone", "stone");
        r.putReplacement("oak_stairs", "cobblestone_stairs");
        FilterApplier.Applied a = FilterApplier.apply(farm(), r, ORIGIN, Map.of());
        assertEquals(3, a.replaced());
        assertSame(Blocks.STONE.getDefaultState(), at(a.targets(), 0, 0, 0));
        assertSame(Blocks.STONE.getDefaultState(), at(a.targets(), 1, 0, 0));
        BlockState stairs = at(a.targets(), 1, 1, 0);
        assertSame(Blocks.COBBLESTONE_STAIRS, stairs.getBlock());
        assertEquals(Direction.EAST, stairs.get(Properties.HORIZONTAL_FACING));
        assertEquals(7, a.targets().size(), "nothing is removed by a replacement");
        assertEquals(2, a.lines().size());
        assertTrue(a.lines().get(0).contains("2 block") || a.lines().get(1).contains("2 block"), a.lines().toString());
    }

    @Test
    void ignoringWinsOverReplacingAndReplacementsAreNotChained() {
        FilterRules r = new FilterRules();
        r.addIgnoredBlock("cobblestone");
        r.putReplacement("cobblestone", "stone");
        r.putReplacement("stone", "glass");
        FilterApplier.Applied a = FilterApplier.apply(farm(), r, ORIGIN, Map.of());
        assertEquals(2, a.ignored());
        assertNull(at(a.targets(), 0, 0, 0));
        assertSame(Blocks.GLASS.getDefaultState(), at(a.targets(), 2, 0, 0), "the original stone became glass; the cobblestone was not turned into stone and then glass");
        assertTrue(a.lines().stream().anyMatch(l -> l.contains("ignoring wins")), a.lines().toString());
    }

    @Test
    void theBoxOfTheFilteredSetIsRecomputed() {
        FilterRules r = new FilterRules();
        r.addIgnoredBlock("hopper"); // the far block at 5,5,5
        FilterApplier.Applied a = FilterApplier.apply(farm(), r, ORIGIN, Map.of());
        assertEquals(ORIGIN.add(2, 2, 0), a.targets().max());
        assertEquals(ORIGIN, a.targets().min());
        assertFalse(a.targets().isEmpty());
    }

    @Test
    void theSourceOfARuleIsShownInTheLine() {
        FilterRules r = new FilterRules();
        r.addIgnoredBlock("bamboo");
        FilterApplier.Applied a = FilterApplier.apply(farm(), r, ORIGIN, Map.of("ignore:minecraft:bamboo", "all schematics"));
        assertTrue(a.lines().get(0).endsWith("[all schematics]"), a.lines().toString());
    }
    @Test
    void selectionAndCategoryUseTheSameIgnorePipelineAndOriginalCoordinates() {
        FilterRules r=new FilterRules(); r.toggleCategory("Plants"); r.selection(new int[]{0,0,0,1,2,0});
        r.putReplacement("oak_stairs","spruce_stairs");
        var a=FilterApplier.apply(farm(),r,ORIGIN,Map.of());
        assertEquals(3,a.targets().size()); assertEquals(4,a.ignored());
        assertEquals(Direction.EAST,at(a.targets(),1,1,0).get(Properties.HORIZONTAL_FACING));
        assertEquals(Blocks.SPRUCE_STAIRS,at(a.targets(),1,1,0).getBlock());
        assertTrue(a.targets().ignoredCells().contains(ORIGIN.add(5,5,5)));
    }
}
