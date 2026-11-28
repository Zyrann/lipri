package com.smartbuilder.dev;

import com.smartbuilder.McBootstrap;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.util.math.BlockPos;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RemoteFixtureStockTest {
    @Test
    void theFundedRemoteFixtureFitsBothTheCommandReaderAndTheInventory() {
        McBootstrap.init();
        Map<Item, Integer> need = new LinkedHashMap<>();
        need.put(Items.WATER_BUCKET, 4);
        need.put(Items.LIGHT_GRAY_STAINED_GLASS_PANE, 27 * 64);
        need.put(Items.DIRT, 384);
        var scenario = new BuildSelfTest.Scenario("remote stock", BlockPos.ORIGIN, Map.of(), Map.of(), null, 0, "slime");
        var packed = BuildSelfTest.packRemote(need, scenario);
        assertFalse(packed.boxes().isEmpty());
        assertTrue(packed.loose().size() + packed.boxes().size() <= 32);
        Map<Item, Integer> actual = new LinkedHashMap<>();
        packed.loose().forEach(stack -> count(actual, stack));
        for (var box : packed.boxes()) {
            assertTrue(box.size() <= 27);
            assertTrue(BuildSelfTest.shulkerCommand(box).length() <= 1024);
            box.forEach(stack -> count(actual, stack));
        }
        assertEquals(need, actual);
    }

    private static void count(Map<Item, Integer> inventory, ItemStack stack) {
        inventory.merge(stack.getItem(), stack.getCount(), Integer::sum);
    }
}
