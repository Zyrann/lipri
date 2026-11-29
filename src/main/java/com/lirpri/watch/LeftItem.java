package com.lirpri.watch;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * One thing the build left for the OWNER (Stage 6, end-of-build report): where it is, which block, why it is not built (one of the eight {@link StuckKind}
 * names, or a plain category such as CREATIVE_ONLY / PIT_OPEN / LEFT_LYING), the planner's or executor's own words, and what to do about it. The same
 * list is printed in the chat (the coordinates are clickable) and written to the report file.
 *
 * @param block the block as the schematic wants it, e.g. {@code light[level=15]}
 * @param code  {@link StuckKind#name()} or a category name
 * @param why   the exact reason in the words of whoever refused it
 * @param todo  what the owner does about it
 */
public record LeftItem(int x, int y, int z, String block, String code, String why, String todo) {
    private static final Pattern LEVEL = Pattern.compile("level=(\\d+)");

    public String coords() {
        return x + " " + y + " " + z;
    }

    /** "light[level=15]" -> "light" ("minecraft:" and the state removed). */
    public static String idOf(String block) {
        String b = block == null ? "" : block;
        int i = b.indexOf('[');
        if (i >= 0) b = b.substring(0, i);
        int c = b.indexOf(':');
        return (c >= 0 ? b.substring(c + 1) : b).toLowerCase(Locale.ROOT);
    }

    /**
     * What to do about a block that is left, from its block text, its code and the reason. The examples the owner asked for: a waterlogged block is filled with
     * a water bucket (after the leak is closed), a light block is placed with its level.
     */
    public static String todoFor(String block, String code, String why) {
        String id = idOf(block);
        String w = why == null ? "" : why;
        String state = block == null ? "" : block;
        if (id.equals("light")) {
            Matcher m = LEVEL.matcher(state);
            String level = m.find() ? m.group(1) : "15";
            return "Place a Light block of level " + level + " (creative mode, or: /give @s light[block_state={level:\"" + level + "\"}] and put it there).";
        }
        switch (code) {
            case "CREATIVE_ONLY":
                return "Survival cannot make this block: place it in creative mode, or ignore it for good with /lipri ignore add minecraft:" + id + ".";
            case "FLUID_ESCAPE":
                if (state.contains("waterlogged=true")) {
                    return "Close the gap(s) the water would escape through (named in the reason), place the " + id + ", then fill it with a water bucket (right-click it).";
                }
                return "Close the gap(s) the " + (id.contains("lava") ? "lava" : "water") + " would escape through (named in the reason), then pour the " + (id.contains("lava") ? "lava" : "water") + " with a bucket.";
            case "UNSAFE_REDSTONE":
                if (w.contains("confirm-tnt")) return "Type /lipri start confirm-tnt to have the TNT built (last of all), or place it by hand when everything is built and nothing can power it.";
                return "Place it by hand AFTER the rest of the build is finished (a redstone safety rule held it back: placing it earlier would make a piston, dropper or observer fire).";
            case "MISSING_ITEM":
                return "Get the item into your inventory, then type /lipri resume.";
            case "WRONG_BLOCK":
                return "Break the block that stands in the way (or fix what it is), then type /lipri resume - or place the " + id + " by hand.";
            case "PATH_BLOCKED":
            case "UNREACHABLE":
            case "NO_FACE":
            case "SERVER_REJECTED":
                return "Place the " + id + " by hand here (the builder could not), then type /lipri resume to check the rest.";
            case "PIT_OPEN":
                return "Put a block in this hole (dirt or cobblestone).";
            case "LEFT_LYING":
                return "Pick the dropped block(s) up.";
            case "SCAFFOLD_LEFT":
                return "Break this scaffold block (the builder could not take it down).";
            case "TERRAIN_LEFT":
                return "Break this block by hand if the build area should be clear.";
            default:
                return "Place it by hand.";
        }
    }

    /** One line for the chat / the report file. */
    public String line() {
        return coords() + "  " + block + "  [" + code + "]  " + why;
    }
}
