package com.smartbuilder.filter;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The built-in list of blocks that SURVIVAL cannot make (Stage 5). It is applied through the Task C filter system before anything is
 * planned, with the same effect as {@code /sb ignore add <block>}: no placement, no break, not in the materials, not in the progress and
 * not in the final check (they are never "missing", "MANUAL" or "failed"). Pure data (zero Minecraft imports): block ids are plain strings.
 *
 * <p>Every entry is a fact about Minecraft 1.21.1, not a guess: the block has no item form outside creative mode / commands, cannot be
 * picked up at all (it drops nothing even with Silk Touch), or is a technical block the game creates itself. What survival players CAN
 * make by an action is deliberately NOT here and has its own rule: fire and nether portals (lighting), farmland and dirt paths (a hoe /
 * shovel), water and lava (buckets: the fluids rules), cauldron levels (buckets), the head of a REAL piston (the piston creates it, see
 * {@link #PISTON_HEAD}).
 */
public final class IllegalBlocks {
    private IllegalBlocks() {
    }

    /** An orphan piston head (no matching piston base in the schematic) is illegal; the head of a real piston is created by the piston. */
    public static final String PISTON_HEAD = "minecraft:piston_head";

    private static final String CREATIVE = "creative-only: it has no survival item form (only creative mode or a command gives it)";
    private static final String OPERATOR = "operator block: it has no survival item form (only creative mode or a command gives it)";
    private static final String UNDROPPABLE = "it cannot be picked up in survival: breaking it drops nothing, even with Silk Touch";

    private static final Map<String, String> REASONS = new LinkedHashMap<>();

    static {
        add("minecraft:light", CREATIVE + "; it is invisible light, its level comes from the creative item");
        add("minecraft:barrier", CREATIVE);
        add("minecraft:structure_void", CREATIVE);
        add("minecraft:structure_block", OPERATOR);
        add("minecraft:jigsaw", OPERATOR);
        add("minecraft:command_block", OPERATOR);
        add("minecraft:chain_command_block", OPERATOR);
        add("minecraft:repeating_command_block", OPERATOR);
        add("minecraft:bedrock", "unbreakable, and it has no survival item form");
        add("minecraft:end_portal_frame", UNDROPPABLE + "; the frame of an end portal only exists in strongholds");
        add("minecraft:reinforced_deepslate", "unbreakable in survival and it has no item form: only ancient cities have it");
        add("minecraft:spawner", UNDROPPABLE + " (it drops only experience)");
        add("minecraft:trial_spawner", UNDROPPABLE + "; trial chambers have it");
        add("minecraft:vault", UNDROPPABLE + "; trial chambers have it");
        add("minecraft:budding_amethyst", UNDROPPABLE + " (it even breaks into nothing with Silk Touch); amethyst geodes have it");
        add("minecraft:petrified_oak_slab", "legacy block: no survival recipe, no crafting, no drop (only a command gives it)");
        add("minecraft:infested_stone", UNDROPPABLE + " (Silk Touch gives the plain block, not the infested one)");
        add("minecraft:infested_cobblestone", UNDROPPABLE + " (Silk Touch gives the plain block, not the infested one)");
        add("minecraft:infested_stone_bricks", UNDROPPABLE + " (Silk Touch gives the plain block, not the infested one)");
        add("minecraft:infested_mossy_stone_bricks", UNDROPPABLE + " (Silk Touch gives the plain block, not the infested one)");
        add("minecraft:infested_cracked_stone_bricks", UNDROPPABLE + " (Silk Touch gives the plain block, not the infested one)");
        add("minecraft:infested_chiseled_stone_bricks", UNDROPPABLE + " (Silk Touch gives the plain block, not the infested one)");
        add("minecraft:infested_deepslate", UNDROPPABLE + " (Silk Touch gives the plain block, not the infested one)");
        add("minecraft:moving_piston", "technical block: it only exists while a piston moves something, and it has no item");
        add(PISTON_HEAD, "created by a piston, not placed: this one has no piston base behind it in the schematic (the head of a real piston is left to the piston)");
        add("minecraft:end_portal", "the portal blocks of an end portal: they need a complete frame of end portal frames, which survival cannot make");
        add("minecraft:end_gateway", "technical block of the end islands: no item form, cannot be picked up");
        add("minecraft:frosted_ice", "a temporary block only Frost Walker boots create while walking; it melts by itself");
    }

    private static void add(String id, String reason) {
        REASONS.put(id, reason);
    }

    /** Why this block cannot be made in survival, or null when it can (or is handled by its own rule). */
    public static String reason(String blockId) {
        return REASONS.get(FilterRules.normalize(blockId));
    }

    public static boolean isIllegal(String blockId) {
        return REASONS.containsKey(FilterRules.normalize(blockId));
    }

    /** Every block on the list, with its reason, in the order of FILTERS.md. */
    public static Map<String, String> all() {
        return Collections.unmodifiableMap(REASONS);
    }

    public static List<String> ids() {
        return List.copyOf(REASONS.keySet());
    }
}
