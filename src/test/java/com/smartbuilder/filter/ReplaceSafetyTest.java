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
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The warnings shown before a replacement is confirmed: redstone conduction, opacity, gravity, shape, a power source, an observer's view. */
class ReplaceSafetyTest {
    @BeforeAll
    static void boot() {
        McBootstrap.init();
    }

    private static TargetSet set(BlockPos[] pos, BlockState[] states) {
        List<TargetBlock> list = new ArrayList<>();
        for (int i = 0; i < pos.length; i++) list.add(new TargetBlock(pos[i], states[i]));
        PlacementInfo p = new PlacementInfo("t", "t.litematic", BlockPos.ORIGIN, BlockRotation.NONE, BlockMirror.NONE, 1, 1, true);
        return new TargetSet(list, BlockPos.ORIGIN, BlockPos.ORIGIN, List.of(p), 1, 0, false, false);
    }

    private static boolean has(ReplaceSafety.Report r, String... words) {
        return r.warnings().stream().anyMatch(w -> {
            for (String s : words) if (!w.contains(s)) return false;
            return true;
        });
    }

    @Test
    void cobblestoneToStoneChangesNothingThatMatters() {
        TargetSet t = set(new BlockPos[]{new BlockPos(0, 0, 0), new BlockPos(1, 0, 0)}, new BlockState[]{Blocks.COBBLESTONE.getDefaultState(), Blocks.COBBLESTONE.getDefaultState()});
        ReplaceSafety.Report r = ReplaceSafety.check(Blocks.COBBLESTONE, Blocks.STONE, t);
        assertEquals(2, r.affected());
        assertTrue(r.warnings().isEmpty(), r.warnings().toString());
    }

    @Test
    void solidToNotSolidWarnsAboutRedstonePower() {
        TargetSet t = set(new BlockPos[]{BlockPos.ORIGIN}, new BlockState[]{Blocks.COBBLESTONE.getDefaultState()});
        ReplaceSafety.Report r = ReplaceSafety.check(Blocks.COBBLESTONE, Blocks.OAK_SLAB, t);
        assertTrue(has(r, "solid", "redstone power"), r.warnings().toString());
        assertTrue(has(r, "collision shape"), r.warnings().toString());
    }

    @Test
    void opaqueToGlassWarnsAboutLight() {
        TargetSet t = set(new BlockPos[]{BlockPos.ORIGIN}, new BlockState[]{Blocks.STONE.getDefaultState()});
        ReplaceSafety.Report r = ReplaceSafety.check(Blocks.STONE, Blocks.GLASS, t);
        assertTrue(has(r, "opaque", "see-through"), r.warnings().toString());
    }

    @Test
    void gravityBlocksAreNamed() {
        TargetSet t = set(new BlockPos[]{BlockPos.ORIGIN}, new BlockState[]{Blocks.STONE.getDefaultState()});
        assertTrue(has(ReplaceSafety.check(Blocks.STONE, Blocks.SAND, t), "gravity"));
        TargetSet s = set(new BlockPos[]{BlockPos.ORIGIN}, new BlockState[]{Blocks.SAND.getDefaultState()});
        assertTrue(has(ReplaceSafety.check(Blocks.SAND, Blocks.STONE, s), "gravity"));
    }

    @Test
    void aPowerSourceOnEitherSideIsNamed() {
        TargetSet t = set(new BlockPos[]{BlockPos.ORIGIN}, new BlockState[]{Blocks.REDSTONE_BLOCK.getDefaultState()});
        assertTrue(has(ReplaceSafety.check(Blocks.REDSTONE_BLOCK, Blocks.STONE, t), "power source"));
    }

    @Test
    void aBlockAnObserverWatchesIsFlagged() {
        // an observer at 0,0,0 facing east watches 1,0,0; the hopper there is replaced by a dropper
        BlockPos[] pos = {new BlockPos(0, 0, 0), new BlockPos(1, 0, 0), new BlockPos(5, 0, 0)};
        BlockState[] st = {Blocks.OBSERVER.getDefaultState().with(Properties.FACING, Direction.EAST), Blocks.HOPPER.getDefaultState(), Blocks.HOPPER.getDefaultState()};
        ReplaceSafety.Report r = ReplaceSafety.check(Blocks.HOPPER, Blocks.DROPPER, set(pos, st));
        assertEquals(2, r.affected());
        assertTrue(has(r, "1 of these blocks", "watched by an observer"), r.warnings().toString());
    }

    @Test
    void aRuleForABlockThatIsNotThereSaysSo() {
        TargetSet t = set(new BlockPos[]{BlockPos.ORIGIN}, new BlockState[]{Blocks.STONE.getDefaultState()});
        ReplaceSafety.Report r = ReplaceSafety.check(Blocks.COBBLESTONE, Blocks.STONE, t);
        assertEquals(0, r.affected());
        assertTrue(has(r, "would change nothing"));
    }
}
