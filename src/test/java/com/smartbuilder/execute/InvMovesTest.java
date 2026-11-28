package com.smartbuilder.execute;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** The slot numbers the inventory clicks use (the player's own screen handler: main inventory 9-35, hotbar 36-44). */
class InvMovesTest {
    @Test
    void aHotbarIndexIsTheIdPlus36AndAMainInventoryIndexIsItsOwnId() {
        for (int i = 0; i < 9; i++) assertEquals(36 + i, InvMoves.id(i), "hotbar " + i);
        for (int i = 9; i < 36; i++) assertEquals(i, InvMoves.id(i), "main " + i);
        assertEquals(45, InvMoves.id(40), "offhand bucket");
    }
}
