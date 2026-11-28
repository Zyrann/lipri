package com.smartbuilder.ui;

import com.smartbuilder.McBootstrap;
import com.smartbuilder.filter.FilterRules;
import com.smartbuilder.schematic.TargetBlock;
import com.smartbuilder.schematic.TargetSet;
import net.minecraft.block.Blocks;
import net.minecraft.util.math.BlockPos;
import org.junit.jupiter.api.Test;
import java.util.List;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.assertEquals;

class ReplacementPreviewTest {
    @Test void ignoresAndExistingReplacementsDoNotInflateThePreview() {
        McBootstrap.init();
        var raw = new TargetSet(List.of(new TargetBlock(BlockPos.ORIGIN,Blocks.STONE.getDefaultState())),
            BlockPos.ORIGIN,BlockPos.ORIGIN,List.of(),1,0,false,false);
        var rules = new FilterRules();
        var swap = Map.of("minecraft:stone","minecraft:glass");
        assertEquals(1,ReplacementPreview.changed(raw,rules,swap,false));
        rules.putReplacement("stone","glass");
        assertEquals(0,ReplacementPreview.changed(raw,rules,swap,false));
        rules.addIgnoredBlock("stone");
        assertEquals(0,ReplacementPreview.changed(raw,rules,swap,false));
    }
}
