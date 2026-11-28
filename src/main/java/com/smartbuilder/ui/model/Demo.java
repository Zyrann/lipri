package com.smartbuilder.ui.model;

import com.smartbuilder.ui.core.CollectList;
import com.smartbuilder.ui.core.MaterialRow;
import net.minecraft.item.Items;

import java.util.List;

/**
 * Sample data: what the HUD shows in its layout mode while no build is loaded (so you can place and size it), and what the self-test screenshots are made
 * from. It is the owner's real iron farm ("Granja de hierro", 153 blocks) at one believable moment: 94 blocks done, what the rest still needs, some items missing,
 * some in a chest. Never shown during a real build.
 */
public final class Demo {
    private Demo() {
    }

    public static BuildView view(BuildView.State state, double fraction) {
        int total = 153;
        int done = (int) Math.round(total * fraction);
        boolean live = state == BuildView.State.RUNNING || state == BuildView.State.PAUSED;
        return new BuildView(state, "Granja de hierro (Iron farm)", "7 x 16 x 7", total, done, live ? 92 : -1,
            state == BuildView.State.RUNNING ? "Observers" : "", switch (state) {
                case RUNNING, PAUSED -> "Placing Observer"; // a paused build keeps the last real action: the state word is the state's own
                case PLANNING -> "Planning the build";
                default -> "";
            }, state == BuildView.State.PAUSED ? "Game menu open" : "", "Careful", false, 143_000);
    }

    /** What the demo build needs: red = missing everywhere, yellow = only in a shulker box carried or a chest, no tint = in the inventory. */
    public static List<MaterialRow> rows() {
        return List.of(
            new MaterialRow(Items.BAMBOO_SLAB, "Bamboo Slab", 4, 0, 0, 0),
            new MaterialRow(Items.HOPPER, "Hopper", 3, 1, 2, 0),
            new MaterialRow(Items.CRAFTER, "Crafter", 1, 0, 0, 0),
            new MaterialRow(Items.OBSERVER, "Observer", 4, 1, 0, 2),
            new MaterialRow(Items.PISTON, "Piston", 2, 0, 1, 0),
            new MaterialRow(Items.REDSTONE, "Redstone Dust", 12, 8, 0, 0),
            new MaterialRow(Items.COMPARATOR, "Redstone Comparator", 2, 0, 0, 0),
            new MaterialRow(Items.REPEATER, "Redstone Repeater", 6, 2, 8, 0),
            new MaterialRow(Items.COBBLESTONE, "Cobblestone", 24, 64, 0, 0),
            new MaterialRow(Items.GRASS_BLOCK, "Grass Block", 11, 11, 0, 0),
            new MaterialRow(Items.STONE, "Stone", 6, 6, 0, 0),
            new MaterialRow(Items.GLASS, "Glass", 4, 8, 0, 0),
            new MaterialRow(Items.CHEST, "Chest", 3, 3, 0, 0),
            new MaterialRow(Items.DIRT, "Dirt", 3, 32, 0, 0),
            new MaterialRow(Items.BAMBOO, "Bamboo", 1, 1, 0, 0),
            new MaterialRow(Items.MUD, "Mud", 1, 1, 0, 0),
            new MaterialRow(Items.DISPENSER, "Dispenser", 1, 1, 0, 0));
    }

    /** The collect list of the demo build (the HUD editor shows it so it can be placed): the items missing everywhere, one of them already collected. */
    public static List<CollectList.Entry> collectEntries() {
        List<CollectList.Entry> out = new java.util.ArrayList<>();
        for (MaterialRow r : MaterialRow.view(rows(), "", MaterialRow.Sort.MISSING_FIRST)) {
            if (r.missing() > 0) out.add(new CollectList.Entry(r.icon(), r.name(), r.missing()));
        }
        out.add(new CollectList.Entry(Items.OBSERVER, "Observer", 0));
        return out;
    }
}
