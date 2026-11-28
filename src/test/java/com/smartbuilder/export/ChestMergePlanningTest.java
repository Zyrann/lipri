package com.smartbuilder.export;

import com.smartbuilder.McBootstrap;
import com.smartbuilder.planner.*;
import com.smartbuilder.planner.Placer.Option;
import com.smartbuilder.planner.io.PlanInputFile;
import net.minecraft.block.Blocks;
import net.minecraft.block.enums.ChestType;
import net.minecraft.state.property.Properties;
import net.minecraft.util.math.Direction;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class ChestMergePlanningTest {
    @BeforeAll static void boot() { McBootstrap.init(); }

    private static BlockRules chest(ChestType type) {
        return BlockRulesMapper.rulesFor(Blocks.CHEST.getDefaultState()
            .with(Properties.HORIZONTAL_FACING, Direction.NORTH).with(Properties.CHEST_TYPE, type));
    }

    @Test void theSecondHalfCannotUseTheCrafterAboveItWhileSneaking() {
        // Slime step 273: the low eye can click the crafter, but cannot see the
        // existing half's side above the intervening hoppers. Vanilla would make
        // a SINGLE chest from the crafter click, not the intended LEFT half.
        Grid grid = new Grid(-4, -4, -4, 4, 4, 4);
        grid.fill(grid.idx(-1, -3, -1), 1, BlockRules.solid());
        grid.fill(grid.idx(1, 0, 0), 2, chest(ChestType.SINGLE));
        grid.fill(grid.idx(0, 1, 0), 3, BlockRules.solid().withInteractive(true));
        grid.fill(grid.idx(0, -1, -1), 4, BlockRulesMapper.rulesFor(Blocks.HOPPER.getDefaultState()));
        grid.fill(grid.idx(0, -1, 0), 4, BlockRulesMapper.rulesFor(Blocks.HOPPER.getDefaultState()));
        Walk walk = new Walk(grid, 3);
        Reach reach = new Reach(walk, grid.size);
        int stand = grid.idx(-1, -3, -1), target = grid.idx(0, 0, 0);
        reach.recompute(stand);
        Placer placer = new Placer(grid, walk, reach, PlannerConfig.defaults().effectiveReach());
        BlockRules wanted = chest(ChestType.LEFT);
        assertNotNull(placer.find(target, wanted.withTraits(wanted.traits().withChest(null)), stand, false, null, stand, true),
            "the old yaw-only model promised the failing click");
        assertNull(placer.find(target, wanted, stand, false, null, stand, true));

        grid.set(grid.idx(-1, -2, -1), 5, BlockRules.solid());
        stand = grid.idx(-1, -2, -1);
        reach.recompute(stand);
        Option click = placer.find(target, wanted, stand, false, null, stand, true);
        assertNotNull(click, "one higher scaffold stand exposes the actual merge face");
        assertEquals(grid.idx(1, 0, 0), click.neighbor());
        assertTrue(click.sneak());
    }

    @Test void chestMergeMetadataSurvivesAnExportRoundTrip() {
        BlockRules rules = chest(ChestType.LEFT);
        var input = new PlanInputFile.Data("chest", new Pos(-1, -2, -1), List.of("minecraft:air", "minecraft:chest"),
            List.of(BlockRules.AIR, rules), new int[]{0, 0, 0, 1, 1}, new int[0]);
        var read = PlanInputFile.read(PlanInputFile.write(input));
        assertEquals(new ChestPlacement(Face.NORTH, Face.EAST, false), read.rules().get(1).traits().chest());
    }
}
