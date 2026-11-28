package com.smartbuilder.execute;

import com.smartbuilder.ui.screen.SmartBuilderScreen;
import net.minecraft.client.gui.screen.ChatScreen;
import net.minecraft.client.gui.screen.DeathScreen;
import net.minecraft.client.gui.screen.GameMenuScreen;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.screen.ingame.CreativeInventoryScreen;
import net.minecraft.client.gui.screen.ingame.HandledScreen;
import net.minecraft.client.gui.screen.ingame.InventoryScreen;
import net.minecraft.client.gui.screen.option.GameOptionsScreen;
import net.minecraft.client.gui.screen.option.OptionsScreen;

/**
 * Plain words for the screen that made the build pause ("Paused: game menu open"), never the class name. The classes are matched with {@code instanceof}, not by
 * name: in the owner's game the classes carry intermediary names ({@code class_433}), in the dev game Yarn names, and a name match would only work in one of them.
 */
public final class ScreenWords {
    private ScreenWords() {
    }

    /** What every screen reason ends with ("game menu open"): the self-test and the interface recognise a pause caused by a screen by it. */
    public static final String SUFFIX = " open";

    /** "game menu open", "inventory open", "chat open", "Litematica menu open"... */
    public static String reason(Screen screen) {
        return what(screen) + SUFFIX;
    }

    private static String what(Screen s) {
        if (s == null) return "a menu";
        if (s instanceof SmartBuilderScreen) return "SmartBuilder menu";
        if (s instanceof GameMenuScreen) return "game menu";
        if (s instanceof InventoryScreen || s instanceof CreativeInventoryScreen) return "inventory";
        if (s instanceof ChatScreen) return "chat";
        if (s instanceof DeathScreen) return "death screen";
        if (s instanceof OptionsScreen || s instanceof GameOptionsScreen) return "options menu";
        if (s instanceof HandledScreen<?>) return "container window"; // a chest, a crafting table, a furnace ...
        if (s instanceof fi.dy.masa.malilib.gui.GuiBase) return "Litematica menu";
        return "menu";
    }

    /** Is {@code reason} one of the reasons above (the build paused because a screen opened)? */
    public static boolean isScreenReason(String reason) {
        return reason != null && reason.endsWith(SUFFIX);
    }
}
