package com.smartbuilder.execute;

import com.smartbuilder.McBootstrap;
import com.smartbuilder.materials.MaterialReport;
import com.smartbuilder.materials.MaterialStock;
import com.smartbuilder.report.MaterialsText;
import com.smartbuilder.schematic.TargetBlock;
import com.smartbuilder.ui.core.MaterialRow;
import net.minecraft.block.Blocks;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.component.type.ContainerComponent;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.util.math.BlockPos;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * THE SHULKER BUG (2026-10-03): the owner carried the materials in shulker boxes and every screen said they were missing. The contents of a shulker box in the
 * inventory are in the item stack's container data; the client knows them without a screen. These tests use real item stacks (the game's own registries) and walk the
 * whole way: a stack of a shulker box -> its contents -> the one shared count ({@link MaterialStock.Counts}) -> the report that {@code /sb materials} prints and the rows
 * the Dashboard, the Materials tab and the HUDs draw. A schematic whose materials are ONLY inside shulker boxes must show 0 missing everywhere.
 */
class ShulkerCountTest {
    @BeforeAll
    static void boot() {
        McBootstrap.init();
    }

    private static ItemStack box(ItemStack... inside) {
        ItemStack box = new ItemStack(Items.SHULKER_BOX);
        box.set(DataComponentTypes.CONTAINER, ContainerComponent.fromStacks(List.of(inside)));
        return box;
    }

    @Test
    void theContentsOfAShulkerBoxAreReadFromTheItemStack() {
        ItemStack b = box(new ItemStack(Items.STONE, 64), new ItemStack(Items.STONE, 64), new ItemStack(Items.HOPPER, 3));
        assertTrue(Restocker.isShulker(b));
        Map<String, Integer> m = Restocker.shulkerContents(b);
        assertEquals(128, m.get("minecraft:stone"), "two stacks of the same item are summed");
        assertEquals(3, m.get("minecraft:hopper"));
        assertEquals(2, m.size());
        assertTrue(Restocker.shulkerContents(new ItemStack(Items.SHULKER_BOX)).isEmpty(), "an empty box holds nothing");
        assertFalse(Restocker.isShulker(new ItemStack(Items.CHEST)), "a chest item is not a shulker box (its contents are only known by opening the placed chest)");
        assertFalse(Restocker.isShulker(ItemStack.EMPTY));
    }

    @Test
    void everyColourOfShulkerBoxCounts() {
        for (Item i : new Item[]{Items.SHULKER_BOX, Items.RED_SHULKER_BOX, Items.BLUE_SHULKER_BOX, Items.WHITE_SHULKER_BOX, Items.BLACK_SHULKER_BOX}) {
            ItemStack b = new ItemStack(i);
            b.set(DataComponentTypes.CONTAINER, ContainerComponent.fromStacks(List.of(new ItemStack(Items.OBSERVER, 5))));
            assertTrue(Restocker.isShulker(b), i.toString());
            assertEquals(5, Restocker.shulkerContents(b).get("minecraft:observer"), i.toString());
        }
    }

    /** A schematic of 100 stone and 3 hoppers whose materials are ONLY inside shulker boxes: nothing is missing, anywhere. */
    @Test
    void materialsOnlyInsideShulkerBoxesShowZeroMissingEverywhere() {
        List<TargetBlock> targets = new ArrayList<>();
        for (int i = 0; i < 100; i++) targets.add(new TargetBlock(new BlockPos(i, 0, 0), Blocks.STONE.getDefaultState()));
        for (int i = 0; i < 3; i++) targets.add(new TargetBlock(new BlockPos(i, 1, 0), Blocks.HOPPER.getDefaultState()));
        MaterialReport report = MaterialReport.build(targets);

        // the inventory holds no stone and no hopper at all: both boxes carry them
        MaterialStock.Counts counts = new MaterialStock.Counts(Map.of(Items.DIRT, 12), Map.of(Items.STONE, 128, Items.HOPPER, 3), Map.of());
        List<MaterialReport.Line> lines = report.compare(counts);
        assertEquals(2, lines.size());
        for (MaterialReport.Line l : lines) {
            assertEquals(0, l.have(), l.item() + ": nothing loose");
            assertEquals(0, l.missing(), l.item() + " is in the shulker boxes: 0 missing (the builder fetches it)");
            assertEquals(l.needed(), l.toFetch(), l.item() + " is all fetched from the shulker boxes");
        }
        // what `/sb materials` says
        List<String> summary = MaterialsText.summaryLines(report, lines);
        assertTrue(summary.stream().anyMatch(s -> s.startsWith("You have everything needed")), summary.toString());
        assertTrue(summary.stream().noneMatch(s -> s.contains("MISSING EVERYWHERE")), summary.toString());
        assertTrue(MaterialsText.lineText(lines.get(0)).contains("ok"), MaterialsText.lineText(lines.get(0)));

        // what the Dashboard, the Materials tab and the HUDs draw (the same numbers as rows)
        for (MaterialReport.Line l : lines) {
            MaterialRow row = new MaterialRow(l.item(), l.item().toString(), l.needed(), l.have(), l.inShulkers(), l.inContainers());
            assertEquals(0, row.missing(), l.item().toString());
            assertEquals(MaterialRow.Status.IN_STORAGE, row.status(), "yellow: in a shulker box, not missing (red)");
            assertTrue(row.tooltip().contains("In shulker boxes you carry: " + l.inShulkers()), row.tooltip());
            assertTrue(row.tooltip().contains("will be fetched from your shulker boxes"), row.tooltip());
        }
    }

    @Test
    void theOneCountAddsLooseShulkerAndContainerItems() {
        MaterialStock.Counts c = new MaterialStock.Counts(Map.of(Items.STONE, 10), Map.of(Items.STONE, 20, Items.GLASS, 4), Map.of(Items.STONE, 30, Items.HOPPER, 1));
        assertEquals(10, c.loose(Items.STONE));
        assertEquals(20, c.inShulkers(Items.STONE));
        assertEquals(30, c.inContainers(Items.STONE));
        assertEquals(50, c.stored(Items.STONE));
        assertEquals(60, c.available(Items.STONE));
        assertEquals(60, c.totals().get(Items.STONE));
        assertEquals(4, c.totals().get(Items.GLASS));
        assertEquals(1, c.totals().get(Items.HOPPER));
        assertEquals(0, c.available(Items.OBSERVER));
        assertEquals(0, MaterialStock.Counts.EMPTY.available(Items.STONE));
    }

    /** Only what the boxes + chests + inventory cannot cover is missing (the owner still has to go and get it). */
    @Test
    void whatNothingCoversIsStillMissing() {
        MaterialRow r = new MaterialRow(Items.STONE, "Stone", 100, 10, 30, 20);
        assertEquals(40, r.missing());
        assertEquals(MaterialRow.Status.MISSING, r.status());
        assertEquals(90, r.lacking());
        assertEquals(50, r.stored());
        assertTrue(r.tooltip().contains("Missing: 40 (even with your shulker boxes and chests)"), r.tooltip());
        MaterialRow onlyChests = new MaterialRow(Items.STONE, "Stone", 100, 10, 0, 20);
        assertTrue(onlyChests.tooltip().contains("(even with your chests)"), onlyChests.tooltip());
    }
}
