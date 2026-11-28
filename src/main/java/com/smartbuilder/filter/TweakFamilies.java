package com.smartbuilder.filter;

import java.util.Map;

/** Named, deliberately conservative suggestions. No suggestion is applied without a preview. */
public final class TweakFamilies {
    private TweakFamilies() { }
    public static final String[] CATEGORIES = {"Plants", "Glass", "Carpets", "Lights", "Decorations", "Illegal in survival"};
    public static boolean matches(String category, String id) {
        String n = id.substring(id.indexOf(':') + 1);
        return switch (category) {
            case "Plants" -> n.endsWith("_sapling") || n.endsWith("_flower") || n.endsWith("_tulip")
                || java.util.Set.of("short_grass", "tall_grass", "fern", "large_fern", "dandelion", "poppy", "bamboo", "vine", "dead_bush", "seagrass", "tall_seagrass", "kelp", "kelp_plant", "wheat", "carrots", "potatoes", "beetroots", "nether_wart", "sugar_cane", "cactus", "sweet_berry_bush", "cocoa", "brown_mushroom", "red_mushroom", "crimson_fungus", "warped_fungus", "azure_bluet", "blue_orchid", "allium", "oxeye_daisy", "cornflower", "lily_of_the_valley", "wither_rose", "torchflower", "pitcher_plant", "sunflower", "lilac", "rose_bush", "peony", "pink_petals", "mangrove_propagule", "pumpkin_stem", "melon_stem", "attached_pumpkin_stem", "attached_melon_stem", "weeping_vines", "weeping_vines_plant", "twisting_vines", "twisting_vines_plant", "cave_vines", "cave_vines_plant").contains(n);
            case "Glass" -> n.equals("glass") || n.equals("glass_pane") || n.endsWith("_stained_glass") || n.endsWith("_stained_glass_pane");
            case "Carpets" -> n.endsWith("_carpet");
            case "Lights" -> java.util.Set.of("torch", "wall_torch", "soul_torch", "soul_wall_torch", "lantern", "soul_lantern", "glowstone", "sea_lantern", "shroomlight", "ochre_froglight", "verdant_froglight", "pearlescent_froglight").contains(n);
            case "Decorations" -> n.endsWith("_banner") || n.endsWith("_wall_banner") || n.endsWith("_candle") || n.equals("candle") || n.equals("flower_pot") || n.startsWith("potted_");
            case "Illegal in survival" -> IllegalBlocks.isIllegal(id);
            default -> false;
        };
    }
    public static String family(String id, String from, String to) {
        String ns = id.substring(0, id.indexOf(':') + 1), n = id.substring(id.indexOf(':') + 1);
        return n.equals(from) || n.startsWith(from + "_") ? ns + to + n.substring(from.length()) : id;
    }
    public static final Map<String, String> CHEAPER = Map.of(
        "minecraft:diamond_block", "minecraft:stone", "minecraft:netherite_block", "minecraft:stone",
        "minecraft:gold_block", "minecraft:stone", "minecraft:emerald_block", "minecraft:stone",
        "minecraft:quartz_block", "minecraft:smooth_stone", "minecraft:sea_lantern", "minecraft:glowstone");
}
