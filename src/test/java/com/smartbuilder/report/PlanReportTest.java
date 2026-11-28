package com.smartbuilder.report;

import com.smartbuilder.McBootstrap;
import com.smartbuilder.materials.MaterialReport;
import com.smartbuilder.materials.MaterialReport.Line;
import com.smartbuilder.materials.MaterialStock;
import com.smartbuilder.schematic.PlacementInfo;
import com.smartbuilder.schematic.TargetBlock;
import com.smartbuilder.schematic.TargetSet;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.block.SlabBlock;
import net.minecraft.block.enums.SlabType;
import net.minecraft.item.Items;
import net.minecraft.state.property.Properties;
import net.minecraft.util.BlockMirror;
import net.minecraft.util.BlockRotation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PlanReportTest {
    @TempDir
    Path tmp;

    @BeforeAll
    static void boot() {
        McBootstrap.init();
    }

    private static TargetSet sample(int unloadedChunks) {
        List<TargetBlock> blocks = List.of(
            new TargetBlock(new BlockPos(-45, -59, 197), Blocks.GRASS_BLOCK.getDefaultState()),
            new TargetBlock(new BlockPos(-44, -59, 197), Blocks.OAK_STAIRS.getDefaultState().with(Properties.HORIZONTAL_FACING, Direction.EAST)),
            new TargetBlock(new BlockPos(-44, -58, 197), Blocks.OAK_SLAB.getDefaultState().with(SlabBlock.TYPE, SlabType.DOUBLE)));
        PlacementInfo placement = new PlacementInfo("Iron farm", "iron.litematic", new BlockPos(-45, -60, 197),
            BlockRotation.NONE, BlockMirror.NONE, 1, 1, true);
        return new TargetSet(blocks, new BlockPos(-45, -59, 197), new BlockPos(-44, -58, 197), List.of(placement),
            4, unloadedChunks, false, false);
    }

    @Test
    void stateTextShowsBlockAndProperties() {
        BlockState stairs = Blocks.OAK_STAIRS.getDefaultState().with(Properties.HORIZONTAL_FACING, Direction.EAST);
        String text = PlanReport.stateText(stairs);
        assertTrue(text.startsWith("minecraft:oak_stairs["), text);
        assertTrue(text.contains("facing=east"), text);
        assertEquals("minecraft:stone", PlanReport.stateText(Blocks.STONE.getDefaultState()));
    }

    @Test
    void summaryHasTotalBoxAndPlacement() {
        List<String> lines = PlanReport.summary(sample(0), null);
        String all = String.join("\n", lines);
        assertTrue(all.contains("Target blocks (air ignored): 3"), all);
        assertTrue(all.contains("Bounding box: -45,-59,197 to -44,-58,197  (size 2 x 2 x 1)"), all);
        assertTrue(all.contains("\"Iron farm\" (iron.litematic) origin -45,-60,197 rotation NONE mirror NONE regions 1/1 [selected]"), all);
        assertFalse(all.contains("WARNING"), all);
    }

    @Test
    void summaryWarnsAboutUnloadedChunks() {
        String all = String.join("\n", PlanReport.summary(sample(2), null));
        assertTrue(all.contains("WARNING: 2 of 4 schematic chunks are NOT loaded"), all);
        assertTrue(all.contains("loadEntireSchematics"), all);
    }

    @Test
    void targetsFileListsEveryBlockSortedWithHeader() throws IOException {
        Path file = PlanReport.writeTargetsFile(tmp, sample(0));
        assertTrue(file.getFileName().toString().matches("targets-\\d{4}-\\d{2}-\\d{2}_\\d{2}-\\d{2}-\\d{2}(-\\d+)?\\.txt"), file.getFileName().toString());
        List<String> lines = Files.readAllLines(file);
        List<String> data = lines.stream().filter(l -> !l.startsWith("#")).toList();
        assertEquals(3, data.size());
        assertEquals("-45 -59 197 minecraft:grass_block[snowy=false]", data.get(0));
        assertTrue(data.get(1).startsWith("-44 -59 197 minecraft:oak_stairs["), data.get(1));
        assertTrue(data.get(2).startsWith("-44 -58 197 minecraft:oak_slab[type=double"), data.get(2));
        assertTrue(lines.stream().anyMatch(l -> l.startsWith("# target blocks (air ignored): 3")));
        assertTrue(lines.stream().anyMatch(l -> l.startsWith("# placement: \"Iron farm\"")));
    }

    @Test
    void materialsFileAndLinesForASmallSchematic() throws IOException {
        TargetSet targets = sample(0);
        MaterialReport report = MaterialReport.build(targets.blocks());
        assertEquals(1, report.needed().get(Items.GRASS_BLOCK));
        assertEquals(1, report.needed().get(Items.OAK_STAIRS));
        assertEquals(2, report.needed().get(Items.OAK_SLAB)); // double slab = 2

        // player has 1 slab only
        List<Line> lines = report.compare(item -> item == Items.OAK_SLAB ? 1 : 0);
        assertEquals(3, lines.size());
        assertTrue(lines.stream().allMatch(l -> l.missing() >= 1));
        Line slab = lines.stream().filter(l -> l.item() == Items.OAK_SLAB).findFirst().orElseThrow();
        assertEquals(2, slab.needed());
        assertEquals(1, slab.have());
        assertEquals(1, slab.missing());

        Path file = MaterialsText.writeMaterialsFile(tmp, report, lines);
        String text = Files.readString(file);
        assertTrue(text.contains("minecraft:oak_slab | "), text);
        assertTrue(text.contains("| 2 | 1 | 1"), text);
    }

    @Test
    void materialsFileIncludesCarriedScaffoldAndDistinguishesStockSources() throws IOException {
        MaterialReport report = MaterialReport.build(sample(0).blocks());
        var stock = new MaterialStock.Counts(Map.of(Items.DIRT, 1), Map.of(Items.DIRT, 3), Map.of(Items.DIRT, 2));
        var lines = report.compare(stock, Map.of(Items.DIRT, 6));
        var scaffold = lines.stream().filter(line -> line.item() == Items.DIRT).findFirst().orElseThrow();
        assertEquals(new Line(Items.DIRT, 6, 1, 3, 2), scaffold);
        Path file = MaterialsText.writeMaterialsFile(tmp, report, lines, List.of("Scaffold blocks: 6"));
        var text = Files.readAllLines(file);
        assertTrue(text.contains("# Scaffold blocks: 6"));
        assertTrue(text.stream().anyMatch(line -> line.startsWith("minecraft:dirt | ") && line.endsWith(" | 6 | 1 | 0 | 3 | 2")));
    }
}
