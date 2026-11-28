package com.smartbuilder.planner.validate;

import com.smartbuilder.McBootstrap;
import com.smartbuilder.export.BlockRulesMapper;
import com.smartbuilder.planner.*;
import net.minecraft.block.Blocks;
import net.minecraft.block.enums.BlockHalf;
import net.minecraft.state.property.Properties;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class CrouchPassageTest {
    @Test void independentlySweepsTheNativeTwoPlateExitAtCrouchingHeight() {
        McBootstrap.init();
        var bottom = Blocks.OAK_TRAPDOOR.getDefaultState();
        var terrain = new MapWorldView();
        terrain.put(new Pos(105, -41, 6008), 1, BlockRulesMapper.rulesFor(Blocks.SOUL_SAND.getDefaultState()));
        terrain.put(new Pos(104, -41, 6008), 1, BlockRules.solid());
        terrain.put(new Pos(104, -40, 6008), 2, BlockRulesMapper.rulesFor(bottom));
        terrain.put(new Pos(104, -39, 6008), 3,
            BlockRulesMapper.rulesFor(bottom.with(Properties.BLOCK_HALF, BlockHalf.TOP)));
        var world = new VWorld(102, -43, 6007, 107, -35, 6009, terrain);
        var motion = new Motion(world, 3);
        double feet = -40 + 3.0 / 16;
        assertTrue(motion.collides(104.5, feet, 6008.5));
        assertFalse(motion.collides(104.5, feet, 6008.5, true));
        assertTrue(motion.edge(105, -41, 6008, 104, -40, 6008));
        assertTrue(motion.edge(104, -40, 6008, 105, -41, 6008));
        world.set(104, -39, 6008, 4, BlockRules.solid(), false);
        assertFalse(motion.standOk(104, -40, 6008));
    }
}
