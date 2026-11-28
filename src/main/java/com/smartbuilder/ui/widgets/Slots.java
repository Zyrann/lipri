package com.smartbuilder.ui.widgets;

import com.smartbuilder.ui.core.MaterialRow;
import com.smartbuilder.ui.draw.Pal;
import com.smartbuilder.ui.draw.Px;
import net.minecraft.item.Item;

/**
 * The item slot of the interface: the game's own inventory slot (dark inside, black top and left, grey bottom and right), 18 x 18 pixels, an icon in it, and a
 * coloured tint BEHIND the icon when something is wrong - red = missing, yellow = only in a shulker box carried or a chest. A slot under the mouse gets the game's own white highlight.
 */
public final class Slots {
    private Slots() {
    }

    public static final int SIZE = 18;
    private static final int TINT_BAD = 0x80E5534B, TINT_WARN = 0x80E0B341, HOVER = 0x50FFFFFF;

    public static int statusColor(MaterialRow.Status s) {
        return switch (s) {
            case ENOUGH -> Pal.GOOD;
            case IN_STORAGE -> Pal.WARN;
            case MISSING -> Pal.BAD;
        };
    }

    /** Draws the slot at x, y; {@code count} may be null (no number). */
    public static void draw(Px p, int x, int y, Item item, String count, MaterialRow.Status status, boolean hovered) {
        p.fill(x, y, SIZE, SIZE, Pal.SLOT_LIGHT);
        p.fill(x, y, SIZE - 1, SIZE - 1, Pal.BLACK);
        p.fill(x + 1, y + 1, SIZE - 2, SIZE - 2, Pal.SLOT_IN);
        if (status == MaterialRow.Status.MISSING) p.fill(x + 1, y + 1, SIZE - 2, SIZE - 2, TINT_BAD);
        else if (status == MaterialRow.Status.IN_STORAGE) p.fill(x + 1, y + 1, SIZE - 2, SIZE - 2, TINT_WARN);
        p.item(item, x + 1, y + 1);
        if (count != null) p.itemCount(count, x + 1, y + 1, 0xFFFFFFFF, true);
        if (hovered) {
            p.raise(300f);
            p.fill(x + 1, y + 1, SIZE - 2, SIZE - 2, HOVER);
            p.lower();
        }
    }
}
